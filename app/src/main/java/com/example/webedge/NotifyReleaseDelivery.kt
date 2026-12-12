package com.example.webedge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.annotation.OptIn
import androidx.webkit.PrefetchException
import androidx.webkit.PrefetchNetworkException
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** Per-watch settings on this device, scoped to the current sign-in. */
internal data class NotifyReleaseOptions(
    val instantOpen: Boolean = false,
) {
    fun save(context: Context, account: String, watchId: String) {
        val value = if (instantOpen) INSTANT_OPEN else 0
        val edit = prefs(context).edit()
        val key = "$account/$watchId"
        if (value == 0) edit.remove(key) else edit.putInt(key, value)
        edit.apply()
    }

    companion object {
        // Legacy bit 1 (Live Update) is intentionally ignored for all existing watches.
        private const val INSTANT_OPEN = 2
        private fun prefs(context: Context) =
            context.getSharedPreferences("summit_notify_release_options", Context.MODE_PRIVATE)

        fun get(context: Context, account: String, watchId: String): NotifyReleaseOptions {
            val value = prefs(context).getInt("$account/$watchId", 0)
            return NotifyReleaseOptions(instantOpen = value and INSTANT_OPEN != 0)
        }

        fun clear(context: Context) { prefs(context).edit().clear().apply() }
    }
}

internal object NotifyReleaseDelivery {
    private const val TAG = "SummitNotifyDelivery"

    suspend fun post(
        context: Context,
        manager: NotificationManager,
        account: String,
        event: JSONObject,
        allowPrefetch: Boolean,
        active: () -> Boolean,
    ): Boolean {
        if (!active()) return false
        val id = event.getString("id")
        val tag = NotifyReleaseActions.tag(id)
        val subject = AuthManager.subjectFor(context, account) ?: return false
        // A retry after posting but before acknowledging can reuse the notification already on screen.
        if (NotifyReleaseInbox.wasHandled(context, subject, id) ||
            manager.activeNotifications.any { it.tag == tag && it.id == 1 }) return true

        val title = event.optString("title")
        val number = event.optString("number")
        val unit = if (event.optString("kind") == "episode") "Tập" else "Chương"
        val label = "$unit $number"
        val item = NotifySavedRelease.validUrl(event.optString("url"))?.let { NotifySavedRelease(id, title, label, it) }
        val options = NotifyReleaseOptions.get(context, account, event.optString("watch_id"))
        val posted = synchronized(NotifyReleaseInbox) {
            if (!active()) return@synchronized false
            if (NotifyReleaseInbox.wasHandled(context, subject, id) ||
                manager.activeNotifications.any { it.tag == tag && it.id == 1 }) return@synchronized true
            val notification = NotifyMeNotifications.builder(context, title, "$label đã phát hành")
            if (item != null) {
                // Static, optional artwork from the first post. Never replace the small
                // icon or try to control the OEM's large-icon position/playback.
                notification.setLargeIcon(Icon.createWithResource(context, R.drawable.ic_notify_nebula_large))
                // Xem ngay prepares in the background first (no window, so the chip stays);
                // a second tap on the ready card body then opens the page.
                val open = NotifyReleaseActions.prepare(context, account, item)
                val later = NotifyReleaseActions.later(context, account, item)
                notification.setContentIntent(open)
                    .setAutoCancel(false)
                    .setDeleteIntent(NotifyReleaseActions.dismiss(context, account, item))
                    .addAction(Notification.Action.Builder(null, "Xem sau", later).build())
                    .addAction(Notification.Action.Builder(null, "Xem ngay", open).build())
            }
            // Live Update is the default for every actionable release, not a per-watch option.
            // Keep the ordinary alert when the platform disallows promotion or the URL is unsafe.
            val requestLive = NotifyMeNotifications.requestLiveUpdate(
                notification, manager, "$number mới", actionable = item != null
            )
            val built = notification.build()
            manager.notify(tag, 1, built)
            Log.i(TAG, "Release notification: requested=$requestLive, " +
                "eligible=${built.hasPromotableCharacteristics()}, validLink=${item != null}")
            if (active()) true else {
                manager.cancel(tag, 1)
                false
            }
        }
        // Publish the release before any speculative network activity. Keep the original opt-in.
        if (posted && allowPrefetch && options.instantOpen && item != null) {
            prepare(context, account, item, active = active)
        }
        return posted
    }

    internal enum class Preparation { READY, NETWORK_ERROR, SOURCE_ERROR, TIMEOUT, FALLBACK, CANCELLED }
    private val preparationLock = Mutex()
    // Only one recently prepared release is remembered; Chromium owns the cache itself.
    private data class Warm(val account: String, val item: NotifySavedRelease, val time: Long)
    private var warm: Warm? = null

