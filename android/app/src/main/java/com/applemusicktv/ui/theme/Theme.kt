package com.applemusicktv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

val AppleRed    = Color(0xFFFA233B)
val DeepBlack   = Color(0xFF000000)
val SurfaceDark = Color(0xFF111111)
val OnSurface   = Color(0xFFE5E5E7)
val SubtleGray  = Color(0xFF8E8E93)

/**
 * One knob for the app's type size.
 *
 * Every label in this UI is written in `sp`, but a head unit is read from a distance and from
 * the passenger seat, so the whole scale is lifted a notch in one place instead of hunting for
 * every font size. The scale rides on `LocalDensity`, which means text, heights measured from
 * text (`referenceTextHeight`) and any `sp`-based spacing all move together, and layout code
 * further down needs no knowledge of it. Raise this one number to make the whole UI bigger.
 */
internal const val AppFontScale = 1.15f

@Composable
fun ProvideAppFontScale(content: @Composable () -> Unit) {
    val base = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density = base.density, fontScale = base.fontScale * AppFontScale),
        content = content,
    )
}

@Composable
fun AppleMusicTVTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary          = AppleRed,
            onPrimary        = Color.White,
            primaryContainer = AppleRed.copy(alpha = 0.15f),
            secondary        = Color(0xFF1D1D1F),
            onSecondary      = OnSurface,
            background       = DeepBlack,
            surface          = SurfaceDark,
            onSurface        = OnSurface,
            onSurfaceVariant = SubtleGray,
            error            = Color(0xFFFF453A),
        ),
        content = content,
    )
}
