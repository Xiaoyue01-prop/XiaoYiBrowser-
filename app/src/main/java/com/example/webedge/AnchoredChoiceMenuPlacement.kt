package com.example.webedge

internal object AnchoredChoiceMenuPlacement {
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

    fun place(
        density: Float,
        viewport: Bounds,
        anchor: Bounds,
        surfaceTop: Int,
        labelWidth: Int,
        rowCount: Int
    ): Bounds? {
        fun dp(n: Int) = (n * density + .5f).toInt()
        val top = maxOf(viewport.top, surfaceTop)
        val availableWidth = viewport.right - viewport.left
        val availableHeight = viewport.bottom - top
        if (availableWidth < dp(100)) return null

        // Cap at 30% of the usable window and keep the menu inside the visible surface.
        val cap = minOf(((viewport.bottom - viewport.top) * .30f).toInt(), availableHeight)
        if (cap < dp(60)) return null

        val width = minOf(dp(280), availableWidth, maxOf(dp(224), labelWidth + dp(56)))
        val height = minOf(cap, dp(12) + rowCount * dp(48))
        val x = (anchor.right - width).coerceIn(viewport.left, viewport.right - width)
        val below = anchor.bottom + dp(6)
        val above = anchor.top - height - dp(6)
        val desiredY = if (below + height <= viewport.bottom ||
            (above < top && viewport.bottom - below >= anchor.top - top)) below else above
        val y = desiredY.coerceIn(top, viewport.bottom - height)
        return Bounds(x, y, x + width, y + height)
    }
}
