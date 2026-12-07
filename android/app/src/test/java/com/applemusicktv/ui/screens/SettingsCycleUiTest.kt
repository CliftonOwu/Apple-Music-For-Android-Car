package com.applemusicktv.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.applemusicktv.i18n.AppLanguage
import com.applemusicktv.i18n.LanguageChoice
import com.applemusicktv.ui.theme.AppPalette
import com.applemusicktv.ui.theme.WindowChrome
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], application=Application::class, qualifiers="w960dp-h540dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsCycleUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Before fun setup() { AppLanguage.initialize(compose.activity); AppLanguage.select(LanguageChoice.Chinese); AppPalette.setDark(compose.activity, false) }
    @After fun cleanup() { AppLanguage.select(LanguageChoice.System); AppPalette.setDark(compose.activity, false) }
    @Test fun appearanceStepperCyclesAllThreeModes() {
        AppPalette.setMode(compose.activity, AppPalette.Mode.Light)
        compose.setContent { AppearanceSettingsSection() }
        // System → Light → Dark is a ring: neither button ever stops at an end.
        // From Light, "+" walks Dark → System → Light and "−" walks System → Dark → Light.
        for (expected in listOf(AppPalette.Mode.Dark, AppPalette.Mode.System, AppPalette.Mode.Light)) {
            compose.onNodeWithText("+").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(expected, AppPalette.mode) }
        }
        for (expected in listOf(AppPalette.Mode.System, AppPalette.Mode.Dark, AppPalette.Mode.Light)) {
            compose.onNodeWithText("−").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(expected, AppPalette.mode) }
        }
    }
    @Test fun systemBarToggleFlipsThePreference() {
        WindowChrome.setHideSystemBars(compose.activity, true)
        compose.setContent { AppearanceSettingsSection() }
        compose.onNodeWithText("隐藏状态栏与导航栏").performClick()
        compose.runOnIdle { assertFalse(WindowChrome.hideSystemBars) }
        compose.onNodeWithText("隐藏状态栏与导航栏").performClick()
        compose.runOnIdle { assertTrue(WindowChrome.hideSystemBars) }
    }
    @Test fun languageWrapsInBothDirections() {
        compose.setContent { LanguageSettingsSection() }
        compose.onNodeWithText("+").performClick()
        assertEquals(LanguageChoice.English, AppLanguage.choice)
        compose.onNodeWithText("+").performClick()
        assertEquals(LanguageChoice.System, AppLanguage.choice)
        compose.onNodeWithText("−").performClick()
        assertEquals(LanguageChoice.English, AppLanguage.choice)
        compose.onNodeWithText("−").performClick()
        assertEquals(LanguageChoice.Chinese, AppLanguage.choice)
        compose.onNodeWithText("−").performClick()
        assertEquals(LanguageChoice.System, AppLanguage.choice)
    }
}
