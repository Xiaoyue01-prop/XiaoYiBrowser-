package com.example.webedge

import java.util.concurrent.Executor

/** Bounded mailbox. The monitor guards delivery only; the consumer runs outside it. */
internal class TabSnapshotWriter<T : Any>(
    private val executor: Executor,
    private val write: (T, retry: () -> Boolean) -> Unit,
    private val onFailure: (Exception) -> Unit
) {
    private val lock = Any()
    private var running = false
    @Volatile var latest: T? = null
        private set

    fun submit(snapshot: T) {
        val start = synchronized(lock) {
            latest = snapshot
            if (running) false else {
                running = true
                true
            }
        }
        if (start) executor.execute(::drain)
    }

    private fun drain() {
        while (true) {
            val snapshot = checkNotNull(latest)
            val success = try {
                write(snapshot) { latest === snapshot }
                true
            } catch (error: Exception) {
                onFailure(error)
                false
            }
            synchronized(lock) {
                if (latest === snapshot) {
                    // Retain an unconfirmed snapshot for Activity recreation and a later publish.
                    // No spin/retry loop on permanent failure. A new submit restarts the writer.
                    if (success) latest = null
                    running = false
                    return
                }
            }
        }
    }
}
