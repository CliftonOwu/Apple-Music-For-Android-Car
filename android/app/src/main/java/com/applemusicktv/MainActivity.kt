package com.applemusicktv

import com.applemusicktv.i18n.tr

import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.applemusicktv.ui.AppShell
import com.applemusicktv.ui.viewmodel.MusicVideoViewModel
import com.applemusicktv.ui.viewmodel.NavigationViewModel
import com.applemusicktv.ui.viewmodel.PlayerViewModel
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val navVm: NavigationViewModel by viewModels()
    private val playerVmLazy = viewModels<PlayerViewModel>()
    private val playerVm: PlayerViewModel by playerVmLazy
    private val mvVmLazy = viewModels<MusicVideoViewModel>()
    private val mvVm: MusicVideoViewModel by mvVmLazy
    private var appWindowAllowed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // The manifest launch theme skips the OS's fixed-size icon splash on API31+.
        // Switch decor styling before creation, then restore server-side opacity with
        // the public API; regular playback never remains a translucent activity.
        if (Build.VERSION.SDK_INT >= 31) setTheme(R.style.Theme_AppleMusicTV_Runtime)
        super.onCreate(savedInstanceState)
        // Ask for the fastest mode at the current resolution; Android may choose otherwise.
        @Suppress("DEPRECATION")
        val display = windowManager.defaultDisplay
        val currentMode = display.mode
        val preferred = display.supportedModes
            .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
            .maxByOrNull { it.refreshRate }
        if (preferred != null) {
            window.attributes = window.attributes.apply { preferredDisplayModeId = preferred.modeId }
        }
        com.applemusicktv.ui.theme.AppPalette.load(applicationContext)
        com.applemusicktv.ui.theme.WindowChrome.load(applicationContext)
        applyImmersiveWindow()
        if (Build.VERSION.SDK_INT >= 31) {
            val restored = setTranslucent(false)
            android.util.Log.i("BrandStartup", "Opaque runtime restored=$restored")
        }
        setContent {
            // Reading the preference makes this lambda recompose when the Appearance
            // switch flips, so the bars come back (or go away) without a relaunch and
            // without disturbing playback.
            val hideBars = com.applemusicktv.ui.theme.WindowChrome.hideSystemBars
            LaunchedEffect(hideBars) { applyImmersiveWindow() }
            // The window stays edge-to-edge (`decorFits = false`) in both states. When the
            // bars are visible the content is inset here instead, and the root keeps the
            // palette colour so the bar strip never shows the red splash drawable —
            // API 35 ignores both the decor-fits flag and the bar colours anyway.
            com.applemusicktv.ui.theme.ProvideAppFontScale {
                Box(
                    Modifier.fillMaxSize().background(com.applemusicktv.ui.theme.AppPalette.background)
                ) {
                    Box(
                        Modifier.fillMaxSize().then(
                            if (hideBars) Modifier else Modifier.windowInsetsPadding(WindowInsets.systemBars)
                        )
                    ) {
                        com.applemusicktv.ui.components.LargeScreenGate(onAccessChanged = ::updateWindowAccess) {
                            com.applemusicktv.ui.components.StartupHost { ready ->
                                com.applemusicktv.ui.theme.ProvideTvFontWeights { AppShell(onStartupReady = ready) }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun updateWindowAccess(allowed: Boolean) {
        if (appWindowAllowed == allowed) return
        appWindowAllowed = allowed
        val app = application as AppleMusicApp
        if (!allowed) {
            if (playerVmLazy.isInitialized()) playerVm.stopPlayback()
            if (mvVmLazy.isInitialized()) mvVm.pause()
            app.webServer.stop()
            return
        }
        app.startMainServices()
    }

    private fun applyImmersiveWindow() {
        com.applemusicktv.ui.theme.WindowChrome.apply(this)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /**
     * `uiMode` is declared in the manifest's configChanges, so switching the device between
     * light and dark no longer recreates the activity (which would kill playback). The
     * System appearance therefore has to be re-read by hand.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        com.applemusicktv.ui.theme.AppPalette.refreshSystem(applicationContext)
        applyImmersiveWindow()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveWindow()
    }

    override fun onStop() {
        super.onStop()
        // Compose can already own these ViewModels while the Activity's lazy references are
        // untouched. Resolve the same Activity-scoped instances instead of treating an
        // uninitialized delegate as proof that no playback exists.
        if (appWindowAllowed && !playerVm.backgroundPlayEnabled) {
            playerVm.pause()
            mvVm.pause()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!appWindowAllowed) return super.dispatchKeyEvent(event)
        if (navVm.consumePlayerWakeKey(event)) return true
        if (event.action == KeyEvent.ACTION_DOWN && navVm.isOnNowPlaying) navVm.notePlayerInteraction()
        if (com.applemusicktv.ui.navigation.dispatchRemoteMenu(event, { super.dispatchKeyEvent(it) }) {
            if (navVm.isOnMusicVideo && navVm.isOnNowPlaying) mvVm.toggleQueue()
            else if (navVm.isOnNowPlaying) navVm.toggleQueuePanel()
            else navVm.navigateToNowPlaying()
        }) return true
        // While a video is active, media keys drive the VIDEO — never the (paused) audio
        // player. D-pad keys still fall through so the fullscreen video screen (or the UI
        // behind an in-app PiP) can handle them.
        if (navVm.isOnMusicVideo) {
            if (event.action == KeyEvent.ACTION_DOWN) when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { mvVm.next(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> { mvVm.prev(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { mvVm.togglePlayPause(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { mvVm.resume(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { mvVm.pause(); return true }

            }
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { playerVm.togglePlayPause(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { playerVm.resume(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { playerVm.pause(); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT     -> { playerVm.next(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { playerVm.prev(); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { playerVm.next(); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND       -> { playerVm.prev(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
