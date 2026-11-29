package com.example.webedge

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.work.*
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal object NotifyBackground {
    private const val NAME = "summit-notify-hourly"
    const val CHANNEL = "summit_notify_releases"
    private const val TAG = "SummitNotifyBackground"
    // Keep scheduling/cancellation ordered and off the Activity startup path.
    private val operations by lazy { Executors.newSingleThreadExecutor() }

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

    /** One immediate run of the same worker, for testing. Reports what WorkManager did with it. */
    fun runNow(c: Context, report: (String) -> Unit) = guarded("run now submission failed") {
        val app = c.applicationContext
        operations.execute {
            try {
                val work = OneTimeWorkRequestBuilder<NotifyReleaseWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setInputData(workDataOf("manual" to true)).build()
                WorkManager.getInstance(app).enqueueUniqueWork("summit-notify-now", ExistingWorkPolicy.REPLACE, work).result.get()
                var state = "đang chờ"
                for (i in 0 until 12) {
                    Thread.sleep(2000)
                    state = stateOf(app, "summit-notify-now")
                    if (state != "đang chờ" && state != "đang chạy") break
                }
                report("Chạy ngay: $state · Lịch mỗi giờ: ${stateOf(app, NAME)}")
            } catch (e: Exception) { Log.e(TAG, "run now failed", e); report("Không xếp được lịch: " + e.javaClass.simpleName) }
            catch (e: LinkageError) { Log.e(TAG, "run now failed", e); report("Không xếp được lịch: " + e.javaClass.simpleName) }
        }
    }

    fun stop(c: Context) {
        guarded("cancel submission failed") {
            val app = c.applicationContext
            operations.execute {
                guarded("cancel failed") {
                    WorkManager.getInstance(app).cancelUniqueWork(NAME).result.get()
                }
            }
        }
        guarded("local state cleanup failed") { NotifyLocalCheck.clear(c) }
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
        NotifyLocalCheck.markWorker(c, "bắt đầu")
        val account = AuthManager.account(c) ?: run { NotifyLocalCheck.markWorker(c, "chưa đăng nhập (trong nền)"); return Result.success() }
        val manual = inputData.getBoolean("manual", false)
        NotifyLocalCheck.markWorker(c, "đang chạy")
        return try {
            // Sources that refuse the cloud Worker (403 / challenge) are read by a WebView on this device first.
            try { NotifyLocalCheck.run(c, account, manual) { !isStopped && AuthManager.account(c) == account } }
            catch (e: CancellationException) { throw e }
            catch (e: SummitCloud.Failure) { throw e }
            catch (e: Exception) { Log.e("SummitNotifyLocal", "local check failed", e) }
            catch (e: LinkageError) { Log.e("SummitNotifyLocal", "local check failed", e) }
            AuthManager.backgroundRequest(c, account, "/v1/check", JSONObject())
            val events = AuthManager.backgroundRequest(c, account, "/v1/events").getJSONArray("events")
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(NotifyBackground.CHANNEL, "Notify Me", NotificationManager.IMPORTANCE_DEFAULT))
            if (c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED || !nm.areNotificationsEnabled() || nm.getNotificationChannel(NotifyBackground.CHANNEL).importance == NotificationManager.IMPORTANCE_NONE) { NotifyLocalCheck.markWorker(c, "xong, nhưng thiếu quyền thông báo"); return Result.success() }
            for (i in 0 until events.length()) {
                val e = events.getJSONObject(i)
                val id = e.getString("id")
                if (AuthManager.account(c) != account || isStopped) return Result.success()
                val tag = "summit-release:$id"
                val unit = if (e.optString("kind") == "episode") "Tập" else "Chương"
                val n = Notification.Builder(c, NotifyBackground.CHANNEL).setSmallIcon(R.drawable.ic_stat_reader)
                    .setContentTitle(e.optString("title")).setContentText("$unit ${e.optString("number")} đã phát hành")
                    .setAutoCancel(true).setOnlyAlertOnce(true).build()
                nm.notify(tag, 1, n)
                if (AuthManager.account(c) != account) { nm.cancel(tag, 1); return Result.success() }
                AuthManager.backgroundRequest(c, account, "/v1/events/ack", JSONObject().put("id", id))
            }
            NotifyLocalCheck.markWorker(c, "xong")
            Result.success()
        } catch (e: CancellationException) { throw e }
        catch (e: SummitCloud.Failure) {
            NotifyLocalCheck.markWorker(c, "lỗi " + e.code.take(40))
            if (e.code in setOf("google_token_missing", "google_sign_in_required", "google_account_mismatch", "session_ended", "session_expired", "unauthorized")) Result.success() else Result.retry()
        } catch (_: Exception) { NotifyLocalCheck.markWorker(c, "lỗi chung"); Result.retry() }
    }
}
