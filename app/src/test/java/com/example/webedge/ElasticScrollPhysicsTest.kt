package com.example.webedge

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ElasticScrollPhysicsTest {
    private val physics = ElasticScrollPhysics()

    @Test fun slowAndFastMotionStayNativeUntilAnEdge() {
        var y = 0
        repeat(60) { y += physics.drag(y, 1, 500, 100f) }
        assertEquals(60, y)
        assertEquals(400, physics.drag(y, 400, 500, 100f))
        assertEquals(0f, physics.offset, 0f)
        assertEquals(40, physics.drag(460, 100, 500, 100f))
        assertTrue(physics.offset < 0f)
    }

    @Test fun reversalsConsumeOnlyTheExcessAtBothEnds() {
        assertEquals(-10, physics.drag(10, -50, 100, 90f))
        val top = physics.offset
        assertTrue(top in 1f..40f)
        assertEquals(0, physics.drag(0, 20, 100, 90f))
        assertTrue(physics.offset in 1f..top)
        assertEquals(100, physics.drag(0, 160, 100, 90f))
        assertEquals(-top, physics.offset, 0.001f)
        assertEquals(-25, physics.drag(100, -65, 100, 90f))
        assertEquals(0f, physics.offset, 0f)
    }

    @Test fun continuousPullAndSpringRecaptureInTallAndShortWindows() {
        for (height in listOf(820, 240)) {
            val limit = minOf(height * 0.35f, 112f)
            physics.reset()
            repeat(1000) {
                val previous = physics.offset
                assertEquals(0, physics.drag(0, -2, 100, limit))
                assertTrue(physics.offset >= previous && physics.offset < limit)
            }
            val midSpring = physics.offset / 2
            physics.resume(midSpring, limit)
            physics.drag(0, 0, 100, limit)
            assertEquals(midSpring, physics.offset, 0.3f)
            assertTrue(physics.drag(0, 400, 100, limit) > 0)
        }
    }

    @Test fun noStretchWhenContentShrinks() {
        physics.drag(0, -90, 10, 50f)
        physics.drag(0, -90, 0, 50f)
        assertEquals(0f, physics.offset, 0f)
        assertEquals(10, physics.drag(0, 10, 100, 50f))
    }

    @Test fun impactIsSignedBoundedAndFrameRateIndependent() {
        val slow = ElasticScrollPhysics.impact(-4, 8, 90f)
        assertTrue(slow > 0f)
        assertEquals(-slow, ElasticScrollPhysics.impact(8, 16, 90f), 0.01f)
        assertTrue(abs(ElasticScrollPhysics.impact(400, 0, 90f)) <= 90f * 24)
    }

    @Test fun slopPreservesHoldAndAxisMatchesElasticPull() {
        for (x in listOf(-1f, 1f)) for (y in listOf(-1f, 1f)) {
            assertFalse(ElasticScrollPhysics.horizontal(6*x, 4*y, 8))
            assertTrue(ElasticScrollPhysics.horizontal(20*x, 15*y, 8))
            assertFalse(ElasticScrollPhysics.horizontal(20*x, 20*y, 8))
            assertFalse(ElasticScrollPhysics.horizontal(10*x, 20*y, 8))
        }
    }
}
