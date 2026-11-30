package com.example.webedge

import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URI
import org.json.JSONObject

internal data class NotifySavedRelease(
    val id: String,
    val title: String,
    val label: String,
    val url: String,
) {
    companion object {
        fun validUrl(raw: String): String? {
            if (raw.length > 1000) return null
            val uri = runCatching { URI(raw) }.getOrNull() ?: return null
            return raw.takeIf {
                uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null &&
                    uri.port == -1 && uri.rawQuery == null && uri.rawFragment == null
            }
        }
    }
}

internal object NotifyReleaseInbox {
    private const val RETRY_WINDOW_MS = 7 * 24 * 60 * 60 * 1000L

    private fun prefs(context: Context) =
        context.getSharedPreferences("summit_notify_saved_releases", Context.MODE_PRIVATE)

    private fun savedPrefix(subject: String) = "saved/$subject/"
    private fun handledPrefix(subject: String) = "handled/$subject/"

    @Synchronized
    fun list(context: Context, account: String): List<NotifySavedRelease> {
        val subject = AuthManager.subjectFor(context, account) ?: return emptyList()
        val prefix = savedPrefix(subject)
        return prefs(context).all.mapNotNull { (key, value) ->
            if (!key.startsWith(prefix) || value !is String) return@mapNotNull null
            runCatching {
                val saved = JSONObject(value)
                val url = NotifySavedRelease.validUrl(saved.getString("url")) ?: return@mapNotNull null
                val item = NotifySavedRelease(key.removePrefix(prefix), saved.getString("title"), saved.getString("label"), url)
                saved.getLong("time") to item
            }.getOrNull()
        }.sortedByDescending { it.first }.map { it.second }
    }

    @Synchronized
    fun remove(context: Context, account: String, id: String): Boolean {
        val subject = AuthManager.subjectFor(context, account) ?: return false
        return prefs(context).edit().remove(savedPrefix(subject) + id).commit()
    }

    // Use the same lock for notification delivery and its actions to prevent a retry racing a tap.
    @Synchronized
    fun wasHandled(context: Context, subject: String, id: String): Boolean {
        val p = prefs(context)
        return p.contains(savedPrefix(subject) + id) ||
            p.getLong(handledPrefix(subject) + id, 0) > System.currentTimeMillis() - RETRY_WINDOW_MS
    }

    internal enum class Outcome { HANDLED, ALREADY_HANDLED, STALE_LOGIN, WRITE_FAILED }

    @Synchronized
    fun handle(context: Context, account: String, item: NotifySavedRelease, saveForLater: Boolean): Outcome {
        val subject = AuthManager.subjectFor(context, account) ?: return Outcome.STALE_LOGIN
        if (wasHandled(context, subject, item.id)) return Outcome.ALREADY_HANDLED
        val p = prefs(context)
        val now = System.currentTimeMillis()
        val prefix = handledPrefix(subject)
        val edit = p.edit().putLong(prefix + item.id, now)
        for ((key, value) in p.all) {
            if (key.startsWith(prefix) && value is Long && value <= now - RETRY_WINDOW_MS) edit.remove(key)
        }
        if (saveForLater) {
            val saved = JSONObject().put("title", item.title).put("label", item.label)
                .put("url", item.url).put("time", now)
            edit.putString(savedPrefix(subject) + item.id, saved.toString())
        }
        return if (edit.commit()) Outcome.HANDLED else {
            // SharedPreferences changes its in-memory map even when the disk write fails.
            p.edit().remove(prefix + item.id).remove(savedPrefix(subject) + item.id).apply()
            Outcome.WRITE_FAILED
        }
    }
}

internal object NotifyReleaseActions {
    const val EXTRA_OPEN_RELEASE = "com.example.webedge.extra.OPEN_NOTIFY_RELEASE"
    internal const val OPEN = "com.example.webedge.action.NOTIFY_RELEASE_OPEN"
    private const val LATER = "com.example.webedge.action.NOTIFY_RELEASE_LATER"
    private const val DISMISS = "com.example.webedge.action.NOTIFY_RELEASE_DISMISS"
    private const val FLAG = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun tag(id: String) = "summit-release:$id"

