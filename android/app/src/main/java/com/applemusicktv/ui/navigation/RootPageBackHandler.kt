package com.applemusicktv.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager

/** A system gesture must not wait for keyboard focus on a selectable Tab.
 * Keep this handler inside the NavHost destination, before its child UI, so
 * child editor/dialog handlers retain priority over root-page navigation.
 */
@Composable
internal fun RootPageBackHandler(
    enabled: Boolean,
    isHome: Boolean,
    navBarHasFocus: Boolean,
    onFocusTab: () -> Unit,
    onReturnHome: () -> Unit,
    onRequestExit: () -> Unit,
) {
    val inputModeManager = LocalInputModeManager.current
    val page = LocalReturnPage.current
    BackHandler(enabled) {
        // Read live at dispatch: a Pad can alternate touch and remote input.
        val directionalInput = inputModeManager.inputMode != InputMode.Touch
        if (directionalInput && !navBarHasFocus) {
            // Focusing the tab bar is the remote's first step, and it also leaves the page at
            // the top (rememberTabAwareListState). Jump as well, so a page that holds its
            // scroll state some other way still complies.
            page?.scrollToTop()
            onFocusTab()
            return@BackHandler
        }
        // Touch has no tab-focus step, so this is the only place a back press can mean
        // "take me to the top of this page" before it means "leave this page".
        if (page != null && page.scrollToTop()) return@BackHandler
        if (isHome) onRequestExit() else onReturnHome()
    }
}
