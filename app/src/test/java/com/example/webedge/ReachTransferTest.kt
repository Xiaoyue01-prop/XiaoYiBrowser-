package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class ReachTransferTest {
    @Test fun waitsForTransferCompletionPointerReleaseAndDestinationLayout() {
        for (reopen in listOf(false, true)) for (distance in listOf(-704, 704)) {
            val move = ReachTransfer(reopen)
            assertFalse(move.layoutReady(true))
            assertTrue(move.startSlide())
            for (fraction in listOf(0f, .6f, .8f, 1f, 1.1f)) {
                val offset = ReachTransfer.boundedOffset(distance * fraction, distance)
                assertTrue(offset in minOf(0, distance).toFloat()..maxOf(0, distance).toFloat())
                assertFalse(move.commit(true))
                assertFalse(move.layoutReady(true))
            }
            assertTrue(move.land())
            assertFalse(move.commit(false))
            assertTrue(move.commit(true))
            assertFalse(move.commit(true))
            assertFalse(move.layoutReady(false))
            assertTrue(move.layoutReady(true))
            assertEquals(reopen, move.opened())
            assertEquals(ReachTransfer.Stage.DONE, move.stage)
        }
    }

    @Test fun destinationMorphKeepsTheRailInsideBothViewportEdges() {
        for (left in listOf(10f, 742f)) for (i in 0..100) {
            val f = LiquidGeometry.frame(48f, 192f, 48f, 48f, 0f, 152f,
                LiquidGeometry.Offset(0f, 0f), 1f, i / 100f, 1f, 24f, false)
            assertEquals(0f, f.x, 0f)
            assertTrue(left + f.contour.left >= 0 && left + f.contour.right <= 800)
        }
    }
}
