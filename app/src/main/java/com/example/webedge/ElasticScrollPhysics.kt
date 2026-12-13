package com.example.webedge

import kotlin.math.abs
import kotlin.math.roundToInt

/** Signed finger travel outside the native range. Positive at the top. */
internal class ElasticScrollPhysics {
    private var travel = 0
    var offset = 0f
        private set

    // Pay back the uncompressed travel before scrolling away from an edge.
    fun drag(y: Int, delta: Int, range: Int, limit: Float): Int {
        if (range <= 0 || limit <= 0f) {
            reset()
            return delta
        }
        val desired = y + delta - travel
        val target = desired.coerceIn(0, range)
        travel = target - desired
        val pull = travel * RESISTANCE
        offset = limit * pull / (limit + abs(pull))
        return target - y
    }

    fun resume(translation: Float, limit: Float) {
        offset = translation
        travel = (translation / RESISTANCE * limit /
            (limit - abs(translation)).coerceAtLeast(1f)).roundToInt()
    }

    fun reset() {
        travel = 0
        offset = 0f
    }

    companion object {
        private const val RESISTANCE = 0.55f

        fun horizontal(dx: Float, dy: Float, slop: Int) =
            abs(dx) > slop && abs(dx) > abs(dy)

        // Use the last native frame, not the initial fling velocity, at impact.
        fun impact(delta: Int, elapsedMs: Long, limit: Float): Float {
            val speed = -delta * 1000f / elapsedMs.coerceIn(4L, 64L)
            return (speed * RESISTANCE).coerceIn(-limit * 24f, limit * 24f)
        }
    }
}
