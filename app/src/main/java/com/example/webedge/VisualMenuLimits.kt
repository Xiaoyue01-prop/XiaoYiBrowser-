package com.example.webedge

/** Pure layout arithmetic; a hidden QR row is not included in the measured row list. */
internal object VisualMenuLimits {
    const val MAX_ROWS = 6
    fun viewportHeight(rowHeights: List<Int>, padding: Int, divider: Int): Int {
        val shown = rowHeights.take(MAX_ROWS)
        return padding + shown.sum() + (shown.size - 1).coerceAtLeast(0) * divider
    }
}
