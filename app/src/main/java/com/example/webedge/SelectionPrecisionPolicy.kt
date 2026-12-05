package com.example.webedge

/** Monotonic-clock policy, independent of Android views, for selection toolbar settling. */
internal class SelectionStability(private val settleMs: Long = 240L) {
    private var stableAfter = 0L
    fun changed(now: Long) { stableAfter = now + settleMs }
    fun canShow(now: Long, pointerDown: Boolean): Boolean = !pointerDown && now >= stableAfter
    fun remaining(now: Long): Long = (stableAfter - now).coerceAtLeast(0L)
}

/** Coordinates are in screen pixels. A missing slot hides the toolbar, never the selection. */
internal object SelectionPlacement {
    fun top(selectionTop: Int, selectionBottom: Int, viewportTop: Int, viewportBottom: Int,
            height: Int, margin: Int, aboveGap: Int, belowGap: Int): Int? {
        val first = viewportTop + margin
        val last = viewportBottom - margin - height
        if (last < first) return null
        val above = selectionTop - height - aboveGap
        val below = selectionBottom + belowGap
        return when {
            above >= first && above <= last -> above
            below >= first && below <= last -> below
            else -> first
        }
    }
}

/** Offscreen view-local anchor for the native floating toolbar only.
 *  A nonempty rect avoids relying on special handling of empty/caret rectangles.
 */
internal object SelectionNativeToolbarPolicy {
    const val parkedCoordinate = -1_000_000
}

/** Scroll callbacks must not mutate the page layout or browser pill during native selection. */
internal object SelectionScrollChromePolicy {
    fun allowAutomaticChange(currentTab: Boolean, urlFocused: Boolean, selectionActive: Boolean): Boolean =
        currentTab && !urlFocused && !selectionActive
}
