package com.example.webedge

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNotificationManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, manifest = Config.NONE, shadows = [NotifyLocalFirstTest.Manager::class])
class NotifyLocalFirstTest {
    @Implements(NotificationManager::class)
    class Manager : ShadowNotificationManager() {
        @Implementation(minSdk = 36)
        fun canPostPromotedNotifications() = true
    }

    private lateinit var app: Context
    private lateinit var store: NotifyLocalStore
    private lateinit var notifications: NotificationManager
    private val subject = "google-A"
    private val login = "session-A"
    private val now = 20_000_000L

    @Before fun setup() {
        app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        signIn(login, subject)
        store = NotifyLocalStore(app)
        notifications = app.getSystemService(NotificationManager::class.java)
        NotifyMeNotifications.ensureChannel(notifications)
    }

    @After fun cleanup() = store.close()

    private fun signIn(handle: String, subject: String) {
        app.getSharedPreferences("google_account", Context.MODE_PRIVATE).edit().clear()
            .putString("login", handle).putString("subject", subject).commit()
    }

    private fun watch(index: Int = 1, number: Long = 10_000L, kind: String = "chapter"): NotifyWatch =
        NotifyWatch("00000000-0000-0000-0000-%012d".format(index), "https://example.com/title-$index",
            "Truyện $index", kind, ".chapters a", number, "https://example.com/chap-${NotifyReleaseNumber.display(number)}")

    private fun links(vararg pairs: Pair<String, String>) = JSONArray().apply {
        pairs.forEach { (label, url) -> put(JSONObject().put("label",label).put("url",url)) }
    }

    private fun page(label: String, url: String): NotifyLocalCheck.Page =
        NotifyLocalCheck.Page("ok", links(label to url))

    private suspend fun check(page: NotifyLocalCheck.Page, afterChange: suspend () -> Unit = {}) =
        NotifyLocalEngine(store).check(subject, true, { true }, { page }, afterChange, now = { now })

    @Test fun initializedAndUnchangedMakesNoBackendRequests() = runBlocking {
        val watch = watch()
        store.replace(subject, listOf(watch))
        var calls = 0
        NotifyCatalog.bootstrap(app, login) { calls++; error("initialized catalog performed a network read") }
        assertEquals(1, check(page("Chương 10", watch.latestUrl)))
        assertTrue(NotifyUploadQueue(store).drain(subject, { true }) { calls++ })
        assertEquals(0, calls)
        assertTrue(store.alerts(subject).isEmpty())
    }

