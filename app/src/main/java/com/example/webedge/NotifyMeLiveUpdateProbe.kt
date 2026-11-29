package com.example.webedge

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast

/** Temporary local-only probe. No real monitoring, network, timer or foreground service. */
internal object NotifyMeLiveUpdateProbe {
    private const val ID = 0x4E4D
    const val ACTION_OPEN = "com.example.webedge.action.NOTIFY_ME_PROBE_OPEN"
    const val ACTION_LATER = "com.example.webedge.action.NOTIFY_ME_PROBE_LATER"
    private const val REQUEST_OPEN = 0x4E4E
    private const val REQUEST_LATER = 0x4E4F

    private fun manager(context: Context): NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun post(context: Context): String {
        val app = context.applicationContext
        val nm = manager(app)
        if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
            !nm.areNotificationsEnabled()) return "Chưa được phép gửi thông báo"
        NotifyMeNotifications.ensureChannel(nm)
        if (nm.getNotificationChannel(NotifyBackground.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            return "Kênh thông báo Notify Me đang bị tắt"
        }
        val open = PendingIntent.getActivity(app, REQUEST_OPEN, Intent(app, MainActivity::class.java).apply {
            action = ACTION_OPEN
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val later = PendingIntent.getBroadcast(app, REQUEST_LATER, Intent(app, NotifyMeProbeReceiver::class.java).apply {
            action = ACTION_LATER
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotifyMeNotifications.builder(app, "Đấu Phá Thương Khung", "Chương 129 đã phát hành · DEMO")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Xem sau", later).build())
            .addAction(Notification.Action.Builder(null, "Xem ngay", open).build())
        val allowed = NotifyMeNotifications.requestLiveUpdate(notification, nm, "129 mới")
        // Deliberately no setTimeoutAfter, no fake progress, no background loop.
        nm.notify(ID, notification.build())
        return if (allowed) "Đã gửi thông báo mẫu. Thoát Summit để kiểm tra đảo."
        else "Đã gửi thông báo thường: hệ thống chưa cho phép Live Update."
    }

    fun status(context: Context): String {
        val nm = manager(context)
        val active = nm.activeNotifications
        val n = active.firstOrNull { it.id == ID && it.tag == null }?.notification
        val real = active.filter { it.tag?.startsWith("summit-release:") == true }.map { it.notification }
        val realPromoted = real.count { (it.flags and Notification.FLAG_PROMOTED_ONGOING) != 0 }
        val realEligible = real.count { it.hasPromotableCharacteristics() }
        val realRequested = real.count { it.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING) }
        val enabled = nm.areNotificationsEnabled()
        val allowed = nm.canPostPromotedNotifications()
        val eligible = n?.hasPromotableCharacteristics()
        val promoted = n?.let { (it.flags and Notification.FLAG_PROMOTED_ONGOING) != 0 }
        fun label(value: Boolean?) = when (value) { true -> "Có"; false -> "Không"; null -> "—" }
        return "Thông báo được phép: ${label(enabled)}\n" +
            "Live Update được phép: ${label(allowed)}\n" +
            "Mức ưu tiên kênh Notify Me: ${nm.getNotificationChannel(NotifyBackground.CHANNEL)?.importance ?: "—"}\n" +
            "Thông báo mẫu đang tồn tại: ${label(n != null)}\n" +
            "Đủ đặc tính promote: ${label(eligible)}\n" +
            "FLAG_PROMOTED_ONGOING: ${label(promoted)}\n\n" +
            "Thông báo thật đang tồn tại: ${real.size}\n" +
            "Đã yêu cầu Live Update: $realRequested\n" +
            "Đủ đặc tính promote: $realEligible\n" +
            "Được hệ thống promote: $realPromoted"
    }

    fun cancel(context: Context) { manager(context).cancel(ID) }

    fun handleOpen(context: Context, intent: Intent?) {
        if (intent?.action == ACTION_OPEN) {
            cancel(context)
            // Fixed demo content only; no URL or browser navigation, no lock bypass.
            intent.action = null
            Toast.makeText(context, "DEMO: Xem ngay – đã kết thúc thông báo", Toast.LENGTH_SHORT).show()
        }
    }
}

/** Explicit, non-exported receiver; the Later action never launches an activity. */
class NotifyMeProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != NotifyMeLiveUpdateProbe.ACTION_LATER) return
        NotifyMePreviewLater.saveDemo()
        NotifyMeLiveUpdateProbe.cancel(context)
        Toast.makeText(context, "DEMO: Đã lưu vào Xem sau", Toast.LENGTH_SHORT).show()
    }
}
