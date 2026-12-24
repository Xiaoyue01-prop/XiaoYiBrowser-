package com.example.webedge

/** Greedy staggered packing, preserving the order and height of surviving cards. */
internal object TabGridPacking {
    fun columnCount(availableWidthDp: Int, landscape: Boolean): Int =
        if (landscape) (availableWidthDp / 160).coerceIn(2, 4) else 2

    fun columns(heights: List<Int>, columnCount: Int = 2): List<Int> {
        val packing = Packing(columnCount)
        return heights.map(packing::add)
    }

    /** Repack the live grid in one pass without allocating a boxed list per stage. */
    class Packing(columnCount: Int) {
        private val totals = LongArray(columnCount)

        fun add(height: Int): Int {
            var column = 0
            for (i in 1 until totals.size) {
                if (totals[i] < totals[column]) column = i
            }
            totals[column] += height.toLong()
            return column
        }
    }
}
