package com.applemusicktv.ui.theme

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppearanceTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @After fun cleanUp() {
        context.getSharedPreferences("appearance", 0).edit().clear().commit()
        AppPalette.load(context)
        WindowChrome.load(context)
    }

    @Test fun defaultsToSystemAndResolvesLightOnADayDevice() {
        context.getSharedPreferences("appearance", 0).edit().clear().commit()
        AppPalette.load(context)
        assertEquals(AppPalette.Mode.System, AppPalette.mode)
        assertEquals(Color.White, AppPalette.background)
    }

    @Test fun pinnedChoicesSurviveAReload() {
        AppPalette.setDark(context, true)
        AppPalette.load(context)
        assertEquals(AppPalette.Mode.Dark, AppPalette.mode)
        assertEquals(Color(0xFF101012), AppPalette.background)
        assertEquals(Color(0xFFF5F5F7), AppPalette.primary)
        AppPalette.setDark(context, false)
        AppPalette.load(context)
        assertEquals(AppPalette.Mode.Light, AppPalette.mode)
        assertEquals(Color.White, AppPalette.background)
    }

    @Test @Config(qualifiers = "night")
    fun systemModeTakesTheDeviceAppearance() {
        context.getSharedPreferences("appearance", 0).edit().clear().commit()
        AppPalette.load(context)
        assertEquals(AppPalette.Mode.System, AppPalette.mode)
        assertEquals(Color(0xFF101012), AppPalette.background)
    }

    @Test @Config(qualifiers = "night")
    fun pinnedLightIgnoresADarkDevice() {
        AppPalette.setMode(context, AppPalette.Mode.Light)
        AppPalette.refreshSystem(context)
        assertEquals(Color.White, AppPalette.background)
    }

    /** The old boolean switch is adopted once, so upgrading does not reset an existing choice. */
    @Test fun legacyDarkFlagIsMigrated() {
        context.getSharedPreferences("appearance", 0).edit().clear().putBoolean("dark", true).commit()
        AppPalette.load(context)
        assertEquals(AppPalette.Mode.Dark, AppPalette.mode)
        assertTrue(AppPalette.isDark)
    }

    @Test fun systemBarVisibilityDefaultsToHiddenAndPersists() {
        context.getSharedPreferences("appearance", 0).edit().clear().commit()
        WindowChrome.load(context)
        assertTrue(WindowChrome.hideSystemBars)
        WindowChrome.setHideSystemBars(context, false)
        WindowChrome.load(context)
        assertFalse(WindowChrome.hideSystemBars)
        WindowChrome.setHideSystemBars(context, true)
    }

    @Test fun buttonTextUsesItsActualBackground() {
        AppPalette.setDark(context, true)
        assertEquals(Color(0xFF1D1D1F), AppPalette.contentOn(Color.White))
        assertEquals(Color.White, AppPalette.contentOn(Color.Black))
    }
}
