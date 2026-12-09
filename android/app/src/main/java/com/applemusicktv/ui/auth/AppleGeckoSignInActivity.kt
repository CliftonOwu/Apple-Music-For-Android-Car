package com.applemusicktv.ui.auth

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import com.applemusicktv.R
import com.applemusicktv.i18n.AppLanguage
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView

/**
 * The same sign-in screen as [AppleWebSignInActivity], on a browser engine that ships
 * inside the APK.
 *
 * It exists for head units where Android System WebView has been stripped from the
 * build: there is no provider to bind to, `WebView()` throws immediately, and no amount
 * of retrying on our side can create one. Gecko is a full browser, so it is big and slow
 * to start - it is a fallback for exactly that case, never the first choice.
 *
 * GeckoView 136 has no public JavaScript-evaluation API, so this screen does not poll the
 * page. A tiny built-in WebExtension runs a content script on music.apple.com and sends
 * the token to [GeckoSignInBridge] over native messaging instead.
 */
class AppleGeckoSignInActivity : ComponentActivity() {

    companion object {
        private const val TAG = "GeckoSignIn"
        private const val START_URL = "https://music.apple.com/"
        private const val EXTENSION_URL = "resource://android/assets/gecko_signin/"
        private const val EXTENSION_ID = "signin@apple-music-car"
        private const val NATIVE_APP = "browser"
        private const val INITIAL_WINDOW_MS = 3_500L
        private const val UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10.15; rv:128.0) Gecko/20100101 Firefox/128.0"

        // Gecko runtime is one per process; creating a second one is a hard error.
        @Volatile private var runtime: GeckoRuntime? = null
    }

    private var session: GeckoSession? = null
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var captured = false
    private var firstLookDone = false
    private var initialTokenFound = false
    private var pendingToken: String? = null
    private val bridge = GeckoSignInBridge { token -> onBridgeToken(token) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = try {
            val rt = runtime ?: GeckoRuntime.create(this).also { runtime = it }
            val s = GeckoSession(
                GeckoSessionSettings.Builder().userAgentOverride(UA).build()
            )
            session = s
            s.open(rt)
            GeckoView(this).apply { setSession(s) }
        } catch (failure: Throwable) {
            // No usable native library for this ABI, or not enough memory to start a browser.
            Log.w(TAG, "engine unavailable: ${failure.javaClass.simpleName}")
            report(failure)
            return
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(11, 11, 14))
        }
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL
            text = AppLanguage.text(R.string.msg_340)
            setPadding(dp(20), dp(12), dp(20), dp(6))
        }
        content.addView(status, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        content.addView(view, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(dp(20), dp(10), dp(20), dp(14))
        }
        actions.addView(barButton(AppLanguage.text(R.string.msg_334)) { forceCapture() })
        actions.addView(barButton(AppLanguage.text(R.string.msg_331)) {
            status.text = AppLanguage.text(R.string.msg_340)
            session?.loadUri(START_URL)
        })
        actions.addView(barButton(AppLanguage.text(R.string.msg_330)) { cancel() })
        content.addView(actions, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))

        setContentView(content)
        onBackPressedDispatcher.addCallback { cancel() }

        installBridge()
        session?.loadUri(START_URL)
        // Tokens found during this first window are treated as "already signed in": show
        // them and wait for a tap instead of closing the screen under the user's finger.
        handler.postDelayed({ firstLookDone = true }, INITIAL_WINDOW_MS)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun barButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(44, 44, 50))
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(18), dp(8), dp(18), dp(8))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(10) }
    }

    /**
     * Installs the bundled content script once and attaches the native-message receiver to
     * this session. Failure is reported on screen but does not take the browser down: the
     * user can still open the page and copy a token manually.
     */
    private fun installBridge() {
        val rt = runtime ?: return
        rt.getWebExtensionController()
            .ensureBuiltIn(EXTENSION_URL, EXTENSION_ID)
            .accept({ extension ->
                if (extension != null) {
                    session?.getWebExtensionController()
                        ?.setMessageDelegate(extension, bridge, NATIVE_APP)
                }
            }, { failure ->
                val name = failure?.javaClass?.simpleName ?: "InstallException"
                val reason = name + ": " + (failure?.message ?: "")
                Log.w(TAG, "sign-in bridge unavailable: $reason")
                if (::status.isInitialized && !captured) {
                    status.text = AppLanguage.text(
                        R.string.msg_333,
                        name,
                        START_URL,
                    )
                }
            })
    }

    private fun onBridgeToken(raw: String) {
        runOnUiThread {
            if (captured) return@runOnUiThread
            val token = acceptableToken(raw) ?: return@runOnUiThread

            // The first token can only be an account that was already signed in on this
            // device. Keep it pending until the user confirms, so the screen does not look
            // like it opened and immediately quit.
            if (!firstLookDone) {
                initialTokenFound = true
                pendingToken = token
                status.text = AppLanguage.text(R.string.msg_337)
                return@runOnUiThread
            }
            if (initialTokenFound && token == pendingToken) return@runOnUiThread
            deliver(token)
        }
    }

    private fun forceCapture() {
        if (captured) return
        pendingToken?.let { deliver(it); return }
        status.text = AppLanguage.text(R.string.msg_333, "-", START_URL)
    }

    private fun deliver(token: String) {
        if (captured) return
        captured = true
        handler.removeCallbacksAndMessages(null)
        status.text = AppLanguage.text(R.string.msg_329)
        setResult(
            RESULT_OK,
            Intent().putExtra(AppleWebSignInActivity.EXTRA_TOKEN, token),
        )
        finish()
    }

    private fun cancel() {
        captured = true
        handler.removeCallbacksAndMessages(null)
        setResult(RESULT_CANCELED)
        finish()
    }

    /** Nothing can render here: say why, in words that can be photographed. */
    private fun report(failure: Throwable) {
        val reason = failure.javaClass.simpleName + ": " + (failure.message ?: "").take(120)
        Log.w(TAG, "sign-in unavailable: $reason")
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(11, 11, 14))
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        content.addView(TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            text = AppLanguage.text(R.string.msg_339, reason, AppleSignIn.abiLabel())
        })
        content.addView(Button(this).apply {
            text = AppLanguage.text(R.string.msg_330)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(44, 44, 50))
            setOnClickListener { cancel() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(20) }
        })
        setContentView(content)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        session?.let { s ->
            runCatching { s.close() }
            session = null
        }
        super.onDestroy()
    }
}
