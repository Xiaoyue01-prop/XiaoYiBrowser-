package com.example.webedge

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import android.util.Log
import android.widget.Toast

/** Local-only probe using the same Live Update and direct opening as real releases. */
internal object NotifyMeLiveUpdateProbe {
    private const val ID = 0x4E4D
    const val ACTION_OPEN = "com.example.webedge.action.NOTIFY_ME_PROBE_OPEN"
    const val ACTION_LATER = "com.example.webedge.action.NOTIFY_ME_PROBE_LATER"
    const val ACTION_PREPARE = "com.example.webedge.action.NOTIFY_ME_PROBE_PREPARE"
    private const val EXTRA_SESSION = "com.example.webedge.extra.NOTIFY_DEMO_SESSION"
    private const val INITIAL_TEXT = "Chương 129 đã phát hành · DEMO"
    private const val REQUEST_OPEN = 0x4E4E
    private const val REQUEST_LATER = 0x4E4F
    private const val REQUEST_PREPARE = 0x4E50
    private var preparing: String? = null

    private fun manager(context: Context): NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun post(context: Context): String {
        if (!DeveloperTools.ENABLED) return "Chỉ có trong bản Debug"
        val app = context.applicationContext
        val nm = manager(app)
        if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
            !nm.areNotificationsEnabled()) return "Chưa được phép gửi thông báo"
        NotifyMeNotifications.ensureChannel(nm)
        if (nm.getNotificationChannel(NotifyBackground.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            return "Kênh thông báo Notify Me đang bị tắt"
        }
        val session = UUID.randomUUID().toString()
        // First tap prepares with no window; the second tap on the ready card opens.
        val open = prepareIntent(app, session)
        val later = laterIntent(app, session)
        val notification = NotifyMeNotifications.builder(app, "Đấu Phá Thương Khung", INITIAL_TEXT)
            .setLargeIcon(Icon.createWithResource(app, R.drawable.ic_notify_nebula_large))
            .addExtras(android.os.Bundle().apply { putString(EXTRA_SESSION, session) })
            .setAutoCancel(false)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Xem sau", later).build())
            .addAction(Notification.Action.Builder(null, "Xem ngay", open).build())
        val allowed = NotifyMeNotifications.requestLiveUpdate(notification, nm, "129 mới")
        // Deliberately no setTimeoutAfter, no fake progress, no background loop.
        nm.notify(ID, notification.build())
        return if (allowed) "Đã gửi thông báo mẫu. Thoát Summit để kiểm tra đảo."
        else "Đã gửi thông báo thường: hệ thống chưa cho phép Live Update."
    }

    private fun identityUri(session: String): Uri = Uri.parse("summit-notify-demo://sample/$session")