    internal fun isPending(context: Context, account: String, item: NotifySavedRelease): Boolean =
        synchronized(NotifyReleaseInbox) {
            val subject = AuthManager.subjectFor(context, account) ?: return@synchronized false
            !NotifyReleaseInbox.wasHandled(context, subject, item.id) &&
                context.getSystemService(NotificationManager::class.java).activeNotifications.any {
                    it.tag == NotifyReleaseActions.tag(item.id) && it.id == 1
                }
        }

    internal fun phaseTwo(context: Context, account: String, item: NotifySavedRelease, state: Preparation? = null): Boolean {
        val failed = state == Preparation.NETWORK_ERROR || state == Preparation.SOURCE_ERROR ||
            state == Preparation.TIMEOUT
        if (state == Preparation.READY || state == Preparation.FALLBACK || state == Preparation.CANCELLED) return false
        return updateReleaseText(context, account, item,
            if (failed) "Kết nối gián đoạn" else "Đang chuẩn bị…",
            if (failed) "Thử lại" else "Xem ngay")
    }

    /** Prepared: only the card body opens the page. [loaded] is false when this WebView cannot prefetch. */
    internal fun ready(context: Context, account: String, item: NotifySavedRelease, loaded: Boolean): Boolean {
        return updateReleaseText(context, account, item,
            if (loaded) "Đã tải xong · Chạm để mở" else "Sẵn sàng mở · Chạm để mở", null)
    }

    internal fun restorePhaseOne(context: Context, account: String, item: NotifySavedRelease) {
        updateReleaseText(context, account, item, "${item.label} đã phát hành", "Xem ngay")
    }

    private val preparing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** First tap on Xem ngay. Runs without any window of ours, bounded by the 5 s budget. */
    internal suspend fun prepareAfterTap(context: Context, account: String, item: NotifySavedRelease) {
        // A second tap while one attempt is running changes nothing.
        if (!preparing.add("$account/${item.id}")) return
        try {
            if (!phaseTwo(context, account, item)) return
            val result = prepare(context, account, item) { true }
            when (result) {
                Preparation.READY -> ready(context, account, item, loaded = true)
                Preparation.FALLBACK -> ready(context, account, item, loaded = false)
                Preparation.NETWORK_ERROR, Preparation.SOURCE_ERROR, Preparation.TIMEOUT ->
                    phaseTwo(context, account, item, result)
                Preparation.CANCELLED -> Unit
            }
        } catch (e: CancellationException) {
            // The process or broadcast is ending: leave a retryable card behind.
            restorePhaseOne(context, account, item)
            throw e
        } finally {
            preparing.remove("$account/${item.id}")
        }
    }

    /** Edit the existing notification, not a new phase-specific template. Keep the
     * chip text, small/large icon, time, channel, promotion request and ongoing state.
     * A null [openLabel] means ready: only the card body launches MainActivity.
     * Other states rebuild both broadcast actions, even after a ready card had none. */
    private fun updateReleaseText(context: Context, account: String, item: NotifySavedRelease,
                                  message: String, openLabel: String?): Boolean = synchronized(NotifyReleaseInbox) {
        if (!isPending(context, account, item)) return@synchronized false
        val manager = context.getSystemService(NotificationManager::class.java)
        val tag = NotifyReleaseActions.tag(item.id)
        val previous = manager.activeNotifications.firstOrNull { it.tag == tag && it.id == 1 }?.notification
            ?: return@synchronized false
        // AOSP recoverBuilder retains the backing Notification.actions array.
        // setActions() clears the builder list, but buildUnstyled may leave the
        // old array intact when the list is empty. Clear it on a copy first.
        val source = previous.clone().apply { if (openLabel == null) actions = null }
        val builder = Notification.Builder.recoverBuilder(context, source).setContentText(message)
        // recoverBuilder retains the original card; explicitly retain its dismissal action.
        builder.setDeleteIntent(previous.deleteIntent)
        if (openLabel == null) {
            builder.setActions()
            builder.setContentIntent(NotifyReleaseActions.open(context, account, item))
        } else {
            val later = NotifyReleaseActions.later(context, account, item)
            val prepare = NotifyReleaseActions.prepare(context, account, item)
            builder.setActions(
                Notification.Action.Builder(null, "Xem sau", later).build(),
                Notification.Action.Builder(null, openLabel, prepare).build()
            )
            builder.setContentIntent(prepare)
        }
        val updated = builder.build()
        manager.notify(tag, 1, updated)
        Log.i(TAG, "Release text update: eligible=${updated.hasPromotableCharacteristics()}, " +
            "previouslyPromoted=${(previous.flags and Notification.FLAG_PROMOTED_ONGOING) != 0}, " +
            "actions=${updated.actions?.size ?: 0}")
        true
    }

