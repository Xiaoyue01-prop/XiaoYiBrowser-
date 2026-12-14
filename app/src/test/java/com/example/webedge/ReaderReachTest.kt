package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderReachTest {
    @Test fun portraitReaderUsesExistingFastPathButPortraitBrowserDoesNot() {
        val reach = SmartReach()
        val browser = GripContext(0, GripSide.RIGHT)
        repeat(6) { reach.vote(browser, GripSide.LEFT) }
        assertNull(reach.proposal(browser))
        val reader = browser.copy(reader = true)
        repeat(2) { reach.vote(reader, GripSide.LEFT) }
        assertNull(reach.proposal(reader))
        reach.vote(reader, GripSide.LEFT)
        assertEquals(GripSide.LEFT, reach.proposal(reader))
        assertNull(reach.proposal(browser))
    }

    @Test fun backIsOutermostAndAbsorbsIntoPillOnEitherEdge() {
        for (width in listOf(320, 680, 1000)) {
            val left = ReaderReachPlacement.at(GripSide.LEFT, width, 46, 112, 8)
            val right = ReaderReachPlacement.at(GripSide.RIGHT, width, 46, 112, 8)
            assertEquals(0f, left.back, 0f)
            assertEquals(8f, left.pill - (left.back + 46), 0f)
            assertEquals(width.toFloat(), right.back + 46, 0f)
            assertEquals(8f, right.back - (right.pill + 112), 0f)
            for (pos in listOf(left, right)) {
                assertEquals(pos.pill + 56, ReaderReachPlacement.absorbedBack(pos.pill, 46, 112) + 23, 0f)
            }
        }
    }
}
