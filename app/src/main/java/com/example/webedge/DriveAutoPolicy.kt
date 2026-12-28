package com.example.webedge

/** Persist attempt times as well as successes, so resume and network failures cannot cause a loop. */
internal object DriveAutoPolicy {
    const val INTERVAL = 30 * 60 * 1000L

    fun pendingAfterMerge(merged: SyncData, transferred: SyncData) = merged != transferred

    fun remaining(now: Long, lastSuccess: Long, lastAttempt: Long): Long {
        // Ignore a stale clock reading after the user moves the system clock backwards.
        val last = maxOf(lastSuccess.takeIf { it in 1..now } ?: 0L, lastAttempt.takeIf { it in 1..now } ?: 0L)
        return if (last == 0L) 0L else (INTERVAL - (now - last)).coerceAtLeast(0L)
    }

    fun permitted(state: DrivePasskeyState, hasKey: Boolean, dirty: Boolean, foreground: Boolean,
                  privateMode: Boolean, unlocked: Boolean): Boolean =
        foreground && !privateMode && unlocked && dirty &&
            (state == DrivePasskeyState.OFF || (state == DrivePasskeyState.BOUND && hasKey))
}
