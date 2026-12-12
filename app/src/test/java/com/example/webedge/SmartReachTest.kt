package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartReachTest {
    private val right = GripContext(90, GripSide.RIGHT)
    private val left = GripContext(270, GripSide.LEFT)

    @Test fun fullWindowNeedsFiveOfSixOnTheOppositeSide() {
        for (at in listOf(left, right)) {
            val reach = SmartReach(GripParameters(fastPath = false))
            val other = if (at.dock == GripSide.RIGHT) GripSide.LEFT else GripSide.RIGHT
            repeat(5) { reach.vote(at, other) }
            assertNull(reach.proposal(at))
            reach.vote(at, at.dock)
            assertEquals(other, reach.proposal(at))
            reach.vote(at, at.dock)
            assertNull(reach.proposal(at))
        }
    }

    @Test fun mixedHandsAreUnknownAndChangingHandsReplacesOldVotes() {
        val reach = SmartReach()
        repeat(20) {
            reach.vote(left, if (it % 2 == 0) GripSide.RIGHT else GripSide.LEFT)
            assertNull(reach.proposal(left))
        }
        repeat(8) { reach.vote(left, GripSide.LEFT) }
        repeat(2) { reach.vote(left, GripSide.RIGHT) }
        assertNull(reach.proposal(left))
        reach.vote(left, GripSide.RIGHT)
        assertEquals(GripSide.RIGHT, reach.proposal(left))
    }

    @Test fun awaitingIdlePreservesEvidenceAndSuccessfulSwitchStartsEmpty() {
        val reach = SmartReach()
        repeat(8) { reach.vote(right, GripSide.LEFT) }
        for (reason in listOf("MENU", "IME", "READER", "VIDEO", "FIND", "WINDOW", "TABS", "DOCK_ANIMATION")) {
            assertEquals(reason, SmartReach.blocked(false, 251, 251, reason))
            assertEquals(GripSide.LEFT, reach.proposal(right))
        }
        assertEquals("TOUCH", SmartReach.blocked(true, 999, 999, null))
        assertEquals("TOUCH", SmartReach.blocked(false, 249, 999, null))
        assertEquals("SCROLL", SmartReach.blocked(false, 999, 249, null))
        assertNull(SmartReach.blocked(false, 250, 250, null))
        reach.reset()
        val switched = right.copy(dock = GripSide.LEFT)
        repeat(2) {
            reach.vote(switched, GripSide.RIGHT)
            assertNull(reach.proposal(switched))
        }
        reach.vote(switched, GripSide.RIGHT)
        assertEquals(GripSide.RIGHT, reach.proposal(switched))
    }

    @Test fun ordinaryTouchAndScrollGateDepartureButNeverRewindAnActiveTransfer() {
        assertEquals("TOUCH", SmartReach.blocked(true, 0, 0, null))
        assertEquals("SCROLL", SmartReach.blocked(false, 500, 0, null))
        assertNull(SmartReach.blocked(true, 0, 0, null, inFlight = true))
        assertNull(SmartReach.blocked(false, 0, 0, null, inFlight = true))
        for (reason in listOf("MENU", "IME", "WINDOW", "PAGE_UI", "VIDEO", "TABS", "FIND", "READER")) {
            assertEquals(reason, SmartReach.blocked(true, 0, 0, reason, inFlight = true))
        }
    }

    @Test fun rotationOrSessionBoundaryInvalidatesPendingSwitch() {
        val reach = SmartReach()
        repeat(8) { reach.vote(right, GripSide.LEFT) }
        val flipped = right.copy(rotation = 270)
        assertNull(reach.proposal(flipped))
        reach.vote(flipped, GripSide.LEFT)
        assertNull(reach.proposal(flipped))
        assertNull(reach.proposal(right))
        reach.reset()
        repeat(2) { reach.vote(flipped, GripSide.LEFT) }
        assertNull(reach.proposal(flipped))
    }

    @Test fun onlyTheLatestUnbrokenThreeOppositeVotesTriggerTheShortcut() {
        val reach = SmartReach()
        repeat(2) { reach.vote(right, GripSide.LEFT) }
        reach.vote(right, GripSide.RIGHT)
        reach.vote(right, GripSide.LEFT)
        assertNull(reach.proposal(right))
        reach.reset()
        repeat(3) { reach.vote(right, GripSide.LEFT) }
        assertEquals(GripSide.LEFT, reach.proposal(right))
        assertEquals(3, reach.leftVotes)
        reach.vote(right, GripSide.RIGHT)
        assertNull(reach.proposal(right))
        assertEquals(1, reach.rightVotes)
        reach.reset()
        assertEquals(0, reach.leftVotes + reach.rightVotes)
    }

    @Test fun manualSettingOverridesSavedAutoSideAndAutoRestoresIt() {
        for (saved in listOf(null, "LEFT", "RIGHT", "invalid")) {
            for (manual in listOf(LandscapeDockPreference.LEFT, LandscapeDockPreference.RIGHT))
                assertEquals(manual, SmartReach.resolve(manual, saved))
            val restored = if (saved == GripSide.LEFT.name) LandscapeDockPreference.LEFT else LandscapeDockPreference.RIGHT
            assertEquals(restored, SmartReach.resolve(LandscapeDockPreference.AUTO, saved))
        }
    }
}
