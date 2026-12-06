package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class DropletMotionGeometryTest {
    private fun frame(q: Float, p: Float, w: Float = 360f, h: Float = 64f) =
        DropletMotionGeometry.frame(q, p, w, h, 28f, 1.45f)
    private fun offset(x: Float, y: Float, cap: Float = 36f) =
        DropletMotionGeometry.inwardOffset(x, y, 180f, 400f, cap, .30f, 4f)

    @Test fun directionFollowsWindowCenterNotLegacySign() {
        assertEquals(36f, offset(180f, 40f).y, .001f)
        assertEquals(-36f, offset(180f, 760f).y, .001f)
        assertEquals(36f, offset(180f, 40f, -36f).y, .001f)
        assertEquals(36f, offset(20f, 400f).x, .001f)
        assertEquals(-36f, offset(340f, 400f).x, .001f)
    }
    @Test fun centeredDialogPopsInPlace() {
        for ((x,y) in listOf(180f to 400f, 182f to 402f, 178f to 399f)) {
            val o = offset(x,y)
            assertEquals(0f, o.x, .001f)
            assertEquals(0f, o.y, .001f)
        }
    }
    @Test fun inwardVectorIsBoundedAndPointsToCenter() {
        for (x in 0..360 step 20) for (y in 0..800 step 20) {
            val o = offset(x.toFloat(), y.toFloat())
            val dx = 180f - x; val dy = 400f - y
            assertTrue(o.x * dx + o.y * dy >= 0f)
            assertTrue(hypot(o.x,o.y) <= minOf(36f, .30f * hypot(dx,dy)) + .001f)
            assertEquals(0f, o.x * dy - o.y * dx, .005f)
        }
    }
    @Test fun startsAtRestingCenterAsRoundSeed() {
        val f = frame(0f, 0f)
        assertEquals(28f, f.scaleX * 360f, .001f)
        assertEquals(28f, f.scaleY * 64f, .001f)
        assertEquals(0f, f.travel, .001f)
        assertEquals(0f, f.contentAlpha, .001f)
    }
    @Test fun inwardPopBeforeMorph() {
        val f = frame(.85f, 0f)
        assertEquals(f.scaleX * 360f, f.scaleY * 64f, .001f)
        assertTrue(f.scaleX * 360f > 28f)
        assertEquals(.85f, f.travel, .001f)
        assertEquals(0f, f.contentAlpha, .001f)
        assertEquals(1f, f.shellAlpha, .001f)
    }
    @Test fun overlapsPopAndExpansion() {
        val f = frame(.95f, .50f)
        assertTrue(f.scaleX * 360f > f.scaleY * 64f)
        assertTrue(f.travel > 0f && f.travel < .95f)
        assertTrue(f.contentAlpha in .01f.. .99f)
        assertEquals(1f, frame(1f,.85f).contentAlpha, .001f)
    }
    @Test fun settlesExactlyRegardlessOfPop() {
        for(q in listOf(0f,.5f,1f,1.1f)) {
            val f = frame(q, 1f)
            assertEquals(1f, f.scaleX, .001f)
            assertEquals(1f, f.scaleY, .001f)
            assertEquals(0f, f.travel, .001f)
            assertEquals(1f, f.contentAlpha, .001f)
            assertEquals(1f, f.shellAlpha, .001f)
        }
    }
    @Test fun reverseHopShrinksAndFades() {
        val large = frame(1f,.4f)
        val small = frame(.5f,0f)
        val end = frame(0f,0f)
        assertTrue(large.scaleX > small.scaleX && small.scaleX > end.scaleX)
        assertTrue(large.travel > small.travel && small.travel > end.travel)
        assertEquals(0f,end.shellAlpha,.001f)
    }
    @Test fun sharedContentAppearsEarlyAndStaysBounded() {
        assertEquals(0f, frame(1f, .38f).contentAlpha, .001f)
        assertTrue(frame(1f, .50f).contentAlpha > 0f)
        assertEquals(1f, frame(1f, .84f).contentAlpha, .001f)
    }
    @Test fun shortToastAndTallDialogUseTheSameContour() {
        for ((w,h) in listOf(360f to 36f, 300f to 600f, 900f to 120f)) {
            for (p in 0..100) {
                val progress = p / 100f
                val f = frame(1f, progress, w, h)
                val c = DropletMotionGeometry.contour(f, w, h, progress,
                    DropletMotionGeometry.Offset(0f, 56f), 26f)
                assertTrue(c.left >= 0f && c.top >= 0f && c.right <= w + .001f && c.bottom <= h + .001f)
                assertTrue(c.radius <= minOf(c.right - c.left, c.bottom - c.top) / 2f + .001f)
                if (p == 100) assertEquals(minOf(26f, w / 2f, h / 2f), c.radius, .001f)
            }
        }
    }
    @Test fun sharedContourStaysWithinCardAndFinishesAtExactBounds() {
        for (w in listOf(180f, 360f, 900f)) for (h in listOf(64f, 116f, 180f)) {
            for (q in 0..110 step 5) for (i in -10..120) {
                val p = i / 100f
                val f = DropletMotionGeometry.frame(q / 100f, p, w, h, 28f, 1.45f)
                val c = DropletMotionGeometry.contour(f, w, h, p,
                    DropletMotionGeometry.Offset(40f, 40f), 22f)
                assertTrue(c.left >= -.001f && c.top >= -.001f)
                assertTrue(c.right <= w + .001f && c.bottom <= h + .001f)
                assertTrue(c.radius in 0f..minOf(c.right - c.left, c.bottom - c.top) / 2f + .001f)
                if (i == 100) {
                    assertEquals(0f, c.left, .001f); assertEquals(0f, c.top, .001f)
                    assertEquals(w, c.right, .001f); assertEquals(h, c.bottom, .001f)
                    assertEquals(22f, c.radius, .001f)
                }
            }
        }
    }
    @Test fun boundedOvershootAndOpacity() {
        for (w in listOf(150f, 300f, 450f)) for (h in listOf(36f, 64f, 240f)) {
            for (q in -10..120 step 5) for (i in -10..130) {
                val f = frame(q / 100f,i / 100f,w,h)
                assertTrue(f.scaleX.isFinite() && f.scaleY.isFinite())
                assertTrue(f.scaleX > 0f && f.scaleY > 0f)
                assertTrue(f.shellAlpha in 0f..1f && f.contentAlpha in 0f..1f)
                assertTrue(f.travel in 0f..1.1f)
            }
        }
    }
}
