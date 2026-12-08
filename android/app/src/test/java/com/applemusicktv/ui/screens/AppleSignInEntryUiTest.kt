package com.applemusicktv.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.fetchSemanticsNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.applemusicktv.ui.viewmodel.OnboardingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Apple sign-in entry has to share a row with the start button: stacking it under the
 * existing column pushed the pair off a 540dp-tall display. It must also stay reachable
 * when an account is already configured, since that is how a user switches accounts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w960dp-h540dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppleSignInEntryUiTest {
    @Before fun selectChinese() { com.applemusicktv.i18n.AppLanguage.select(com.applemusicktv.i18n.LanguageChoice.Chinese) }
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun itSitsBesideTheStartButtonAndReportsAPress() {
        var pressed = 0
        compose.setContent {
            OnboardingContent(OnboardingState("http://192.0.2.16:8080", false), {}, onAppleSignIn = { pressed++ })
        }
        val signIn = compose.onNodeWithText("用 Apple 账号登录")
        signIn.assertIsDisplayed()
        val start = compose.onNodeWithText("跳过，仅试听").fetchSemanticsNode().boundsInRoot
        val apple = signIn.fetchSemanticsNode().boundsInRoot
        assertEquals("both actions stay on one row", start.center.y, apple.center.y, 1f)
        assertTrue("the pair stays inside the page gutter: ${apple.right}", apple.right <= 920f)
        signIn.performClick()
        assertEquals(1, pressed)
    }

    @Test fun itStaysAvailableOnceAnAccountIsAlreadyConfigured() {
        var pressed = 0
        compose.setContent {
            OnboardingContent(OnboardingState("http://192.0.2.16:8080", true), {}, onAppleSignIn = { pressed++ })
        }
        compose.onNodeWithText("开始聆听").assertIsDisplayed()
        compose.onNodeWithText("用 Apple 账号登录").assertIsDisplayed().performClick()
        assertEquals(1, pressed)
    }
}
