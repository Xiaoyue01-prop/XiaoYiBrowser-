package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartGripTest {
    @Test fun verticalFilterUsesDistanceAndSlopeWithoutAClock() {
        assertEquals(GripReject.TOO_SHORT, GripGestureFilter.reject(0f, 23.99f, 24f))
        assertEquals(GripReject.TOO_SHORT, GripGestureFilter.reject(0f, 27f, 28f))
        assertEquals(GripReject.NOT_VERTICAL, GripGestureFilter.reject(30f, 44.9f, 24f))
        assertEquals(GripReject.NOT_VERTICAL, GripGestureFilter.reject(100f, 0f, 24f))
        assertEquals(GripReject.LONG_PRESS, GripGestureFilter.reject(0f, 0f, 24f, longPress = true))
        assertNull(GripGestureFilter.reject(16f, -24f, 24f))
        assertNull(GripGestureFilter.reject(-16f, 24f, 24f))
    }

    @Test fun zonesRejectBothEdgesAndTheCenterSymmetrically() {
        for (edge in listOf(.07f, .10f, .15f, .20f)) {
            for (x in listOf(0f, edge * .5f)) {
                assertEquals(GripReject.EDGE_ZONE, GripGestureFilter.zone(x, edge))
                assertEquals(GripReject.EDGE_ZONE, GripGestureFilter.zone(1f - x, edge))
            }
            assertNull(GripGestureFilter.zone(.25f, edge))
            assertNull(GripGestureFilter.zone(.75f, edge))
            assertEquals(GripReject.MIDDLE_ZONE, GripGestureFilter.zone(.45f, edge))
            assertEquals(GripReject.MIDDLE_ZONE, GripGestureFilter.zone(.55f, edge))
        }
    }

    @Test fun sensitivityAcceptsShorterVerticalSwipesAndMoreViewport() {
        val minimum = GripGestureFilter.minimumDistance(3.5f, 28f)
        assertEquals(56f, minimum, .001f)
        assertEquals(80f, GripGestureFilter.minimumDistance(3.5f, 40f), .001f)
        assertNull(GripGestureFilter.reject(10f, 56f, minimum))
        assertEquals(GripReject.TOO_SHORT, GripGestureFilter.reject(0f, 55f, minimum))
        assertEquals(GripReject.NOT_VERTICAL, GripGestureFilter.reject(56f, 20f, minimum))
        assertNull(GripGestureFilter.zone(.42f, .07f))
        assertNull(GripGestureFilter.zone(.58f, .07f))
        assertEquals(GripReject.MIDDLE_ZONE, GripGestureFilter.zone(.5f, .07f))
    }

    @Test fun detectorNeedsTenVotesAndForgetsTheOldest() {
        val detector = HandDetector(GripParameters(size = 10, fastPath = false))
        val votes = List(8) { GripSide.LEFT } + List(2) { GripSide.RIGHT }
        assertTrue(votes.dropLast(1).map(detector::record).all { it.side == GripSide.UNKNOWN })
        val result = detector.record(votes.last())
        assertEquals(GripSide.LEFT, result.side)
        assertEquals(.8, result.consistency!!, .0001)
        assertEquals(GripSide.UNKNOWN, detector.record(GripSide.RIGHT).side)
        detector.clear()
        assertEquals(GripDecision.EMPTY, detector.record(GripSide.RIGHT))
    }

    @Test fun aProposalWaitsForIdleAndCanBecomeInvalidInTheMeantime() {
        val run = SmartGripRun(GripParameters(size = 10, fastPath = false))
        val fixture = Trial()
        repeat(8) { run.vote(fixture.sample(.25f)) }
        repeat(2) { run.vote(fixture.sample(.75f)) }
        assertEquals(GripSide.LEFT, run.proposal)
        assertEquals(GripSide.RIGHT, run.virtualDock)
        run.vote(fixture.sample(.75f))
        assertEquals(GripSide.UNKNOWN, run.proposal)
        assertNull(run.idle(fixture.context))
        repeat(8) { run.vote(fixture.sample(.25f)) }
        assertEquals(GripSide.LEFT, run.proposal)
        run.conditionChanged()
        assertNull(run.idle(fixture.context))
        assertEquals(GripSide.LEFT, run.vote(fixture.sample(.25f)).decision.side)
        assertEquals(GripSide.LEFT, run.idle(fixture.context)?.side)
        assertEquals(GripDecision.EMPTY, run.vote(fixture.sample(.75f)).decision)
    }

    @Test fun rotationsAndPhysicalDockChangesNeverMixEvidence() {
        val run = SmartGripRun(GripParameters(size = 10, fastPath = false, resetOnBoundary = false))
        val f = Trial()
        repeat(9) { run.vote(f.sample(.25f)) }
        f.context = f.context.copy(rotation = 270)
        assertEquals(GripDecision.EMPTY, run.vote(f.sample(.25f)).decision)
        repeat(8) { run.vote(f.sample(.25f)) }
        f.context = f.context.copy(dock = GripSide.LEFT)
        assertEquals(GripDecision.EMPTY, run.vote(f.sample(.25f)).decision)
        assertEquals(GripSide.LEFT, run.virtualDock)
        f.context = f.context.copy(rotation = 90)
        assertEquals(GripDecision.EMPTY, run.vote(f.sample(.25f)).decision)
    }

    @Test fun replayKeepsCodesAndRechecksTheEdgeForEachParameterSet() {
        val f = Trial()
        val rejects = listOf(GripReject.CANCEL, GripReject.MULTI, GripReject.UI_OWNED, GripReject.ROTATION_CHANGED,
            GripReject.LAYOUT_CHANGED, GripReject.LONG_PRESS, GripReject.TOO_SHORT, GripReject.NOT_VERTICAL)
        rejects.forEach { f.sample(.25f, it) }
        f.sample(.11f)
        f.sample(.5f)
        val reference = SmartGripReplay.evaluate(f.events, GripParameters(size = 10, fastPath = false), onVote = { sample, vote, _ ->
            if (sample.index <= rejects.size) assertEquals(rejects[sample.index - 1], vote.rejection)
        })
        assertEquals(2, reference.overall.eligible)
        assertEquals(1, reference.overall.valid)
        assertEquals(0, SmartGripReplay.evaluate(f.events, GripParameters(edgeFraction = .15f)).overall.valid)
    }

    @Test fun replayMeasuresRightLeftAdaptationAndTrueCoverage() {
        val f = Trial(dock = GripSide.LEFT)
        f.label(GripLabel.LEFT_HAND)
        repeat(10) { f.sample(.25f) }
        f.label(GripLabel.RIGHT_HAND)
        f.sample(.5f)
        repeat(8) { f.sample(.75f) }
        f.idle()
        val result = SmartGripReplay.evaluate(f.events, GripParameters(size = 10, fastPath = false))
        assertEquals(19, result.overall.eligible)
        assertEquals(18, result.overall.valid)
        assertEquals(4, result.overall.decisions)
        assertEquals(4, result.overall.labeled)
        assertEquals(2, result.overall.correct)
        assertEquals(9, result.adaptations.single().gestures)
        assertEquals(8, result.adaptations.single().votes)
        assertTrue(result.adaptations.single().reached)
        assertEquals(1, result.applied)
        assertEquals(1, result.switches.correct)
        assertTrue(result.consistency.sumOf { it.labeled } > result.overall.labeled)
    }

    @Test fun mixedHandsAndSmallSamplesShowUnknownAndNoInventedAccuracy() {
        val f = Trial()
        f.label(GripLabel.TWO_HANDS)
        repeat(12) { f.sample(if (it % 2 == 0) .25f else .75f) }
        val mixed = SmartGripReplay.evaluate(f.events, GripParameters(size = 10, fastPath = false))
        assertEquals(12, mixed.overall.valid)
        assertEquals(0, mixed.overall.decisions)
        assertEquals(0, mixed.overall.labeled)
        f.label(GripLabel.OTHER_INDEX)
        repeat(12) { f.sample(.75f) }
        assertEquals(0, SmartGripReplay.evaluate(f.events, GripParameters(size = 10, fastPath = false)).overall.labeled)
        assertEquals(0, SmartGripReplay.evaluate(f.events.take(5), GripParameters(size = 10, fastPath = false)).overall.decisions)
        assertTrue(mixed.adaptations.isEmpty())
    }

    @Test fun replayTracksFixedDockConditionsWrongSwitchesAndReversals() {
        val f = Trial()
        f.label(GripLabel.RIGHT_HAND)
        repeat(10) { f.sample(.25f) } // A false LEFT switch from the physical RIGHT dock.
        f.idle()
        repeat(10) { f.sample(.75f) }
        f.idle() // Simulated return to RIGHT with the physical dock untouched.
        f.context = f.context.copy(dock = GripSide.LEFT)
        f.label(GripLabel.RIGHT_HAND, GripSide.LEFT)
        repeat(10) { f.sample(.75f) }
        f.idle()
        val m = SmartGripReplay.evaluate(f.events, GripParameters(size = 10, fastPath = false))
        assertEquals(3, m.applied)
        assertEquals(3, m.switches.labeled)
        assertEquals(2, m.switches.correct)
        assertEquals(1, m.reversals)
        val rightDock = requireNotNull(m.conditions[SmartGripReplay.ConditionKey(GripLabel.RIGHT_HAND, GripSide.RIGHT)])
        val leftDock = requireNotNull(m.conditions[SmartGripReplay.ConditionKey(GripLabel.RIGHT_HAND, GripSide.LEFT)])
        assertEquals(20, rightDock.valid)
        assertEquals(10, leftDock.valid)
        assertEquals(10, rightDock.leftVotes)
        assertEquals(0, leftDock.leftVotes)
    }

    @Test fun aSessionBoundaryCanClearOneWindowAndDoesNotCarryTheProposal() {
        val f = Trial()
        f.label(GripLabel.LEFT_HAND)
        repeat(9) { f.sample(.25f) }
        f.boundary(GripBoundary.IDLE)
        f.sample(.25f)
        f.idle()
        assertEquals(0, SmartGripReplay.evaluate(f.events, GripParameters(size = 10, fastPath = false, resetOnBoundary = true)).applied)
        assertEquals(1, SmartGripReplay.evaluate(f.events, GripParameters(size = 10, fastPath = false, resetOnBoundary = false)).applied)
    }

    @Test fun reportPutsAllSweepRowsBeforeTheNormalizedTrace() {
        val f = Trial()
        f.label(GripLabel.LEFT_HAND)
        f.sample(.15f, GripReject.CANCEL)
        repeat(10) { f.sample(.25f) }
        f.idle()
        val report = SmartGripReport.Snapshot(f.events, limited = false, realSwitches = 2,
            deferrals = mapOf("IME" to 1)).report()
        assertTrue(report.contains("đổi dock thật 2"))
        assertTrue(report.contains("IME=1"))
        assertTrue(report.contains("Tham chiếu N=6"))
        val trace = report.lines().indexOfFirst { it.startsWith("SGL ") }
        assertTrue(trace > 0)
        assertEquals(96, report.lines().take(trace).count { it.matches(Regex("^(6|8|10|12) \\| 0\\.[789] .*")) })
        assertTrue(report.contains("x=0.15 dy=- edge_dock=0.07 rotation=90 dock=RIGHT hand=LEFT_HAND"))
        assertTrue(report.contains("result=CANCEL"))
        assertTrue(report.contains("result=ACCEPT decision=LEFT proposal=LEFT"))
        assertTrue(report.contains("event=SIMULATED_SWITCH"))
        assertFalse(report.contains("https://"))
        assertNotNull(report.lines().find { it.startsWith("SGL event=LABEL") })
    }

    private class Trial(dock: GripSide = GripSide.RIGHT) {
        val events = mutableListOf<GripEvent>()
        var context = GripContext(90, dock)
        private var condition = GripCondition(GripLabel.UNLABELED, dock)
        private var samples = 0
        private var time = 0L

        fun sample(x: Float, rejection: GripReject? = null) =
            GripEvent.Sample(++time, ++samples, context, condition, x,
                if (rejection == GripReject.CANCEL) null else .2f, .07f, rejection).also(events::add)

        fun label(hand: GripLabel, dock: GripSide = condition.dock) {
            condition = GripCondition(hand, dock)
            events.add(GripEvent.Condition(++time, condition))
        }

        fun idle() { events.add(GripEvent.Idle(++time, context, condition)) }
        fun boundary(reason: GripBoundary) { events.add(GripEvent.Boundary(++time, reason)) }
    }
}
