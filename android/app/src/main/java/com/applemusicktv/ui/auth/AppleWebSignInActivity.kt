package com.applemusicktv.ui.auth

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import com.applemusicktv.R
import com.applemusicktv.i18n.AppLanguage
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Signs the user in with their own Apple ID, inside this app.
 *
 * This is deliberately not a MusicKit `authorize()` flow. MusicKit needs a developer
 * token signed with an Apple MusicKit key that belongs to the app's developer account,
 * and this project does not own one - that is why the earlier attempt failed with a
 * storefront error before any account was even reached. The Apple Music web player
 * does not need any such credential, so this screen is simply a browser pointed at
 * `music.apple.com`: the user signs in there, and the only thing we take out of the
 * browser is the media user token the player itself stores after a successful sign-in.
 * That is the same value the phone bookmarklet copies, so every other part of the app
 * keeps working unchanged.
 *
 * The token is never logged. Only cookie names and storage key names are ever shown,
 * and only when a capture fails, because the failure has to be diagnosable on a device
 * we cannot attach a debugger to.
 */
class AppleWebSignInActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TOKEN = "com.applemusicktv.extra.USER_TOKEN"
        private const val MUSIC_ORIGIN = "https://music.apple.com"
        private const val START_URL = "$MUSIC_ORIGIN/"
        private const val POLL_MS = 600L

        // Apple's web player is served to desktop browsers; the phone site hides the
        // library and never exposes the token, so ask for the desktop one.
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        /**
         * Reads the same places a person would check by hand. The native cookie jar is
         * preferred, but it is read per URL: Apple's player sets its cookies on whatever
         * host it actually runs on (beta.music.apple.com, a storefront path, ...), so the
         * origin we asked for is not necessarily the origin that holds them.
         */
        private const val PROBE_JS = """
            (function(){
              function dump(store){
                var o={};
                try{
                  for(var i=0;i<store.length;i++){
                    var k=store.key(i);
                    if(k&&/token|media|music/i.test(k)){ o[k]=String(store.getItem(k)||''); }
                  }
                }catch(e){}
                return o;
              }
              var cookie='';
              try{ cookie=String(document.cookie||''); }catch(e){}
              var musicKit='';
              try{
                var m=window.MusicKit&&window.MusicKit.getInstance?window.MusicKit.getInstance():null;
                musicKit=m&&m.musicUserToken?String(m.musicUserToken):'';
              }catch(e){}
              return JSON.stringify({
                cookie:cookie,
                local:dump(window.localStorage),
                session:dump(window.sessionStorage),
                musicKit:musicKit,
                url:String(location.href||'')
              });
            })()
        """
    }

    private lateinit var web: WebView
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var captured = false
    private var ticks = 0

    private val watch = object : Runnable {
        override fun run() {
            if (captured || isFinishing) return
            ticks++
            // Cookies every tick: signing in usually lands one within a second. The full
            // probe asks the page itself and is heavier, so it runs less often and also
            // right after every page load.
            readCookieJar()?.let { deliver(it); return }
            if (ticks % 4 == 0) probe { }
            handler.postDelayed(this, POLL_MS)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CookieManager.getInstance().setAcceptCookie(true)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(11, 11, 14))
        }
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL
            text = AppLanguage.text(R.string.msg_328)
            setPadding(dp(20), dp(12), dp(20), dp(6))
        }
        content.addView(status, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))

        web = WebView(this).also { view ->
            view.setBackgroundColor(Color.WHITE)
            view.settings.configure()
            view.webViewClient = Browser()
            view.webChromeClient = WebChromeClient()
            content.addView(view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
            ))
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(dp(20), dp(10), dp(20), dp(14))
        }
        // Without this the browser stays signed in as whoever used it last, and the very
        // next poll would hand back the same account again.
        actions.addView(BarButton(AppLanguage.text(R.string.msg_332)) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            web.clearCache(true)
            status.text = AppLanguage.text(R.string.msg_328)
            web.loadUrl(START_URL)
        })
        // Signing in is not the same moment as the player finishing its own setup, so this
        // lets the user ask again on demand - and says what the browser actually holds when
        // that still finds nothing.
        actions.addView(BarButton(AppLanguage.text(R.string.msg_334)) { forceCapture() })
        actions.addView(BarButton(AppLanguage.text(R.string.msg_331)) {
            status.text = AppLanguage.text(R.string.msg_328)
            web.reload()
        })
        actions.addView(BarButton(AppLanguage.text(R.string.msg_330)) { cancel() })
        content.addView(actions, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))

        setContentView(content)
        onBackPressedDispatcher.addCallback { cancel() }

        web.loadUrl(START_URL)
        handler.postDelayed(watch, POLL_MS)
    }

    private fun WebSettings.configure() {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        userAgentString = DESKTOP_UA
        useWideViewPort = true
        loadWithOverviewMode = true
        builtInZoomControls = true
        displayZoomControls = false
        mediaPlaybackRequiresUserGesture = false
        // The sign-in form is dense on a car display; a little zoom beats squinting.
        textZoom = 110
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun BarButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(44, 44, 50))
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(20), dp(8), dp(20), dp(8))
        setOnClickListener { onClick() }
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(10) }
        layoutParams = params
    }

    /** Every cookie the browser can see for the page it is actually on, and for the origin. */
    private fun cookieHeader(): String {
        val urls = ArrayList<String>(2)
        web.url?.takeIf { it.startsWith("http") }?.let { urls += it }
        urls += MUSIC_ORIGIN
        return urls.distinct().mapNotNull { url ->
            runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        }.filter { !it.isNullOrBlank() }.joinToString("; ")
    }

    private fun readCookieJar(): String? {
        val header = cookieHeader()
        return mediaUserTokenFromCookieHeader(header) ?: userTokenFromAnyCookie(header)
    }

    private fun probe(onMissing: (String) -> Unit) {
        if (captured) return
        val current = web
        runCatching {
            current.evaluateJavascript(PROBE_JS) { raw ->
                if (captured) return@evaluateJavascript
                val snapshot = probeSnapshot(raw)
                val token = snapshot?.let { tokenFromProbe(it) }
                if (token != null) {
                    deliver(token)
                    return@evaluateJavascript
                }
                onMissing(describe(snapshot))
            }
        }
    }

    private fun forceCapture() {
        if (captured) return
        status.text = AppLanguage.text(R.string.msg_335)
        readCookieJar()?.let { deliver(it); return }
        probe { details ->
            if (!captured) status.text = AppLanguage.text(R.string.msg_333, details, web.url ?: "")
        }
    }

    /** Names only, never values: this text can end up in a screenshot. */
    private fun describe(snapshot: JSONObject?): String {
        val cookieNames = snapshot?.optString("cookie").orEmpty()
            .let { cookieNamesIn(it) } + cookieNamesIn(cookieHeader())
        val storage = mutableListOf<String>()
        snapshot?.optJSONObject("local")?.let { obj -> obj.keys().forEach { storage += it } }
        snapshot?.optJSONObject("session")?.let { obj -> obj.keys().forEach { storage += it } }
        if (snapshot?.optString("musicKit").isNullOrBlank() == false) storage += "MusicKit"
        return AppLanguage.text(
            R.string.msg_336,
            cookieNames.distinct().take(8).joinToString(",").ifEmpty { "-" },
            storage.distinct().take(8).joinToString(",").ifEmpty { "-" },
        )
    }

    private fun deliver(token: String) {
        if (captured) return
        captured = true
        handler.removeCallbacks(watch)
        status.text = AppLanguage.text(R.string.msg_329)
        setResult(RESULT_OK, android.content.Intent().putExtra(EXTRA_TOKEN, token))
        finish()
    }

    private fun cancel() {
        captured = true
        handler.removeCallbacks(watch)
        setResult(RESULT_CANCELED)
        finish()
    }

    private inner class Browser : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme?.lowercase()
            // Apple's pages sometimes hand off to the native app; keep the sign-in here.
            return scheme != "http" && scheme != "https"
        }

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            if (captured) return
            // The player writes its token during its own bootstrap, after this callback.
            readCookieJar()?.let { deliver(it) }
            handler.postDelayed({ probe { } }, 900)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(watch)
        if (::web.isInitialized) {
            web.stopLoading()
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }
}