    @Test fun notificationPostsBeforeOfflineUploadThenSyncsExactlyOnce() = runBlocking {
        val watch = watch()
        store.replace(subject, listOf(watch))
        val newRelease = page("Chương 11", "https://example.com/chap-11")
        var calls = 0
        var posted = 0
        val onNew: suspend () -> Unit = {
            assertEquals(0, calls)
            val event = store.alerts(subject).single()
            assertTrue(NotifyReleaseDelivery.post(app, notifications, login, event.event(), false) { true })
            posted++
            store.alertDone(subject, event.id)
        }
        check(newRelease, onNew)
        assertEquals(1, posted)
        val notification = notifications.activeNotifications.single().notification
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING))
        assertEquals(listOf("Xem sau", "Xem ngay"), notification.actions.map { it.title.toString() })
        assertFalse(NotifyUploadQueue(store).drain(subject, { true }) {
            calls++
            throw SummitCloud.Failure("network_error")
        })
        store.close()
        store = NotifyLocalStore(app)
        assertEquals(11_000L, store.watches(subject).single().latest)
        assertTrue(store.alerts(subject).isEmpty())
        check(newRelease) { error("duplicate detection") }
        assertTrue(NotifyUploadQueue(store).drain(subject, { true }) {
            calls++
            assertEquals(watch.id, it.getString("id"))
            assertEquals("Chương 11", it.getString("label"))
        })
        assertTrue(NotifyUploadQueue(store).drain(subject, { true }) { error("queue replay") })
        assertEquals(2, calls)
        assertEquals(1, notifications.activeNotifications.size)
    }

    @Test fun phaseTwoKeepsSameCardAndActionsAndNeverResurrectsHandledRelease() = runBlocking {
        val item = NotifySavedRelease("phase-two-test", "Hành trình Summit", "Chương 12", "https://example.com/chap-12")
        val tag = NotifyReleaseActions.tag(item.id)
        notifications.notify(tag, 1, NotifyMeNotifications.builder(app, item.title, item.label).build())
        assertTrue(NotifyReleaseDelivery.phaseTwo(app, login, item))
        val pending = notifications.activeNotifications.single()
        assertEquals(tag, pending.tag)
        assertEquals(1, pending.id)
        assertEquals("Đang chuẩn bị…", pending.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertTrue(NotifyReleaseDelivery.phaseTwo(app, login, item, NotifyReleaseDelivery.Preparation.READY))
        assertEquals("Sẵn sàng để mở", notifications.activeNotifications.single().notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertTrue(NotifyReleaseDelivery.phaseTwo(app, login, item, NotifyReleaseDelivery.Preparation.NETWORK_ERROR))
        val failed = notifications.activeNotifications.single().notification
        assertEquals("Lỗi kết nối mạng", failed.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(listOf("Xem sau", "Xem ngay"), failed.actions.map { it.title.toString() })
        assertEquals(NotifyReleaseInbox.Outcome.HANDLED, NotifyReleaseInbox.handle(app, login, item, true))
        notifications.cancel(tag, 1)
        assertFalse(NotifyReleaseDelivery.phaseTwo(app, login, item, NotifyReleaseDelivery.Preparation.READY))
        assertTrue(notifications.activeNotifications.isEmpty())
        assertEquals(item, NotifyReleaseInbox.list(app, login).single())
    }

    @Test fun challengeReadErrorsAndLowerChapterNeverCreateEvents() = runBlocking {
        store.replace(subject, listOf(watch()))
        check(NotifyLocalCheck.Page("challenge", links("Chương 100" to "https://example.com/poison"))) { error("challenge") }
        assertEquals("challenge", store.watches(subject).single().status)
        check(NotifyLocalCheck.Page("read_error")) { error("read error") }
        check(page("Chương 9", "https://example.com/chap-9")) { error("regression") }
        assertEquals("regressed", store.watches(subject).single().status)
        check(page("Chương 100", "https://another.example.com/other")) { error("cross-origin") }
        assertEquals(10_000L, store.watches(subject).single().latest)
        assertTrue(store.alerts(subject).isEmpty())
        assertFalse(store.hasUploads(subject))
    }

    @Test fun restoredCatalogAndCloudRefreshPreserveHigherLocalWatermarkAndAccountIsolation() = runBlocking {
        val old = watch()
        assertFalse(store.initialized(subject))
        store.replace(subject, listOf(old))
        check(page("Chương 11,5", "https://example.com/chap-11.5"))
        store.replace(subject, listOf(old))
        assertEquals(11_500L, store.watches(subject).single().latest)
        NotifyLocalCheck.markWorker(app, login, "đã đọc 1 nguồn")
        assertTrue(NotifyLocalCheck.workerSummary(app).contains("đã đọc 1 nguồn"))
        signIn("session-B", "google-B")
        NotifyLocalCheck.markWorker(app, login, "thông tin phiên cũ")
        assertEquals("chưa chạy lần nào", NotifyLocalCheck.workerSummary(app))
        assertNull(AuthManager.subjectFor(app, login))
        assertTrue(store.watches("google-B").isEmpty())
        assertTrue(store.uploads("google-B").isEmpty())
        store.replace("google-B", listOf(old))
        assertEquals(10_000L, store.watches("google-B").single().latest)
        signIn("session-A-next", subject)
        assertEquals(subject, AuthManager.subjectFor(app, "session-A-next"))
        assertEquals(1, store.uploads(subject).size)
        assertEquals(11_500L, store.watches(subject).single().latest)
        store.remove(subject, old.id)
        assertTrue(store.alerts(subject).isEmpty())
        assertTrue(store.uploads(subject).isEmpty())
        assertEquals(1, store.watches("google-B").size)
    }

    @Test fun boundedRunsRotateThroughUnattemptedAndFailedSources() = runBlocking {
        val watches = (1..11).map { watch(it) }
        store.replace(subject, watches)
        val visited = linkedSetOf<String>()
        var elapsed = 0L
        repeat(4) { round ->
            elapsed = 0L
            NotifyLocalEngine(store).check(subject, true, { true }, read = {
                visited.add(it.id)
                elapsed += 100
                NotifyLocalCheck.Page("challenge")
            }, onNew = { error("challenge") }, now = { now + round }, elapsed = { elapsed }, timeBudget = 80)
        }
        assertEquals(watches.mapTo(hashSetOf()) { it.id }, visited)
        assertTrue(store.watches(subject).all { it.checkedAt >= now })
    }

    @Test fun blockedUpdatesDoNotStopLaterUploadsAndCanBeRetriedOnRefresh() = runBlocking {
        val a = watch(1)
        val b = watch(2)
        store.replace(subject, listOf(a,b))
        check(page("Chương 11", "https://example.com/chap-11"))
        assertTrue(NotifyUploadQueue(store).drain(subject, { true }) {
            if (it.getString("id") == a.id) throw SummitCloud.Failure("url_not_allowed")
        })
        assertEquals(1, store.blockedUploads(subject))
        assertFalse(store.hasUploads(subject))
        store.replace(subject, listOf(a,b))
        assertTrue(store.hasUploads(subject))
        assertEquals(a.id, store.uploads(subject).single().watchId)
    }

    @Test fun demoStillPostsAndSavesItsOwnSample() {
        assertTrue(NotifyMeLiveUpdateProbe.post(app).startsWith("Đã gửi thông báo mẫu"))
        val notification = notifications.activeNotifications.single().notification
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING))
        assertEquals(listOf("Xem sau", "Xem ngay"), notification.actions.map { it.title.toString() })
        val later = Shadows.shadowOf(notification.actions[0].actionIntent).savedIntent
        NotifyMeProbeReceiver().onReceive(app, later)
        assertEquals("probe-129", NotifyMePreviewLater.list().single().id)
        assertTrue(store.watches(subject).isEmpty())
        NotifyMePreviewLater.remove("probe-129")
    }
}
