package com.applemusicktv.ui.auth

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
import org.mozilla.geckoview.GeckoResult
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
 */
class AppleGeckoSignInActivity : ComponentActivity() {

    companion object {
        private const val TAG = "GeckoSignIn"
        private const val START_URL = "https://music.apple.com/"
        private const val POLL_MS = 900L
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
    private var pendingToken: String? = null
    private var lastReport = ""

    private val watch = object : Runnable {
        override fun run() {
            if (captured || isFinishing) return
            probe()
            handler.postDelayed(this, POLL_MS)
        }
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

        session?.loadUri(START_URL)
        handler.postDelayed(watch, POLL_MS)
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

    private fun probe() {
        val s = session ?: return
        runCatching { s.evaluateJS(PROBE_JS) }.getOrNull()?.let { result ->
            result.accept { value ->
                if (captured) return@accept
                onProbe(value as? String)
            }
        }
    }

    private fun onProbe(raw: String?) {
        val snapshot = probeSnapshot(raw) ?: return
        lastReport = describeProbe(snapshot)
        val token = tokenFromProbe(snapshot)
        // The first look happens before the user can have signed in, so a token found then
        // means the device was already signed in: say so instead of closing the screen
        // under their finger.
        if (!firstLookDone) {
            firstLookDone = true
            if (token != null) {
                pendingToken = token
                status.text = AppLanguage.text(R.string.msg_337)
            }
            return
        }
        if (pendingToken == null && token != null) deliver(token)
    }

    private fun forceCapture() {
        if (captured) return
        pendingToken?.let { deliver(it); return }
        status.text = AppLanguage.text(R.string.msg_335)
        firstLookDone = true
        val s = session
        if (s == null) {
            status.text = AppLanguage.text(R.string.msg_333, lastReport.ifEmpty { "-" }, "-")
            return
        }
        runCatching { s.evaluateJS(PROBE_JS) }.getOrNull()?.accept { value ->
            val snapshot = probeSnapshot(value as? String)
            val token = snapshot?.let { tokenFromProbe(it) }
            if (token != null) deliver(token)
            else status.text = AppLanguage.text(
                R.string.msg_333,
                snapshot?.let { describeProbe(it) } ?: lastReport.ifEmpty { "-" },
                START_URL,
            )
        } ?: run {
            status.text = AppLanguage.text(R.string.msg_333, lastReport.ifEmpty { "-" }, START_URL)
        }
    }

    private fun deliver(token: String) {
        if (captured) return
        captured = true
        handler.removeCallbacks(watch)
        status.text = AppLanguage.text(R.string.msg_329)
        setResult(RESULT_OK, android.content.Intent().putExtra(AppleWebSignInActivity.EXTRA_TOKEN, token))
        finish()
    }

    private fun cancel() {
        captured = true
        handler.removeCallbacks(watch)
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
        handler.removeCallbacks(watch)
        session?.let { s ->
            runCatching { s.close() }
            session = null
        }
        super.onDestroy()
    }
}
