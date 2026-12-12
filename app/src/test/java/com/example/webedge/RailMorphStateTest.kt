package com.example.webedge

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RailMorphStateTest {
    @Test fun repeatedScrollInTheSameDirectionKeepsTheCurrentMorph() {
        val state = RailMorphState()
        assertNull(state.animateTo(show = false))
        val opening = requireNotNull(state.animateTo(show = true))
        assertTrue(opening.show)
        assertNull(state.animateTo(show = true))
        assertTrue(state.settle(opening))
        assertNull(state.animateTo(show = true))
        val closing = requireNotNull(state.animateTo(show = false))
        assertFalse(closing.show)
        assertNull(state.animateTo(show = false))
        assertTrue(state.settle(closing))
        assertNull(state.animateTo(show = false))
    }

    @Test fun aClosingRailCanReopenBeforeItDisappears() {
        val state = RailMorphState()
        state.snapTo(show = true)
        val closing = requireNotNull(state.animateTo(show = false))
        val opening = requireNotNull(state.animateTo(show = true))

        assertFalse(state.settle(closing))
        assertTrue(state.settle(opening))
        assertNull(state.animateTo(show = true))
    }

    @Test fun quickReversalsSettleOnlyTheLatestRequestEvenWhenTheTargetRepeats() {
        val state = RailMorphState()
        val firstOpen = requireNotNull(state.animateTo(show = true))
        val closing = requireNotNull(state.animateTo(show = false))
        val lastOpen = requireNotNull(state.animateTo(show = true))

        assertFalse(state.settle(firstOpen))
        assertFalse(state.settle(closing))
        assertTrue(state.settle(lastOpen))
    }

    @Test fun snappingEitherWayInvalidatesInFlightCompletions() {
        val state = RailMorphState()
        val opening = requireNotNull(state.animateTo(show = true))
        state.snapTo(show = false)
        assertFalse(state.settle(opening))
        assertNull(state.animateTo(show = false))

        state.snapTo(show = true)
        val closing = requireNotNull(state.animateTo(show = false))
        state.snapTo(show = true)
        assertFalse(state.settle(closing))
        assertNull(state.animateTo(show = true))
    }
}
