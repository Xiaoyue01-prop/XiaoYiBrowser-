package com.example.webedge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import kotlin.math.abs

/** One passive gesture observer feeds the live vote window and optional Lab capture. */
internal class SmartGripController(
    private val context: Context,
    initialDock: GripSide,
    private val currentWeb: () -> SummitWebView?,
    private val gripContext: () -> GripContext,
    private val uiIdle: () -> Boolean,
    private val uiBlock: () -> String?,
    private val dockBusy: () -> Boolean,
    private val moveDock: (GripSide) -> Unit,
    private val cancelMove: () -> Unit,
    private val moving: () -> Boolean,
    private val reach: ReachSource = SmartReach(),
) {
    data class Status(
        val recording: Boolean,
        val condition: GripCondition,
        val samples: Int,
        val accepted: Int,
        val prediction: GripSide,
        val simulatedDock: GripSide,
        val applied: Int,
        val limited: Boolean,
    )

    private data class Gesture(
        val web: SummitWebView,
        val width: Int,
        val height: Int,
        val x: Float,
        val y: Float,
        val startTime: Long,
        val slop: Float,
        val minimum: Float,
        val edge: Float,
        val context: GripContext,
        val condition: GripCondition,
        var rejection: GripReject?,
        var uiOwned: Boolean,
        var moved: Boolean = false,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val events = ArrayList<GripEvent>()
    private var condition = GripCondition(GripLabel.UNLABELED, initialDock)
    private var startedAt = 0L
    private var active: Gesture? = null
    private var lastTouchAt = 0L
    private var lastScrollAt = 0L
    private var windowDown = false
    private var idleBoundaryRecorded = false
    private var idlePending = false
    private var samples = 0
    private var limited = false
    var isRecording = false
        private set

    private var auto = false
    private var registered = false
    private var realSwitches = 0
    private val deferrals = mutableMapOf<String, Int>()
    private var lastDeferral: String? = null
    private val expiry = Runnable { resetReach() }
    private val retry = Runnable { tryReach() }

    fun setAutomatic(enabled: Boolean) {
        if (auto == enabled) return
        resetReach()
        auto = enabled
        reach.onChanged = if (enabled) ::scheduleReach else null
        if (!isRecording) {
            active = null
            windowDown = false
        }
        if (!updateReceiver()) {
            auto = false
            reach.onChanged = null
        }
    }

    fun resetReach() {
        cancelMove()
        reach.reset()
        lastDeferral = null
        handler.removeCallbacks(retry)
        handler.removeCallbacks(expiry)
    }

    private fun scheduleReach() {
        handler.removeCallbacks(retry)
        if (auto && reach.proposal(gripContext()) != null) handler.postDelayed(retry, UI_QUIET_MS)
    }

    private fun block(now: Long, inFlight: Boolean = false) =
        SmartReach.blocked(windowDown, now - lastTouchAt, now - lastScrollAt, uiBlock(), inFlight)

    fun canCommit(side: GripSide): Boolean = auto && currentWeb() != null && gripContext().landscape &&
        reach.proposal(gripContext()) == side && block(SystemClock.elapsedRealtime(), inFlight = moving()) == null

    // Do not change WebView reserves/layout while a finger is still down.
    fun canFinishMove(): Boolean = !windowDown

    fun committed() {
        if (isRecording) {
            realSwitches++
            boundary(GripBoundary.DOCK)
        }
        reach.reset()
        lastDeferral = null
        handler.removeCallbacks(retry)
    }

    private fun tryReach() {
        if (!auto || currentWeb() == null || !gripContext().landscape) return
        val target = reach.proposal(gripContext()) ?: return
        val now = SystemClock.elapsedRealtime()
        if (!windowDown && now - lastTouchAt >= SESSION_IDLE_MS) { resetReach(); return }
        if (moving()) { scheduleReach(); return }
        val reason = block(now) ?: if (dockBusy()) "DOCK_ANIMATION" else null
        if (reason == null) {
            lastDeferral = null
            moveDock(target)
        } else if (isRecording && reason != lastDeferral) {
            deferrals[reason] = 1 + (deferrals[reason] ?: 0)
            lastDeferral = reason
        }
        scheduleReach()
    }

    private fun updateReceiver(): Boolean {
        val needed = auto || isRecording
        if (registered == needed) return true
        if (needed) {
            try {
                ContextCompat.registerReceiver(context, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF),
                    ContextCompat.RECEIVER_NOT_EXPORTED)
            } catch (_: SecurityException) {
                return false
            }
        } else context.unregisterReceiver(screenOff)
        registered = needed
        return true
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                setAutomatic(false)
                stop(GripBoundary.SCREEN_OFF)
            }
        }
    }

    /** Reconstruct the optional simulation when its panel opens. The live observer owns one vote window. */
    fun status(): Status {
        val run = SmartGripRun(GripParameters())
        var accepted = 0
        var applied = 0
        var prediction = GripSide.UNKNOWN
        for (event in events) {
            when (event) {
                is GripEvent.Condition -> { run.conditionChanged(); prediction = GripSide.UNKNOWN }
                is GripEvent.Boundary -> { run.boundary(event.reason); prediction = GripSide.UNKNOWN }
                is GripEvent.Sample -> {
                    val vote = run.vote(event)
                    if (vote.rejection == null) {
                        accepted++
                        prediction = vote.decision.side
                    }
                }
                is GripEvent.Idle -> if (run.idle(event.context) != null) {
                    applied++
                    prediction = GripSide.UNKNOWN
                }
            }
        }
        return Status(isRecording, condition, samples, accepted, prediction, run.virtualDock, applied, limited)
    }

    fun liveReading(): String? {
        if (!auto) return null
        val left = reach.leftVotes
        val right = reach.rightVotes
        val reason = when {
            moving() -> "Đang chuyển cạnh"
            reach.proposal(gripContext()) == null -> if (left + right < GripParameters().size)
                "Chưa đủ phiếu" else "Chưa đủ đồng thuận ở phía đối diện"
            else -> when (val why = block(SystemClock.elapsedRealtime())) {
                "TOUCH" -> "Đang chạm hoặc vừa nhấc tay"
                "SCROLL" -> "Trang đang cuộn"
                null -> if (dockBusy()) "Đang chờ animation" else "Đã đủ điều kiện"
                else -> "UI chưa rảnh ($why)"
            }
        }
        return "Phiếu trong bộ đệm · Trái $left · Phải $right\nTrạng thái · $reason"
    }

    private var finalReading: String? = null

    fun snapshot() = SmartGripReport.Snapshot(events.toList(), limited, realSwitches, deferrals.toMap(), if (isRecording) liveReading() else finalReading)

    fun setCondition(value: GripCondition) {
        if (condition == value) return
        condition = value
        if (isRecording && append(GripEvent.Condition(elapsed(), value))) {
            clearIdleProbe()
        }
    }

    fun start(new: Boolean): Boolean {
        if (!DeveloperTools.ENABLED) return false
        if (isRecording || !new && (events.isEmpty() || limited)) return false
        val now = SystemClock.elapsedRealtime()
        if (new) {
            events.clear()
            finalReading = null
            realSwitches = 0
            deferrals.clear()
            lastDeferral = null
            startedAt = now
            samples = 0
            limited = false
        }
        if (!auto) {
            lastTouchAt = now
            lastScrollAt = 0L
            windowDown = false
        }
        idleBoundaryRecorded = false
        isRecording = true
        if (!updateReceiver()) {
            isRecording = false
            return false
        }
        return append(GripEvent.Condition(elapsed(), condition))
    }

    fun stop(reason: GripBoundary = GripBoundary.STOP) {
        if (!isRecording) return
        finalReading = liveReading()
        abort(GripReject.CANCEL)
        if (!isRecording) return
        boundary(reason)
        endRecording()
    }

    private fun endRecording() {
        isRecording = false
        if (!auto) {
            active = null
            windowDown = false
        }
        clearIdleProbe()
        updateReceiver()
    }

    /** Tracks only whether the Activity is being touched. UI coordinates never enter the log. */
    fun observeWindowTouch(action: Int) {
        if (!isRecording && !auto) return
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                if (auto) handler.removeCallbacks(expiry)
                val now = SystemClock.elapsedRealtime()
                if (!windowDown && !idleBoundaryRecorded && now - lastTouchAt >= SESSION_IDLE_MS) {
                    if (auto) resetReach()
                    boundary(GripBoundary.IDLE)
                }
                idleBoundaryRecorded = false
                lastTouchAt = now
                windowDown = true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                windowDown = false
                lastTouchAt = SystemClock.elapsedRealtime()
                if (auto) {
                    handler.removeCallbacks(expiry)
                    handler.postDelayed(expiry, SESSION_IDLE_MS)
                    scheduleReach()
                }
                recheckIdle()
            }
        }
    }

    fun markUiOwned() { active?.uiOwned = true }

    fun markLongPress(view: android.webkit.WebView) {
        active?.takeIf { it.web === view && it.rejection == null }?.rejection = GripReject.LONG_PRESS
    }

    fun observeScroll(view: SummitWebView) {
        if ((auto || isRecording && idlePending) && view === currentWeb()) lastScrollAt = SystemClock.elapsedRealtime()
    }

    fun cancelPageGesture() = abort(GripReject.UI_OWNED)

    fun layoutChanged(view: SummitWebView) {
        if (active?.web === view) {
            val current = gripContext()
            val reason = if (active?.context?.rotation != current.rotation) GripReject.ROTATION_CHANGED
                else GripReject.LAYOUT_CHANGED
            abort(reason)
        }
    }

    fun contextChanged(rotation: Boolean) {
        if (auto) resetReach()
        abort(if (rotation) GripReject.ROTATION_CHANGED else GripReject.LAYOUT_CHANGED)
        boundary(if (rotation) GripBoundary.ROTATION else GripBoundary.DOCK)
    }

    fun observe(view: SummitWebView, event: MotionEvent) {
        if ((!isRecording && !auto) || view !== currentWeb()) return
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            abort(GripReject.CANCEL)
            if ((!isRecording && (!auto || !gripContext().landscape)) || view.width <= 0 || view.height <= 0) return
            val density = view.resources.displayMetrics.density
            val slop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
            val context = gripContext()
            val reject = when {
                event.pointerCount != 1 -> GripReject.MULTI
                event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER -> GripReject.NON_FINGER
                !context.landscape -> GripReject.NOT_LANDSCAPE
                event.x !in 0f..view.width.toFloat() || event.y !in 0f..view.height.toFloat() -> GripReject.OUTSIDE
                else -> null
            }
            active = Gesture(view, view.width, view.height, event.x, event.y, event.eventTime, slop,
                GripGestureFilter.minimumDistance(density, slop),
                (DockLayout.TOUCH_DP + DockLayout.SIDE_GAP_DP) * density / view.width,
                context, condition, reject, !uiIdle() || moving())
            return
        }
        val gesture = active?.takeIf { it.web === view } ?: return
        if (event.pointerCount > 1) gesture.rejection = GripReject.MULTI
        when (event.actionMasked) {
            MotionEvent.ACTION_CANCEL -> abort(GripReject.CANCEL)
            MotionEvent.ACTION_MOVE -> if (!gesture.moved) {
                gesture.moved = abs(event.x - gesture.x) > gesture.slop || abs(event.y - gesture.y) > gesture.slop
            }
            MotionEvent.ACTION_UP -> {
                active = null
                val dx = event.x - gesture.x
                val dy = event.y - gesture.y
                val context = gripContext()
                val held = !gesture.moved && abs(dx) <= gesture.slop && abs(dy) <= gesture.slop &&
                    event.eventTime - gesture.startTime >= ViewConfiguration.getLongPressTimeout()
                val rejection = when {
                    context.rotation != gesture.context.rotation -> GripReject.ROTATION_CHANGED
                    view.width != gesture.width || view.height != gesture.height ||
                        context.dock != gesture.context.dock -> GripReject.LAYOUT_CHANGED
                    gesture.rejection != null -> gesture.rejection
                    gesture.uiOwned || !uiIdle() -> GripReject.UI_OWNED
                    else -> GripGestureFilter.reject(dx, dy, gesture.minimum, held)
                }
                record(gesture, (abs(dy) / gesture.height).coerceAtMost(1f), rejection)
                // All physically valid swipes schedule an idle checkpoint, even if the
                // reference zones reject them. Other replay parameters may accept them.
                if (isRecording && rejection == null) {
                    idlePending = true
                    handler.removeCallbacks(idleProbe)
                    handler.postDelayed(idleProbe, UI_QUIET_MS)
                }
            }
        }
    }

    private fun abort(reason: GripReject) {
        val gesture = active ?: return
        active = null
        val rejection = when {
            reason == GripReject.ROTATION_CHANGED || reason == GripReject.LAYOUT_CHANGED -> reason
            gesture.rejection == GripReject.MULTI -> GripReject.MULTI
            gesture.rejection == GripReject.LONG_PRESS -> GripReject.LONG_PRESS
            gesture.uiOwned -> GripReject.UI_OWNED
            else -> reason
        }
        record(gesture, null, rejection)
    }

    private fun record(gesture: Gesture, dy: Float?, rejection: GripReject?) {
        val x = (gesture.x / gesture.width).coerceIn(0f, 1f)
        if (auto && !moving() && gesture.context.landscape && rejection == null && GripGestureFilter.zone(x, gesture.edge) == null) {
            reach.vote(gesture.context, GripGestureFilter.sideAt(x))
        }
        if (!isRecording) return
        val sample = GripEvent.Sample(elapsed(), samples + 1, gesture.context, gesture.condition,
            x, dy, gesture.edge, rejection)
        if (!append(sample)) return
        samples++

    }

    private val idleProbe = Runnable { checkIdle() }

    private fun checkIdle() {
        if (!isRecording || !idlePending) return
        val now = SystemClock.elapsedRealtime()
        val quiet = now - lastTouchAt
        if (!windowDown && quiet >= SESSION_IDLE_MS) {
            boundary(GripBoundary.IDLE)
            return
        }
        if (windowDown) return // The matching UP/CANCEL rearms the pending check.
        if (quiet < UI_QUIET_MS || now - lastScrollAt < UI_QUIET_MS || !uiIdle()) {
            handler.postDelayed(idleProbe, UI_QUIET_MS)
            return
        }
        idlePending = false
        val current = gripContext()
        if (currentWeb() == null || !current.landscape) return
        val checkpoint = GripEvent.Idle(elapsed(), current, condition)
        append(checkpoint)
    }

    fun recheckIdle() {
        if (!isRecording || !idlePending) return
        handler.removeCallbacks(idleProbe)
        handler.postDelayed(idleProbe, UI_QUIET_MS)
    }

    private fun boundary(reason: GripBoundary) {
        if (!isRecording || !append(GripEvent.Boundary(elapsed(), reason))) return
        if (reason == GripBoundary.IDLE) idleBoundaryRecorded = true
        clearIdleProbe()
    }

    private fun clearIdleProbe() {
        handler.removeCallbacks(idleProbe)
        idlePending = false
    }

    private fun append(event: GripEvent): Boolean {
        if (events.size >= MAX_EVENTS) {
            limited = true
            endRecording()
            return false
        }
        events.add(event)
        return true
    }

    private fun elapsed(): Long = SystemClock.elapsedRealtime() - startedAt

    private companion object {
        const val UI_QUIET_MS = SmartReach.QUIET_MS
        const val SESSION_IDLE_MS = SmartReach.SESSION_MS
        const val MAX_EVENTS = 12_000
    }
}