    private fun prepareIntent(context: Context, session: String): PendingIntent =
        PendingIntent.getBroadcast(context, REQUEST_PREPARE, Intent(context, NotifyMeProbeReceiver::class.java).apply {
            action = ACTION_PREPARE
            data = identityUri(session)
            putExtra(EXTRA_SESSION, session)
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun laterIntent(context: Context, session: String): PendingIntent =
        PendingIntent.getBroadcast(context, REQUEST_LATER, Intent(context, NotifyMeProbeReceiver::class.java).apply {
            action = ACTION_LATER
            data = identityUri(session)
            putExtra(EXTRA_SESSION, session)
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    internal fun openIntent(context: Context, session: String): PendingIntent =
        PendingIntent.getActivity(context, REQUEST_OPEN, Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN
            data = identityUri(session)
            putExtra(EXTRA_SESSION, session)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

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
            "Số nút DEMO: ${n?.let { it.actions?.size ?: 0 } ?: "—"}\n" +
            "Đủ đặc tính promote: ${label(eligible)}\n" +
            "FLAG_PROMOTED_ONGOING: ${label(promoted)}\n\n" +
            "Thông báo thật đang tồn tại: ${real.size}\n" +
            "Đã yêu cầu Live Update: $realRequested\n" +
            "Đủ đặc tính promote: $realEligible\n" +
            "Được hệ thống promote: $realPromoted"
    }

    fun cancel(context: Context) { manager(context).cancel(ID) }

    private fun current(context: Context): Notification? = manager(context).activeNotifications
        .firstOrNull { it.id == ID && it.tag == null }?.notification

    fun session(context: Context, intent: Intent): String? = intent.getStringExtra(EXTRA_SESSION)
        ?.takeIf { isPending(context, it) }

    fun isPending(context: Context, session: String): Boolean =
        current(context)?.extras?.getString(EXTRA_SESSION) == session

    // Like the real release, null openLabel means card-only ready; otherwise restore both actions.
    internal fun update(context: Context, session: String, text: String, openLabel: String? = "Xem ngay"): Boolean {
        val previous = current(context)?.takeIf { it.extras.getString(EXTRA_SESSION) == session } ?: return false
        // AOSP recoverBuilder retains the backing Notification.actions array.
        // setActions() clears the builder list, but buildUnstyled may leave the
        // old array intact when the list is empty. Clear it on a copy first.
        val source = previous.clone().apply { if (openLabel == null) actions = null }
        val builder = Notification.Builder.recoverBuilder(context, source).setContentText(text)
        builder.setDeleteIntent(previous.deleteIntent)
        if (openLabel == null) {
            builder.setActions()
            builder.setContentIntent(openIntent(context, session))
        } else {
            val later = laterIntent(context, session)
            val prepare = prepareIntent(context, session)
            builder.setActions(
                Notification.Action.Builder(null, "Xem sau", later).build(),
                Notification.Action.Builder(null, openLabel, prepare).build()
            )
            builder.setContentIntent(prepare)
        }
        val updated = builder.build()
        manager(context).notify(ID, updated)
        Log.i("SummitNotifyDemo", "Text update: eligible=${updated.hasPromotableCharacteristics()}, " +
            "previouslyPromoted=${(previous.flags and Notification.FLAG_PROMOTED_ONGOING) != 0}, " +
            "actions=${updated.actions?.size ?: 0}")
        return true
    }

    fun restore(context: Context, session: String) {
        update(context, session, INITIAL_TEXT)
    }

    /** Fake preparation (no WebView, no network): 3 s, a local offline check, then a ready card with no buttons. */
    internal suspend fun simulatePrepare(context: Context, session: String) {
        if (preparing == session) return
        preparing = session
        try {
            if (!update(context, session, "Đang chuẩn bị…")) return
            val startedAt = SystemClock.elapsedRealtime()
            while (true) {
                if (!isPending(context, session)) return
                if (NotifyReleaseDelivery.offline(context)) {
                    update(context, session, "Kết nối gián đoạn", "Thử lại")
                    return
                }
                val remaining = NotifyOpenTiming.remainingMillis(startedAt, SystemClock.elapsedRealtime())
                if (remaining == 0L) break
                delay(minOf(remaining, NotifyOpenTiming.CONNECTION_CHECK_MS))
            }
            update(context, session, "Đã tải xong · Chạm để mở", openLabel = null)
        } catch (e: CancellationException) {
            restore(context, session)
            throw e
        } finally {
            if (preparing == session) preparing = null
        }
    }

    fun complete(context: Context, session: String): Boolean {
        if (!isPending(context, session)) return false
        cancel(context)
        return true
    }

    fun resultIntent(context: Context, session: String): Intent = Intent(context, MainActivity::class.java).apply {
        action = ACTION_OPEN
        putExtra(EXTRA_SESSION, session)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION
    }

    fun handleOpen(context: Context, intent: Intent?) {
        if (!DeveloperTools.ENABLED) return
        if (intent?.action != ACTION_OPEN) return
        val session = intent.getStringExtra(EXTRA_SESSION)
        val completed = try {
            if (session != null) complete(context, session)
            else if (current(context)?.let { it.extras.getString(EXTRA_SESSION) == null } == true) {
                // Compatibility with a pre-session demo PendingIntent only.
                cancel(context)
                true
            } else false
        } finally {
            intent.action = null
            intent.data = null
            intent.removeExtra(EXTRA_SESSION)
        }
        // Fixed demo content only; no URL or browser navigation, no lock bypass.
        if (completed) Toast.makeText(context, "DEMO: Xem ngay – đã kết thúc thông báo", Toast.LENGTH_SHORT).show()
    }
}

/** Explicit, non-exported receiver; the Later action never launches an activity. */
class NotifyMeProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!DeveloperTools.ENABLED) return
        if (intent.action == NotifyMeLiveUpdateProbe.ACTION_PREPARE) {
            val session = NotifyMeLiveUpdateProbe.session(context, intent) ?: return
            val pending = goAsync()
            val app = context.applicationContext
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
                try {
                    NotifyMeLiveUpdateProbe.simulatePrepare(app, session)
                } finally {
                    pending.finish()
                }
            }
            return
        }
        if (intent.action != NotifyMeLiveUpdateProbe.ACTION_LATER) return
        val session = NotifyMeLiveUpdateProbe.session(context, intent) ?: return
        if (!NotifyMeLiveUpdateProbe.complete(context, session)) return
        NotifyMePreviewLater.saveDemo()
        Toast.makeText(context, "DEMO: Đã lưu vào Xem sau", Toast.LENGTH_SHORT).show()
    }
}
