package com.applemusicktv.ui.components

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.compose.rememberNavController
import com.applemusicktv.ui.navigation.LocalNavigationReturn
import com.applemusicktv.ui.navigation.NavigationReturnState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The header jumping the page to the top is only ever wanted when focus *enters* the tab bar.
 * It used to fire whenever the bar happened to be focused and the restoring flag changed,
 * which is exactly what a return from a detail page does — so coming back from a card threw
 * the page away from the shelf the user had opened it from.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class TabAwareScrollTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var state: LazyListState
    private lateinit var coordinator: NavigationReturnState

    private fun mountBarAlreadyFocused() {
        compose.setContent {
            val nav = rememberNavController()
            val returnState = androidx.compose.runtime.remember { NavigationReturnState(nav) }
            coordinator = returnState
            CompositionLocalProvider(LocalNavigationReturn provides returnState) {
                state = rememberTabAwareListState(tabBarFocused = true)
                LazyColumn(state = state, modifier = Modifier) {
                    items(60) { index -> Text("item $index") }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun returningFromADetailDoesNotYankThePageToTheTop() {
        mountBarAlreadyFocused()
        compose.runOnUiThread { state.requestScrollToItem(20) }
        compose.waitForIdle()
        assertEquals(20, state.firstVisibleItemIndex)

        // A back press out of a detail flips `pending` on and off; both re-run the effect.
        compose.runOnUiThread { coordinator.pending = "detail" }
        compose.waitForIdle()
        compose.runOnUiThread { coordinator.pending = null }
        compose.waitForIdle()

        assertEquals("the page must stay on the shelf it came from", 20, state.firstVisibleItemIndex)
    }

    @Test fun reachingTheTabBarStillTakesThePageToTheTop() {
        var focused by mutableStateOf(false)
        compose.setContent {
            val nav = rememberNavController()
            val returnState = androidx.compose.runtime.remember { NavigationReturnState(nav) }
            CompositionLocalProvider(LocalNavigationReturn provides returnState) {
                state = rememberTabAwareListState(tabBarFocused = focused)
                LazyColumn(state = state, modifier = Modifier) {
                    items(60) { index -> Text("item $index") }
                }
            }
        }
        compose.runOnUiThread { state.requestScrollToItem(20) }
        compose.waitForIdle()
        assertEquals(20, state.firstVisibleItemIndex)

        compose.runOnUiThread { focused = true }
        compose.waitForIdle()
        assertEquals("focus entering the bar is the one case that goes to the top", 0, state.firstVisibleItemIndex)
    }
}
