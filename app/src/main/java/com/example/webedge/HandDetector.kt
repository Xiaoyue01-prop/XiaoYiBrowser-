package com.example.webedge

import kotlin.math.abs
import kotlin.math.ceil

internal enum class GripSide(val label: String) {
    LEFT("Trái"), RIGHT("Phải"), UNKNOWN("Chưa biết")
}

internal enum class GripLabel(val label: String, val expected: GripSide = GripSide.UNKNOWN) {
    LEFT_HAND("Tay trái", GripSide.LEFT), RIGHT_HAND("Tay phải", GripSide.RIGHT),
    TWO_HANDS("Hai tay"), OTHER_INDEX("Ngón trỏ tay kia"), UNLABELED("Chưa gán")
}

internal enum class GripReject {
    CANCEL, MULTI, NON_FINGER, TOO_SHORT, LONG_PRESS, NOT_VERTICAL, UI_OWNED,
    MIDDLE_ZONE, EDGE_ZONE, ROTATION_CHANGED, LAYOUT_CHANGED, NOT_LANDSCAPE, OUTSIDE
}

internal data class GripContext(val rotation: Int, val dock: GripSide) {
    val landscape: Boolean get() = (rotation == 90 || rotation == 270) && dock != GripSide.UNKNOWN
}

internal data class GripCondition(val hand: GripLabel, val dock: GripSide)

internal data class GripParameters(
    val size: Int = 6,
    val threshold: Double = .8,
    val edgeFraction: Float? = null,
    val resetOnBoundary: Boolean = true,
    val fastPath: Boolean = FAST_PATH_ENABLED,
) {
    companion object {
        const val FAST_PATH_ENABLED = true
        const val FAST_STREAK = 3
    }
}

internal object GripGestureFilter {
    const val MIN_DISTANCE_DP = 16f
    const val MIDDLE_LEFT = .45f
    const val MIDDLE_RIGHT = .55f

    fun minimumDistance(density: Float, slop: Float): Float =
        maxOf(MIN_DISTANCE_DP * density, 2f * slop)

    fun reject(dx: Float, dy: Float, minimum: Float, longPress: Boolean = false): GripReject? = when {
        longPress -> GripReject.LONG_PRESS
        maxOf(abs(dx), abs(dy)) < minimum -> GripReject.TOO_SHORT
        abs(dy) < 1.5f * abs(dx) -> GripReject.NOT_VERTICAL
        else -> null
    }

    fun sideAt(x: Float) = if (x < .5f) GripSide.LEFT else GripSide.RIGHT

    fun zone(x: Float, edgeFraction: Float): GripReject? {
        val edge = edgeFraction.coerceIn(0f, .5f)
        return when {
            x < edge || x > 1f - edge -> GripReject.EDGE_ZONE
            x >= MIDDLE_LEFT && x <= MIDDLE_RIGHT -> GripReject.MIDDLE_ZONE
            else -> null
        }
    }
}

internal data class GripDecision(
    val side: GripSide,
    val majority: GripSide,
    val consistency: Double?,
) {
    companion object {
        val EMPTY = GripDecision(GripSide.UNKNOWN, GripSide.UNKNOWN, null)
    }
}

/** The caller isolates physical contexts. There is one sliding window of side votes. */
internal class HandDetector(private val parameters: GripParameters) {
    private val votes = ArrayDeque<GripSide>(parameters.size)
    private val required = ceil(parameters.size * parameters.threshold).toInt()
    private var left = 0

    fun clear() {
        votes.clear()
        left = 0
    }

    val leftVotes get() = left
    val rightVotes get() = votes.size - left

    fun record(side: GripSide, dock: GripSide = GripSide.UNKNOWN): GripDecision {
        require(side != GripSide.UNKNOWN)
        if (votes.size == parameters.size && votes.removeFirst() == GripSide.LEFT) left--
        votes.addLast(side)
        if (side == GripSide.LEFT) left++
        val k = GripParameters.FAST_STREAK
        val streak = parameters.fastPath && dock != GripSide.UNKNOWN && side != dock && votes.size >= k &&
            (votes.size - k until votes.size).all { votes[it] == side }
        if (votes.size < parameters.size && !streak) return GripDecision.EMPTY

        val right = votes.size - left
        val majority = when {
            left > right -> GripSide.LEFT
            right > left -> GripSide.RIGHT
            else -> GripSide.UNKNOWN
        }
        val count = maxOf(left, right)
        return GripDecision(
            if (streak) side else if (votes.size == parameters.size && count >= required) majority else GripSide.UNKNOWN,
            majority,
            count.toDouble() / votes.size,
        )
    }
}

/** One live vote window. A proposal survives a busy UI until replaced, committed or expired. */
internal interface ReachSource {
    var onChanged: (() -> Unit)?
    val leftVotes: Int
    val rightVotes: Int
    fun vote(at: GripContext, side: GripSide) {}
    fun proposal(at: GripContext): GripSide?
    fun reset()
}

internal class SmartReach(parameters: GripParameters = GripParameters()) : ReachSource {
    private val detector = HandDetector(parameters)
    override val leftVotes get() = detector.leftVotes
    override val rightVotes get() = detector.rightVotes
    override var onChanged: (() -> Unit)? = null
    private var decision = GripSide.UNKNOWN
    private var context: GripContext? = null

    override fun vote(at: GripContext, side: GripSide) {
        if (!at.landscape) return
        if (context != at) reset()
        context = at
        decision = detector.record(side, at.dock).side
        onChanged?.invoke()
    }

    override fun proposal(at: GripContext) = decision.takeIf {
        at == context && it != GripSide.UNKNOWN && it != at.dock
    }

    override fun reset() {
        context = null
        detector.clear()
        decision = GripSide.UNKNOWN
    }

    companion object {
        const val QUIET_MS = 250L
        const val SESSION_MS = 30_000L

        // Touch/scroll quietness gates departure, not a transfer already in flight.
        // Real UI blockers remain authoritative throughout the transfer.
        fun blocked(down: Boolean, touchQuiet: Long, scrollQuiet: Long, ui: String?, inFlight: Boolean = false): String? = when {
            !inFlight && (down || touchQuiet < QUIET_MS) -> "TOUCH"
            !inFlight && scrollQuiet < QUIET_MS -> "SCROLL"
            else -> ui
        }

        fun resolve(preference: LandscapeDockPreference, saved: String?): LandscapeDockPreference =
            if (preference != LandscapeDockPreference.AUTO) preference
            else if (saved == GripSide.LEFT.name) LandscapeDockPreference.LEFT else LandscapeDockPreference.RIGHT
    }
}
