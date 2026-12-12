package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

class MenuBackdropBoundsTest {
    @Test fun exampleCropsAndOpticalFallback() {
        assertEquals(111 to 111, MenuBackdropBounds.padding(840, 1200, 3f, 36f, .58f, 78f, 3.3f, true))
        assertEquals(75 to 75, MenuBackdropBounds.padding(480, 480, 2f, 24f, .58f, 52f, 2.2f, true))
        assertEquals(50.0, MenuBackdropBounds.blurSupport(7f), 0.0)
        assertTrue(MenuBackdropBounds.blurSupport(6f) > MenuBackdropBounds.blurSupport(3.3f))
    }

    @Test fun captureCoversDeformedCornersAndLensThroughRebound() {
        for ((w, h, d) in listOf(Triple(480, 480, 2f), Triple(840, 1200, 3f),
            Triple(1020, 1560, 3f), Triple(680, 1200, 2f), Triple(91, 130, 3f))) {
            val limit = 12 * d
            val opposite = -exp(-Math.PI * .58 / sqrt(1.0 - .58 * .58))
            val corner = 26 * d
            val (padX, padY) = MenuBackdropBounds.padding(w, h, d, limit, .58f, corner, 1.1f * d, true)
            val refraction = MenuBackdropBounds.refraction(w, h, d, corner)
            val blur = MenuBackdropBounds.blurSupport(1.1f * d) + 1
            for (angle in 0 until 360 step 3) {
                val theta = Math.toRadians(angle.toDouble())
                for (offset in listOf(limit.toDouble(), limit / 2.0, 0.0, limit * opposite)) {
                    val x = offset * cos(theta)
                    val y = offset * sin(theta)
                    val sx = 1 + .35 * abs(x) / w
                    val sy = 1 + .35 * abs(y) / h
                    for (ex in -1..1) for (ey in -1..1) {
                        val skewX = sx * x * ey / h
                        val skewY = sy * y * ex / w
                        for (u in listOf(-w / 2.0, w / 2.0)) for (v in listOf(-h / 2.0, h / 2.0)) {
                            val px = sx * u + skewX * v + .75 * x
                            val py = sy * v + skewY * u + .75 * y
                            assertTrue(abs(px) + hypot(sx, skewX) * refraction + blur <= w / 2.0 + padX)
                            assertTrue(abs(py) + hypot(skewY, sy) * refraction + blur <= h / 2.0 + padY)
                        }
                    }
                }
            }
        }
    }
}
