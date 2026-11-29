package com.example.webedge

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.work.*
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal object NotifyBackground {
    private const val NAME = "summit-notify-hourly"
    private const val NOW = "summit-notify-now"
    internal const val ONE_MINUTE_TEST = "summit-notify-one-minute"
    const val CHANNEL = "summit_notify_releases"
    private const val TAG = "SummitNotifyBackground"
    // Keep scheduling/cancellation ordered and off the Activity startup path.
    private val operations by lazy { Executors.newSingleThreadExecutor() }
    val deliveryLock = Mutex()

    private fun guarded(action: String, block: () -> Unit) {
        try { block() }
        catch (e: Exception) { Log.e(TAG, action, e) }
        catch (e: LinkageError) { Log.e(TAG, action, e) }
    }

    fun schedule(c: Context) = guarded("schedule submission failed") {
        val app = c.applicationContext
        val expected = AuthManager.account(app) ?: return@guarded
        operations.execute {
            guarded("schedule failed") scheduleWork@{
                if (AuthManager.account(app) != expected) return@scheduleWork
                val work = PeriodicWorkRequestBuilder<NotifyReleaseWorker>(1, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
                WorkManager.getInstance(app)
                    .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, work)
                    .result.get()
            }
        }
    }

    private fun stateOf(app: Context, name: String): String = try {
        val infos = WorkManager.getInstance(app).getWorkInfosForUniqueWork(name).get()
        if (infos.isEmpty()) "không có" else when (infos.first().state) {
            WorkInfo.State.ENQUEUED -> "đang chờ"
            WorkInfo.State.RUNNING -> "đang chạy"
            WorkInfo.State.SUCCEEDED -> "đã xong"
            WorkInfo.State.FAILED -> "thất bại"
            WorkInfo.State.BLOCKED -> "bị chặn"
            WorkInfo.State.CANCELLED -> "đã hủy"
        }
    } catch (e: Exception) { "không đọc được" }

    fun runTest(c: Context, afterOneMinute: Boolean, report: (String) -> Unit) = guarded("test submission failed") {
        val app = c.applicationContext
        val session = AuthManager.account(app).orEmpty()
        operations.execute {
            try {
                val builder = OneTimeWorkRequestBuilder<NotifyReleaseWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setInputData(workDataOf("manual" to true, "testSession" to session))
                val name = if (afterOneMinute) ONE_MINUTE_TEST else NOW
                if (afterOneMinute) builder.setInitialDelay(1, TimeUnit.MINUTES).addTag(ONE_MINUTE_TEST)
                WorkManager.getInstance(app).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, builder.build()).result.get()
                if (afterOneMinute) {
                    report("Đã xếp lịch thử sau 1 phút. Có thể đưa ứng dụng xuống nền.")
                    return@execute
                }
                var state = "đang chờ"
                for (i in 0 until 12) {
                    Thread.sleep(2000)
                    state = stateOf(app, NOW)
                    if (state != "đang chờ" && state != "đang chạy") break
                }
                report("Chạy ngay: $state · Lịch mỗi giờ: ${stateOf(app, NAME)}")
            } catch (e: Exception) { reportScheduleFailure(e, report) }
            catch (e: LinkageError) { reportScheduleFailure(e, report) }
        }
    }

    private fun reportScheduleFailure(error: Throwable, report: (String) -> Unit) {
        Log.e(TAG, "test scheduling failed", error)
        val cause = generateSequence(error) { it.cause }.last()
        val detail = if (cause is NoSuchMethodException) " · ${cause.message.orEmpty().take(160)}" else ""
        report("Không xếp được lịch: ${cause.javaClass.simpleName}$detail")
    }

    fun stop(c: Context) {
        guarded("cancel submission failed") {
            val app = c.applicationContext
            operations.execute {
                guarded("cancel failed") {
                    val manager = WorkManager.getInstance(app)
                    for (name in listOf(NAME, NOW, ONE_MINUTE_TEST)) manager.cancelUniqueWork(name).result.get()
                }
            }
        }
        guarded("local state cleanup failed") { NotifyLocalCheck.clear(c) }
        guarded("release options cleanup failed") { NotifyReleaseOptions.clear(c) }
        // A scheduler failure must never prevent local sign-out or notification cleanup.
        guarded("notification cleanup failed") {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.activeNotifications.filter { it.tag?.startsWith("summit-release:") == true }
                .forEach { nm.cancel(it.tag, it.id) }
        }
    }
}

class NotifyReleaseWorker(c: Context, params: WorkerParameters) : CoroutineWorker(c, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        val session = AuthManager.account(c)
        val testSession = inputData.getString("testSession")
        if (testSession != null && testSession != session.orEmpty()) return Result.success()
        fun mark(status: String) {
            val prefix = if (NotifyBackground.ONE_MINUTE_TEST in tags) "Thử 1 phút · " else ""
            NotifyLocalCheck.markWorker(c, prefix + status)
        }
        mark("bắt đầu")
        val account = session ?: run { mark("chưa đăng nhập (trong nền)"); return Result.success() }
        val manual = inputData.getBoolean("manual", false)
        mark("đang chạy")
        return try {
            // Sources that refuse the cloud Worker (403 / challenge) are read by a WebView on this device first.
            try { NotifyLocalCheck.run(c, account, manual) { !isStopped && AuthManager.account(c) == account } }
            catch (e: CancellationException) { throw e }
            catch (e: SummitCloud.Failure) { throw e }
            catch (e: Exception) { Log.e("SummitNotifyLocal", "local check failed", e) }
            catch (e: LinkageError) { Log.e("SummitNotifyLocal", "local check failed", e) }
            AuthManager.backgroundRequest(c, account, "/v1/check", JSONObject())
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(NotifyBackground.CHANNEL, "Notify Me", NotificationManager.IMPORTANCE_DEFAULT))
            if (c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED || !nm.areNotificationsEnabled() || nm.getNotificationChannel(NotifyBackground.CHANNEL).importance == NotificationManager.IMPORTANCE_NONE) { mark("xong, nhưng thiếu quyền thông báo"); return Result.success() }
            // A periodic check and a manual test can overlap. Read the queue inside the lock.
            NotifyBackground.deliveryLock.withLock {
                val events = AuthManager.backgroundRequest(c, account, "/v1/events").getJSONArray("events")
                // Still deliver all alerts when a large backlog would take too long to prefetch.
                val prefetchDeadline = SystemClock.elapsedRealtime() + 30_000L
                for (i in 0 until events.length()) {
                    val event = events.getJSONObject(i)
                    val posted = NotifyReleaseDelivery.post(
                        c, nm, account, event, allowPrefetch = SystemClock.elapsedRealtime() < prefetchDeadline,
                    ) {
                        !isStopped && AuthManager.account(c) == account
                    }
                    if (!posted) return Result.success()
                    AuthManager.backgroundRequest(c, account, "/v1/events/ack", JSONObject().put("id", event.getString("id")))
                }
            }
            mark("xong")
            Result.success()
        } catch (e: CancellationException) { throw e }
        catch (e: SummitCloud.Failure) {
            mark("lỗi " + e.code.take(40))
            if (e.code in setOf("google_token_missing", "google_sign_in_required", "google_account_mismatch", "session_ended", "session_expired", "unauthorized")) Result.success() else Result.retry()
        } catch (_: Exception) { mark("lỗi chung"); Result.retry() }
    }
}
