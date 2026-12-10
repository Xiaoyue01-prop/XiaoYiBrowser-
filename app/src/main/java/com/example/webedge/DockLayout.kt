package com.example.webedge

enum class DockEdge {
    BOTTOM, LEFT, RIGHT;

    val isSide: Boolean get() = this != BOTTOM
}

internal enum class LandscapeDockPreference(val label: String) {
    LEFT("Trái"), RIGHT("Phải"), AUTO("Tự động");

    companion object {
        fun fromStored(value: String?): LandscapeDockPreference =
            entries.firstOrNull { it.name == value } ?: RIGHT
    }
}

internal object DockLayout {
    const val TOUCH_DP = 48
    const val SIDE_GAP_DP = 10
    const val RAIL_GAP_DP = 8

    data class Side(val x: Int, val bottom: Int, val railHeight: Int, val offscreenX: Int)

    data class Insets(val left: Int, val top: Int, val right: Int, val bottom: Int)
    data class Margins(val left: Int, val right: Int, val bottom: Int)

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
        rows: Int
    ): Side {
        val left = edge == DockEdge.LEFT
        val bottom = bottom(height, insets, imeBottom, touch, 0, gap).bottom
        val x = (if (left) insets.left + gap else width - insets.right - gap - touch)
            .coerceIn(0, (width - touch).coerceAtLeast(0))
        val railHeight = (height - insets.top - gap - bottom - touch - railGap).coerceIn(0, rows * touch)
        val offscreenX = if (left) -x - touch else width - x
        return Side(x, bottom, railHeight, offscreenX)
    }

    fun sideReserve(edge: DockEdge, insets: Insets, touch: Int, gap: Int): Insets = when (edge) {
        DockEdge.LEFT -> insets.copy(left = insets.left + touch + 2 * gap)
        DockEdge.RIGHT -> insets.copy(right = insets.right + touch + 2 * gap)
        DockEdge.BOTTOM -> insets
    }

    fun inwardSpace(edge: DockEdge, anchorLeft: Int, anchorRight: Int, safeLeft: Int, safeRight: Int): Int =
        if (edge == DockEdge.LEFT) safeRight - anchorRight else anchorLeft - safeLeft

    fun inwardLeft(edge: DockEdge, anchorLeft: Int, anchorRight: Int, width: Int): Int =
        if (edge == DockEdge.LEFT) anchorRight else anchorLeft - width

    fun railHidden(current: Boolean, requested: Boolean, autoHide: Boolean, blocked: Boolean): Boolean =
        if (blocked || (requested && !autoHide)) current else requested
}
