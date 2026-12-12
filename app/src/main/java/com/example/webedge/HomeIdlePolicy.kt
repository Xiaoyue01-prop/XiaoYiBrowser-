package com.example.webedge

/** Fixed startup UX policy; deliberately not exposed as a setting. */
internal object HomeIdlePolicy {
    const val TIMEOUT_MS = 60 * 60 * 1000L

    fun shouldOpen(stoppedAt: Long, now: Long): Boolean =
        stoppedAt > 0L && now >= stoppedAt && now - stoppedAt >= TIMEOUT_MS
}