/**
 * Pulls the media user token out of a `Cookie` header string.
 *
 * Split out from the WebView so the parsing - the part that can quietly return the
 * wrong thing - is covered by a plain unit test.
 */
internal fun mediaUserTokenFromCookieHeader(header: String?): String? {
    if (header.isNullOrEmpty()) return null
    for (part in header.split(';')) {
        val pair = part.trim()
        if (!pair.startsWith("media-user-token=")) continue
        return acceptableToken(pair.substringAfter('=').trim())
    }
    return null
}

/**
 * Any cookie whose name mentions `user-token`.
 *
 * Apple's player has moved hosts and hosts its storefront under a path, so the exact
 * name is the only thing worth pinning; a name variant is still verified against Apple
 * before it is saved, so a wrong guess fails loudly instead of quietly.
 */
internal fun userTokenFromAnyCookie(header: String?): String? {
    if (header.isNullOrEmpty()) return null
    for (part in header.split(';')) {
        val pair = part.trim()
        val name = pair.substringBefore('=').trim()
        if (!name.contains("user-token", ignoreCase = true)) continue
        if ('=' !in pair) continue
        acceptableToken(pair.substringAfter('=').trim())?.let { return it }
    }
    return null
}

/** Cookie names only, for the failure report; values never leave the browser. */
internal fun cookieNamesIn(header: String?): List<String> {
    if (header.isNullOrEmpty()) return emptyList()
    return header.split(';').mapNotNull { part ->
        val name = part.trim().substringBefore('=').trim()
        name.takeIf { it.isNotEmpty() && '=' in part }
    }
}

private fun acceptableToken(raw: String): String? {
    if (raw.isEmpty()) return null
    // A cookie value is percent-encoded, but `+` is a literal here, not a space: the
    // form-decoding that URLDecoder does would turn every `+` in the token into a space
    // and the value would then fail the printable check below.
    val decoded = runCatching {
        java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(raw)
    // Same bounds the rest of the app enforces on a pasted token.
    return decoded.takeIf { it.length in 32..8192 && it.all { c -> c.code in 33..126 } }
}

/** The probe answers with a JSON string that itself contains JSON. */
internal fun probeSnapshot(raw: String?): JSONObject? {
    if (raw.isNullOrBlank() || raw == "null") return null
    return runCatching {
        when (val unwrapped = JSONTokener(raw).nextValue()) {
            is JSONObject -> unwrapped
            is String -> if (unwrapped.isBlank()) null else JSONObject(unwrapped)
            else -> null
        }
    }.getOrNull()
}

/** Order matters: whatever the player itself exposes is the most trustworthy. */
internal fun tokenFromProbe(snapshot: JSONObject): String? {
    acceptableToken(snapshot.optString("musicKit"))?.let { return it }
    mediaUserTokenFromCookieHeader(snapshot.optString("cookie"))?.let { return it }
    userTokenFromAnyCookie(snapshot.optString("cookie"))?.let { return it }
    for (store in listOf("local", "session")) {
        val obj = snapshot.optJSONObject(store) ?: continue
        for (key in obj.keys()) {
            acceptableToken(obj.optString(key))?.let { return it }
        }
    }
    return null
}
