package com.applemusicktv.ui.auth

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Log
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
import androidx.activity.result.contract.ActivityResultContracts
import com.applemusicktv.R
import com.applemusicktv.i18n.AppLanguage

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
 * If the device has no WebView at all, construction throws before anything is drawn and
 * the bundled Gecko engine takes over; see [AppleSignIn].
 */
class AppleWebSignInActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TOKEN = "com.applemusicktv.extra.USER_TOKEN"
        private const val TAG = "WebSignIn"
        private const val MUSIC_ORIGIN = "https://music.apple.com"
        private const val START_URL = "$MUSIC_ORIGIN/"
        private const val POLL_MS = 600L

        // Apple's web player is served to desktop browsers; the phone site hides the
        // library and never exposes the token, so ask for the desktop one.
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    }

    private lateinit var web: WebView
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var captured = false
    private var ticks = 0
    private var firstLookDone = false
    private var pendingToken: String? = null
    /** The page came back from Apple's authorization service with token data in the hash. */
    private var hashSignedIn = false

    // If WebView construction fails, Gecko takes over. Forward its result to whoever
    // launched this screen instead of dropping it (startActivity would lose setResult).
    private val geckoFallback = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        setResult(result.resultCode, result.data)
        finish()
    }

    private val watch = object : Runnable {
        override fun run() {
            if (captured || isFinishing) return
            ticks++
            // Cookies every tick: signing in usually lands one within a second. The full
            // probe asks the page itself and is heavier, so it runs less often and also
            // right after every page load.
            readCookieJar()?.let { found(it) }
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

        val browser = try {
            WebView(this).also { view ->
                view.setBackgroundColor(Color.WHITE)
                view.settings.configure()
                // Apple's sign-in form is served from its own host and embedded by the
                // authorization page; without third-party cookies that form cannot keep its
                // session, and the flow stalls right after the password is accepted.
                CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
                view.webViewClient = Browser()
                view.webChromeClient = Popups()
            }
        } catch (failure: Throwable) {
            // MissingWebViewPackageException on units with no WebView provider. Nothing here
            // can create one, so hand over to the engine that ships in the APK - if this build
            // has one. The "SE" build does not: say so instead of leaving a blank screen.
            Log.w(TAG, "no system WebView: ${failure.javaClass.simpleName}")
            val bundled = BundledBrowserProvider.intent(this)
            if (bundled != null) {
                geckoFallback.launch(bundled)
                return
            }
            status.text = AppLanguage.text(R.string.msg_341)
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                setPadding(dp(20), dp(10), dp(20), dp(14))
            }
            actions.addView(barButton(AppLanguage.text(R.string.msg_330)) { cancel() })
            content.addView(actions, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            setContentView(content)
            onBackPressedDispatcher.addCallback { cancel() }
            return
        }
        web = browser
        content.addView(web, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(dp(20), dp(10), dp(20), dp(14))
        }
        // Apple's sign-in is a popup (window.open), and a plain WebView has no second
        // window to put it in, so the player's own 登录 button looks dead. This loads the
        // same authorization page in this tab, which is a path Apple's service supports
        // and which the injected script below also offers as a button on the page.
        actions.addView(barButton(AppLanguage.text(R.string.msg_342)) { startSignIn() })
        // Without this the browser stays signed in as whoever used it last, and the very
        // next poll would hand back the same account again.
        actions.addView(barButton(AppLanguage.text(R.string.msg_332)) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            web.clearCache(true)
            pendingToken = null
            firstLookDone = false
            status.text = AppLanguage.text(R.string.msg_328)
            web.loadUrl(START_URL)
        })
        // Signing in is not the same moment as the player finishing its own setup, so this
        // lets the user ask again on demand - and says what the browser actually holds when
        // that still finds nothing.
        actions.addView(barButton(AppLanguage.text(R.string.msg_334)) { forceCapture() })
        actions.addView(barButton(AppLanguage.text(R.string.msg_331)) {
            status.text = AppLanguage.text(R.string.msg_328)
            web.reload()
        })
        actions.addView(barButton(AppLanguage.text(R.string.msg_330)) { cancel() })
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
        // MusicKit calls window.open(); with popups disabled that call returns null and
        // the tap does nothing at all. Allow it so [Popups] can take over the address.
        setSupportMultipleWindows(true)
        // The authorization page mixes hosts and a few of its frames are not https-only.
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun barButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(44, 44, 50))
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(20), dp(8), dp(20), dp(8))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(10) }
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

    /**
     * The very first look happens before the user can have signed in, so a token found
     * then means this device was already signed in. Closing the screen instantly reads as
     * "it opened and immediately quit", so say what was found and wait for a tap.
     */
    private fun found(token: String) {
        if (pendingToken != null) return
        // Apple's authorization page ends by redirecting here with the token data in the
        // URL hash; seeing that is the same as watching the user sign in, so return at once.
        if (hashSignedIn) {
            deliver(token)
            return
        }
        if (!firstLookDone) {
            firstLookDone = true
            pendingToken = token
            status.text = AppLanguage.text(R.string.msg_337)
            return
        }
        deliver(token)
    }

    /**
     * Starts Apple's authorization page through the page's own script.
     *
     * The navigation has to come from the page, not from the app: Apple's service only
     * remembers where to send the token back when the request carries music.apple.com as
     * its referrer, which a `loadUrl` from here does not.
     */
    private fun startSignIn() {
        if (captured) return
        status.text = AppLanguage.text(R.string.msg_343)
        web.evaluateJavascript(
            "String(typeof window.__amtvSignIn === 'function' && window.__amtvSignIn())"
        ) { value ->
            if (captured) return@evaluateJavascript
            val started = value?.trim()?.trim('"') == "true"
            if (!started) {
                // The page has not installed the script yet, or it holds no developer token
                // to build the address from. Install now and ask the user to tap again.
                installSignInPage()
                status.text = AppLanguage.text(R.string.msg_344)
            }
        }
    }

    /** Installs the in-page button and the window.open rewrite. Safe to call repeatedly. */
    private fun installSignInPage() {
        if (captured || !::web.isInitialized) return
        runCatching { web.evaluateJavascript(SIGN_IN_PAGE_JS, null) }
    }

    private fun probe(onMissing: (String) -> Unit) {
        if (captured) return
        runCatching {
            web.evaluateJavascript(SIGN_IN_PROBE_JS) { raw ->
                if (captured) return@evaluateJavascript
                val snapshot = probeSnapshot(raw)
                val token = snapshot?.let { tokenFromProbe(it) }
                if (token != null) {
                    found(token)
                    return@evaluateJavascript
                }
                onMissing(describeProbe(snapshot, cookieHeader()))
            }
        }
    }

    private fun forceCapture() {
        if (captured) return
        pendingToken?.let { deliver(it); return }
        status.text = AppLanguage.text(R.string.msg_335)
        firstLookDone = true
        readCookieJar()?.let { deliver(it); return }
        probe { details ->
            if (!captured) status.text = AppLanguage.text(R.string.msg_333, details, web.url ?: "")
        }
    }

    private fun deliver(token: String) {
        if (captured) return
        captured = true
        handler.removeCallbacks(watch)
        status.text = AppLanguage.text(R.string.msg_329)
        setResult(RESULT_OK, Intent().putExtra(EXTRA_TOKEN, token))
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
            // "music.apple.com/#<base64 token data>" is what Apple's authorization service
            // redirects to when it has no popup to talk to. Treat it as a fresh sign-in.
            val hash = url?.substringAfter("#", "") ?: ""
            if (hash.length >= 100) {
                val decoded = runCatching {
                    String(android.util.Base64.decode(hash, android.util.Base64.DEFAULT))
                }.getOrDefault("")
                if (decoded.contains("musicUserToken")) hashSignedIn = true
            }
            installSignInPage()
            // The player writes its token during its own bootstrap, after this callback.
            readCookieJar()?.let { found(it) }
            handler.postDelayed({ probe { } }, 900)
        }

        override fun onPageCommitVisible(view: WebView, url: String?) {
            super.onPageCommitVisible(view, url)
            // Earlier than onPageFinished, so the button is on screen while the page paints.
            installSignInPage()
        }
    }

    /**
     * MusicKit's sign-in is a popup. With multiple windows allowed the page gets a working
     * `window.open` handle, and this takes the first address that popup loads and opens it
     * here instead. The injected script normally prevents the popup from happening at all;
     * this covers the case where the tap beats the script.
     */
    private inner class Popups : WebChromeClient() {
        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message,
        ): Boolean {
            val popup = try {
                WebView(this@AppleWebSignInActivity)
            } catch (failure: Throwable) {
                return false
            }
            popup.webViewClient = object : WebViewClient() {
                override fun onPageStarted(v: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    val target = url
                    if (target.isNullOrBlank() || !target.startsWith("http")) return
                    handler.post {
                        runCatching { v.stopLoading() }
                        if (!captured) {
                            // The popup address is Apple's authorization page; loading it in
                            // this tab keeps the flow on one browser and lets the redirect
                            // land where the cookie poll is already watching.
                            val from = web.url ?: START_URL
                            web.loadUrl(target, mapOf("Referer" to from))
                            status.text = AppLanguage.text(R.string.msg_343)
                        }
                        runCatching { v.destroy() }
                    }
                }
            }
            popup.settings.javaScriptEnabled = true
            popup.settings.domStorageEnabled = true
            popup.settings.userAgentString = DESKTOP_UA
            return try {
                (resultMsg.obj as WebView.WebViewTransport).webView = popup
                resultMsg.sendToTarget()
                true
            } catch (failure: Throwable) {
                false
            }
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
