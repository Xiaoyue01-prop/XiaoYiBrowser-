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

/** One-shot screen-space origin for the selection morph. No changes to handle/toolbar placement. */
internal class SelectionMorphAnchor(private val maxAgeMs: Long = 2000L) {
    data class Point(val x: Float, val y: Float)
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun contains(p: Point, slop: Int): Boolean =
            p.x >= left - slop && p.x <= right + slop &&
                p.y >= top - slop && p.y <= bottom + slop

        fun clamp(p: Point) = Point(p.x.coerceIn(left.toFloat(), right.toFloat()),
            p.y.coerceIn(top.toFloat(), bottom.toFloat()))
        fun start() = Point(left.toFloat(), top.toFloat())
        fun end() = Point(right.toFloat(), bottom.toFloat())
    }
    private data class Release(val point: Point, val time: Long)
    private var pending: Release? = null

    fun release(x: Float, y: Float, time: Long) {
        pending = if (x.isFinite() && y.isFinite()) Release(Point(x, y), time) else null
    }
    fun clear() { pending = null }

    fun consume(now: Long, owner: Bounds, visible: Bounds, selection: Bounds,
                previous: Bounds?, slop: Int): Point {
        val release = pending
        clear()
        if (release != null && now - release.time in 0L..maxAgeMs &&
            owner.contains(release.point, slop) && visible.contains(release.point, 0)) {
            return release.point
        }
        // Native handle popups may not dispatch ACTION_UP to Activity. Estimate the moved
        // end from changes to the selection bounds, rather than reuse an old touch or pill centre.
        val start = selection.start()
        val end = selection.end()
        val fallback = if (previous != null &&
            distanceSquared(start, previous.start()) > distanceSquared(end, previous.end())) start else end
        return visible.clamp(fallback)
    }

    private fun distanceSquared(a: Point, b: Point): Float {
        val dx = a.x - b.x; val dy = a.y - b.y
        return dx * dx + dy * dy
    }
}
