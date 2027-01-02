package com.example.webedge

import kotlin.math.cos
import kotlin.math.sin

internal object OrbFanLayout {
    data class Offset(val x: Float, val y: Float)

    fun offsets(edge: DockEdge, radius: Float, originX: Float, originY: Float,
                safe: DockLayout.Box, clearance: Float, count: Int = 3): List<Offset> {
        val angles = if (count >= 4) listOf(-96.0, -64.0, -32.0, 0.0) else listOf(-90.0, -45.0, 0.0)
        val effectiveRadius = if (count >= 4) radius * 1.15f else radius
        val fan = angles.map { angle ->
            val radians = Math.toRadians(angle + if (edge.isSide) 45.0 else 0.0)
            val direction = if (edge == DockEdge.RIGHT) -1 else 1
            Offset(direction * effectiveRadius * cos(radians).toFloat(), effectiveRadius * sin(radians).toFloat())
        }
        if (!edge.isSide) return fan
        // Move the whole fan only when necessary. The radius and spacing within it stay intact.
        val dx = fit(originX + fan.minOf { it.x } - clearance,
            originX + fan.maxOf { it.x } + clearance, safe.left, safe.right)
        val dy = fit(originY + fan.minOf { it.y } - clearance,
            originY + fan.maxOf { it.y } + clearance, safe.top, safe.bottom)
        return fan.map { Offset(it.x + dx, it.y + dy) }
    }

    private fun fit(min: Float, max: Float, start: Int, end: Int): Float {
        val low = start - min
        val high = end - max
        return if (low <= high) 0f.coerceIn(low, high) else (low + high) * .5f
    }
}
