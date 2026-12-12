package com.example.webedge

internal enum class GripBoundary { IDLE, ROTATION, DOCK, ACTIVITY_PAUSE, SCREEN_OFF, PRIVATE_TAB, STOP, LIMIT }

internal sealed interface GripEvent {
    val time: Long

    data class Condition(override val time: Long, val value: GripCondition) : GripEvent
    data class Boundary(override val time: Long, val reason: GripBoundary) : GripEvent
    data class Idle(override val time: Long, val context: GripContext, val condition: GripCondition) : GripEvent
    data class Sample(
        override val time: Long,
        val index: Int,
        val context: GripContext,
        val condition: GripCondition,
        val x: Float,
        val dy: Float?,
        val dockEdgeFraction: Float,
        // Store pre-zone rejection so a sweep can re-evaluate every reachable x.
        val rejection: GripReject?,
    ) : GripEvent
}

internal class SmartGripRun(private val parameters: GripParameters) {
    data class Vote(
        val rejection: GripReject?,
        val decision: GripDecision = GripDecision.EMPTY,
        val side: GripSide = GripSide.UNKNOWN,
    )
    data class Switch(val side: GripSide, val reversal: Boolean)

    private val detector = HandDetector(parameters)
    private var context: GripContext? = null
    var virtualDock = GripSide.UNKNOWN
        private set
    private var hasSwitched = false
    private var decision = GripSide.UNKNOWN
    val proposal: GripSide get() =
        if (virtualDock != GripSide.UNKNOWN && decision != virtualDock) decision else GripSide.UNKNOWN

    private fun updateContext(next: GripContext) {
        if (context == next) return
        context = next
        virtualDock = next.dock
        hasSwitched = false
        detector.clear()
        decision = GripSide.UNKNOWN
    }

    fun boundary(reason: GripBoundary) {
        decision = GripSide.UNKNOWN
        if (reason == GripBoundary.ROTATION || reason == GripBoundary.DOCK) {
            context = null
            virtualDock = GripSide.UNKNOWN
            hasSwitched = false
            detector.clear()
        } else if (parameters.resetOnBoundary) detector.clear()
    }

    fun conditionChanged() {
        // Old votes count toward adaptation. A new condition needs a fresh vote to propose a switch.
        decision = GripSide.UNKNOWN
    }

    fun vote(sample: GripEvent.Sample): Vote {
        updateContext(sample.context)
        val rejection = sample.rejection ?: if (!sample.context.landscape) GripReject.NOT_LANDSCAPE
            else GripGestureFilter.zone(sample.x, parameters.edgeFraction ?: sample.dockEdgeFraction)
        if (rejection != null) return Vote(rejection)
        val side = GripGestureFilter.sideAt(sample.x)
        val result = detector.record(side, virtualDock)
        decision = result.side
        return Vote(null, result, side)
    }

    fun idle(at: GripContext): Switch? {
        updateContext(at)
        val next = proposal
        if (next == GripSide.UNKNOWN) return null
        val result = Switch(next, hasSwitched)
        virtualDock = next
        hasSwitched = true
        detector.clear()
        decision = GripSide.UNKNOWN
        return result
    }
}

internal object SmartGripReplay {
    class Counts {
        var eligible = 0
        var valid = 0
        var leftVotes = 0
        var decisions = 0
        var labeled = 0
        var correct = 0

        fun add(vote: GripSide, decision: GripSide, expected: GripSide) {
            eligible++
            if (vote == GripSide.UNKNOWN) return
            valid++
            if (vote == GripSide.LEFT) leftVotes++
            if (decision == GripSide.UNKNOWN) return
            decisions++
            if (expected == GripSide.UNKNOWN) return
            labeled++
            if (decision == expected) correct++
        }
    }

    data class Accuracy(var labeled: Int = 0, var correct: Int = 0) {
        fun add(decision: GripSide, expected: GripSide) {
            if (expected == GripSide.UNKNOWN || decision == GripSide.UNKNOWN) return
            labeled++
            if (decision == expected) correct++
        }
    }

    data class ConditionKey(val hand: GripLabel, val dock: GripSide)
    data class Adaptation(val at: Long, val hand: GripLabel, var gestures: Int = 0,
                          var votes: Int = 0, var reached: Boolean = false)

    class Metrics {
        val overall = Counts()
        val conditions = linkedMapOf<ConditionKey, Counts>()
        val consistency = Array(5) { Accuracy() }
        val adaptations = mutableListOf<Adaptation>()
        val switches = Accuracy()
        var applied = 0
        var reversals = 0
        var dockMismatches = 0
    }

    fun evaluate(
        events: List<GripEvent>,
        parameters: GripParameters,
        onEvent: ((GripEvent) -> Unit)? = null,
        onVote: ((GripEvent.Sample, SmartGripRun.Vote, GripSide) -> Unit)? = null,
        onSwitch: ((GripEvent.Idle, SmartGripRun.Switch) -> Unit)? = null,
    ): Metrics {
        val run = SmartGripRun(parameters)
        val metrics = Metrics()
        var lastHand: GripLabel? = null
        var adapting: Adaptation? = null
        for (event in events) {
            onEvent?.invoke(event)
            when (event) {
                is GripEvent.Boundary -> run.boundary(event.reason)
                is GripEvent.Condition -> {
                    run.conditionChanged()
                    val hand = event.value.hand
                    if (lastHand != hand) {
                        adapting = if (lastHand?.expected?.let { it != GripSide.UNKNOWN } == true &&
                            hand.expected != GripSide.UNKNOWN) {
                            Adaptation(event.time, hand).also { metrics.adaptations.add(it) }
                        } else null
                        lastHand = hand
                    }
                }
                is GripEvent.Idle -> run.idle(event.context)?.let { change ->
                    metrics.applied++
                    if (change.reversal) metrics.reversals++
                    metrics.switches.add(change.side, event.condition.hand.expected)
                    onSwitch?.invoke(event, change)
                }
                is GripEvent.Sample -> {
                    val vote = run.vote(event)
                    onVote?.invoke(event, vote, run.proposal)
                    if (event.rejection != null || !event.context.landscape) continue
                    val hand = event.condition.hand
                    val expected = hand.expected
                    val decision = vote.decision
                    metrics.overall.add(vote.side, decision.side, expected)
                    val group = ConditionKey(hand, event.context.dock)
                    metrics.conditions.getOrPut(group, ::Counts).add(vote.side, decision.side, expected)
                    adapting?.let { it.gestures++ }
                    if (vote.rejection != null) continue
                    if (event.context.dock != event.condition.dock) metrics.dockMismatches++
                    decision.consistency?.let { score ->
                        val bucket = ((score * 10).toInt() - 5).coerceIn(0, 4)
                        metrics.consistency[bucket].add(decision.majority, expected)
                    }
                    adapting?.let {
                        it.votes++
                        if (decision.side == expected) {
                            it.reached = true
                            adapting = null
                        }
                    }
                }
            }
        }
        return metrics
    }

    fun sweep(): Sequence<GripParameters> = sequence {
        for (size in listOf(6, 8, 10, 12)) {
            for (threshold in listOf(.7, .8, .9)) {
                for (edge in listOf(.10f, .15f, .20f, null)) {
                    for (reset in listOf(true, false)) yield(GripParameters(size, threshold, edge, reset, fastPath = false))
                }
            }
        }
    }
}
