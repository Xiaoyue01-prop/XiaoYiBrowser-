package com.example.webedge

/** Activity-confined one-shot for work scheduled behind the biometric startup gate. */
internal class ProtectedBrowserStartup {
    private var pending: (() -> Unit)? = null
    private var closed = false
    var started = false
        private set
    val hasPendingStart: Boolean get() = pending != null

    fun register(start: () -> Unit) {
        if (!closed && !started) pending = start
    }

    fun startOnce() {
        val start = pending ?: return
        pending = null
        // Existing callers use this flag during prewarm, before the mounted UI is ready.
        started = true
        start()
    }

    fun close() {
        closed = true
        pending = null
    }
}
