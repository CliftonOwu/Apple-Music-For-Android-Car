package com.applemusicktv.data.datasource

import android.util.Log
import com.applemusicktv.data.network.LyricBackground
import com.applemusicktv.data.network.LyricLine
import com.applemusicktv.data.network.LyricWord
import com.applemusicktv.media.AppleDirectClient
import com.applemusicktv.media.awaitTextResponse
import kotlinx.coroutines.CancellationException
import com.applemusicktv.data.MutPreferences
import com.applemusicktv.data.network.DirectAppleApi
import com.applemusicktv.data.text.SimplifiedChinese
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton
import javax.inject.Named

/** Characters that only exist in one of the two Chinese editions, for the line-level tie-break. */
private const val HANS_ONLY = "们这说会时爱对开关门问间还过语词经历样团结队边给带铁银钱东车轮软轻"
private const val HANT_ONLY = "們這說會時愛對開關門問間還過語詞經歷樣團結隊邊給帶鐵銀錢東車輪軟輕"

@Singleton
class DirectLyricsSource @Inject constructor(
    private val appleClient: AppleDirectClient,
    private val mutPrefs: MutPreferences,
    @Named("direct") private val httpClient: OkHttpClient,
) {

    // Third-party lyrics must never share Apple credentials or the Apple interceptor.
    private val publicHttp = OkHttpClient()

    // Prefetched / previously-resolved lyrics, keyed by songId. Lets the N+1
    // prefetch warm the next song's lyrics so they appear instantly on switch.
    // Each entry carries the fetch time and expires after 24h so stale lyrics
    // (corrections, re-syncs) get re-pulled.
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<LyricLine>>>()
    private val cacheTtlMs = 24L * 60 * 60 * 1000
    private fun cached(songId: String): List<LyricLine>? {
        val (ts, lines) = cache[songId] ?: return null
        if (System.currentTimeMillis() - ts > cacheTtlMs) { cache.remove(songId); return null }
        return lines
    }
    private fun store(songId: String, lines: List<LyricLine>) { cache[songId] = System.currentTimeMillis() to lines }

    suspend fun getLyrics(
        songId: String,
        storefront: String,
        title: String = "",
        artist: String = "",
        durationSec: Long = 0,
    ): List<LyricLine> = withContext(Dispatchers.IO) {
        cached(songId)?.let { return@withContext it }
        val bearer = appleClient.getBearer()
        val mut = mutPrefs.getMUT()
        Log.i("DirectLyrics", "getLyrics song=$songId sf=$storefront bearerLen=${bearer.length} mutLen=${mut.length} title='$title' artist='$artist'")
        if (bearer.isEmpty() || mut.isEmpty()) return@withContext emptyList()

        val headers = mapOf(
            "Authorization" to "Bearer $bearer",
            "Media-User-Token" to mut,
            "Origin" to "https://music.apple.com",
            "User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15",
        )

        // 1. Try Apple TTML (syllable-lyrics then lyrics)
        val isLibrary = songId.startsWith("i.")
        val sf = storefront.ifEmpty { "cn" }

        // Apple's lyrics relationships live ONLY on the CATALOG song. A library id (i.*) 400s
        // ("No relationship found matching 'syllable-lyrics'") on both the library endpoint and
        // the catalog endpoint (the i.* id isn't a catalog id), so word-sync silently died and we
        // always fell to lrclib. Resolve i.* → catalog id first, exactly like the proxy does.
        val catalogId = if (isLibrary) resolveCatalogId(songId) else songId

        val ttmlLines = if (catalogId.isNotEmpty()) tryAppleTtml(catalogId, sf, isLibrary = false, headers) else emptyList()
        if (ttmlLines.isNotEmpty()) {
            val lines = localize(ttmlLines, songId, "apple")
            com.applemusicktv.data.NetworkLog.line("LYRICS", "source=apple song=$songId lines=${lines.size}")
            return@withContext lines.also { store(songId, it) }
        }

        // 2. lrclib fallback — community lyrics are as likely to be 繁体 as Apple's are.
        if (title.isNotEmpty() && artist.isNotEmpty()) {
            val lrc = tryLrclib(title, artist, durationSec)
            if (lrc.isNotEmpty()) {
                val lines = localize(lrc, songId, "lrclib")
                com.applemusicktv.data.NetworkLog.line("LYRICS", "source=lrclib song=$songId lines=${lines.size}")
                return@withContext lines.also { store(songId, it) }
            }
        }

        com.applemusicktv.data.NetworkLog.line("LYRICS", "source=none song=$songId sf=$sf")
        emptyList()
    }

    /** Library song (i.*) → its catalog song id via the catalog relationship. "" if none. */
    private suspend fun resolveCatalogId(libraryId: String): String {
        return try {
            val url = "https://amp-api-edge.music.apple.com/v1/me/library/songs/$libraryId?include=catalog"
            val resp = httpClient.newCall(Request.Builder().url(url).build()).awaitTextResponse()
            val body = resp.body
            val id = JSONObject(body).optJSONArray("data")
                ?.optJSONObject(0)?.optJSONObject("relationships")
                ?.optJSONObject("catalog")?.optJSONArray("data")
                ?.optJSONObject(0)?.optString("id") ?: ""
            Log.i("DirectLyrics", "resolveCatalogId $libraryId → '$id' (http=${resp.code})")
            id
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Log.i("DirectLyrics", "resolveCatalogId $libraryId failed: ${e.message}")
            ""
        }
    }

    private suspend fun tryAppleTtml(
        songId: String,
        sf: String,
        isLibrary: Boolean,
        headers: Map<String, String>,
    ): List<LyricLine> {
        val bases = buildList {
            if (isLibrary) add("https://amp-api-edge.music.apple.com/v1/me/library/songs/$songId")
            add("https://amp-api-edge.music.apple.com/v1/catalog/$sf/songs/$songId")
        }
        // Suffix-major, base-minor: exhaust the word-timed syllable-lyrics across EVERY
        // endpoint before ever settling for line-only "lyrics". A library song whose
        // library relationship only carries line lyrics used to short-circuit here and
        // never reach the catalog's syllable-lyrics — so word-by-word silently vanished.
        for (suffix in listOf("syllable-lyrics", "lyrics")) {
            for (base in bases) {
                // The language hint is tried first, then the plain URL: an endpoint that
                // rejects `l=` must still be able to serve the song, or a hint meant to pick
                // 简体 could silently cost the word-synced version.
                val urls = listOfNotNull("$base/$suffix${lyricQuery()}", "$base/$suffix").distinct()
                for (url in urls) {
                    try {
                        // NOTE: the @Named("direct") client's interceptor already attaches
                        // Authorization/Media-User-Token/Origin/User-Agent. Adding them here
                        // too produced a DUPLICATE Authorization header → Apple edge 400s.
                        // `l=` and Accept-Language are NOT part of that set, so they are safe
                        // to add: without them Apple picks the lyrics' language from the
                        // account region alone, which is how a song whose official lyrics are
                        // 简体 came back as 繁体.
                        val request = Request.Builder().url(url)
                        lyricAcceptLanguage()?.let { request.header("Accept-Language", it) }
                        val req = request.build()
                        val resp = httpClient.newCall(req).awaitTextResponse()
                        val body = resp.body
                        Log.i("DirectLyrics", "TTML $suffix http=${resp.code} url=${req.url} body=${body.take(160)}")
                        if (resp.code !in 200..299) continue
                        val ttml = JSONObject(body).optJSONArray("data")
                            ?.optJSONObject(0)?.optJSONObject("attributes")?.optString("ttml") ?: continue
                        if (ttml.isBlank()) continue
                        val lines = parseTtml(ttml, preferredScript())
                        if (lines.isNotEmpty()) {
                            Log.d("DirectLyrics", "Apple $suffix: ${lines.size} lines for $songId")
                            return lines
                        }
                        com.applemusicktv.data.NetworkLog.line(
                            "LYRICS", "apple $suffix http=${resp.code} parsed 0 (ttml=${ttml.length}) song=$songId")
                    } catch (e: CancellationException) { throw e } catch (_: Exception) {}
                }
            }
        }
        return emptyList()
    }

    /**
     * Language hint for the lyrics endpoints.
     *
     * Apple localizes official Chinese lyrics into a 简体 and a 繁体 edition and serves the one
     * that matches the request, falling back to the account region when the request says
     * nothing. The app asks for 简体 when its own language is Chinese so the lyrics match what
     * Apple Music shows in 简中 on music.apple.com; an English UI keeps the old behaviour
     * (whatever the song/region yields) instead of forcing a translation.
     */
    private fun lyricLanguage(): String? = if (com.applemusicktv.i18n.AppLanguage.code == "zh") "zh-Hans" else null

    private fun lyricQuery(): String = lyricLanguage()?.let { "?l=$it" } ?: ""

    private fun lyricAcceptLanguage(): String? = if (lyricLanguage() == null) null
        else "zh-Hans-CN,zh-Hans;q=0.9,zh;q=0.8,en;q=0.5"

    /** The script this build prefers when the payload carries more than one Chinese edition. */
    private fun preferredScript(): String? = if (lyricLanguage() == null) null else "hans"

    /**
     * Normalize whatever edition came back to the one the app's language expects.
     *
     * Picking Apple's 简体 block when it is present happens earlier, in [chooseParagraphs]. This
     * is the last resort for the case the bug report showed: the payload only had
     * `<div xml:lang="zh-Hant">` (see [SimplifiedChinese]), or the lyrics came from lrclib,
     * whose Chinese entries are usually uploaded in 繁体. A 简体 UI simply must not show 繁体.
     *
     * Line text and every word span go through the same mapping, so the karaoke wipe
     * (`line.text.indexOf(word.text)`) still finds its spans.
     */
    private fun localize(lines: List<LyricLine>, songId: String, from: String): List<LyricLine> {
        if (lines.isEmpty() || lyricLanguage() == null) return lines
        var changed = 0
        val out = lines.map { line ->
            val text = SimplifiedChinese.convert(line.text)
            val words = line.words.map { it.copy(text = SimplifiedChinese.convert(it.text)) }
            val background = line.background?.let { bg ->
                bg.copy(text = SimplifiedChinese.convert(bg.text),
                    words = bg.words.map { it.copy(text = SimplifiedChinese.convert(it.text)) })
            }
            if (text != line.text) changed++
            line.copy(text = text, words = words, background = background)
        }
        if (changed > 0) {
            com.applemusicktv.data.NetworkLog.line(
                "LYRICS", "t2s source=$from song=$songId lines=$changed/${lines.size}")
        }
        return out
    }

    internal suspend fun tryLrclib(title: String, artist: String, durationSec: Long): List<LyricLine> {
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8") }
        // 1. exact /api/get with duration, 2. /api/get without duration (dur mismatch 404s)
        val getUrls = buildList {
            if (durationSec > 0)
                add("https://lrclib.net/api/get?track_name=${enc(title)}&artist_name=${enc(artist)}&duration=$durationSec")
            add("https://lrclib.net/api/get?track_name=${enc(title)}&artist_name=${enc(artist)}")
        }
        for (url in getUrls) {
            try {
                val resp = publicHttp.newCall(
                    Request.Builder().url(url).addHeader("User-Agent", "AppleMusicTV (github.com/applemusicktv)").build()
                ).awaitTextResponse()
                val body = resp.body
                if (resp.code != 200) { Log.i("DirectLyrics", "lrclib get http=${resp.code}"); continue }
                val synced = JSONObject(body).optString("syncedLyrics").takeIf { it.isNotBlank() }
                Log.i("DirectLyrics", "lrclib get http=${resp.code} synced=${synced != null} title='$title'")
                if (synced != null) return parseLrc(synced)
            } catch (e: CancellationException) { throw e } catch (_: Exception) {}
        }
        // 3. fuzzy /api/search — pick first hit with synced lyrics
        try {
            val resp = publicHttp.newCall(
                Request.Builder()
                    .url("https://lrclib.net/api/search?track_name=${enc(title)}&artist_name=${enc(artist)}")
                    .addHeader("User-Agent", "AppleMusicTV (github.com/applemusicktv)").build()
            ).awaitTextResponse()
            val body = resp.body
            val arr = JSONArray(body)
            for (i in 0 until arr.length()) {
                val synced = arr.optJSONObject(i)?.optString("syncedLyrics")?.takeIf { it.isNotBlank() } ?: continue
                Log.i("DirectLyrics", "lrclib search hit=$i title='$title'")
                return parseLrc(synced)
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) {}
        return emptyList()
    }

    // ── TTML parser ───────────────────────────────────────────────────────

    private data class Node(val tag: String, val attrs: String, val children: MutableList<Any> = mutableListOf())

    /** One `<p>` plus what its ancestors say about it: language and whether it is a translation. */
    private data class Paragraph(val node: Node, val lang: String?, val translation: Boolean, val startMs: Long)

    private fun parseTtml(ttml: String, preferredScript: String? = null): List<LyricLine> {
        val tree = buildTree(tokenize(ttml))
        val paragraphs = chooseParagraphs(collectParagraphs(tree), preferredScript)
        val lines = mutableListOf<LyricLine>()
        for (paragraph in paragraphs) {
            val p = paragraph.node
            val begin = attr(p.attrs, "begin") ?: continue
            val startMs = parseTime(begin)
            val endMs = attr(p.attrs, "end")?.let { parseTime(it) } ?: (startMs + 5000)
            val words = mutableListOf<LyricWord>()
            var background: LyricBackground? = null
            for (span in childSpans(p)) {
                if (isBgSpan(span.attrs)) {
                    val bgWords = childSpans(span).mapNotNull { spanToWord(it) }.toMutableList()
                    if (bgWords.isEmpty()) spanToWord(span)?.let { bgWords.add(it) }
                    if (bgWords.isNotEmpty()) {
                        val bgBegin = attr(span.attrs, "begin")?.let { parseTime(it) } ?: bgWords.first().startMs
                        val bgEnd = attr(span.attrs, "end")?.let { parseTime(it) } ?: bgWords.last().endMs
                        background = LyricBackground(bgBegin, bgEnd, paragraphText(span).replace(Regex("\\s+"), " ").trim(), bgWords)
                    }
                } else {
                    // Word-timed TTML nests differently per song: sometimes each word is a
                    // direct <span> under <p>, sometimes they're wrapped in a line-level
                    // <span>. Recurse to the LEAF timed spans so we always get per-word
                    // timing instead of collapsing the whole line into one "word".
                    val leaves = mutableListOf<Node>()
                    collectLeafSpans(span, leaves)
                    if (leaves.isEmpty()) spanToWord(span)?.let { words.add(it) }
                    else leaves.forEach { s -> spanToWord(s)?.let { words.add(it) } }
                }
            }
            // Timing spans can be syllables ("ma" + "ture"), not complete words.
            // Keep the original paragraph spacing instead of inserting a space per timestamp.
            val text = paragraphText(p, omitBackground = true).replace(Regex("\\s+"), " ").trim()
            if (text.isBlank()) continue
            lines.add(LyricLine(startMs, endMs, text, words, background))
        }
        return lines
    }

    /**
     * Walk the tree once, carrying down `xml:lang` and the translation role.
     *
     * Apple publishes the 简体 and 繁体 editions of the same official lyrics as two `<div>`
     * blocks (each with its own `xml:lang`) that share timestamps, and translations as
     * `ttm:role="x-translation"` paragraphs. Reading every `<p>` blindly therefore mixed both
     * editions together — with the 繁体 lines winning wherever they came last in the document.
     */
    private fun collectParagraphs(
        node: Node,
        lang: String? = null,
        translation: Boolean = false,
        out: MutableList<Paragraph> = mutableListOf(),
    ): List<Paragraph> {
        for (child in node.children) {
            if (child !is Node) continue
            val childLang = attr(child.attrs, "xml:lang") ?: lang
            val childTranslation = translation || isTranslationAttrs(child.attrs)
            if (child.tag == "p") {
                val begin = attr(child.attrs, "begin") ?: continue
                out.add(Paragraph(child, childLang, childTranslation, parseTime(begin)))
            } else {
                collectParagraphs(child, childLang, childTranslation, out)
            }
        }
        return out
    }

    /** Keep one edition of the lyrics (and the original over its translation) at each timestamp. */
    private fun chooseParagraphs(all: List<Paragraph>, preferredScript: String?): List<Paragraph> {
        if (all.isEmpty()) return all
        val scripts = all.mapNotNull { scriptOf(it.lang) }.distinct()
        var kept = all
        if (preferredScript != null && scripts.size > 1) {
            val matching = all.filter { scriptOf(it.lang) == preferredScript }
            if (matching.isNotEmpty()) kept = matching
        }
        // Worth a line in the app's own log either way: it is the difference between "Apple
        // sent only one edition" (a language/storefront question) and "it sent both and we
        // picked one". android.util.Log never reaches the bug report, so this goes to the
        // same buffer the report prints.
        com.applemusicktv.data.NetworkLog.line(
            "LYRICS", "ttml scripts=${scripts.ifEmpty { listOf("none") }} prefer=$preferredScript kept=${kept.size}/${all.size}")
        return kept.groupBy { it.startMs }.values.flatMap { sameTime -> pickOne(sameTime, preferredScript) }
            .sortedBy { it.startMs }
    }

    /**
     * One line per timestamp.
     *
     * A timestamp can carry the original plus a translation, and for Chinese songs the pair is
     * sometimes the 繁体 original with the 简体 translation (or the other way round) instead of
     * two language blocks. Prefer the edition whose language tag — or, failing that, whose own
     * characters — match the script the app asked for; only then fall back to "original beats
     * translation". A single candidate is always kept as is, so nothing is ever converted.
     */
    private fun pickOne(sameTime: List<Paragraph>, preferredScript: String?): List<Paragraph> {
        if (sameTime.size <= 1) return sameTime
        if (preferredScript == "hans") {
            sameTime.firstOrNull { scriptOf(it.lang) == "hans" }?.let { return listOf(it) }
            sameTime.firstOrNull { looksSimplified(paragraphText(it.node, omitBackground = true)) }?.let { return listOf(it) }
        }
        val originals = sameTime.filter { !it.translation }
        return if (originals.isNotEmpty()) originals else sameTime
    }

    /** Character-level 简/繁 guess, used only to choose between two editions of the same line. */
    private fun looksSimplified(text: String): Boolean {
        var hans = 0
        var hant = 0
        for (c in text) {
            if (HANS_ONLY.indexOf(c) >= 0) hans++
            if (HANT_ONLY.indexOf(c) >= 0) hant++
        }
        return hans > hant
    }

    /** "hans" / "hant" for a Chinese language tag, null for anything else. */
    private fun scriptOf(lang: String?): String? {
        val l = lang?.lowercase()?.replace('_', '-') ?: return null
        return when {
            l.startsWith("zh-hant") || l == "zh-tw" || l == "zh-hk" || l == "zh-mo" -> "hant"
            l.startsWith("zh-hans") || l == "zh-cn" || l == "zh-sg" || l == "zh" -> "hans"
            else -> null
        }
    }

    private fun isTranslationAttrs(attrs: String) =
        attrs.contains("""ttm:role="x-translation"""") || attrs.contains("""role="x-translation"""")

    private fun tokenize(xml: String): List<Any> {
        val tokens = mutableListOf<Any>()
        val re = Regex("""<(/?)([a-zA-Z0-9:_\-]+)([^<>]*?)(/?)\s*>|([^<]+)""")
        for (m in re.findAll(xml)) {
            val (closing, tag, attrs, selfClose, text) = m.destructured
            when {
                text.isNotEmpty() -> tokens.add(text)
                closing == "/" -> tokens.add(Triple("close", tag, ""))
                else -> tokens.add(Triple(if (selfClose == "/" || attrs.trimEnd().endsWith("/")) "self" else "open", tag, attrs))
            }
        }
        return tokens
    }

    private fun buildTree(tokens: List<Any>): Node {
        val root = Node("root", "")
        val stack = ArrayDeque<Node>().also { it.addLast(root) }
        for (t in tokens) {
            val top = stack.last()
            when (t) {
                is String -> top.children.add(t)
                is Triple<*, *, *> -> {
                    val (type, tag, attrs) = t as Triple<String, String, String>
                    when (type) {
                        "open" -> { val n = Node(tag, attrs); top.children.add(n); stack.addLast(n) }
                        "self" -> top.children.add(Node(tag, attrs))
                        "close" -> { val i = stack.indexOfLast { it.tag == tag }; if (i > 0) repeat(stack.size - i) { stack.removeLast() } }
                    }
                }
            }
        }
        return root
    }

    private fun attr(attrs: String, name: String) =
        Regex("""(?:^|[\s:])$name="([^"]+)"""").find(attrs)?.groupValues?.get(1)

    private fun paragraphText(node: Node, omitBackground: Boolean = false): String =
        node.children.joinToString("") { child ->
            when (child) {
                is String -> child
                is Node -> if (omitBackground && isBgSpan(child.attrs)) "" else paragraphText(child, omitBackground)
                else -> ""
            }
        }

    private fun flatText(node: Node): String =
        node.children.joinToString("") { if (it is String) it else flatText(it as Node) }.trim()

    private fun childSpans(node: Node) =
        node.children.filterIsInstance<Node>().filter { it.tag == "span" || it.tag.endsWith(":span") }

    // Descend to the innermost timed spans (one per word). A span with no child spans is a
    // leaf word; otherwise recurse into its children.
    private fun collectLeafSpans(node: Node, out: MutableList<Node>) {
        for (span in childSpans(node)) {
            val inner = childSpans(span)
            if (inner.isEmpty()) out.add(span) else collectLeafSpans(span, out)
        }
    }

    private fun isBgSpan(attrs: String) =
        attrs.contains("""ttm:role="x-bg"""") || attrs.contains("""role="x-bg"""")

    private fun spanToWord(span: Node): LyricWord? {
        val begin = attr(span.attrs, "begin") ?: return null
        val text = flatText(span).trim()
        if (text.isEmpty()) return null
        val end = attr(span.attrs, "end")?.let { parseTime(it) } ?: (parseTime(begin) + 500)
        return LyricWord(parseTime(begin), end, text)
    }

    private fun parseTime(t: String): Long {
        val clean = t.trimEnd('s')
        val parts = clean.split(":").map { it.toDoubleOrNull() ?: 0.0 }
        return when (parts.size) {
            3 -> ((parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000).toLong()
            2 -> ((parts[0] * 60 + parts[1]) * 1000).toLong()
            else -> (parts[0] * 1000).toLong()
        }
    }

    // ── LRC parser ────────────────────────────────────────────────────────

    private fun parseLrc(lrc: String): List<LyricLine> {
        val tagRe = Regex("""\[(\d{1,2}):(\d{2})(?:[.:]([\d]{1,3}))?\]""")
        val out = mutableListOf<Pair<Long, String>>()
        for (raw in lrc.lines()) {
            val text = raw.replace(tagRe, "").trim()
            if (text.isEmpty()) continue
            for (m in tagRe.findAll(raw)) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
                out.add((min * 60000 + sec * 1000 + frac) to text)
            }
        }
        out.sortBy { it.first }
        return out.mapIndexed { i, (startMs, text) ->
            val endMs = if (i + 1 < out.size) out[i + 1].first else startMs + 5000
            LyricLine(startMs, endMs, text, emptyList(), null)
        }
    }
}
