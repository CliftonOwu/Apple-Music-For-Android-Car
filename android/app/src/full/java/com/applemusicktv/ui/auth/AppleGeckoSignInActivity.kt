package com.applemusicktv.ui.auth

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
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
        private const val UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10.15; rv:128.0) Gecko/20100101 Firefox/128.0"

        // Gecko runtime is one per process; creating a second one is a hard error.
        @Volatile private var runtime: GeckoRuntime? = null
    }

    private var session: GeckoSession? = null
    private lateinit var status: TextView
    private var captured = false
    private var pendingToken: String? = null
    private val bridge = GeckoSignInBridge { token, interacted ->
        onBridgeToken(token, interacted)
    }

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

        // Load the page only after the extension is installed: a content script is not
        // retroactively injected into a page that was already loading.
        installBridge()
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
                    // The background page is not tied to a GeckoSession, so its native
                    // messages only arrive on the extension-level delegate. The session
                    // delegate below is for messages sent by the content script.
                    extension.setMessageDelegate(bridge, NATIVE_APP)
                    session?.getWebExtensionController()
                        ?.setMessageDelegate(extension, bridge, NATIVE_APP)
                }
                session?.loadUri(START_URL)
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
                // The browser still works without the bridge; let the user open the page.
                session?.loadUri(START_URL)
            })
    }

    private fun onBridgeToken(raw: String, interacted: Boolean) {
        runOnUiThread {
            if (captured) return@runOnUiThread
            val token = acceptableToken(raw) ?: return@runOnUiThread

            // A token found without any touch or key press belongs to an account that was
            // already signed in. Show it and wait for a tap: closing the screen the moment
            // it opens is exactly the bug this fallback is meant to fix.
            val pending = pendingToken
            if (pending != null) {
                if (interacted && token != pending) {
                    pendingToken = token
                    status.text = AppLanguage.text(R.string.msg_337)
                }
                return@runOnUiThread
            }
            if (!interacted) {
                pendingToken = token
                status.text = AppLanguage.text(R.string.msg_337)
                return@runOnUiThread
            }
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
        status.text = AppLanguage.text(R.string.msg_329)
        setResult(
            RESULT_OK,
            Intent().putExtra(AppleWebSignInActivity.EXTRA_TOKEN, token),
        )
        finish()
    }

    private fun cancel() {
        captured = true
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
        session?.let { s ->
            runCatching { s.close() }
            session = null
        }
        super.onDestroy()
    }
}
