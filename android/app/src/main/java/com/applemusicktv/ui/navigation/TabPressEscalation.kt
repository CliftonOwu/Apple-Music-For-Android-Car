package com.applemusicktv.ui.navigation

/**
 * Tells "open this Tab" apart from "put this Tab back at the top".
 *
 * The first press is never delayed waiting to see whether a second one follows, so a single
 * press stays instant; the tracker only remembers the last one. That means the pair has to be
 * resolved by the caller: press one selects the Tab the way it always did, press two unwinds it.
 */
internal class TabPressEscalation(private val windowMs: Long = DOUBLE_PRESS_MS) {
    private var lastTab: TopNavTab? = null
    private var lastAt = 0L

    /** True when this press is the second half of a double press on the same Tab. */
    fun isDoublePress(tab: TopNavTab, nowMs: Long): Boolean {
        val repeated = lastTab == tab && nowMs - lastAt <= windowMs
        // The pair is consumed, so leaning on a button does not keep re-triggering the jump:
        // the next press starts over as an ordinary selection.
        if (repeated) lastTab = null else lastTab = tab
        lastAt = nowMs
        return repeated
    }

    fun clear() { lastTab = null }

    companion object {
        /** Long enough for a deliberate second press, short enough not to swallow a new one. */
        const val DOUBLE_PRESS_MS = 450L
    }
}
