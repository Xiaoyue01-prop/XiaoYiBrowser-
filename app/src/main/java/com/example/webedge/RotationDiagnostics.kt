package com.example.webedge

import android.app.Activity
import android.hardware.SensorManager
import android.os.SystemClock
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.View
import android.view.ViewTreeObserver

/** Manual, local-only timing probe. No orientation requests, delays, redraws or animation changes. */
internal class RotationDiagnostics(private val activity: Activity) {
    private var root: View? = null
    private var session = 0L
    private var listener: OrientationEventListener? = null
    private var preDraw: ViewTreeObserver.OnPreDrawListener? = null
    private var preDrawObserver: ViewTreeObserver? = null
    private var reasons = ""
    private var sample = 0L
    private var lastDisplayRotation: Int? = null
    private var lastAngleBand = -1
    private var lastAngle = -1
    private var lastSensorLogUs = 0L

    private var capture: RotationCapture? = null
    val isRecording: Boolean get() = session != 0L
    fun snapshot(): RotationCapture.Snapshot = capture?.snapshot() ?: RotationCapture.Snapshot(emptyList(), 0)

    fun start(view: View): Boolean {
        if (!DeveloperTools.ENABLED) return false
        if (session != 0L || activeSession != 0L) return false
        root = view
        session = nowUs()
        val buffer = RotationCapture(session)
        capture = buffer
        activeCapture = buffer
        activeSession = session
        lastDisplayRotation = view.display?.rotation
        lastAngleBand = -1
        lastAngle = -1
        lastSensorLogUs = 0L
        sample = 0L
        val autoRotate = runCatching {
            Settings.System.getInt(activity.contentResolver, Settings.System.ACCELEROMETER_ROTATION, -1)
        }.getOrDefault(-1)
        val orientation = object : OrientationEventListener(activity, SensorManager.SENSOR_DELAY_GAME) {
            override fun onOrientationChanged(angle: Int) {
                if (session == 0L) return
                // Raw device orientation, not a prediction of when WindowManager will rotate.
                if (angle == OrientationEventListener.ORIENTATION_UNKNOWN) {
                    if (lastAngleBand != -1) mark("SENSOR_UNKNOWN")
                    lastAngleBand = -1
                    lastAngle = -1
                    return
                }
                val now = nowUs()
                val band = angle / 15
                // Log crossings with a small rate limit, plus a heartbeat during movement.
                // No per-frame sensor log at rest. Raw degrees disambiguate left/right.
                val moved = lastAngle < 0 || angularDistance(angle, lastAngle) >= 5
                if (lastAngleBand == -1 || (band != lastAngleBand && now - lastSensorLogUs >= 30_000L) ||
                    (moved && now - lastSensorLogUs >= 100_000L)) {
                    emit(session, "SENSOR", "angle=$angle band=$band rot=${root?.display?.rotation ?: -1}", now)
                    lastAngleBand = band
                    lastAngle = angle
                    lastSensorLogUs = now
                }
            }
        }
        listener = orientation
        val available = orientation.canDetectOrientation()
        mark("START", "autoRotate=$autoRotate sensor=$available refreshHz=${view.display?.refreshRate ?: 0f}")
        if (available) orientation.enable()
        return true
    }

    fun stop(reason: String = "manual") {
        if (session == 0L) return
        mark("STOP", "reason=$reason")
        listener?.disable()
        listener = null
        removePreDraw()
        if (activeSession == session) {
            activeSession = 0L
            activeCapture = null
            activeRail = 0L
        }
        session = 0L
        root = null
        reasons = ""
    }

    fun displayChanged() {
        if (session == 0L) return
        val rotation = root?.display?.rotation
        if (rotation == lastDisplayRotation) return // refresh rate alone is not a rotation
        mark("DISPLAY_CALLBACK", "oldRot=${lastDisplayRotation ?: -1} newRot=${rotation ?: -1}")
        lastDisplayRotation = rotation
        requestFrameSample("display")
    }

    fun mark(event: String, detail: String = "") {
        if (session == 0L) return
        val view = root ?: return
        emit(session, event, "rot=${view.display?.rotation ?: -1} config=${activity.resources.configuration.orientation} w=${view.width} h=${view.height} $detail")
    }

    /** A pre-draw and (HWUI only) frame submission, NOT SurfaceFlinger presentation or rotation end. */
    fun requestFrameSample(reason: String) {
        if (session == 0L) return
        val view = root ?: return
        reasons = if (reasons.isEmpty()) reason else "$reasons,$reason"
        if (preDraw != null) return
        val observer = view.viewTreeObserver
        if (!observer.isAlive) return
        val callback = ViewTreeObserver.OnPreDrawListener {
            removePreDraw()
            val token = session
            val id = ++sample
            val detail = "sample=$id reason=$reasons rot=${view.display?.rotation ?: -1} config=${activity.resources.configuration.orientation} w=${view.width} h=${view.height}"
            reasons = ""
            if (token != 0L) {
                emit(token, "PRE_DRAW", detail)
                if (view.isHardwareAccelerated && view.viewTreeObserver.isAlive) {
                    // Capture only immutable metadata; do not retain Activity in a queued callback.
                    view.viewTreeObserver.registerFrameCommitCallback(Runnable {
                        if (activeSession == token) emit(token, "FRAME_COMMIT", detail)
                    })
                }
            }
            true
        }
        preDraw = callback
        preDrawObserver = observer
        observer.addOnPreDrawListener(callback)
    }

    private fun removePreDraw() {
        val callback = preDraw
        if (callback != null) {
            val observer = preDrawObserver
            if (observer?.isAlive == true) observer.removeOnPreDrawListener(callback)
            else root?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(callback)
        }
        preDraw = null
        preDrawObserver = null
    }

    companion object {
        @Volatile private var activeCapture: RotationCapture? = null
        @Volatile private var activeSession = 0L
        // Rail callbacks are UI-thread only. No references to views or activity are retained.
        private var activeRail = 0L
        private fun nowUs() = SystemClock.elapsedRealtimeNanos() / 1_000L
        private fun angularDistance(a: Int, b: Int): Int {
            val d = kotlin.math.abs(a - b)
            return minOf(d, 360 - d)
        }
        private fun emit(session: Long, event: String, detail: String = "", time: Long = nowUs()) {
            activeCapture?.append(session, time, event, detail)
        }

        fun railStart(show: Boolean): Long {
            val s = activeSession
            if (s == 0L) return 0L
            val previous = activeRail
            val id = nowUs()
            activeRail = id
            if (previous != 0L) emit(s, "RAIL_INTERRUPTED", "rail=$previous next=$id")
            emit(s, "RAIL_REQUEST", "rail=$id show=$show", id)
            return id
        }
        fun railSettled(id: Long, show: Boolean) {
            val s = activeSession
            if (s == 0L || id == 0L || activeRail != id) return
            activeRail = 0L
            emit(s, "RAIL_SETTLED", "rail=$id show=$show")
        }
        fun railSnap(show: Boolean) {
            val s = activeSession
            if (s == 0L || activeRail == 0L) return
            val id = activeRail
            activeRail = 0L
            emit(s, "RAIL_SNAP", "rail=$id show=$show")
        }
        fun fusionLayer(active: Boolean) {
            val s = activeSession
            if (s != 0L) emit(s, if (active) "FUSION_LAYER_ON" else "FUSION_LAYER_OFF", "rail=$activeRail")
        }
    }
}