    private fun intent(context: Context, target: Class<*>, action: String, account: String, item: NotifySavedRelease) =
        Intent(context, target).setAction(action)
            .apply { if (action == OPEN) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION) }
            .setData(Uri.Builder().scheme("summit-release").authority("event").appendPath(account).appendPath(item.id).build())
            .putExtra("title", item.title).putExtra("label", item.label).putExtra("url", item.url)

    fun open(context: Context, account: String, item: NotifySavedRelease): PendingIntent =
        PendingIntent.getActivity(context, 0, intent(context, NotifyReleaseOpenActivity::class.java, OPEN, account, item), FLAG)

    fun later(context: Context, account: String, item: NotifySavedRelease): PendingIntent =
        PendingIntent.getBroadcast(context, 0, intent(context, NotifyReleaseActionReceiver::class.java, LATER, account, item), FLAG)

    fun dismiss(context: Context, account: String, item: NotifySavedRelease): PendingIntent =
        PendingIntent.getBroadcast(context, 0, intent(context, NotifyReleaseActionReceiver::class.java, DISMISS, account, item), FLAG)

    internal fun pendingOpen(context: Context, intent: Intent): Pair<String, NotifySavedRelease>? {
        if (intent.action != OPEN) return null
        val data = intent.data ?: return null
        if (data.scheme != "summit-release" || data.host != "event" || data.pathSegments.size != 2) return null
        val (account, id) = data.pathSegments
        val url = NotifySavedRelease.validUrl(intent.getStringExtra("url").orEmpty()) ?: return null
        val item = NotifySavedRelease(id, intent.getStringExtra("title").orEmpty(), intent.getStringExtra("label").orEmpty(), url)
        return (account to item).takeIf { NotifyReleaseDelivery.isPending(context, account, item) }
    }

    fun run(context: Context, intent: Intent, open: Boolean): String? {
        val action = intent.action
        if (open && action != OPEN) return null
        if (!open && action != LATER && action != DISMISS) return null
        val data = intent.data ?: return null
        if (data.scheme != "summit-release" || data.host != "event" || data.pathSegments.size != 2) return null
        val (account, id) = data.pathSegments
        val url = NotifySavedRelease.validUrl(intent.getStringExtra("url").orEmpty()) ?: return null
        val item = NotifySavedRelease(id, intent.getStringExtra("title").orEmpty(), intent.getStringExtra("label").orEmpty(), url)
        when (NotifyReleaseInbox.handle(context, account, item, saveForLater = action == LATER)) {
            NotifyReleaseInbox.Outcome.STALE_LOGIN -> return null
            NotifyReleaseInbox.Outcome.WRITE_FAILED -> {
                if (action == LATER) {
                    Toast.makeText(context, "Chưa lưu được. Bấm Xem sau để thử lại.", Toast.LENGTH_SHORT).show()
                    return null
                }
            }
            NotifyReleaseInbox.Outcome.ALREADY_HANDLED -> return null
            NotifyReleaseInbox.Outcome.HANDLED -> Unit
        }
        context.getSystemService(NotificationManager::class.java).cancel(tag(item.id), 1)
        if (action == LATER) Toast.makeText(context, "Đã lưu vào Xem sau", Toast.LENGTH_SHORT).show()
        return if (open && AuthManager.account(context) == account) url else null
    }
}

