package com.applemusicktv.ui.auth

import android.content.Context
import android.content.Intent
import android.os.Build
import android.webkit.WebView

/**
 * Picks the browser the sign-in screen runs on.
 *
 * Plenty of car head units ship without Android System WebView - the package is stripped
 * from the AOSP build - and `WebView()` then throws before a single pixel is drawn, which
 * looks like the screen "opening and closing by itself". The regular build switches to the
 * bundled Gecko engine there; the "SE" build has no engine, so the screen stays up and
 * explains what to install. Devices that do have a WebView always use it: it is smaller,
 * already updated with the system, and starts instantly.
 */
internal object AppleSignIn {

    /**
     * The caller must start this with an ActivityResultLauncher, not `startActivity`:
     * the sign-in screen returns the token through `setResult`, and a plain
     * `startActivity` drops that result on the floor (the screen closes and the app looks
     * like it ignored the tap).
     */
    fun intent(context: Context): Intent {
        // The WebView screen always succeeds in opening; when it cannot build a WebView it
        // either hands over to the bundled engine or explains that this build has none.
        val bundled = BundledBrowserProvider.intent(context)
        val target = if (systemWebViewAvailable(context) || bundled == null) {
            Intent(context, AppleWebSignInActivity::class.java)
        } else {
            bundled
        }
        return target
    }

    /**
     * A WebView provider that answers is not the same as one that works, so this is a
     * cheap pre-check only; the screen itself still falls back if construction fails.
     */
    internal fun systemWebViewAvailable(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 26) {
            WebView.getCurrentWebViewPackage() != null
        } else {
            // Below 26 there is no way to ask; let the screen find out the hard way.
            true
        }
    }.getOrDefault(false)

    /** Reported on screen when nothing can render: the ABI is what decides which engine can load. */
    internal fun abiLabel(): String = Build.SUPPORTED_ABIS?.firstOrNull() ?: Build.CPU_ABI ?: "?"
}
