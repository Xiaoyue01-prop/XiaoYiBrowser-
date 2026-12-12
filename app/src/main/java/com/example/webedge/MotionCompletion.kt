package com.example.webedge

/** Owns the join of the pop and contour springs for one generation of a transition. */
internal class MotionCompletion {
    var generation = 0
        private set

    private var remaining = 0
    private var callback: (() -> Unit)? = null

    fun start(end: () -> Unit): Int {
        cancel()
        remaining = 2
        callback = end
        return generation
    }

    fun arrived(token: Int) {
        if (token != generation || remaining == 0 || --remaining > 0) return
        val end = callback
        callback = null
        end?.invoke()
    }

    fun cancel() {
        generation++
        remaining = 0
        callback = null
    }
}
