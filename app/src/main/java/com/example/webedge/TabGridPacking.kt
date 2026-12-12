package com.example.webedge

/** Greedy staggered packing, preserving the order and height of surviving cards. */
internal object TabGridPacking {
    fun columnCount(availableWidthDp: Int, landscape: Boolean): Int =
        if (landscape) (availableWidthDp / 160).coerceIn(2, 4) else 2

    fun columns(heights: List<Int>, columnCount: Int = 2): List<Int> {
        val totals = LongArray(columnCount)
        return heights.map { height ->
            var column = 0
            for (i in 1 until totals.size) {
                if (totals[i] < totals[column]) column = i
            }
            totals[column] += height.toLong()
            column
        }
    }
}
