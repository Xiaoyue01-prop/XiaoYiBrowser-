package com.example.webedge

import java.lang.ref.WeakReference
import java.util.concurrent.Executor

internal object ThumbnailLoadPriority {
    const val ACTIVE = 0
    const val VISIBLE = 1
    const val BUFFER = 2
}

internal class ThumbnailLoadHandle<T> internal constructor(
    private val cancelAction: () -> Unit,
    private val promoteAction: (Int) -> Unit
) {
    fun cancel() = cancelAction()
    fun promote(priority: Int) = promoteAction(priority)
}

/**
 * One UI lifecycle's collection of thumbnail requests. Closing the scope cancels every
 * pending main-thread callback, so a destroyed Activity/card cannot publish a late bitmap.
 */
internal class ThumbnailRequestScope {
    private val handles = ArrayList<ThumbnailLoadHandle<*>>()
    private var closed = false
    val isClosed: Boolean get() = closed

    fun <T> track(handle: ThumbnailLoadHandle<T>?): ThumbnailLoadHandle<T>? {
        if (handle == null) return null
        if (closed) {
            handle.cancel()
            return null
        }
        handles.add(handle)
        return handle
    }

    fun cancel(handle: ThumbnailLoadHandle<*>?) {
        if (handle == null) return
        handles.remove(handle)
        handle.cancel()
    }

    fun close() {
        if (closed) return
        closed = true
        val pending = handles.toList()
        handles.clear()
        for (handle in pending) handle.cancel()
    }
}

/**
 * Small main-thread priority queue whose actual decrypt/decode jobs run one at a time on the
 * supplied single-thread executor. The background task only captures the repository loader,
 * primitives and a weak reference to this main-thread owner, never UI callbacks/views.
 */
internal class RestoredThumbnailLoader<T>(
    private val executor: Executor,
    private val dispatchMain: (Runnable) -> Unit,
    private val load: (tabId: Long, version: Long) -> T?,
    private val discard: (T) -> Unit = {}
) {
    private data class Key(val tabId: Long, val version: Long)

    private class Subscription<T>(
        val key: Key,
        var priority: Int,
        val onLoaded: (T) -> Boolean,
        var active: Boolean = true
    )

    private class Job<T>(val key: Key) {
        val subscribers = ArrayList<Subscription<T>>()
        var priority: Int = Int.MAX_VALUE
        var running: Boolean = false
        var runId: Long = 0L
        var order: Long = 0L
    }

    private val jobs = HashMap<Key, Job<T>>()
    private val missing = LinkedHashSet<Key>()
    private var runningKey: Key? = null
    private var runningRunId = 0L
    private var runSequence = 0L
    private var orderSequence = 0L

    fun request(tabId: Long, version: Long, priority: Int, onLoaded: (T) -> Boolean): ThumbnailLoadHandle<T> {
        if (tabId <= 0L || version <= 0L) {
            return ThumbnailLoadHandle(cancelAction = {}, promoteAction = { _ -> })
        }
        val key = Key(tabId, version)
        if (key in missing) {
            return ThumbnailLoadHandle(cancelAction = {}, promoteAction = { _ -> })
        }
        val subscription = Subscription(key, priority, onLoaded)
        val handle = ThumbnailLoadHandle<T>(
            cancelAction = { cancel(subscription) },
            promoteAction = { next -> promote(subscription, next) }
        )
        val existing = jobs[key]
        if (existing == null) {
            val job = Job<T>(key)
            job.subscribers.add(subscription)
            job.priority = priority
            job.order = ++orderSequence
            jobs[key] = job
        } else {
            existing.subscribers.add(subscription)
            if (priority < existing.priority) existing.priority = priority
        }
        pump()
        return handle
    }

    private fun cancel(subscription: Subscription<T>) {
        if (!subscription.active) return
        subscription.active = false
        val job = jobs[subscription.key] ?: return
        job.subscribers.remove(subscription)
        if (job.subscribers.isEmpty()) {
            jobs.remove(subscription.key)
        } else {
            job.priority = job.subscribers.minOf { it.priority }
        }
    }

    private fun promote(subscription: Subscription<T>, priority: Int) {
        if (!subscription.active || priority >= subscription.priority) return
        subscription.priority = priority
        val job = jobs[subscription.key] ?: return
        job.priority = job.subscribers.minOf { it.priority }
    }

    private fun pump() {
        if (runningKey != null) return
        var next: Job<T>? = null
        for (job in jobs.values) {
            if (job.running || job.subscribers.isEmpty()) continue
            val current = next
            if (current == null || job.priority < current.priority ||
                (job.priority == current.priority && job.order < current.order)) {
                next = job
            }
        }
        val selected = next ?: return
        selected.running = true
        val runId = ++runSequence
        selected.runId = runId
        val key = selected.key
        runningKey = key
        runningRunId = runId
        val loaderRef = WeakReference(this)
        val loader = load
        val dispatch = dispatchMain
        val work = Runnable {
            val result = try {
                loader(key.tabId, key.version)
            } catch (_: Exception) {
                null
            }
            dispatch(Runnable {
                loaderRef.get()?.complete(key, runId, result)
            })
        }
        executor.execute(work)
    }

    private fun complete(key: Key, runId: Long, result: T?) {
        if (runningKey != key || runningRunId != runId) {
            if (result != null) discard(result)
            return
        }
        val job = jobs[key]
        if (job == null || !job.running || job.runId != runId) {
            runningKey = null
            runningRunId = 0L
            if (result != null) discard(result)
            pump()
            return
        }
        job.running = false
        jobs.remove(key)
        val subscribers = ArrayList(job.subscribers)
        job.subscribers.clear()
        for (subscriber in subscribers) subscriber.active = false
        if (result == null) {
            rememberMissing(key)
        } else {
            var consumed = false
            for (subscriber in subscribers) {
                try {
                    if (subscriber.onLoaded(result)) consumed = true
                } catch (_: Exception) {
                    // A stale UI callback must not stop the remaining queue.
                }
            }
            if (!consumed) discard(result)
        }
        runningKey = null
        runningRunId = 0L
        pump()
    }

    private fun rememberMissing(key: Key) {
        if (missing.size >= MAX_MISSING) {
            val iterator = missing.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        missing.add(key)
    }

    private companion object {
        const val MAX_MISSING = 512
    }
}

/** Metadata guards shared by request-time checks and the final main-thread publish. */
internal object RestoredThumbnailPolicy {
    fun canApply(
        ownedNormal: Boolean,
        isPrivate: Boolean,
        id: Long,
        url: String,
        thumbnailUrl: String?,
        thumbnailVersion: Long,
        hasThumbnail: Boolean,
        expectedId: Long,
        expectedUrl: String,
        expectedVersion: Long
    ): Boolean =
        ownedNormal && !isPrivate && id > 0L && expectedId == id &&
            expectedVersion > 0L && thumbnailVersion == expectedVersion &&
            expectedUrl.isNotBlank() && url == expectedUrl && thumbnailUrl == expectedUrl &&
            !hasThumbnail
}
