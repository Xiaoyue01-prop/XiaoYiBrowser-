package com.example.webedge

/** Physical edges, independent of locale direction. Back always faces the outside edge. */
internal object ReaderReachPlacement {
    data class Position(val back: Float, val pill: Float)

    fun at(side: GripSide, width: Int, backWidth: Int, pillWidth: Int, gap: Int): Position {
        val fittedGap = gap.coerceIn(0, (width - backWidth - pillWidth).coerceAtLeast(0))
        return if (side == GripSide.LEFT) Position(0f, (backWidth + fittedGap).toFloat())
        else Position((width - backWidth).coerceAtLeast(0).toFloat(),
            (width - backWidth - fittedGap - pillWidth).coerceAtLeast(0).toFloat())
    }

    fun absorbedBack(pillX: Float, backWidth: Int, pillWidth: Int): Float =
        pillX + (pillWidth - backWidth) * .5f
}
