package com.example.webedge

/** Main-thread session state. Time is monotonic; no content is retained here. */
internal class LiveViewportState<T>(private val settleMs: Long = 500L) {
    var frame: T? = null; private set
    var revision = 0L; private set
    var touching = false; private set
    var paused = false; private set
    private var changedAt = 0L
    private var attempted = -1L

    fun invalidate(now: Long) { revision++; changedAt = now }
    fun observe(value: T?, now: Long): Boolean {
        if (frame == value) return false
        frame = value
        invalidate(now)
        return true
    }
    fun touch(value: Boolean, now: Long) {
        if (touching != value) { touching = value; invalidate(now) }
    }
    fun pause(value: Boolean, now: Long) {
        if (paused != value) { paused = value; invalidate(now) }
    }
    fun ready(now: Long): Boolean = frame != null && !touching && !paused &&
        attempted != revision && now - changedAt >= settleMs
    fun attempt(): Long { attempted = revision; return revision }
    fun valid(at: Long): Boolean = at == revision && frame != null && !touching && !paused
}
