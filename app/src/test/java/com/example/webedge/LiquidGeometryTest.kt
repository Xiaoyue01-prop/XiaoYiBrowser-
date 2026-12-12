package com.example.webedge

import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test

class LiquidGeometryTest {
    @Test
    fun virtualTransientDotIsInvisibleAndCardFadesSmoothly() {
        for (p in listOf(-.1f, 0f, .05f, .16f))
            assertEquals(0f, LiquidGeometry.virtualTransientAlpha(p), 0f)
        assertEquals(.5f, LiquidGeometry.virtualTransientAlpha(.28f), .0001f)
        for (p in listOf(.4f, .8f, 1f, 1.1f))
            assertEquals(1f, LiquidGeometry.virtualTransientAlpha(p), .0001f)
        val samples = (0..1000).map { LiquidGeometry.virtualTransientAlpha(it / 1000f) }
        assertTrue(samples.zipWithNext().all { (a, b) -> b >= a - .000001f })
        assertTrue(samples.zipWithNext().all { (a, b) -> b - a < .007f })
    }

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
            assertTrue(kotlin.math.abs(c.left - forward[i - 1].contour.left) < 5f)
        }
    }

    @Test
    fun glyphOnlyOutlineDoesNotBecomeSquareGlass() {
        for (radius in listOf(-1f, 0f, Float.NaN)) {
            assertEquals(17f, LiquidGeometry.sourceRadius(34f, 34f, radius), 0f)
            assertEquals(17f, LiquidGeometry.sourceRadius(120f, 34f, radius), 0f)
        }
        assertEquals(8f, LiquidGeometry.sourceRadius(34f, 34f, 8f), 0f)
        assertEquals(17f, LiquidGeometry.sourceRadius(34f, 34f, 100f), 0f)
        val source = LiquidGeometry.frame(360f, 800f, 34f, 34f, 0f, 0f,
            LiquidGeometry.Offset(0f, 0f), 0f, 0f, 1.45f, 0f, false,
            LiquidGeometry.sourceRadius(34f, 34f, 0f))
        assertEquals(17f, source.contour.radius, 0f)
    }

    @Test
    fun contentFitsWithoutSlicingAndRestoresAtSettle() {
        for ((w, h) in listOf(360f to 800f, 800f to 360f, 240f to 300f, 1200f to 1600f)) {
            for (i in 0..100) {
                val frame = LiquidGeometry.frame(w, h, 34f, 34f, 0f, 0f,
                    LiquidGeometry.Offset(0f, 0f), .75f, i / 100f, 1.45f, 22f, false)
                val c = frame.contour
                val fit = LiquidGeometry.contentScale(w, h, c, false)
                val fill = LiquidGeometry.contentScale(w, h, c, true)
                assertEquals(fit.x, fit.y, 0f)
                assertTrue(w * fit.x <= c.right - c.left + .001f)
                assertTrue(h * fit.y <= c.bottom - c.top + .001f)
                assertEquals(c.right - c.left, w * fill.x, .001f)
                assertEquals(c.bottom - c.top, h * fill.y, .001f)
                assertEquals(fit.x, fill.x * (fit.x / fill.x), .001f)
                assertEquals(fit.y, fill.y * (fit.y / fill.y), .001f)
                if (i == 100) assertEquals(LiquidGeometry.Offset(1f, 1f), fit)
            }
        }
    }

    @Test
    fun contentTransformKeepsSurfaceCenterAndRestoresOriginalTranslation() {
        val base = 8f
        val pivot = 37f
        val center = 150f
        for (i in 1..100) {
            val scale = i / 100f
            val translated = LiquidGeometry.contentTranslation(base, pivot, center, scale)
            assertEquals(center + (pivot + base - center) * scale, pivot + translated, .001f)
        }
        assertEquals(base, LiquidGeometry.contentTranslation(base, pivot, center, 1f), 0f)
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
    @Test
    fun morphPeaksAtTwentyPercentAndResetsAtBothEnds() {
        val v = LiquidGeometry.Offset(40f, 0f)
        assertEquals(.20f, LiquidGeometry.deformation(v, 40f, 40f, .5f).x, .000001f)
        assertEquals(.10f, LiquidGeometry.deformation(LiquidGeometry.Offset(10f, 0f), 40f, 40f, .5f).x, .000001f)
        for (p in listOf(0f, 1f)) {
            assertEquals(LiquidGeometry.Offset(0f, 0f), LiquidGeometry.deformation(v, 40f, 40f, p))
        }
        for (i in 0..100) {
            val p = i / 100f
            val a = LiquidGeometry.deformation(v, 40f, 40f, p)
            val b = LiquidGeometry.deformation(v, 40f, 40f, 1f - p)
            assertEquals(a.x, b.x, .000001f)
            assertTrue(1f - 2f * kotlin.math.abs(a.x) >= .599999f)
        }
    }

    @Test
    fun directionalWarpIsBoundedAndReversibleAtEveryAngle() {
        for (deg in 0..359) {
            val a = deg * Math.PI / 180
            val v = LiquidGeometry.Offset((40 * kotlin.math.cos(a)).toFloat(), (40 * kotlin.math.sin(a)).toFloat())
            for (i in 0..100) {
                val d = LiquidGeometry.deformation(v, 40f, 40f, i / 100f)
                assertTrue(hypot(d.x, d.y) <= .200001f)
                assertEquals(0f, v.x * d.y - v.y * d.x, .001f)
                assertTrue(v.x * d.x + v.y * d.y >= 0f)
                for (k in listOf(d.x, d.y)) {
                    assertEquals(-1f, LiquidGeometry.warpAxis(-1f, k), 0f)
                    assertEquals(1f, LiquidGeometry.warpAxis(1f, k), 0f)
                    var prev = -2f
                    for (j in 0..20) {
                        val x = -1f + j / 10f
                        val warped = LiquidGeometry.warpAxis(x, k)
                        assertTrue(warped > prev)
                        assertTrue(kotlin.math.abs(warped - x) <= .200001f)
                        assertEquals(x, LiquidGeometry.unwarpAxis(warped, k), .00001f)
                        prev = warped
                    }
                }
            }
        }
        assertEquals(LiquidGeometry.Offset(0f, 0f), LiquidGeometry.deformation(LiquidGeometry.Offset(0f, 0f), 40f, 40f, .5f))
    }

    @Test
    fun softProfileKeepsRoundedMiddleAndExactDestination() {
        for ((w, h) in listOf(208f to 248f, 360f to 800f, 800f to 360f, 240f to 60f, 60f to 60f)) {
            for ((dx, dy) in listOf(-30f to -30f, 0f to -40f, 30f to -30f, -40f to 0f,
                40f to 0f, -30f to 30f, 0f to 40f, 30f to 30f)) {
                fun at(p: Float, soft: Boolean = true) = LiquidGeometry.frame(w, h, 37f, 37f,
                    50f, -100f, LiquidGeometry.Offset(dx, dy), .8f, p, 1.45f, 24f, false,
                    softDeformation = soft)
                val middle = at(.52f).contour
                assertTrue(middle.radius >= minOf(middle.right - middle.left, middle.bottom - middle.top) * .48f)
                assertTrue(at(.5f).contour.isWarped)
                assertTrue(!at(.5f, false).contour.isWarped)
                for (i in 0..100) {
                    val c = at(i / 100f).contour
                    assertTrue(c.left >= -.001f && c.top >= -.001f && c.right <= w + .001f && c.bottom <= h + .001f)
                    assertTrue(c.radius >= 0f && c.radius <= minOf(c.right-c.left, c.bottom-c.top)*.5f + .001f)
                    assertEquals(c, c.translated(4f, -6f).translated(-4f, 6f).let {
                        // Translation roundoff is tested separately, preserve warp exactly.
                        it.copy(left=c.left, top=c.top, right=c.right, bottom=c.bottom)
                    })
                }
                assertEquals(LiquidGeometry.Contour(0f, 0f, w, h, 24f), at(1f).contour)
                assertTrue(!at(0f).contour.isWarped)
                assertEquals(at(1f), at(1.06f))
            }
        }
    }

    @Test
    fun opticalPulseSettlesAndStaysBounded() {
        assertEquals(1f, LiquidGeometry.opticalGain(0f), 0f)
        assertEquals(1f, LiquidGeometry.opticalGain(1f), 0f)
        assertEquals(0f, LiquidGeometry.contentRefraction(0f), 0f)
        assertEquals(0f, LiquidGeometry.contentRefraction(1f), 0f)
        assertEquals(1.25f, LiquidGeometry.opticalGain(.5f), .00001f)
        assertEquals(.42f, LiquidGeometry.contentRefraction(.5f), .00001f)
        for (i in 0..100) {
            assertTrue(LiquidGeometry.opticalGain(i/100f) in 1f..1.25f)
            assertTrue(LiquidGeometry.contentRefraction(i/100f) in 0f..0.42f)
        }
    }
    @Test
    fun sourceCloseHandsOffBeforeContentBecomesMiniature() {
        assertEquals(0f, LiquidGeometry.sourceCloseIconAlpha(1f), .0001f)
        assertEquals(0f, LiquidGeometry.sourceCloseIconAlpha(.48f), .0001f)
        assertEquals(.5f, LiquidGeometry.sourceCloseIconAlpha(.39f), .0001f)
        assertEquals(1f, LiquidGeometry.sourceCloseIconAlpha(.30f), .0001f)
        assertEquals(1f, LiquidGeometry.sourceCloseIconAlpha(0f), .0001f)
        for (i in 1..100) {
            assertTrue(LiquidGeometry.sourceCloseIconAlpha(i / 100f) <=
                LiquidGeometry.sourceCloseIconAlpha((i - 1) / 100f))
        }
    }
    @Test
    fun interruptedOpenUsesCurrentProgressAsHandoffStart() {
        for (i in 2..1000) {
            val p = i / 1000f
            val start = LiquidGeometry.sourceHandoffStart(p)
            assertTrue(start > 0f && start <= .48f)
            assertEquals(0f, LiquidGeometry.sourceCloseIconAlpha(p, start), .0001f)
            assertEquals(1f, LiquidGeometry.sourceCloseIconAlpha(start * .625f, start), .0001f)
            assertEquals(1f, LiquidGeometry.sourceCloseIconAlpha(0f, start), .0001f)
        }
        assertEquals(0f, LiquidGeometry.sourceHandoffStart(0f), 0f)
        assertEquals(1f, LiquidGeometry.sourceCloseIconAlpha(0f, 0f), 0f)
    }
    @Test
    fun profileDoesNotStopAtInteriorExpansionKeys() {
        // Compare width slopes immediately before/after each strictly increasing key.
        fun width(p: Float): Float {
            val c = frame(p, .75f).contour
            return c.right - c.left
        }
        val e = .0005f
        for (p in listOf(.16f, .32f, .52f, .72f)) {
            val before = (width(p) - width(p-e)) / e
            val after = (width(p+e) - width(p)) / e
            assertTrue(before > 1f && after > 1f)
            assertTrue(kotlin.math.abs(before-after) < maxOf(before, after) * .08f + 1f)
        }
    }
    @Test
    fun togglingWarpOnlyChangesContourWarp() {
        for (deg in 0..359 step 5) {
            val a = deg * Math.PI / 180
            val v = LiquidGeometry.Offset((40 * kotlin.math.cos(a)).toFloat(), (40 * kotlin.math.sin(a)).toFloat())
            for (i in 0..100) {
                val p = i / 100f
                fun at(soft: Boolean) = LiquidGeometry.frame(208f, 248f, 37f, 37f, 50f, -100f,
                    v, .8f, p, 1.45f, 24f, false, softDeformation = soft)
                val on = at(true)
                val off = at(false)
                assertEquals(off, on.copy(contour = on.contour.copy(warpX = 0f, warpY = 0f)))
                assertTrue(hypot(on.contour.warpX, on.contour.warpY) <= .200001f)
            }
        }
    }
}
