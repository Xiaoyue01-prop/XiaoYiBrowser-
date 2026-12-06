package com.example.webedge

import kotlin.math.abs
import kotlin.math.hypot

internal object LiquidGeometry {
    data class Offset(val x: Float, val y: Float)

    data class Contour(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val radius: Float,
    )

    data class Frame(val contour: Contour, val x: Float, val y: Float)

    fun inwardOffset(
        x: Float,
        y: Float,
        centerX: Float,
        centerY: Float,
        limit: Float,
        fraction: Float,
        deadZone: Float,
    ): Offset {
        val dx = centerX - x
        val dy = centerY - y
        val distance = hypot(dx, dy)
        if (distance <= deadZone.coerceAtLeast(0f)) return Offset(0f, 0f)
        val length = minOf(distance * fraction.coerceIn(0f, 1f), abs(limit))
        return Offset(dx / distance * length, dy / distance * length)
    }

    /**
     * Local contour is centred on an unscaled sampling surface. Translation carries it outside its
     * resting bounds.
     */
    fun frame(
        width: Float,
        height: Float,
        sourceWidth: Float,
        sourceHeight: Float,
        sourceX: Float,
        sourceY: Float,
        offset: Offset,
        pop: Float,
        progress: Float,
        growth: Float,
        radius: Float,
        capsule: Boolean,
        originRadius: Float = minOf(sourceWidth, sourceHeight) / 2,
    ): Frame {
        val p = progress.coerceIn(0f, 1.06f)
        val q = pop.coerceIn(0f, 1.12f)
        val size = 1f + (growth - 1f) * q
        val w = (width * p + sourceWidth * size * (1f - p)).coerceIn(1f, width)
        val h = (height * p + sourceHeight * size * (1f - p)).coerceIn(1f, height)
        val half = minOf(w, h) * .5f
        val fraction =
            if (minOf(sourceWidth, sourceHeight) > 0f)
                (2f * originRadius / minOf(sourceWidth, sourceHeight)).coerceIn(0f, 1f)
            else 1f
        val round = half * (fraction + (1f - fraction) * p.coerceAtMost(1f))
        val r =
            if (capsule) round else round + (radius.coerceIn(0f, half) - round) * p.coerceAtMost(1f)
        val left = (width - w) * .5f
        val top = (height - h) * .5f
        return Frame(
            Contour(left, top, left + w, top + h, r),
            (sourceX + offset.x * q) * (1f - p),
            (sourceY + offset.y * q) * (1f - p),
        )
    }
}
