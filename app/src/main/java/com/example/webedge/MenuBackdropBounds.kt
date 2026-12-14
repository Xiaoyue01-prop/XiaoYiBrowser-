package com.example.webedge

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/** All inputs and results use physical pixels, in the settled Menu coordinate system. */
internal object MenuBackdropBounds {
    private const val BLURVIEW_SCALE = 4f

    fun padding(width: Int, height: Int, density: Float, pull: Float, damping: Float,
                corner: Float, blurRadius: Float, optics: Boolean): Pair<Int, Int> {
        // ElasticPull bounds release energy to the drag envelope, including gesture momentum.
        val rebound = if (damping < 1f) exp(-Math.PI * damping / sqrt(1.0 - damping * damping)) else 0.0
        val limit = maxOf(pull.toDouble(), pull * rebound)
        val bend = if (optics) refraction(width, height, density, corner) else 0.0
        val kernel = blurSupport(blurRadius)
        fun axis(size: Int, cross: Int): Int {
            val geometry = 1.425 * limit + .175 * limit * limit / size
            val refraction = bend * (1.0 + .35 * limit / size) * sqrt(1.0 + (limit / cross) * (limit / cross))
            return ceil(geometry + refraction + kernel + 1.0).toInt()
        }
        return axis(width, height) to axis(height, width)
    }

    fun refraction(width: Int, height: Int, density: Float, corner: Float): Double {
        val band = min(16.0 * density, .68 * min(min(width, height) * .5, maxOf(corner, density).toDouble()))
        return 1.18 * 1.45 / sqrt(1.0 + 1.45 * 1.45) * min(12.0 * density, .70 * band)
    }

    fun blurSupport(blurRadius: Float): Double =
        ceil(3.0 * (.57735 * blurRadius * BLURVIEW_SCALE + .5))
}
