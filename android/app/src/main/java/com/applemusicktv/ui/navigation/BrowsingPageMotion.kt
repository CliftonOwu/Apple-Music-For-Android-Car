package com.applemusicktv.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import com.applemusicktv.ui.components.UiMotion

/**
 * Page-to-page motion: roots and detail pages fade *through* each other, the player keeps its
 * 500ms slide/crossfade, and nothing is ever half-blended with the page it replaces.
 *
 * Content pages fade *through*, never across: the outgoing page reaches zero before the incoming
 * one starts climbing. A plain crossfade keeps the old page at full opacity underneath while the
 * new one blends in, so its artwork and titles stay legible for the whole animation — on a car
 * screen that is exactly what a ghost image looks like (checked on device: leaving an album left
 * its cover and track titles hanging over the list). [FadePlan] encodes that as
 * `exitMs <= enterDelayMs`.
 *
 * The player is the one exception: it is a full-bleed dark canvas, so blending against it reads
 * as a dim dissolve instead of a ghost, and a fade-through there would flash the light shell
 * between a black page and a white one.
 */
object BrowsingPageMotion {
    private val roots = listOf(Screen.NowPlaying.route, Screen.Home.route, Screen.Browse.route, Screen.Library.route, Screen.Search.route, Screen.DevMenu.route)

    /** exit → (background only) → enter. [exitMs] must not exceed [enterDelayMs]. */
    internal data class FadePlan(val exitMs: Int, val enterDelayMs: Int, val enterMs: Int) {
        val totalMs: Int get() = enterDelayMs + enterMs
    }

    // Roots keep the 200ms clock the capsule and its label colours run on.
    internal val rootFade = FadePlan(exitMs = 90, enterDelayMs = 90, enterMs = 110)
    // List ↔ detail keeps its 270ms total, just split instead of overlapped.
    internal val detailFade = FadePlan(exitMs = 100, enterDelayMs = 100, enterMs = 170)
    // Settings has no horizontal tab position; it waits for its exit before entering.
    internal val settingsFadePlan = FadePlan(exitMs = 120, enterDelayMs = 120, enterMs = 270)

    /** Positive = move towards the right-hand tab; incoming page starts on the right. */
    fun direction(from: String?, to: String?): Int {
        val before = roots.indexOf(from)
        val after = roots.indexOf(to)
        if (before < 0 || after < 0) return 0
        return (after - before).compareTo(0)
    }

    private val browsingRoots = roots.filterNot { it == Screen.NowPlaying.route }.toSet()
    internal fun browsingFade(from: String?, to: String?): Boolean =
        from != to && from in browsingRoots && to in browsingRoots

    // Only player/root transitions still translate; retain V11's 500ms duration.
    private const val durationMs = PlayerEntryMotion.crossfadeMs
    // Symmetric, gradual acceleration/deceleration for the full-width content pane.
    // Both pages use the same curve so their shared edge remains contiguous.
    internal val pageEasing = TabMotion.easing

    // Settings has no horizontal tab position. Finish fading its outgoing content
    // before revealing incoming content to avoid overlapping text in the same place.
    internal fun settingsFade(from: String?, to: String?): Boolean =
        from != to && (from == Screen.DevMenu.route || to == Screen.DevMenu.route) &&
            from != Screen.NowPlaying.route && to != Screen.NowPlaying.route

    internal fun playerPair(from: String?, to: String?): Boolean =
        from != to && (from == Screen.NowPlaying.route || to == Screen.NowPlaying.route)

    // Root pairs always fade in place: only the player still translates, and only when it is
    // not one of the browsing roots that already share [rootFade].
    private fun slides(from: String?, to: String?, motion: UiMotion): Boolean =
        motion.enabled && !browsingFade(from, to) && direction(from, to) != 0

    /** The single source of truth for both directions of a fade; null = player crossfade. */
    internal fun fadePlan(from: String?, to: String?, motion: UiMotion): FadePlan? = when {
        browsingFade(from, to) -> rootFade
        settingsFade(from, to) -> settingsFadePlan
        playerPair(from, to) -> null
        else -> detailFade
    }

    private fun FadePlan.enter(motion: UiMotion): EnterTransition = if (!motion.enabled) {
        EnterTransition.None
    } else {
        fadeIn(tween(enterMs, delayMillis = enterDelayMs, easing = pageEasing))
    }

    private fun FadePlan.exit(motion: UiMotion): ExitTransition = if (!motion.enabled) {
        ExitTransition.None
    } else {
        fadeOut(tween(exitMs, easing = pageEasing))
    }

    private fun playerEnter(motion: UiMotion): EnterTransition = if (!motion.enabled) {
        EnterTransition.None
    } else {
        fadeIn(tween(PlayerEntryMotion.duration(motion), easing = PlayerEntryMotion.easing))
    }

    private fun playerExit(motion: UiMotion): ExitTransition = if (!motion.enabled) {
        ExitTransition.None
    } else {
        fadeOut(tween(PlayerEntryMotion.duration(motion), easing = PlayerEntryMotion.easing))
    }

    fun enter(from: String?, to: String?, motion: UiMotion): EnterTransition {
        if (slides(from, to, motion)) {
            val rootDirection = direction(from, to)
            return slideInHorizontally(tween(durationMs, easing = pageEasing)) { rootDirection * it }
        }
        return fadePlan(from, to, motion)?.enter(motion) ?: playerEnter(motion)
    }

    fun exit(from: String?, to: String?, motion: UiMotion): ExitTransition {
        if (slides(from, to, motion)) {
            val rootDirection = direction(from, to)
            return slideOutHorizontally(tween(durationMs, easing = pageEasing)) { -rootDirection * it }
        }
        return fadePlan(from, to, motion)?.exit(motion) ?: playerExit(motion)
    }
}
