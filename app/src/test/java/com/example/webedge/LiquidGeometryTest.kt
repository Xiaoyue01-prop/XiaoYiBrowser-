package com.example.webedge

import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test

class LiquidGeometryTest {
    @Test
    fun popPointsInwardAndIsBoundedAcrossViewports() {
        for ((w, h) in listOf(360 to 800, 800 to 360, 1200 to 1600, 1600 to 1200)) {
            for (x in 0..w step 13) for (y in 0..h step 19) {
                val dx = w * .5f - x
                val dy = h * .5f - y
                val v =
                    LiquidGeometry.inwardOffset(
                        x.toFloat(),
                        y.toFloat(),
                        w * .5f,
                        h * .5f,
                        36f,
                        .3f,
                        4f,
                    )
                assertTrue(dx * v.x + dy * v.y >= 0f)
                assertEquals(0f, dx * v.y - dy * v.x, .005f)
                assertTrue(hypot(v.x, v.y) <= minOf(36f, hypot(dx, dy) * .3f) + .001f)
            }
        }
        assertEquals(
            LiquidGeometry.Offset(0f, 0f),
            LiquidGeometry.inwardOffset(2f, 2f, 3f, 3f, 32f, .3f, 4f),
        )
    }

    private fun frame(p: Float, q: Float, capsule: Boolean = false) =
        LiquidGeometry.frame(
            300f,
            160f,
            42f,
            42f,
            200f,
            -260f,
            LiquidGeometry.Offset(-32f, 36f),
            q,
            p,
            1.4f,
            22f,
            capsule,
        )

    @Test
    fun sourceCanTravelOutsideRestingMenuAndSettlesExactly() {
        val source = frame(0f, 0f)
        assertEquals(200f, source.x, 0f)
        assertEquals(-260f, source.y, 0f)
        assertEquals(21f, source.contour.radius, 0f)
        assertEquals(42f, source.contour.right - source.contour.left, 0f)
        assertEquals(168f, frame(0f, 1f).x, 0f)
        for (q in listOf(0f, .3f, 1f, 1.12f)) {
            val settled = frame(1f, q)
            assertEquals(0f, settled.x, .001f)
            assertEquals(0f, settled.y, .001f)
            assertEquals(LiquidGeometry.Contour(0f, 0f, 300f, 160f, 22f), settled.contour)
        }
    }

    @Test
    fun contourIsContinuousAndReverseRetracesOpening() {
        val forward = (0..100).map { frame(it / 100f, .75f) }
        for (i in 100 downTo 1) {
            val f = frame(i / 100f, .75f)
            assertEquals(forward[i], f)
            val c = f.contour
            val half = minOf(c.right - c.left, c.bottom - c.top) / 2
            assertTrue(c.radius in 0f..half + .001f)
            assertEquals(half, frame(i / 100f, .75f, true).contour.radius, .001f)
            assertTrue(kotlin.math.abs(c.left - forward[i - 1].contour.left) < 2f)
        }
    }

    @Test
    fun interruptionReplacesCompletionAndCleanupRunsOnce() {
        val gate = MotionCompletion()
        var completed = 0
        val opening = gate.start { fail("interrupted opening") }
        gate.arrived(opening)
        val closing = gate.start { completed++ }
        gate.arrived(opening)
        gate.arrived(closing)
        assertEquals(0, completed)
        gate.arrived(closing)
        gate.arrived(closing)
        assertEquals(1, completed)
        val abandoned = gate.start { fail("detached session") }
        gate.cancel()
        gate.arrived(abandoned)
        gate.arrived(abandoned)
    }
}
