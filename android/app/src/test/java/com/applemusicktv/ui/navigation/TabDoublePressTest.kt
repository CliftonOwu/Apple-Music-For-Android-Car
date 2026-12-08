package com.applemusicktv.ui.navigation

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import com.applemusicktv.ui.components.TopNavBar
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A header press selects a Tab; the second press of the same Tab puts its first page back on top.
 * Both are driven through the real header buttons so the wiring (onPress, not onSelect) is part
 * of what is asserted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,qualifiers="w960dp-h540dp-land-mdpi")
@OptIn(ExperimentalTestApi::class)
class TabDoublePressTest {
    @get:Rule val compose=createComposeRule()
    private lateinit var nav:NavHostController
    private lateinit var returns:NavigationReturnState
    private lateinit var listState:LazyListState
    private lateinit var presses:TabPressEscalation
    /** Taps in a test are not 450ms apart on the wall clock, so the header reads this instead. */
    private var clock=0L
    private val focuses=TopNavTab.entries.associateWith {FocusRequester()}
    private class Mode:InputModeManager {
        override var inputMode by mutableStateOf(InputMode.Touch)
        override fun requestInputMode(inputMode:InputMode)=true
    }

    private fun mount() {
        compose.setContent {
            nav=rememberNavController();returns=remember(nav){NavigationReturnState(nav)}
            presses=remember{TabPressEscalation()}
            val mode=remember{Mode()}
            val entry by nav.currentBackStackEntryAsState()
            CompositionLocalProvider(LocalNavigationReturn provides returns,LocalInputModeManager provides mode) {
                Box(Modifier.fillMaxSize()) {
                    NavHost(nav,startDestination=Screen.Library.route,
                        enterTransition={androidx.compose.animation.EnterTransition.None},
                        exitTransition={androidx.compose.animation.ExitTransition.None}) {
                        returningComposable(Screen.Library.route) {
                            val state=rememberLazyListState()
                            SideEffect { listState=state }
                            ReturnLazyColumn(Modifier.fillMaxSize(),state=state) {
                                items(60) { i -> Text("item $i",Modifier.height(40.dp)) }
                            }
                        }
                        returningComposable(Screen.Browse.route) { Text("browse") }
                        returningComposable("detail") { Text("detail") }
                    }
                    TopNavBar(selected=returns.owner(entry),onSelect=returns::selectTab,onPress={ tab ->
                        if(presses.isDoublePress(tab,clock)) returns.resetToTop(tab) else returns.selectTab(tab)
                    },tabFocusRequesters=focuses,modifier=Modifier.align(Alignment.TopCenter))
                }
            }
        }
        compose.waitForIdle()
    }
    private fun press(tab:TopNavTab,at:Long) {
        clock=at
        compose.onNodeWithContentDescription(tab.label).performTouchInput {click(center)}
        compose.waitForIdle()
    }
    private fun scrollTo(index:Int) {
        compose.runOnIdle {listState.requestScrollToItem(index)}
        compose.waitForIdle()
        compose.runOnIdle {assertTrue("fixture is scrolled",listState.firstVisibleItemIndex>0)}
    }
    private fun assertRoute(route:String)=compose.runOnIdle {assertEquals(route,nav.currentDestination?.route)}

    @Test fun onePressKeepsThePageWhereItWasAndTheSecondGoesToTheTop() {
        mount();scrollTo(40)
        press(TopNavTab.Library,1_000)
        compose.runOnIdle {assertTrue("a single press must not move the page",listState.firstVisibleItemIndex>0)}
        press(TopNavTab.Library,1_200)
        compose.runOnIdle {assertEquals(0,listState.firstVisibleItemIndex)}
    }

    @Test fun aDoublePressFromADetailReturnsToThatFirstPageAtTheTop() {
        mount();scrollTo(40)
        compose.runOnIdle {nav.navigate("detail")};compose.waitForIdle()
        press(TopNavTab.Library,1_000);assertRoute("detail")
        press(TopNavTab.Library,1_100)
        assertRoute(Screen.Library.route)
        compose.runOnIdle {assertEquals(0,listState.firstVisibleItemIndex)}
    }

    @Test fun aSecondPressAfterTheWindowIsAnotherSelection() {
        mount();scrollTo(40)
        press(TopNavTab.Library,1_000)
        press(TopNavTab.Library,1_000+TabPressEscalation.DOUBLE_PRESS_MS+1)
        compose.runOnIdle {assertTrue("a slow second press is not a double press",listState.firstVisibleItemIndex>0)}
    }

    @Test fun hoppingToAnotherTabAndBackStartsAFreshPair() {
        mount();scrollTo(40)
        press(TopNavTab.Library,1_000)
        press(TopNavTab.Browse,1_100);assertRoute(Screen.Browse.route)
        press(TopNavTab.Library,1_200)
        assertRoute(Screen.Library.route)
        compose.runOnIdle {assertTrue("returning to a Tab is not a jump",listState.firstVisibleItemIndex>0)}
    }

    @Test fun aTabWithNothingToScrollIgnoresTheDoublePress() {
        mount()
        press(TopNavTab.Browse,1_000);assertRoute(Screen.Browse.route)
        press(TopNavTab.Browse,1_100);assertRoute(Screen.Browse.route)
    }
}
