package com.example.webedge

internal object TabGroupMenuLayout {
    const val LANDSCAPE_WIDTH_DP = 236

    data class Placement(val left: Int, val width: Int, val pinY: Int, val above: Boolean, val height: Int)

    fun landscape(preferredWidth: Int, anchor: DockLayout.Box, available: DockLayout.Box,
                  minBelow: Int, preferredHeight: Int): Placement {
        val width = minOf(preferredWidth, (available.right - available.left).coerceAtLeast(1))
        val left = (anchor.right - width).coerceIn(available.left,
            (available.right - width).coerceAtLeast(available.left))
        val belowY = anchor.top.coerceIn(available.top, available.bottom.coerceAtLeast(available.top))
        val aboveY = anchor.bottom.coerceIn(available.top, available.bottom.coerceAtLeast(available.top))
        val below = available.bottom - belowY
        val above = aboveY - available.top
        val upward = below < minBelow && above > below
        val height = minOf(preferredHeight, if (upward) above else below).coerceAtLeast(1)
        return Placement(left, width, if (upward) aboveY else belowY, upward, height)
    }
}
