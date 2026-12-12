package com.example.webedge

internal object AnchoredChoiceMenuPlacement {
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

    fun place(
        density: Float,
        viewport: Bounds,
        anchor: Bounds,
        surfaceTop: Int,
        labelWidth: Int,
        rowCount: Int,
        edge: DockEdge = DockEdge.BOTTOM
    ): Bounds? {
        fun dp(n: Int) = (n * density + .5f).toInt()
        val top = maxOf(viewport.top, surfaceTop)
        val sideGap = dp(6)
        val availableWidth = if (edge.isSide) {
            DockLayout.inwardSpace(edge, anchor.left, anchor.right, viewport.left, viewport.right) - sideGap
        } else viewport.right - viewport.left
        val availableHeight = viewport.bottom - top
        if (availableWidth < dp(100)) return null

        // Use more of a short window so landscape and the IME can still show several rows.
        val windowHeight = viewport.bottom - viewport.top
        val fraction = if (windowHeight < dp(420)) .60f else .30f
        val cap = minOf((windowHeight * fraction).toInt(), availableHeight)
        if (cap < dp(60)) return null

        val width = minOf(dp(280), availableWidth, maxOf(dp(224), labelWidth + dp(56)))
        val height = minOf(cap, dp(12) + rowCount * dp(48))
        if (edge.isSide) {
            val x = DockLayout.inwardLeft(edge, anchor.left - sideGap, anchor.right + sideGap, width)
            val y = ((anchor.top + anchor.bottom - height) / 2).coerceIn(top, viewport.bottom - height)
            return Bounds(x, y, x + width, y + height)
        }
        val x = (anchor.right - width).coerceIn(viewport.left, viewport.right - width)
        val below = anchor.bottom + dp(6)
        val above = anchor.top - height - dp(6)
        val desiredY = if (below + height <= viewport.bottom ||
            (above < top && viewport.bottom - below >= anchor.top - top)) below else above
        val y = desiredY.coerceIn(top, viewport.bottom - height)
        return Bounds(x, y, x + width, y + height)
    }
}
