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

/**
 * Signs the user in with their own Apple ID, inside this app.
 *
 * This is deliberately not a MusicKit `authorize()` flow. MusicKit needs a developer
 * token signed with an Apple MusicKit key that belongs to the app's developer account,
 * and this project does not own one - that is why the earlier attempt failed with a
 * storefront error before any account was even reached. The Apple Music web player
 * does not need any such credential, so this screen is simply a browser pointed at
 * `music.apple.com`: the user signs in there, and the only thing we take out of the
 * browser is the `media-user-token` cookie the player itself stores after a successful
 * sign-in. That is the same value the phone bookmarklet copies, so every other part of
 * the app keeps working unchanged.
 *
 * The cookie is never logged, and the WebView never leaves the process.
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
    }

    private lateinit var web: WebView
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var captured = false

    private val watch = object : Runnable {
        override fun run() {
            if (captured || isFinishing) return
            mediaUserTokenFromCookies()?.let { deliver(it) }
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

    /** The cookie jar is the source of truth: the player writes it, we only read it. */
    private fun mediaUserTokenFromCookies(): String? = runCatching {
        mediaUserTokenFromCookieHeader(CookieManager.getInstance().getCookie(MUSIC_ORIGIN))
    }.getOrNull()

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
            mediaUserTokenFromCookies()?.let { deliver(it) }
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
        val raw = pair.substringAfter('=').trim()
        val decoded = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        // Same bounds the rest of the app enforces on a pasted token.
        if (decoded.length in 32..8192 && decoded.all { it.code in 33..126 }) return decoded
        return null
    }
    return null
}
