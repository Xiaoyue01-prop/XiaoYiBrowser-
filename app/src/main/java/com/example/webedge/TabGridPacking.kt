package com.example.webedge

/** Greedy two-column staggered packing, preserving the order and height of surviving cards. */
internal object TabGridPacking {
    fun columns(heights: List<Int>): List<Int> {
        val totals = LongArray(2)
        return heights.map { height ->
            val side = if (totals[0] <= totals[1]) 0 else 1
            totals[side] += height.toLong()
            side
        }
    }
}
