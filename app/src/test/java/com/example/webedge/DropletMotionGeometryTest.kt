package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DropletMotionGeometryTest {
    private fun frame(p: Float, w: Float = 360f, h: Float = 64f) =
        DropletMotionGeometry.frame(p, w, h, 28f, 1.45f, .30f)

    @Test fun startsAsRoundSeed() {
        val f = frame(0f)
        assertEquals(28f, f.scaleX * 360f, .001f)
        assertEquals(28f, f.scaleY * 64f, .001f)
        assertEquals(1f, f.travel, .001f)
        assertEquals(0f, f.contentAlpha, .001f)
    }
    @Test fun launchesBeforeSpreading() {
        val f = frame(.25f)
        assertEquals(f.scaleX * 360f, f.scaleY * 64f, .001f)
        assertTrue(f.scaleX * 360f > 28f)
        assertTrue(f.travel < 1f && f.travel > 0f)
        assertEquals(0f, f.contentAlpha, .001f)
    }
    @Test fun expandsDuringFlight() {
        val f = frame(.5f)
        assertTrue(f.scaleX * 360f > f.scaleY * 64f)
        assertTrue(f.travel > 0f)
        assertEquals(0f, f.contentAlpha, .001f)
    }
    @Test fun finishesExactlyAtRest() {
        val f = frame(1f)
        assertEquals(1f, f.scaleX, .001f)
        assertEquals(1f, f.scaleY, .001f)
        assertEquals(0f, f.travel, .001f)
        assertEquals(1f, f.contentAlpha, .001f)
        assertEquals(1f, f.shellAlpha, .001f)
    }
    @Test fun boundedOvershootAndOpacity() {
        for (w in listOf(150f, 300f, 450f)) for (h in listOf(36f, 64f, 240f)) {
            for (i in -10..130) {
                val f = frame(i / 100f, w, h)
                assertTrue(f.scaleX.isFinite() && f.scaleY.isFinite())
                assertTrue(f.scaleX > 0f && f.scaleY > 0f)
                assertTrue(f.shellAlpha in 0f..1f && f.contentAlpha in 0f..1f)
                assertTrue(f.travel in -.04f..1f)
            }
        }
    }
}
