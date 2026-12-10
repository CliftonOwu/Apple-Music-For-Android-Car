package com.applemusicktv.data.updates

import com.applemusicktv.BuildConfig
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** This fork's update channel: CI rewrites one "latest" release on every build. */
internal const val UPDATE_REPO = "CliftonOwu/Apple-Music-For-Android-Car"

/**
 * Metadata lives where the build writes it, not in prose: the asset is
 * `Apple_Music_Car_<versionName>.apk` (or `Apple_Music_Car_SE_<versionName>.apk` for the SE
 * channel) and the release title ends with `Apple Music Car <versionName> (<versionCode>)`.
 * A changelog can be edited or arrive shortened at any time; these two fields cannot.
 *
 * A version always starts with a digit, and that is what keeps the two channels apart: the
 * SE asset also lives in the full release page, and the full parser must not pick it up.
 */
private val APK_NAME = Regex("^" + Regex.escape(BuildConfig.APK_PREFIX) + """(\d[^/]*)\.apk$""")
private val TITLE_CODE = Regex("""\((\d+)\)\s*$""")

/**
 * Sanity bound for the published APK. The plain app is a few megabytes, but the release also
 * carries a bundled GeckoView engine for devices without a system WebView, which is ~300 MB.
 * A tighter cap silently turned every update check into "检查更新失败", so the bound only
 * needs to reject obviously bogus numbers.
 */
private const val MAX_APK_BYTES = 500_000_000L

/** Marks the machine-readable half of a release body, as published before the name carried it. */
private const val META_START = "<!-- amtv-meta"
private const val META_END = "-->"

/**
 * Update source for this fork.
 *
 * The upstream app ships a hand-maintained `update.json` next to the APK. Here the APK is
 * built by CI, so the least error-prone arrangement is to let the build describe itself:
 * every run rewrites a single release whose only asset is the APK, and the version lives in
 * that asset's file name. The whole body is handed to the user as the changelog.
 *
 * The release tag comes from the flavor: `latest` for the build that carries its own browser
 * engine, `latest-se` for the smaller one that does not.
 *
 * GitHub answers release downloads with a redirect to objects.githubusercontent.com. The
 * shared [updateHttpClient] pins updates to one host and refuses redirects, which is right
 * for a manifest served from a single origin but fatal here — so downloads use their own
 * redirect-following client.
 */
class GitHubUpdates(
    private val apiUrl: String =
        "https://api.github.com/repos/$UPDATE_REPO/releases/tags/${BuildConfig.UPDATE_TAG}",
) {
    val downloadClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun check(): UpdateInfo = withContext(Dispatchers.IO) {
        // Ask for a URL no cache has seen before. A carrier proxy or the head unit's tethered
        // link happily replays a months-old release body otherwise, and the dialog then shows
        // changelog text that has nothing to do with the version it is offering. GitHub ignores
        // the extra parameter; caches treat it as a different resource.
        val fresh = apiUrl + (if (apiUrl.contains('?')) "&" else "?") + "u=" + System.currentTimeMillis()
        val response = downloadClient.newCall(
            Request.Builder().url(fresh)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Cache-Control", "no-store")
                .build()
        ).execute()
        response.use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            val body = it.body ?: throw IOException("Empty release response")
            if (body.contentLength() > 65536) throw IOException("Release response too large")
            parse(body.string())
        }
    }

    internal fun parse(raw: String): UpdateInfo {
        val release = JSONObject(raw)
        // The body is written for the release page, where ** means bold; the settings dialog is
        // plain text, so the markers would show up literally.
        val notes = release.optString("body", "").take(3000).replace("**", "")
        val assets = release.optJSONArray("assets") ?: throw IOException("Release has no assets")
        var url = ""
        var size = 0L
        var version = ""
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val match = APK_NAME.find(asset.optString("name")) ?: continue
            url = asset.optString("browser_download_url")
            size = asset.optLong("size")
            version = match.groupValues[1]
        }
        var code = TITLE_CODE.find(release.optString("name"))?.groupValues?.get(1)?.toIntOrNull() ?: 0
        var minSdk = 23
        if (version.isEmpty() || code <= 0) {
            // A release published before the name and title carried the version (or one whose
            // title was edited by hand). Read the metadata out of the body instead, so the
            // channel keeps working.
            val meta = legacyMetadata(release.optString("body", ""))
                ?: throw IOException("Release has no version metadata")
            version = meta.optString("versionName").ifEmpty { version }
            code = meta.optInt("versionCode", code)
            minSdk = meta.optInt("minSdk", 23)
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                    url = asset.optString("browser_download_url")
                    size = asset.optLong("size")
                }
            }
        }
        require(version.length in 1..64 && code > 0) { "Invalid release metadata" }
        require(minSdk in 1..100) { "Invalid minSdk" }
        require(url.startsWith("https://github.com/$UPDATE_REPO/releases/download/")) { "Unexpected APK URL" }
        require(size in 1..MAX_APK_BYTES) { "Unexpected APK size" }
        // No checksum is published; the APK's own signature, package name and version are
        // verified against the installed copy before anything is installed, which is the
        // part that actually matters.
        return UpdateInfo(version, code, url, size, "", minSdk, notes.trim())
    }

    private fun legacyMetadata(body: String): JSONObject? {
        val start = body.indexOf(META_START)
        val json = if (start >= 0) {
            val end = body.indexOf(META_END, start + META_START.length)
            if (end > start) body.substring(start + META_START.length, end).trim() else body
        } else body
        return runCatching { JSONObject(json) }.getOrNull()
    }
}
