package com.example.webedge

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Cloud reads occur only on bootstrap or during an explicit catalog operation. */
internal object NotifyCatalog {
    private val lock = Mutex()

    fun subject(context: Context, account: String?) =
        account?.let { AuthManager.subjectFor(context, it) } ?: throw SummitCloud.Failure("google_account_mismatch")

    suspend fun bootstrap(context: Context, account: String, request: suspend () -> JSONObject) = lock.withLock {
        val store = NotifyLocalStore.get(context)
        if (!store.initialized(subject(context, account))) replace(context, account, request())
    }

    suspend fun refresh(context: Context, account: String?, request: suspend () -> JSONObject) = lock.withLock {
        replace(context, account, request())
    }

    private suspend fun replace(context: Context, account: String?, response: JSONObject) {
        withContext(Dispatchers.IO) {
            val rows = response.getJSONArray("watches")
            val watches = (0 until rows.length()).map { NotifyWatch.fromCloud(rows.getJSONObject(it)) }
            NotifyLocalStore.get(context).replace(subject(context, account), watches)
        }
    }

    suspend fun add(context: Context, account: String?, request: suspend () -> JSONObject): NotifyWatch = lock.withLock {
        val watch = NotifyWatch.fromCloud(request().getJSONObject("watch"))
        withContext(Dispatchers.IO) { NotifyLocalStore.get(context).put(subject(context, account), watch) }
        watch
    }

    suspend fun delete(context: Context, account: String?, id: String, request: suspend () -> Unit) = lock.withLock {
        request()
        withContext(Dispatchers.IO) { NotifyLocalStore.get(context).remove(subject(context, account), id) }
    }
}

internal class NotifyLocalEngine(private val store: NotifyLocalStore) {
    companion object {
        private const val MIN_GAP_MS = 45 * 60_000L
        private const val MAX_CHECK_TIME_MS = 7 * 60_000L
    }

    /** Lowest last-attempt time first, including sources that timed out or failed. */
    suspend fun check(
        subject: String,
        manual: Boolean,
        active: () -> Boolean,
        read: suspend (NotifyWatch) -> NotifyLocalCheck.Page,
        onNew: suspend () -> Unit,
        now: () -> Long = System::currentTimeMillis,
        elapsed: () -> Long = SystemClock::elapsedRealtime,
        timeBudget: Long = MAX_CHECK_TIME_MS,
    ): Int = coroutineScope {
        val start = elapsed()
        var checked = 0
        val cutoff = now() - MIN_GAP_MS
        val due = store.watches(subject).filter { manual || it.checkedAt > now() || it.checkedAt <= cutoff }
        for (batch in due.chunked(3)) {
            if (!active() || elapsed() - start >= timeBudget) break
            checked += batch.map { watch ->
                async {
                    val page = try { read(watch) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        Log.w("SummitNotifyLocal", "Source read failed", e)
                        NotifyLocalCheck.Page("read_error")
                    } catch (e: LinkageError) {
                        Log.w("SummitNotifyLocal", "WebView unavailable", e)
                        NotifyLocalCheck.Page("webview_error")
                    }
                    if (!active()) return@async 0
                    val found = if (page.state == "ok") page.links?.let { NotifyReleaseNumber.latest(watch, it) } else null
                    val status = when {
                        page.state != "ok" -> page.state
                        found == null -> "empty"
                        found.number < watch.latest -> "regressed"
                        else -> "ok"
                    }
                    if (store.record(subject, watch, found, status, now())) onNew()
                    1
                }
            }.awaitAll().sum()
        }
        checked
    }
}

internal val notifyAuthFailures = setOf("google_token_missing", "google_sign_in_required", "google_account_mismatch",
    "session_ended", "session_expired", "unauthorized")

internal class NotifyUploadQueue(private val store: NotifyLocalStore) {
    /** The caller is a separate WorkManager job. An empty queue never invokes transport. */
    suspend fun drain(subject: String, active: () -> Boolean, send: suspend (JSONObject) -> Unit): Boolean {
        val deadline = SystemClock.elapsedRealtime() + 120_000
        for (item in store.uploads(subject).take(40)) {
            if (!active()) return true
            if (SystemClock.elapsedRealtime() >= deadline) return false
            try {
                send(item.upload())
                if (!active()) return true
                store.uploadDone(subject, item.id)
            } catch (e: SummitCloud.Failure) {
                if (!active()) return true
                when (e.code) {
                    "watch_not_found" -> store.remove(subject, item.watchId)
                    "url_not_allowed", "no_numbered_release", "invalid_observation", "body_too_large" ->
                        store.uploadRejected(subject, item.id, e.code)
                    else -> return e.code in notifyAuthFailures
                }
            }
        }
        return !store.hasUploads(subject)
    }
}
