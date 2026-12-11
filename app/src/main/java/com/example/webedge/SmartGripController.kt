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

/** Owns an opt-in in-memory capture. No API here changes the toolbar or dock. */
internal class SmartGripController(
    private val context: Context,
    initialDock: GripSide,
    private val currentWeb: () -> SummitWebView?,
    private val gripContext: () -> GripContext,
    private val uiIdle: () -> Boolean,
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
    private var reference = SmartGripRun(GripParameters())
    private var condition = GripCondition(GripLabel.UNLABELED, initialDock)
    private var startedAt = 0L
    private var active: Gesture? = null
    private var lastTouchAt = 0L
    private var lastScrollAt = 0L
    private var windowDown = false
    private var idleBoundaryRecorded = false
    private var idlePending = false
    private var samples = 0
    private var accepted = 0
    private var applied = 0
    private var prediction = GripSide.UNKNOWN
    private var limited = false
    var isRecording = false
        private set

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) stop(GripBoundary.SCREEN_OFF)
        }
    }

    fun status() = Status(isRecording, condition, samples, accepted, prediction,
        reference.virtualDock, applied, limited)

    fun snapshot() = SmartGripReport.Snapshot(events.toList(), limited)

    fun setCondition(value: GripCondition) {
        if (condition == value) return
        condition = value
        if (isRecording && append(GripEvent.Condition(elapsed(), value))) {
            reference.conditionChanged()
            prediction = GripSide.UNKNOWN
            clearIdleProbe()
        }
    }

    fun start(new: Boolean): Boolean {
        if (isRecording || !new && (events.isEmpty() || limited)) return false
        val registered = runCatching {
            ContextCompat.registerReceiver(context, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        if (!registered) return false
        val now = SystemClock.elapsedRealtime()
        if (new) {
            events.clear()
            startedAt = now
            samples = 0
            accepted = 0
            applied = 0
            prediction = GripSide.UNKNOWN
            limited = false
            reference = SmartGripRun(GripParameters())
        }
        lastTouchAt = now
        lastScrollAt = 0L
        windowDown = false
        idleBoundaryRecorded = false
        isRecording = true
        val added = append(GripEvent.Condition(elapsed(), condition))
        if (added) reference.conditionChanged()
        return added
    }

    fun stop(reason: GripBoundary = GripBoundary.STOP) {
        if (!isRecording) return
        abort(GripReject.CANCEL)
        if (!isRecording) return
        boundary(reason)
        endRecording()
    }

    private fun endRecording() {
        isRecording = false
        active = null
        windowDown = false
        clearIdleProbe()
        runCatching { context.unregisterReceiver(screenOff) }
    }

    /** Tracks only whether the Activity is being touched. UI coordinates never enter the log. */
    fun observeWindowTouch(action: Int) {
        if (!isRecording) return
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val now = SystemClock.elapsedRealtime()
                if (!windowDown && !idleBoundaryRecorded && now - lastTouchAt >= SESSION_IDLE_MS) {
                    boundary(GripBoundary.IDLE)
                }
                idleBoundaryRecorded = false
                lastTouchAt = now
                windowDown = true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                windowDown = false
                lastTouchAt = SystemClock.elapsedRealtime()
                recheckIdle()
            }
        }
    }

    fun markUiOwned() { active?.uiOwned = true }

    fun markLongPress(view: android.webkit.WebView) {
        active?.takeIf { it.web === view && it.rejection == null }?.rejection = GripReject.LONG_PRESS
    }

    fun observeScroll(view: SummitWebView) {
        if (isRecording && idlePending && view === currentWeb()) lastScrollAt = SystemClock.elapsedRealtime()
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
        if (!isRecording) return
        abort(if (rotation) GripReject.ROTATION_CHANGED else GripReject.LAYOUT_CHANGED)
        boundary(if (rotation) GripBoundary.ROTATION else GripBoundary.DOCK)
    }

    fun observe(view: SummitWebView, event: MotionEvent) {
        if (!isRecording || view !== currentWeb()) return
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            abort(GripReject.CANCEL)
            if (!isRecording || view.width <= 0 || view.height <= 0) return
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
                maxOf(24f * density, 2f * slop),
                (DockLayout.TOUCH_DP + DockLayout.SIDE_GAP_DP) * density / view.width,
                context, condition, reject, !uiIdle())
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
        val sample = GripEvent.Sample(elapsed(), samples + 1, gesture.context, gesture.condition,
            (gesture.x / gesture.width).coerceIn(0f, 1f), dy, gesture.edge, rejection)
        if (!append(sample)) return
        samples++
        val result = reference.vote(sample)
        if (result.rejection == null) {
            accepted++
            prediction = result.decision.side
        }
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
        if (append(checkpoint) && reference.idle(current) != null) {
            applied++
            prediction = GripSide.UNKNOWN
        }
    }

    fun recheckIdle() {
        if (!isRecording || !idlePending) return
        handler.removeCallbacks(idleProbe)
        handler.postDelayed(idleProbe, UI_QUIET_MS)
    }

    private fun boundary(reason: GripBoundary) {
        if (!isRecording || !append(GripEvent.Boundary(elapsed(), reason))) return
        if (reason == GripBoundary.IDLE) idleBoundaryRecorded = true
        reference.boundary(reason)
        prediction = GripSide.UNKNOWN
        clearIdleProbe()
    }

    private fun clearIdleProbe() {
        handler.removeCallbacks(idleProbe)
        idlePending = false
    }

    private fun append(event: GripEvent): Boolean {
        if (events.size >= MAX_EVENTS) {
            limited = true
            reference.boundary(GripBoundary.LIMIT)
            prediction = GripSide.UNKNOWN
            endRecording()
            return false
        }
        events.add(event)
        return true
    }

    private fun elapsed(): Long = SystemClock.elapsedRealtime() - startedAt

    private companion object {
        const val UI_QUIET_MS = 250L
        const val SESSION_IDLE_MS = 30_000L
        const val MAX_EVENTS = 12_000
    }
}
