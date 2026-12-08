package com.applemusicktv.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import com.applemusicktv.ui.components.UiMotion
import org.junit.Assert.*
import org.junit.Test

class BrowsingPageMotionTest {
    private val tabs = listOf("now_playing", "home", "browse", "library", "search", "dev_menu")
    private val browsing = tabs.filterNot { it == "now_playing" || it == "dev_menu" }
    private val details = listOf("album/{albumId}", "category/{categoryId}", "radio", "genre/{genreId}")

    @Test fun allTwentyBrowsingPairsFadeThroughInTwoHundredMs() {
        val enter = fadeIn(tween(110, delayMillis = 90, easing = TabMotion.easing))
        val exit = fadeOut(tween(90, easing = TabMotion.easing))
        var pairs = 0
        for (from in tabs.filterNot { it == "now_playing" }) for (to in tabs.filterNot { it == "now_playing" }) if (from != to) {
            pairs++
            assertTrue(BrowsingPageMotion.browsingFade(from, to))
            assertEquals(enter, BrowsingPageMotion.enter(from, to, UiMotion()))
            assertEquals(exit, BrowsingPageMotion.exit(from, to, UiMotion()))
        }
        assertEquals(20, pairs)
        assertEquals(200, BrowsingPageMotion.rootFade.totalMs)
    }

    @Test fun listAndDetailFadeThroughWithoutHoldingTheOldPageUnderneath() {
        val enter = fadeIn(tween(170, delayMillis = 100, easing = TabMotion.easing))
        val exit = fadeOut(tween(100, easing = TabMotion.easing))
        for (detail in details) for (tab in browsing) {
            assertEquals(enter, BrowsingPageMotion.enter(tab, detail, UiMotion()))
            assertEquals(exit, BrowsingPageMotion.exit(tab, detail, UiMotion()))
            assertEquals(enter, BrowsingPageMotion.enter(detail, tab, UiMotion()))
            assertEquals(exit, BrowsingPageMotion.exit(detail, tab, UiMotion()))
        }
        // Two detail pages swap the same way: the album wall must not linger over the album.
        for (from in details) for (to in details) if (from != to) {
            assertEquals(enter, BrowsingPageMotion.enter(from, to, UiMotion()))
            assertEquals(exit, BrowsingPageMotion.exit(from, to, UiMotion()))
        }
        assertEquals(270, BrowsingPageMotion.detailFade.totalMs)
    }

    @Test fun settingsPagesWaitForTheirOwnExitAsWell() {
        assertEquals(120, BrowsingPageMotion.settingsFadePlan.exitMs)
        assertEquals(120, BrowsingPageMotion.settingsFadePlan.enterDelayMs)
        val enter = fadeIn(tween(270, delayMillis = 120, easing = TabMotion.easing))
        val exit = fadeOut(tween(120, easing = TabMotion.easing))
        for (detail in details) {
            assertEquals(enter, BrowsingPageMotion.enter("dev_menu", detail, UiMotion()))
            assertEquals(exit, BrowsingPageMotion.exit("dev_menu", detail, UiMotion()))
        }
    }

    /**
     * Regression guard for the device report "returning from an album leaves its artwork and
     * titles over the list": for every pair that fades, the incoming page may not start before
     * the outgoing one has finished.
     */
    @Test fun noFadeEverShowsTwoPagesAtOnce() {
        val motion = UiMotion()
        val routes = tabs + details + listOf(null)
        var checked = 0
        for (from in routes) for (to in routes) {
            if (from == to) continue
            val plan = BrowsingPageMotion.fadePlan(from, to, motion) ?: continue
            checked++
            assertTrue(
                "$from -> $to overlaps: exit ${plan.exitMs}ms but enter starts at ${plan.enterDelayMs}ms",
                plan.exitMs <= plan.enterDelayMs,
            )
        }
        assertTrue("the fade table must actually cover page swaps", checked >= 60)
    }

    @Test fun thePlayerStillCrossfadesBecauseItsCanvasIsFullBleedBlack() {
        val motion = UiMotion()
        assertEquals(500, PlayerEntryMotion.crossfadeMs)
        assertEquals(500, PlayerEntryMotion.duration(motion))
        val enter = fadeIn(tween(500, easing = FastOutSlowInEasing))
        val exit = fadeOut(tween(500, easing = FastOutSlowInEasing))
        for (detail in details) {
            assertNull(BrowsingPageMotion.fadePlan(detail, "now_playing", motion))
            assertEquals(enter, BrowsingPageMotion.enter(detail, "now_playing", motion))
            assertEquals(exit, BrowsingPageMotion.exit(detail, "now_playing", motion))
            assertEquals(enter, BrowsingPageMotion.enter("now_playing", detail, motion))
            assertEquals(exit, BrowsingPageMotion.exit("now_playing", detail, motion))
        }
    }

    @Test fun playerPairsKeepTheirExistingFiveHundredMsSlideAndHeaderTiming() {
        for (root in tabs.filterNot { it == "now_playing" }) {
            assertFalse(BrowsingPageMotion.browsingFade(root, "now_playing"))
            assertEquals(-1, BrowsingPageMotion.direction(root, "now_playing"))
            assertNotSame(EnterTransition.None, BrowsingPageMotion.enter(root, "now_playing", UiMotion()))
            assertNotSame(ExitTransition.None, BrowsingPageMotion.exit(root, "now_playing", UiMotion()))
        }
        for (from in TopNavTab.entries) for (to in TopNavTab.entries) {
            assertEquals(if (from == TopNavTab.NowPlaying || to == TopNavTab.NowPlaying) 500 else 200, TabMotion.selectionDuration(from, to))
        }
    }

    @Test fun sameRouteAndInitialMountNeverSlide() {
        for (tab in tabs) {
            assertEquals(0, BrowsingPageMotion.direction(tab, tab))
            assertEquals(0, BrowsingPageMotion.direction(null, tab))
            assertEquals(0, BrowsingPageMotion.direction(tab, null))
        }
    }

    @Test fun detailRoutesKeepTheirExistingTransition() {
        for (route in details) {
            for (tab in tabs) {
                assertEquals(0, BrowsingPageMotion.direction(route, tab))
                assertEquals(0, BrowsingPageMotion.direction(tab, route))
            }
        }
    }

    @Test fun playerAndContentPagesStillSwitchImmediatelyWhenMotionIsDisabled() {
        val motion = UiMotion(enabled = false)
        assertEquals(0, PlayerEntryMotion.duration(motion))
        val routes = tabs + details
        for (from in routes) for (to in routes) if (from != to) {
            assertEquals(EnterTransition.None, BrowsingPageMotion.enter(from, to, motion))
            assertEquals(ExitTransition.None, BrowsingPageMotion.exit(from, to, motion))
        }
    }
}