    internal fun offline(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.activeNetwork?.let { cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } != true
    }

    @OptIn(Profile.ExperimentalUrlPrefetch::class)
    internal suspend fun prepare(context: Context, account: String, item: NotifySavedRelease,
                                 timeoutMillis: Long = NotifyOpenTiming.MAX_PHASE_TWO_MS,
                                 active: () -> Boolean): Preparation {
        try {
            // Bound the entire attempt, including time spent waiting for another prefetch.
            return withTimeoutOrNull(timeoutMillis) {
                withContext(Dispatchers.Main) {
                    coroutineScope {
                        val work = async {
                            preparationLock.withLock {
                                if (!active() || !isPending(context, account, item)) return@withLock Preparation.CANCELLED
                                if (offline(context)) return@withLock Preparation.NETWORK_ERROR
                                val cached = warm
                                if (cached?.account == account && cached.item == item &&
                                    SystemClock.elapsedRealtime() - cached.time < 300_000L) return@withLock Preparation.READY
                                if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) ||
                                    !WebViewFeature.isFeatureSupported(WebViewFeature.PROFILE_URL_PREFETCH)) return@withLock Preparation.FALLBACK
                                val profile = ProfileStore.getInstance().getProfile(Profile.DEFAULT_PROFILE_NAME)
                                    ?: return@withLock Preparation.FALLBACK
                                val result = awaitPrefetch(profile, item.url)
                                if (!active() || !isPending(context, account, item)) return@withLock Preparation.CANCELLED
                                if (result == Preparation.READY) warm = Warm(account, item, SystemClock.elapsedRealtime())
                                result
                            }
                        }
                        try {
                            // Check only during a bounded attempt. Cancelling the child also
                            // cancels Chromium prefetch through its CancellationSignal.
                            var result: Preparation? = null
                            while (result == null) {
                                if (!active() || !isPending(context, account, item)) {
                                    result = Preparation.CANCELLED
                                } else if (offline(context)) {
                                    result = Preparation.NETWORK_ERROR
                                } else {
                                    result = withTimeoutOrNull(NotifyOpenTiming.CONNECTION_CHECK_MS) { work.await() }
                                }
                            }
                            result
                        } finally {
                            work.cancel()
                        }
                    }
                }
            } ?: when {
                !active() || !isPending(context, account, item) -> Preparation.CANCELLED
                offline(context) -> Preparation.NETWORK_ERROR
                else -> Preparation.TIMEOUT
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Chapter prefetch unavailable", e)
        } catch (e: LinkageError) {
            Log.w(TAG, "WebView prefetch unavailable", e)
        }
        return Preparation.FALLBACK
    }

    @OptIn(Profile.ExperimentalUrlPrefetch::class)
    @Suppress("DEPRECATION")
    private suspend fun awaitPrefetch(profile: Profile, url: String): Preparation =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            profile.prefetchUrlAsync(url, signal, null, object : WebViewOutcomeReceiver<Void?, PrefetchException> {
                override fun onResult(result: Void?) {
                    if (continuation.isActive) continuation.resume(Preparation.READY)
                }
                override fun onError(error: PrefetchException) {
                    val result = if (error is PrefetchNetworkException) {
                        if (error.httpResponseStatusCode == 0) Preparation.NETWORK_ERROR else Preparation.SOURCE_ERROR
                    } else Preparation.FALLBACK
                    if (continuation.isActive) continuation.resume(result)
                }
            })
        }

}


internal fun Notification.Builder.asNotifyMeLiveUpdate(shortText: String): Notification.Builder =
    setColor(Color.rgb(52, 199, 89))
        .setShortCriticalText(shortText)
        .setShowWhen(false)
        .setOngoing(true)
        .setAutoCancel(false)
        .addExtras(Bundle().apply { putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) })

/** Shared by the real release path and the local DEMO; preserve the existing release channel. */
internal object NotifyMeNotifications {
    fun ensureChannel(manager: NotificationManager) {
        manager.createNotificationChannel(NotificationChannel(
            NotifyBackground.CHANNEL, "Notify Me", NotificationManager.IMPORTANCE_DEFAULT
        ))
    }

    fun requestLiveUpdate(
        notification: Notification.Builder, manager: NotificationManager, shortText: String, actionable: Boolean = true,
    ): Boolean {
        if (!actionable || !manager.canPostPromotedNotifications()) return false
        notification.asNotifyMeLiveUpdate(shortText)
        return true
    }

    fun builder(context: Context, title: String, message: String): Notification.Builder =
        Notification.Builder(context, NotifyBackground.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_reader)
            .setContentTitle(title)
            .setContentText(message)
            .setSubText("Notify Me")
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
}
