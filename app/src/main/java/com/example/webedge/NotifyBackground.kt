package com.example.webedge

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.work.*
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal object NotifyBackground {
    private const val NAME = "summit-notify-hourly"
    private const val SYNC = "summit-notify-uploads"
    private const val NOW = "summit-notify-now"
    internal const val ONE_MINUTE_TEST = "summit-notify-one-minute"
    const val CHANNEL = "summit_notify_releases"
    private const val TAG = "SummitNotifyBackground"
    // Keep scheduling/cancellation ordered and off the Activity startup path.
    private val operations by lazy { Executors.newSingleThreadExecutor() }
    private val statusReader by lazy { Executors.newSingleThreadExecutor() }
    val checkLock = Mutex()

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
        if (!DeveloperTools.ENABLED) return@guarded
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
                statusReader.execute {
                    var state = "đang chờ"
                    for (i in 0 until 12) {
                        Thread.sleep(2000)
                        state = stateOf(app, NOW)
                        if (state != "đang chờ" && state != "đang chạy") break
                    }
                    report("Chạy ngay: $state · Lịch mỗi giờ: ${stateOf(app, NAME)}")
                }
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

    fun scheduleUploads(app: Context, session: String) = guarded("upload scheduling failed") {
        operations.execute {
            guarded("upload enqueue failed") enqueue@{
                if (AuthManager.account(app) != session) return@enqueue
                val work = OneTimeWorkRequestBuilder<NotifySyncWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setInputData(workDataOf("session" to session))
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(app).enqueueUniqueWork(SYNC, ExistingWorkPolicy.KEEP, work).result.get()
            }
        }
    }

    fun stop(c: Context) {
        guarded("cancel submission failed") {
            val app = c.applicationContext
            operations.execute {
                guarded("cancel failed") {
                    val manager = WorkManager.getInstance(app)
                    for (name in listOf(NAME, NOW, ONE_MINUTE_TEST, SYNC)) manager.cancelUniqueWork(name).result.get()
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
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val c = applicationContext
        val session = AuthManager.account(c)
        val testSession = inputData.getString("testSession")
        if (testSession != null && (!DeveloperTools.ENABLED || testSession != session.orEmpty())) return@withContext Result.success()
        fun mark(status: String) {
            val prefix = if (NotifyBackground.ONE_MINUTE_TEST in tags) "Thử 1 phút · " else ""
            NotifyLocalCheck.markWorker(c, session, prefix + status)
        }
        val account = session ?: run { mark("chưa đăng nhập (trong nền)"); return@withContext Result.success() }
        val subject = AuthManager.subjectFor(c, account) ?: return@withContext Result.success()
        val store = NotifyLocalStore.get(c)
        val active = { !isStopped && AuthManager.account(c) == account }
        try {
            NotifyBackground.checkLock.withLock {
                if (!active()) return@withLock Result.success()
                mark("đang đọc trên máy")
                NotifyCatalog.bootstrap(c, account) { AuthManager.backgroundRequest(c, account, "/v1/watches") }
                val nm = c.getSystemService(NotificationManager::class.java)
                NotifyMeNotifications.ensureChannel(nm)
                val alertLock = Mutex()
                suspend fun deliver() = alertLock.withLock {
                    if (c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
                        !nm.areNotificationsEnabled() || nm.getNotificationChannel(NotifyBackground.CHANNEL).importance == NotificationManager.IMPORTANCE_NONE) {
                        return@withLock
                    }
                    val prefetchDeadline = SystemClock.elapsedRealtime() + 30_000L
                    for (event in store.alerts(subject)) {
                        if (!NotifyReleaseDelivery.post(
                                c, nm, account, event.event(),
                                allowPrefetch = SystemClock.elapsedRealtime() < prefetchDeadline, active = active,
                            )) break
                        store.alertDone(subject, event.id)
                    }
                }
                deliver()
                val checked = NotifyLocalEngine(store).check(
                    subject, inputData.getBoolean("manual", false), active,
                    read = { NotifyLocalCheck.read(c, it) }, onNew = { deliver() },
                )
                mark("đã đọc ${checked} nguồn trên máy")
                Result.success()
            }
        } catch (e: CancellationException) { throw e }
        catch (e: SummitCloud.Failure) {
            mark("chưa tải được danh sách · ${e.code.take(40)}")
            if (e.code in notifyAuthFailures) Result.success() else Result.retry()
        } catch (e: Exception) {
            Log.e("SummitNotifyBackground", "Local check failed", e)
            mark("lỗi đọc trên máy")
            Result.retry()
        } finally {
            if (active() && store.hasUploads(subject)) NotifyBackground.scheduleUploads(c, account)
        }
    }
}

/** Only submits confirmed changes, without reading source websites or polling the server. */
class NotifySyncWorker(c: Context, params: WorkerParameters) : CoroutineWorker(c, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val c = applicationContext
        val account = inputData.getString("session") ?: return@withContext Result.success()
        val subject = AuthManager.subjectFor(c, account) ?: return@withContext Result.success()
        val active = { !isStopped && AuthManager.account(c) == account }
        try {
            if (NotifyUploadQueue(NotifyLocalStore.get(c)).drain(subject, active) {
                    val response = AuthManager.backgroundRequest(c, account, "/v1/sync-release", it)
                    if (!response.optBoolean("ok")) throw SummitCloud.Failure("invalid_response")
                }) Result.success() else Result.retry()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.w("SummitNotifyBackground", "Upload postponed", e)
            Result.retry()
        }
    }
}
