package com.example.webedge

/** Monotonic-clock policy, independent of Android views, for selection toolbar settling. */
internal class SelectionStability(private val settleMs: Long = 240L) {
    private var stableAfter = 0L
    private var providerHoldingToolbar = false

    fun changed(now: Long) { stableAfter = maxOf(stableAfter, now + settleMs) }

    /** Chromium renews a full hide during a drag/scroll. It uses 300 ms to reveal an existing mode. */
    fun providerHide(duration: Long, defaultHide: Long, now: Long): Boolean {
        when (duration) {
            -1L, defaultHide -> providerHoldingToolbar = true
            300L -> {
                if (!providerHoldingToolbar) return false
                providerHoldingToolbar = false
            }
            else -> return false
        }
        if (providerHoldingToolbar) changed(now) else stableAfter = maxOf(stableAfter, now + maxOf(settleMs, duration))
        return true
    }

    fun canShow(now: Long, pointerDown: Boolean): Boolean =
        !pointerDown && !providerHoldingToolbar && now >= stableAfter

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
