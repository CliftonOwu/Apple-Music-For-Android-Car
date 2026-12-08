package com.applemusicktv.ui.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure timing rules; the navigation they trigger is covered by TabDoublePressTest. */
class TabPressEscalationTest {
    private val presses = TabPressEscalation()

    @Test fun twoPressesOnTheSameTabInsideTheWindowAreOneDoublePress() {
        assertFalse(presses.isDoublePress(TopNavTab.Library, 0))
        assertTrue(presses.isDoublePress(TopNavTab.Library, 200))
    }

    @Test fun pressesOnDifferentTabsNeverPair() {
        assertFalse(presses.isDoublePress(TopNavTab.Library, 0))
        assertFalse(presses.isDoublePress(TopNavTab.Search, 100))
        // Coming back to the first Tab starts a fresh pair - a header that hops must not jump.
        assertFalse(presses.isDoublePress(TopNavTab.Library, 200))
        assertTrue(presses.isDoublePress(TopNavTab.Library, 300))
    }

    @Test fun aDeliberateSecondPressIsAnotherSelectionInsteadOfAJump() {
        assertFalse(presses.isDoublePress(TopNavTab.Browse, 0))
        assertFalse(presses.isDoublePress(TopNavTab.Browse, TabPressEscalation.DOUBLE_PRESS_MS + 1))
    }

    @Test fun aThirdPressStartsOverInsteadOfJumpingAgain() {
        assertFalse(presses.isDoublePress(TopNavTab.ListenNow, 0))
        assertTrue(presses.isDoublePress(TopNavTab.ListenNow, 100))
        // Holding the button must not keep resetting: the pair was consumed.
        assertFalse(presses.isDoublePress(TopNavTab.ListenNow, 200))
    }

    @Test fun clearingForgetsThePair() {
        assertFalse(presses.isDoublePress(TopNavTab.Dev, 0))
        presses.clear()
        assertFalse(presses.isDoublePress(TopNavTab.Dev, 100))
    }
}
