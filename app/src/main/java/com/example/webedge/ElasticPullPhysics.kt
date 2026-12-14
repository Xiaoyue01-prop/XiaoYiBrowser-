package com.example.webedge

import kotlin.math.hypot
import kotlin.math.sqrt

/** Converts physical finger px/s into the velocity of the compressed glass offset. */
internal object ElasticPullPhysics {
    data class Vector(val x: Float, val y: Float)

    fun releaseVelocity(dx: Float, dy: Float, slop: Float, rubber: Float,
                        limit: Float, offsetX: Float, offsetY: Float,
                        vx: Float, vy: Float, stiffness: Float): Vector {
        val distance = hypot(dx, dy)
        if (distance <= slop || distance < 1f || limit <= 0f || stiffness <= 0f ||
            !vx.isFinite() || !vy.isFinite()) return Vector(0f, 0f)

        // Differentiate the existing rubber-band curve in the radial and tangential directions.
        val ux = dx / distance
        val uy = dy / distance
        val pull = (distance - slop) * rubber
        val compression = limit / (limit + pull)
        val radialGain = rubber * compression * compression
        val tangentGain = compression * pull / distance
        val radialSpeed = vx * ux + vy * uy
        val x = ux * radialSpeed * radialGain + (vx - ux * radialSpeed) * tangentGain
        val y = uy * radialSpeed * radialGain + (vy - uy * radialSpeed) * tangentGain

        // For equal X/Y springs E = (|v|² + k|offset|²)/2 only decreases.
        // Keep that energy inside the existing drag/capture radius, even on a fast fling.
        val remaining = (limit * limit - offsetX * offsetX - offsetY * offsetY).coerceAtLeast(0f)
        val maxSpeed = sqrt(stiffness * remaining) * .98f
        val speed = hypot(x, y)
        val gain = if (speed > maxSpeed && speed > 0f) maxSpeed / speed else 1f
        return Vector(x * gain, y * gain)
    }
}