/** A short, transparent, user-launched relay. Never launches a browser from a background worker. */
class NotifyReleaseOpenActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var attempt: Job? = null
    private var resumed = false
    private var started = false
    private var removeAccountObserver: (() -> Unit)? = null
    private var loading: Pair<String, NotifySavedRelease>? = null
    private var demoLoading: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (!started) {
            started = true
            begin(intent)
        }
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (attempt?.isActive != true && resumed) begin(intent)
    }

    private fun begin(request: Intent) {
        if (request.action == NotifyMeLiveUpdateProbe.ACTION_OPEN) {
            beginDemo(request)
            return
        }
        val (account, item) = NotifyReleaseActions.pendingOpen(this, request) ?: run { finishRelay(); return }
        if (!NotifyReleaseDelivery.phaseTwo(this, account, item)) { finishRelay(); return }
        val phaseStartedAt = SystemClock.elapsedRealtime()
        loading = account to item
        removeAccountObserver = AuthManager.observeAccount(this) {
            if (AuthManager.subjectFor(this, account) == null) runOnUiThread { finishRelay() }
        }
        attempt = scope.launch {
            try {
                var result = NotifyReleaseDelivery.prepare(this@NotifyReleaseOpenActivity, account, item,
                    timeoutMillis = NotifyOpenTiming.remainingBudgetMillis(phaseStartedAt, SystemClock.elapsedRealtime())) {
                    !isFinishing && !isDestroyed
                }
                if (!NotifyReleaseDelivery.isPending(this@NotifyReleaseOpenActivity, account, item)) return@launch
                // Hold the opening rhythm, not the network operation. Errors bypass the minimum.
                // Check connection and pending state during the remaining transition as well.
                if (result == NotifyReleaseDelivery.Preparation.READY ||
                    result == NotifyReleaseDelivery.Preparation.FALLBACK) {
                    while (true) {
                        if (isFinishing || isDestroyed ||
                            !NotifyReleaseDelivery.isPending(this@NotifyReleaseOpenActivity, account, item)) return@launch
                        if (NotifyReleaseDelivery.offline(this@NotifyReleaseOpenActivity)) {
                            result = NotifyReleaseDelivery.Preparation.NETWORK_ERROR
                            break
                        }
                        val now = SystemClock.elapsedRealtime()
                        if (NotifyOpenTiming.remainingBudgetMillis(phaseStartedAt, now) == 0L) {
                            result = NotifyReleaseDelivery.Preparation.TIMEOUT
                            break
                        }
                        val remaining = NotifyOpenTiming.remainingMillis(phaseStartedAt, now)
                        if (remaining == 0L) break
                        delay(minOf(remaining, NotifyOpenTiming.CONNECTION_CHECK_MS))
                    }
                }
                // Xem sau, dismissal or account changes during the delay must win over open.
                if (isFinishing || isDestroyed ||
                    !NotifyReleaseDelivery.isPending(this@NotifyReleaseOpenActivity, account, item)) return@launch
                loading = null
                when (result) {
                    NotifyReleaseDelivery.Preparation.NETWORK_ERROR,
                    NotifyReleaseDelivery.Preparation.SOURCE_ERROR,
                    NotifyReleaseDelivery.Preparation.TIMEOUT -> {
                        NotifyReleaseDelivery.phaseTwo(this@NotifyReleaseOpenActivity, account, item, result)
                        return@launch
                    }
                    NotifyReleaseDelivery.Preparation.CANCELLED -> return@launch
                    NotifyReleaseDelivery.Preparation.READY,
                    NotifyReleaseDelivery.Preparation.FALLBACK -> Unit
                }
                // A tap grants the launch, not an asynchronous job after the user has left.
                // If the window is no longer resumed, keep the card for another explicit tap.
                if (!resumed || isFinishing || isDestroyed) {
                    NotifyReleaseDelivery.restorePhaseOne(this@NotifyReleaseOpenActivity, account, item)
                    return@launch
                }
                NotifyReleaseActions.run(this@NotifyReleaseOpenActivity, request, open = true)?.let { url ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), this@NotifyReleaseOpenActivity, MainActivity::class.java)
                        .putExtra(NotifyReleaseActions.EXTRA_OPEN_RELEASE, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                    suppressRelayTransition()
                }
            } finally {
                finishRelay()
            }
        }
    }

    // Simulate the same relay and 3-second minimum without any WebView or network request.
    private fun beginDemo(request: Intent) {
        val session = NotifyMeLiveUpdateProbe.session(this, request) ?: run { finishRelay(); return }
        if (!NotifyMeLiveUpdateProbe.update(this, session, "Đang chuẩn bị…")) { finishRelay(); return }
        demoLoading = session
        val startedAt = SystemClock.elapsedRealtime()
        attempt = scope.launch {
            try {
                while (true) {
                    if (isFinishing || isDestroyed || !NotifyMeLiveUpdateProbe.isPending(this@NotifyReleaseOpenActivity, session)) return@launch
                    if (NotifyReleaseDelivery.offline(this@NotifyReleaseOpenActivity)) {
                        NotifyMeLiveUpdateProbe.update(this@NotifyReleaseOpenActivity, session, "Kết nối gián đoạn", "Thử lại")
                        demoLoading = null
                        return@launch
                    }
                    val remaining = NotifyOpenTiming.remainingMillis(startedAt, SystemClock.elapsedRealtime())
                    if (remaining == 0L) break
                    delay(minOf(remaining, NotifyOpenTiming.CONNECTION_CHECK_MS))
                }
                if (!resumed || isFinishing || isDestroyed) return@launch
                if (NotifyMeLiveUpdateProbe.complete(this@NotifyReleaseOpenActivity, session)) {
                    demoLoading = null
                    startActivity(NotifyMeLiveUpdateProbe.resultIntent(this@NotifyReleaseOpenActivity, session))
                    suppressRelayTransition()
                }
            } finally {
                finishRelay()
            }
        }
    }

    override fun onDestroy() {
        removeAccountObserver?.invoke()
        removeAccountObserver = null
        scope.cancel()
        loading?.let { (account, item) -> NotifyReleaseDelivery.restorePhaseOne(this, account, item) }
        loading = null
        demoLoading?.let { NotifyMeLiveUpdateProbe.restore(this, it) }
        demoLoading = null
        super.onDestroy()
    }

    private fun finishRelay() {
        finish()
        suppressRelayTransition()
    }

    @Suppress("DEPRECATION")
    private fun suppressRelayTransition() { overridePendingTransition(0, 0) }
}

class NotifyReleaseActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        NotifyReleaseActions.run(context, intent, open = false)
    }
}
