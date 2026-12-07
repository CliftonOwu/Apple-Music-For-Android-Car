package com.applemusicktv.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/** Browsing surfaces follow the selected appearance; artwork and player retain their own colors. */
object AppPalette {
    private const val PREFS = "appearance"
    private const val KEY_MODE = "mode"
    private const val KEY_LEGACY_DARK = "dark"

    /**
     * [System] tracks the device light/dark setting; the other two pin the appearance
     * regardless of what the device reports. Defaults to [System] so a TV box that
     * flips to dark at night takes the app with it.
     */
    enum class Mode { System, Light, Dark }

    var mode by mutableStateOf(Mode.System)
        private set

    /** Last known device appearance; only meaningful while [mode] is [Mode.System]. */
    private var systemDark by mutableStateOf(false)

    /** Resolved appearance — this is what every caller actually reads. */
    val isDark: Boolean
        get() = when (mode) {
            Mode.Dark -> true
            Mode.Light -> false
            Mode.System -> systemDark
        }

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        mode = when {
            prefs.contains(KEY_MODE) ->
                runCatching { Mode.valueOf(prefs.getString(KEY_MODE, Mode.System.name).orEmpty()) }
                    .getOrDefault(Mode.System)
            // Builds before the system-following mode stored a single light/dark switch.
            // Adopt it once so an existing choice survives the upgrade.
            prefs.contains(KEY_LEGACY_DARK) -> if (prefs.getBoolean(KEY_LEGACY_DARK, false)) Mode.Dark else Mode.Light
            else -> Mode.System
        }
        systemDark = isSystemDark(context)
    }

    fun setMode(context: Context, next: Mode) {
        mode = next
        systemDark = isSystemDark(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODE, next.name).apply()
    }

    fun setDark(context: Context, enabled: Boolean) = setMode(context, if (enabled) Mode.Dark else Mode.Light)

    /**
     * The device switched between light and dark at runtime. With `uiMode` in the
     * activity's `configChanges` there is no recreation, so the palette has to pick the
     * new value up by hand.
     */
    fun refreshSystem(context: Context) {
        systemDark = isSystemDark(context)
    }

    private fun isSystemDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun adaptive(light: Color, dark: Color): Color = if (isDark) dark else light
    val background get() = adaptive(Color.White, Color(0xFF101012))
    val primary get() = adaptive(Color(0xFF1D1D1F), Color(0xFFF5F5F7))
    val secondary get() = adaptive(Color(0xFF6E6E73), Color(0xFFB1B1B8))
    val surface get() = adaptive(Color(0xFFF5F5F7), Color(0xFF222225))
    val selected get() = adaptive(Color(0xFFE8E8ED), Color(0xFF38383D))
    val accent = Color(0xFFFA233B)
    fun contentOn(background: Color): Color = if (background.luminance() < 0.4f) Color.White else Color(0xFF1D1D1F)

    // ── Translucent "glass" chrome (the header capsule) ───────────────────────────────────
    // Compose cannot blur what sits *behind* a composable (Modifier.blur blurs its own
    // content), and a per-frame backdrop blur would be ruinous on TV GPUs anyway. The
    // frosted look is therefore built from light: a soft vertical fill that lets the page
    // and artwork bleed through, a bright top sheen, and a hairline bevel that fades out
    // towards the bottom — the same cues iOS uses, without the refraction pass.
    //
    // The light fill is a hair grey rather than pure white on purpose: over a white page a
    // pure-white capsule would swallow the white selection pill and the header would lose
    // its "which tab am I on" cue entirely.
    val glassFillTop get() = adaptive(Color(0xE0F2F2F7), Color(0xBF1C1C1E))
    val glassFillBottom get() = adaptive(Color(0xD1F2F2F7), Color(0xA61C1C1E))
    val glassSheen get() = adaptive(Color(0x9EFFFFFF), Color(0x24FFFFFF))
    val glassRimTop get() = adaptive(Color(0xA6FFFFFF), Color(0x40FFFFFF))
    val glassRimBottom get() = adaptive(Color(0x1A000000), Color(0x1AFFFFFF))

    /** The sliding selection pill: solid white on light so it reads on a white page, lifted in dark. */
    val pillFillTop get() = adaptive(Color(0xFFFFFFFF), Color(0x33FFFFFF))
    val pillFillBottom get() = adaptive(Color(0xFFFFFFFF), Color(0x1FFFFFFF))
    val pillRim get() = adaptive(Color(0x8CFFFFFF), Color(0x33FFFFFF))
}
