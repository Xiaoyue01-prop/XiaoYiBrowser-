package com.example.webedge

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import java.util.UUID

/** Device-only probe. Emit numeric state and timing without URLs, headers or filenames. */
internal class DownloadRuntimeProbe(private val instrumentation: Instrumentation) {
    private val context = instrumentation.targetContext
    private val manager = requireNotNull(context.getSystemService(DownloadManager::class.java))
    private val connectivity = requireNotNull(context.getSystemService(ConnectivityManager::class.java))

    private data class Sample(val status: Int, val reason: Int, val bytes: Long, val total: Long) {
        val terminal: Boolean
            get() = status == DownloadManager.STATUS_SUCCESSFUL ||
                status == DownloadManager.STATUS_FAILED
    }

    fun run(arguments: Bundle) {
        var probeId: Long? = null
        val outcome = try {
            val timeout = (arguments.getString("seconds") ?: "180").toLong()
            require(timeout in 1..900)
            val mode = arguments.getString("download_probe")
            emit(
                "sdk=${Build.VERSION.SDK_INT} uid=${android.os.Process.myUid()} " +
                    "notificationGranted=${notificationGranted()} activeNetworkValidated=${networkValidated()}"
            )
            val existingIds = if (mode == "watch") readSamples().keys else emptySet()
            when (mode) {
                "watch" -> {
                    instrumentation.startActivitySync(
                        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    emit("Ready: start one download in Summit")
                }
                "minimal", "public" -> {
                    val uri = Uri.parse(requireNotNull(arguments.getString("fixture")))
                    require(uri.scheme == "https" && !uri.host.isNullOrBlank())
                    require(uri.userInfo == null && uri.encodedQuery == null && uri.encodedFragment == null)
                    val request = DownloadManager.Request(uri)
                    if (mode == "public") {
                        val name = "summit-probe-${UUID.randomUUID()}.bin"
                        request.setTitle(name)
                        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    }
                    probeId = manager.enqueue(request)
                    emit("Enqueued id=$probeId")
                }
                else -> error("Unknown probe mode")
            }
            monitor(probeId, existingIds, timeout)
        } catch (error: Exception) {
            "ERROR ${error.javaClass.simpleName}"
        } finally {
            probeId?.let { id ->
                runCatching { manager.remove(id) }.onFailure { emit("Cleanup error id=$id ${it.javaClass.simpleName}") }
            }
        }
        instrumentation.finish(
            if (outcome.startsWith("SUCCESSFUL")) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", outcome) }
        )
    }

    private fun monitor(id: Long?, existingIds: Set<Long>, timeout: Long): String {
        val start = SystemClock.elapsedRealtime()
        var watchedId = id
        var last: Sample? = null
        var lastNetwork: Boolean? = null
        var lastNotification: Boolean? = null
        var lastReport = -10_000L
        while (true) {
            val samples = readSamples(watchedId)
            if (watchedId == null) {
                val newIds = samples.keys - existingIds
                if (newIds.size > 1) return "AMBIGUOUS multiple new downloads"
                watchedId = newIds.singleOrNull()
            }
            val sample = samples[watchedId]
            val elapsed = SystemClock.elapsedRealtime() - start
            val validated = networkValidated()
            val notifications = notificationGranted()
            // Report status transitions immediately. Report byte progress at most every 10 s.
            if (sample?.status != last?.status || sample?.reason != last?.reason ||
                validated != lastNetwork || notifications != lastNotification || elapsed - lastReport >= 10_000L
            ) {
                emit(
                    "elapsedMs=$elapsed id=${watchedId ?: "-"} state=${statusName(sample?.status)} " +
                        "reason=${sample?.reason ?: "-"} bytes=${sample?.bytes ?: "-"} " +
                        "total=${sample?.total ?: "-"} activeNetworkValidated=$validated notificationGranted=$notifications"
                )
                last = sample
                lastReport = elapsed
                lastNetwork = validated
                lastNotification = notifications
            }
            if (sample?.terminal == true) return "${statusName(sample.status)} id=$watchedId reason=${sample.reason}"
            if (elapsed >= timeout * 1000L) return "TIMEOUT id=${watchedId ?: "-"} state=${statusName(sample?.status)}"
            SystemClock.sleep(250L)
        }
    }

    private fun readSamples(id: Long? = null): Map<Long, Sample> {
        val query = DownloadManager.Query()
        if (id != null) query.setFilterById(id)
        return checkNotNull(manager.query(query)).use { cursor ->
            val rowId = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val status = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val reason = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
            val bytes = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val total = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            buildMap {
                while (cursor.moveToNext()) {
                    put(cursor.getLong(rowId), Sample(
                        cursor.getInt(status), cursor.getInt(reason), cursor.getLong(bytes), cursor.getLong(total)
                    ))
                }
            }
        }
    }

    private fun notificationGranted() =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun networkValidated() =
        connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

    private fun emit(line: String) {
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "$line\n") })
    }

    private fun statusName(status: Int?) = when (status) {
        DownloadManager.STATUS_PENDING -> "PENDING"
        DownloadManager.STATUS_RUNNING -> "RUNNING"
        DownloadManager.STATUS_PAUSED -> "PAUSED"
        DownloadManager.STATUS_SUCCESSFUL -> "SUCCESSFUL"
        DownloadManager.STATUS_FAILED -> "FAILED"
        null -> "NO_ROW"
        else -> "UNKNOWN_$status"
    }
}
