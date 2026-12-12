package com.example.webedge

enum class DockEdge {
    BOTTOM, LEFT, RIGHT;

    val isSide: Boolean get() = this != BOTTOM
}

internal enum class LandscapeDockPreference(val label: String) {
    LEFT("Trái"), RIGHT("Phải"), AUTO("Tự động");

    companion object {
        fun fromStored(value: String?): LandscapeDockPreference =
            // Settings now exposes only AUTO and fixed RIGHT. Legacy fixed LEFT becomes RIGHT.
            if (value == AUTO.name) AUTO else RIGHT
    }
}

internal object DockLayout {
    const val TOUCH_DP = 48
    const val SIDE_GAP_DP = 10
    const val RAIL_GAP_DP = 8

    data class Side(val x: Int, val bottom: Int, val railHeight: Int, val offscreenX: Int)

    data class Insets(val left: Int, val top: Int, val right: Int, val bottom: Int)
    // Back-gesture strips accept taps. Only a visible, touch-occluding bar reserves side space.
    data class ControlFrame(
        val bars: Insets, val tappable: Insets, val gestures: Insets, val cutouts: List<Box>
    ) {
        val controls get() = bars.copy(left = minOf(bars.left, tappable.left),
            right = minOf(bars.right, tappable.right))
    }

    // Both frames are window-relative. An empty root cutout is also authoritative.
    fun controlFrame(delivered: ControlFrame, root: ControlFrame?) = root ?: delivered

    data class Margins(val left: Int, val right: Int, val bottom: Int)
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun overlaps(x: Int, y: Int, r: Int, b: Int): Boolean =
            r > left && x < right && b > top && y < bottom
    }

    data class SideMenuCard(val left: Int, val bottom: Int, val maxHeight: Int)

    fun bottom(
        windowHeight: Int,
        insets: Insets,
        imeBottom: Int,
        thickness: Int,
        sideGap: Int,
        bottomGap: Int
    ): Margins {
        val requestedBottom = maxOf(insets.bottom, imeBottom) + bottomGap
        val maxBottom = (windowHeight - insets.top - thickness).coerceAtLeast(0)
        return Margins(insets.left + sideGap, insets.right + sideGap, minOf(requestedBottom, maxBottom))
    }

    fun edge(landscape: Boolean, preference: LandscapeDockPreference): DockEdge = when {
        !landscape -> DockEdge.BOTTOM
        preference == LandscapeDockPreference.LEFT -> DockEdge.LEFT
        else -> DockEdge.RIGHT
    }

    fun side(
        edge: DockEdge,
        width: Int,
        height: Int,
        insets: Insets,
        imeBottom: Int,
        touch: Int,
        gap: Int,
        railGap: Int,
        rows: Int,
        cutouts: List<Box> = emptyList()
    ): Side {
        val left = edge == DockEdge.LEFT
        val bottom = bottom(height, insets, imeBottom, touch, 0, gap).bottom
        val railHeight = (height - insets.top - gap - bottom - touch - railGap).coerceIn(0, rows * touch)
        val searchBottom = height - bottom
        val searchTop = searchBottom - touch
        val railBottom = searchTop - railGap
        val railTop = railBottom - railHeight
        val minX = insets.left.coerceIn(0, (width - touch).coerceAtLeast(0))
        val maxX = (width - insets.right - touch).coerceAtLeast(minX)
        var x = (if (left) minX + gap else maxX - gap).coerceIn(minX, maxX)
        // Search and rail share one x. A cutout in the clear gap does not move either.
        for (pass in cutouts.indices) {
            val previous = x
            for (cutout in cutouts) {
                if (!cutout.overlaps(x, searchTop, x + touch, searchBottom) &&
                    (railHeight == 0 || !cutout.overlaps(x, railTop, x + touch, railBottom))) continue
                x = (if (left) cutout.right + gap else cutout.left - touch - gap).coerceIn(minX, maxX)
            }
            if (x == previous) break
        }
        val offscreenX = if (left) -x - touch else width - x
        return Side(x, bottom, railHeight, offscreenX)
    }

    fun sideMenuCard(
        edge: DockEdge, width: Int, height: Int, panelWidth: Int, rail: Box,
        safe: Insets, cutouts: List<Box>, bottomEdge: Int = rail.bottom
    ): SideMenuCard {
        val minX = safe.left
        val maxX = (width - safe.right - panelWidth).coerceAtLeast(minX)
        val left = (if (edge == DockEdge.LEFT) rail.left else rail.right - panelWidth).coerceIn(minX, maxX)
        var bottom = minOf(bottomEdge, height - safe.bottom)
        var top = safe.top
        for (cutout in cutouts) {
            if (cutout.overlaps(left, top, left + panelWidth, bottom)) {
                // The card can extend beyond a rail that clears the camera vertically.
                if (cutout.bottom <= rail.top) top = cutout.bottom
                else if (cutout.top >= rail.bottom) bottom = cutout.top
            }
        }
        return SideMenuCard(left, height - bottom, (bottom - top).coerceAtLeast(1))
    }

    fun sideReserve(edge: DockEdge, insets: Insets, side: Side, width: Int, touch: Int, gap: Int): Insets = when (edge) {
        DockEdge.LEFT -> insets.copy(left = maxOf(insets.left, side.x + touch + gap))
        DockEdge.RIGHT -> insets.copy(right = maxOf(insets.right, width - side.x + gap))
        DockEdge.BOTTOM -> insets
    }

    fun inwardSpace(edge: DockEdge, anchorLeft: Int, anchorRight: Int, safeLeft: Int, safeRight: Int): Int =
        if (edge == DockEdge.LEFT) safeRight - anchorRight else anchorLeft - safeLeft

    fun inwardLeft(edge: DockEdge, anchorLeft: Int, anchorRight: Int, width: Int): Int =
        if (edge == DockEdge.LEFT) anchorRight else anchorLeft - width

    fun railHidden(current: Boolean, requested: Boolean, autoHide: Boolean, blocked: Boolean): Boolean =
        if (blocked || (requested && !autoHide)) current else requested
}
