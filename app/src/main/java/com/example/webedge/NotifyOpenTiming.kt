package com.example.webedge

/** Monotonic transition and preparation budgets, measured from the same tap. */
internal object NotifyOpenTiming {
    const val MIN_PHASE_TWO_MS = 3_000L
    const val MAX_PHASE_TWO_MS = 5_000L
    const val CONNECTION_CHECK_MS = 200L

    fun remainingMillis(startedAt: Long, now: Long): Long =
        (MIN_PHASE_TWO_MS - (now - startedAt).coerceAtLeast(0L)).coerceAtLeast(0L)

    fun remainingBudgetMillis(startedAt: Long, now: Long): Long =
        (MAX_PHASE_TWO_MS - (now - startedAt).coerceAtLeast(0L)).coerceAtLeast(0L)
}
