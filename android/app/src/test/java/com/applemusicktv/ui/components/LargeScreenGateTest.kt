package com.applemusicktv.ui.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,qualifiers="w1000dp-h1000dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeScreenGateTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** The dp floor is gone: TV, car head units, tablets and phones all reach the app. */
    @Test fun everyRealWindowIsAccepted() {
        assertTrue(supportsAppWindow(1920f,1080f))
        assertTrue(supportsAppWindow(960f,540f))
        assertTrue(supportsAppWindow(512f,300f))   // 1024 × 600 head unit at xhdpi
        assertTrue(supportsAppWindow(360f,846f))   // phone portrait
        assertFalse(supportsAppWindow(0f,600f))    // degenerate: nothing to lay out
        assertFalse(supportsAppWindow(600f,0f))
    }

    @Test fun phoneSizedWindowComposesTheAppAndSurvivesResizing() {
        var width by mutableStateOf(360); var height by mutableStateOf(846)
        var access = false; var mainEntries = 0
        compose.setContent {
            Box(Modifier.requiredSize(width.dp,height.dp)) {
                LargeScreenGate(onAccessChanged={access=it}) {
                    DisposableEffect(Unit) { mainEntries++; onDispose {} }
                    Text("Main app")
                }
            }
        }
        compose.onNodeWithText("Main app").assertIsDisplayed()
        compose.onNodeWithText("请在大屏设备上使用").assertDoesNotExist()
        compose.runOnIdle { assertTrue(access); assertEquals(1,mainEntries) }
        compose.runOnIdle { width=540;height=480 }
        compose.onNodeWithText("Main app").assertIsDisplayed()
        compose.runOnIdle { assertTrue(access); assertEquals(1,mainEntries) }
    }
}
