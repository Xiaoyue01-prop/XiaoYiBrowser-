package com.example.webedge

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Main-thread only. Callers supply fixed event labels, booleans and durations.
 * No Activity, WebView, tab, page data, Logcat or persistent storage.
 * A callback keeps its original session token, never the event buffer.
 */
internal class MenuTabsTrace private constructor(
    private val session: Any,
    private val run: Int,
    private val started: Long
) {
    val isActive get() = active === session && recording

    fun mark(event: String) {
        if (!isActive) return
        val now = SystemClock.uptimeMillis()
        if (lines.size == CAPACITY) {
            lines.removeFirst()
            dropped++
        }
        lines.addLast("run=$run tMs=${now - origin} dtMs=${now - started} $event")
    }

    companion object {
        const val ENABLED = true
        const val SECONDS = 60
        const val CAPACITY = 512
        private val handler = Handler(Looper.getMainLooper())
        private val expire = Runnable { stop() }
        private val lines = ArrayDeque<String>()
        private var active: Any? = null
        private var expiresAt = 0L
        private var origin = 0L
        private var serial = 0
        private var dropped = 0
        val count get() = lines.size
        val recording: Boolean
            get() {
                // Also expire across deep sleep or a blocked main thread.
                if (active != null && SystemClock.elapsedRealtime() >= expiresAt) stop()
                return active != null
            }

        fun start() {
            reset()
            origin = SystemClock.uptimeMillis()
            expiresAt = SystemClock.elapsedRealtime() + SECONDS * 1000L
            active = Any()
            handler.postDelayed(expire, SECONDS * 1000L)
        }

        fun begin(): MenuTabsTrace? {
            if (!recording) return null
            return MenuTabsTrace(active ?: return null, ++serial, SystemClock.uptimeMillis())
                .also { it.mark("select") }
        }

        fun stop() {
            if (active == null) return
            active = null
            handler.removeCallbacks(expire)
        }

        fun reset() {
            stop()
            lines.clear()
            serial = 0
            dropped = 0
        }

        fun report(): String? {
            if (recording || lines.isEmpty()) return null
            return lines.joinToString(
                separator = "\n",
                prefix = "Summit V7 MenuTabs | uptimeMillis relative to session (tMs) and selection (dtMs) | dropped=$dropped\n",
                postfix = "\n"
            )
        }
    }
}
