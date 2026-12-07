package com.applemusicktv.ui.theme

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Status bar + navigation bar visibility.
 *
 * Immersive is the default and stays the default: on a TV the bars are normally absent,
 * but Android TV emulators, some HDMI sticks and the phone-sized layout draw them, and
 * then they eat into the page insets. Users who want the bars back can switch them on in
 * Settings → Appearance; the choice survives restarts and applies without a relaunch.
 */
object WindowChrome {
    private const val PREFS = "appearance"
    private const val KEY_HIDE_BARS = "hide_system_bars"

    /** `true` = full-screen immersive, `false` = status/navigation bars visible. */
    var hideSystemBars by mutableStateOf(true)
        private set

    fun load(context: Context) {
        hideSystemBars = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HIDE_BARS, true)
    }

    fun setHideSystemBars(context: Context, hide: Boolean) {
        hideSystemBars = hide
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HIDE_BARS, hide).apply()
    }

    /**
     * Pushes the stored preference onto the window. Safe to call repeatedly — it runs on
     * every focus gain, which is what re-asserts immersive mode after a system dialog.
     *
     * The window stays edge-to-edge (`decorFitsSystemWindows = false`) in both states; when
     * the bars are visible the caller pads the Compose root with the system-bar insets
     * instead, so API 35's forced edge-to-edge behaves like every older release.
     */
    fun apply(activity: Activity) {
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (hideSystemBars) {
            // Drop the "keep the status bar" hint so the legacy (API < 30) fallback path
            // in WindowInsetsControllerCompat is not fighting it.
            window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            return
        }
        // Theme.AppleMusicTV sets windowFullscreen=true, and that window flag outlives the
        // theme: without clearing it the status bar never comes back no matter what the
        // insets controller is told.
        window.addFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN)
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        // Match the browsing surface so the bars don't sit on top of a red splash colour.
        window.statusBarColor = AppPalette.background.toArgb()
        window.navigationBarColor = AppPalette.background.toArgb()
        controller.isAppearanceLightStatusBars = !AppPalette.isDark
        controller.isAppearanceLightNavigationBars = !AppPalette.isDark
        controller.show(WindowInsetsCompat.Type.systemBars())
    }
}
