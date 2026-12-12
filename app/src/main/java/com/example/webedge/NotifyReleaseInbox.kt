package com.example.webedge

import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
    internal const val PREPARE = "com.example.webedge.action.NOTIFY_RELEASE_PREPARE"
    private const val LATER = "com.example.webedge.action.NOTIFY_RELEASE_LATER"
    private const val DISMISS = "com.example.webedge.action.NOTIFY_RELEASE_DISMISS"
    private const val FLAG = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private const val EXTRA_OPEN_PROOF = "com.example.webedge.extra.NOTIFY_RELEASE_OPEN_PROOF"

    // MainActivity is exported for the launcher. Authenticate the new direct entry point,
    // rather than trusting caller-supplied account/id/url extras. The key survives process
    // death, stays device-local (no backup), and is not used by the inbox or backend.
    @Synchronized
    private fun openKey(context: Context, create: Boolean): ByteArray? = runCatching {
        val file = AtomicFile(File(context.noBackupFilesDir, "notify_open_key_v1"))
        val existing = try { file.readFully() } catch (_: java.io.FileNotFoundException) { null }
        if (existing != null) return@runCatching existing.takeIf { it.size == 32 }
        if (!create) return@runCatching null
        val key = ByteArray(32).also(SecureRandom()::nextBytes)
        val output = file.startWrite()
        try {
            output.write(key)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
        key
    }.getOrNull()

    private fun openProof(context: Context, account: String, item: NotifySavedRelease, create: Boolean): String? {
        val key = openKey(context, create) ?: return null
        val payload = JSONArray().put(OPEN).put(account).put(item.id).put(item.title)
            .put(item.label).put(item.url).toString().toByteArray(Charsets.UTF_8)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return Base64.encodeToString(mac.doFinal(payload), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    internal fun authorizeDirectOpen(context: Context, request: Intent): Boolean {
        if (!request.getBooleanExtra(EXTRA_OPEN_RELEASE, false)) return false
        val (account, item) = parse(request, OPEN) ?: return false
        val proof = request.getStringExtra(EXTRA_OPEN_PROOF) ?: return false
        val expected = openProof(context, account, item, create = false) ?: return false
        if (!MessageDigest.isEqual(proof.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))) return false
        return pendingOpen(context, request) != null
    }

    internal fun clearOpenIntent(request: Intent) {
        request.action = null
        request.data = null
        request.removeExtra(EXTRA_OPEN_RELEASE)
        request.removeExtra(EXTRA_OPEN_PROOF)
        request.removeExtra("title")
        request.removeExtra("label")
        request.removeExtra("url")
    }

    fun tag(id: String) = "summit-release:$id"

    private fun intent(context: Context, target: Class<*>, action: String, account: String, item: NotifySavedRelease) =
        Intent(context, target).setAction(action)
            .apply { if (action == OPEN) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP) }
            .setData(Uri.Builder().scheme("summit-release").authority("event").appendPath(account).appendPath(item.id).build())
            .putExtra("title", item.title).putExtra("label", item.label).putExtra("url", item.url)

    fun open(context: Context, account: String, item: NotifySavedRelease): PendingIntent =
        PendingIntent.getActivity(context, 0, intent(context, MainActivity::class.java, OPEN, account, item)
            .putExtra(EXTRA_OPEN_RELEASE, true)
            .putExtra(EXTRA_OPEN_PROOF, openProof(context, account, item, create = true)), FLAG)

    /** First tap on Xem ngay: prepares in the background with no window, so the chip stays visible. */
    fun prepare(context: Context, account: String, item: NotifySavedRelease): PendingIntent =
        PendingIntent.getBroadcast(context, 0, intent(context, NotifyReleaseActionReceiver::class.java, PREPARE, account, item), FLAG)

    fun later(context: Context, account: String, item: NotifySavedRelease): PendingIntent =
        PendingIntent.getBroadcast(context, 0, intent(context, NotifyReleaseActionReceiver::class.java, LATER, account, item), FLAG)

    fun dismiss(context: Context, account: String, item: NotifySavedRelease): PendingIntent =
        PendingIntent.getBroadcast(context, 0, intent(context, NotifyReleaseActionReceiver::class.java, DISMISS, account, item), FLAG)

    private fun parse(intent: Intent, expected: String): Pair<String, NotifySavedRelease>? {
        if (intent.action != expected) return null
        val data = intent.data ?: return null
        if (data.scheme != "summit-release" || data.host != "event" || data.pathSegments.size != 2) return null
        val (account, id) = data.pathSegments
        val url = NotifySavedRelease.validUrl(intent.getStringExtra("url").orEmpty()) ?: return null
        return account to NotifySavedRelease(id, intent.getStringExtra("title").orEmpty(), intent.getStringExtra("label").orEmpty(), url)
    }

    internal fun pendingOpen(context: Context, intent: Intent): Pair<String, NotifySavedRelease>? =
        parse(intent, OPEN)?.takeIf { (account, item) -> NotifyReleaseDelivery.isPending(context, account, item) }

    internal fun pendingPrepare(context: Context, intent: Intent): Pair<String, NotifySavedRelease>? =
        parse(intent, PREPARE)?.takeIf { (account, item) -> NotifyReleaseDelivery.isPending(context, account, item) }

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

/**
 * Compatibility relay for PendingIntents posted by older versions. New Mở ngay actions
 * launch MainActivity directly. Never launches a browser from a background worker.
 */
class NotifyReleaseOpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    private var started = false

    override fun onResume() {
        super.onResume()
        if (!started) {
            started = true
            begin(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!isFinishing) begin(intent)
    }

    private fun begin(request: Intent) {
        try {
            if (request.action == NotifyMeLiveUpdateProbe.ACTION_OPEN) {
                if (!DeveloperTools.ENABLED) return
                val session = NotifyMeLiveUpdateProbe.session(this, request) ?: return
                // MainActivity now completes the session itself (also for legacy relay taps).
                startActivity(NotifyMeLiveUpdateProbe.resultIntent(this, session))
                return
            }
            if (NotifyReleaseActions.pendingOpen(this, request) == null) return
            NotifyReleaseActions.run(this, request, open = true)?.let { url ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), this, MainActivity::class.java)
                    .putExtra(NotifyReleaseActions.EXTRA_OPEN_RELEASE, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            }
        } finally {
            finishRelay()
        }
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
        if (intent.action == NotifyReleaseActions.PREPARE) {
            val (account, item) = NotifyReleaseActions.pendingPrepare(context, intent) ?: return
            // The broadcast stays alive for the bounded (max 5 s) preparation, with no window.
            val pending = goAsync()
            val app = context.applicationContext
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
                try {
                    NotifyReleaseDelivery.prepareAfterTap(app, account, item)
                } finally {
                    pending.finish()
                }
            }
            return
        }
        NotifyReleaseActions.run(context, intent, open = false)
    }
}
