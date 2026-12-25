package com.example.webedge

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric integration coverage for the R3.2 grid-open save path.
 *
 * Compile/run with -PsummitThumbnailReuseTrial=true to exercise the hit branch.
 * Without the property the same class exercises the OFF legacy branch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class ThumbnailReuseIntegrationTest {
    private class RecordingTracer : BrowserStartupTracer {
        val events = mutableListOf<String>()
        var depth = 0
        override fun isEnabled(): Boolean = true
        override fun beginSection(operation: String) {
            events.add(operation)
            depth++
        }
        override fun endSection() {
            depth--
            check(depth >= 0)
        }
    }

    private class Fixture {
        lateinit var activity: Activity
        lateinit var host: FrameLayout
        lateinit var tracer: RecordingTracer
        lateinit var manager: TabManager
        lateinit var lifecycle: TabWebViewLifecycleController
        lateinit var tab: TabManager.Tab
        lateinit var web: FakePage
        var listenerCalls = 0
        var createdCount = 0

        fun close() {
            runCatching { lifecycle.destroyAll(manager) }
            runCatching { activity.finish() }
        }
    }

    private class FakePage(activity: Activity) : WebView(activity) {
        var location: String? = null
        var pageTitle: String = "Fixture"
        var progressValue: Int = 100
        var drawCalls: Int = 0
        var failDraw: Boolean = false
        var duringDraw: (() -> Unit)? = null

        override fun getUrl(): String? = location
        override fun getTitle(): String? = pageTitle
        override fun getProgress(): Int = progressValue
        override fun draw(canvas: Canvas) {
            if (failDraw) error("draw failed")
            drawCalls++
            duringDraw?.invoke()
        }
    }

    private fun fixture(
        privateMode: Boolean = false,
        restored: List<PersistedTab>? = null
    ): Fixture {
        val f = Fixture()
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        f.activity = controller.get()
        f.host = FrameLayout(f.activity)
        f.activity.setContentView(f.host)
        f.tracer = RecordingTracer()
        f.manager = TabManager({ _ -> }, f.tracer)
        if (restored != null) f.manager.restoreTabs(restored)
        f.tab = when {
            restored != null -> requireNotNull(f.manager.getActive())
            privateMode -> f.manager.switchMode(true) ?: error("private tab missing")
            else -> requireNotNull(f.manager.getActive())
        }
        f.manager.setOnChangeListener { f.listenerCalls++ }
        f.lifecycle = TabWebViewLifecycleController(
            createWebView = {
                FakePage(f.activity).also { page ->
                    f.createdCount++
                    page.location = ThumbnailReusePolicy.STATIC_FIXTURE_URL
                }
            },
            configureWebView = { _, _ -> }
        )
        f.web = f.lifecycle.attach(f.tab, f.host, null) as FakePage
        val widthSpec = View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(540, View.MeasureSpec.EXACTLY)
        f.host.measure(widthSpec, heightSpec)
        f.host.layout(0, 0, 360, 540)
        f.web.measure(widthSpec, heightSpec)
        f.web.layout(0, 0, 360, 540)
        // Robolectric's WebView layout does not necessarily assign native bounds.
        f.web.left = 0
        f.web.top = 0
        f.web.right = 360
        f.web.bottom = 540
        assertEquals("fixture width", 360, f.web.width)
        assertEquals("fixture height", 540, f.web.height)
        assertTrue("fixture density", f.web.resources.displayMetrics.density > 0f)
        f.web.visibility = View.VISIBLE
        f.web.location = ThumbnailReusePolicy.STATIC_FIXTURE_URL
        f.web.drawCalls = 0
        return f
    }

    private fun eventsSince(f: Fixture, start: Int): List<String> =
        f.tracer.events.subList(start, f.tracer.events.size).toList()

    private fun assertNoPageDataInMarkers(events: List<String>, title: String) {
        for (event in events) {
            assertFalse("URL leaked into marker: $event", event.contains("http://") || event.contains("127.0.0.1"))
            assertFalse("Title leaked into marker: $event", event.contains(title))
        }
    }

    @Test
    fun trialOnHitPreservesMetadataReadingPositionListenerAndSkipsCaptureWork() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val f = fixture()
        try {
            assertTrue("fixture view must be attached", f.web.isAttachedToWindow)
            assertTrue("fixture view must be shown", f.web.isShown)
            val target = requireNotNull(ThumbnailReusePolicy.targetSize(
                f.web.width, f.web.height, f.web.resources.displayMetrics.density
            ))
            val startFirst = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)

            val firstEvents = eventsSince(f, startFirst)
            assertEquals(ThumbnailReusePolicy.STATIC_FIXTURE_URL, f.tab.url)
            assertEquals("Fixture", f.tab.title)
            assertEquals(TabReadingPosition(ThumbnailReusePolicy.STATIC_FIXTURE_URL, 0, 0), f.tab.readingPosition)
            assertEquals(1, f.listenerCalls)
            assertEquals(1, f.web.drawCalls)
            val firstBitmap = requireNotNull(f.tab.thumbnail)
            assertEquals(Bitmap.Config.RGB_565, firstBitmap.config)
            assertEquals(target.width, firstBitmap.width)
            assertEquals(target.height, firstBitmap.height)
            val firstVersion = f.tab.thumbnailVersion
            assertTrue(firstVersion > 0L)
            assertTrue(firstEvents.contains("Summit thumbnail reuse miss no key"))
            assertTrue(firstEvents.contains("Summit capture thumbnail"))
            assertTrue(firstEvents.contains("Summit allocate thumbnail bitmap"))
            assertTrue(firstEvents.contains("Summit thumbnail web.draw"))
            assertTrue(firstEvents.contains("Summit publish thumbnail"))
            assertNoPageDataInMarkers(firstEvents, "Fixture")
            assertEquals(0, f.tracer.depth)

            // Change only non-key metadata/position and verify the hit still performs those updates.
            f.tab.title = "Stale"
            f.tab.readingPosition = TabReadingPosition(ThumbnailReusePolicy.STATIC_FIXTURE_URL, 9, 9)
            f.web.pageTitle = "Second"
            val startSecond = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            val secondEvents = eventsSince(f, startSecond)

            assertEquals(ThumbnailReusePolicy.STATIC_FIXTURE_URL, f.tab.url)
            assertEquals("Second", f.tab.title)
            assertEquals(TabReadingPosition(ThumbnailReusePolicy.STATIC_FIXTURE_URL, 0, 0), f.tab.readingPosition)
            assertEquals(2, f.listenerCalls)
            assertEquals(1, f.web.drawCalls)
            assertSame(firstBitmap, f.tab.thumbnail)
            assertEquals(firstVersion, f.tab.thumbnailVersion)
            assertTrue(secondEvents.contains("Summit thumbnail reuse hit"))
            assertFalse(secondEvents.contains("Summit capture thumbnail"))
            assertFalse(secondEvents.contains("Summit allocate thumbnail bitmap"))
            assertFalse(secondEvents.contains("Summit thumbnail web.draw"))
            assertFalse(secondEvents.contains("Summit publish thumbnail"))
            assertFalse(secondEvents.any { it.contains("Summit thumbnail reuse miss") })
            assertNoPageDataInMarkers(secondEvents, "Second")
            assertEquals(0, f.tracer.depth)

            // A non-grid refresh (the swipe path calls this) replaces the bitmap and invalidates the key.
            val startRefresh = f.tracer.events.size
            f.manager.refreshThumbnail(f.web)
            val refreshed = requireNotNull(f.tab.thumbnail)
            assertNotSame(firstBitmap, refreshed)
            assertTrue(f.tab.thumbnailVersion > firstVersion)
            assertEquals(2, f.web.drawCalls)
            assertFalse(eventsSince(f, startRefresh).contains("Summit thumbnail reuse miss"))

            val startAfterRefresh = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            val afterRefreshEvents = eventsSince(f, startAfterRefresh)
            assertTrue(afterRefreshEvents.contains("Summit thumbnail reuse miss thumbnail changed"))
            assertEquals(3, f.web.drawCalls)
            assertEquals(3, f.listenerCalls)
            assertNotSame(refreshed, f.tab.thumbnail)
            val thirdBitmap = requireNotNull(f.tab.thumbnail)
            val thirdVersion = f.tab.thumbnailVersion

            val startThird = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            assertTrue(eventsSince(f, startThird).contains("Summit thumbnail reuse hit"))
            assertEquals(3, f.web.drawCalls)
            assertEquals(4, f.listenerCalls)
            assertSame(thirdBitmap, f.tab.thumbnail)
            assertEquals(thirdVersion, f.tab.thumbnailVersion)
            assertEquals(0, f.tracer.depth)
        } finally {
            f.close()
        }
    }

    @Test
    fun trialOnCaptureFailureRecordsNoKeyAndNextAttemptReportsCaptureFailed() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val f = fixture()
        try {
            f.web.failDraw = true
            val startFailed = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            val failedEvents = eventsSince(f, startFailed)
            assertEquals(1, f.listenerCalls)
            assertNull(f.tab.thumbnail)
            assertEquals(0L, f.tab.thumbnailVersion)
            assertNull(f.tab.thumbnailReuseSlot.key)
            assertEquals(
                ThumbnailReusePolicy.MissReason.CAPTURE_FAILED,
                f.tab.thumbnailReuseSlot.clearedReason
            )
            assertTrue(failedEvents.contains("Summit thumbnail reuse miss no key"))
            assertFalse(failedEvents.contains("Summit publish thumbnail"))
            assertEquals(0, f.tracer.depth)

            f.web.failDraw = false
            val startRecover = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            val recoverEvents = eventsSince(f, startRecover)
            assertTrue(recoverEvents.contains("Summit thumbnail reuse miss capture failed"))
            assertTrue(recoverEvents.contains("Summit publish thumbnail"))
            assertNotNull(f.tab.thumbnail)
            assertNotNull(f.tab.thumbnailReuseSlot.key)
            assertEquals(2, f.listenerCalls)
            assertEquals(1, f.web.drawCalls)

            val version = f.tab.thumbnailVersion
            val bitmap = f.tab.thumbnail
            val startHit = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            assertTrue(eventsSince(f, startHit).contains("Summit thumbnail reuse hit"))
            assertSame(bitmap, f.tab.thumbnail)
            assertEquals(version, f.tab.thumbnailVersion)
            assertEquals(1, f.web.drawCalls)
            assertEquals(3, f.listenerCalls)
            assertEquals(0, f.tracer.depth)
        } finally {
            f.close()
        }
    }

    @Test
    fun trialOnInvalidationDuringCaptureIsKeptAndNeverOverwrittenByKeyRecord() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val f = fixture()
        try {
            f.web.duringDraw = {
                f.tab.clearThumbnailReuseKey(ThumbnailReusePolicy.MissReason.DOCUMENT_CHANGED)
            }
            val start = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            assertTrue(eventsSince(f, start).contains("Summit thumbnail reuse miss no key"))
            assertEquals(1, f.web.drawCalls)
            assertEquals(1, f.listenerCalls)
            assertNotNull(f.tab.thumbnail)
            assertNull(f.tab.thumbnailReuseSlot.key)
            assertEquals(
                ThumbnailReusePolicy.MissReason.DOCUMENT_CHANGED,
                f.tab.thumbnailReuseSlot.clearedReason
            )

            f.web.duringDraw = null
            val startSecond = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            val secondEvents = eventsSince(f, startSecond)
            assertTrue(secondEvents.contains("Summit thumbnail reuse miss document changed"))
            assertTrue(secondEvents.contains("Summit publish thumbnail"))
            assertEquals(2, f.web.drawCalls)
            assertEquals(2, f.listenerCalls)
            assertNotNull(f.tab.thumbnailReuseSlot.key)
            val bitmap = f.tab.thumbnail
            val version = f.tab.thumbnailVersion

            val startThird = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            assertTrue(eventsSince(f, startThird).contains("Summit thumbnail reuse hit"))
            assertSame(bitmap, f.tab.thumbnail)
            assertEquals(version, f.tab.thumbnailVersion)
            assertEquals(2, f.web.drawCalls)
            assertEquals(3, f.listenerCalls)
            assertEquals(0, f.tracer.depth)
        } finally {
            f.close()
        }
    }

    @Test
    fun trialOnPrivateTabNeverReusesAndNeverRecordsKey() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val f = fixture(privateMode = true)
        try {
            assertTrue(f.tab.isPrivate)
            val start1 = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            assertTrue(eventsSince(f, start1).contains("Summit thumbnail reuse miss private"))
            assertNull(f.tab.readingPosition)
            assertNull(f.tab.thumbnailReuseSlot.key)
            assertEquals(1, f.web.drawCalls)
            val first = requireNotNull(f.tab.thumbnail)
            val firstVersion = f.tab.thumbnailVersion

            val start2 = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            assertTrue(eventsSince(f, start2).contains("Summit thumbnail reuse miss private"))
            assertFalse(eventsSince(f, start2).contains("Summit thumbnail reuse hit"))
            assertNull(f.tab.thumbnailReuseSlot.key)
            assertEquals(2, f.web.drawCalls)
            assertNotSame(first, f.tab.thumbnail)
            assertTrue(f.tab.thumbnailVersion > firstVersion)
            assertEquals(2, f.listenerCalls)
            assertNull(f.tab.readingPosition)
            assertEquals(0, f.tracer.depth)
        } finally {
            f.close()
        }
    }

    @Test
    fun trialOnRestoredThumbnailWithoutKeyIsReplacedBeforeAnyHit() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val url = ThumbnailReusePolicy.STATIC_FIXTURE_URL
        val restoredBitmap = Bitmap.createBitmap(180, 270, Bitmap.Config.RGB_565)
        restoredBitmap.eraseColor(android.graphics.Color.MAGENTA)
        val f = fixture(restored = listOf(
            PersistedTab(
                id = 42L,
                url = url,
                title = "Restored",
                isActive = true,
                thumbnail = restoredBitmap,
                thumbnailUrl = url,
                thumbnailVersion = 77L,
                readingPosition = TabReadingPosition(url, 4, 8)
            )
        ))
        try {
            assertSame(restoredBitmap, f.tab.thumbnail)
            assertNull(f.tab.thumbnailReuseSlot.key)
            val start = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            val events = eventsSince(f, start)
            assertTrue(events.contains("Summit thumbnail reuse miss no key"))
            assertEquals(1, f.web.drawCalls)
            assertEquals(1, f.listenerCalls)
            assertNotSame(restoredBitmap, f.tab.thumbnail)
            assertTrue(f.tab.thumbnailVersion > 77L)
            assertNotNull(f.tab.thumbnailReuseSlot.key)
            val firstBitmap = requireNotNull(f.tab.thumbnail)
            val version = f.tab.thumbnailVersion
            assertTrue(f.web.scrollX == 0 && f.web.scrollY == 0)
            assertEquals(TabReadingPosition(url, 0, 0), f.tab.readingPosition)

            val startHit = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            assertTrue(eventsSince(f, startHit).contains("Summit thumbnail reuse hit"))
            assertEquals(1, f.web.drawCalls)
            assertEquals(2, f.listenerCalls)
            assertSame(firstBitmap, f.tab.thumbnail)
            assertEquals(version, f.tab.thumbnailVersion)
            assertEquals(0, f.tracer.depth)
        } finally {
            f.close()
        }
    }

    @Test
    fun signalsArePerViewAndMonotonicWithoutRetainingOldViews() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        try {
            val first = FakePage(activity)
            val second = FakePage(activity)
            val a0 = ThumbnailReuseSignals.register(first)
            val b0 = ThumbnailReuseSignals.register(second)
            assertTrue(a0.viewToken > 0L)
            assertTrue(b0.viewToken > 0L)
            assertTrue(a0.viewToken != b0.viewToken)

            ThumbnailReuseSignals.invalidateDocument(first)
            val a1 = requireNotNull(ThumbnailReuseSignals.snapshot(first))
            assertEquals(a0.documentGeneration + 1L, a1.documentGeneration)
            assertEquals(a0.displayRevision, a1.displayRevision)

            ThumbnailReuseSignals.invalidateDisplay(first)
            val a2 = requireNotNull(ThumbnailReuseSignals.snapshot(first))
            assertEquals(a1.displayRevision + 1L, a2.displayRevision)

            ThumbnailReuseSignals.onScaleChanged(first, 1.5f)
            val a3 = requireNotNull(ThumbnailReuseSignals.snapshot(first))
            assertEquals(1.5f.toRawBits(), a3.scaleBits)
            assertEquals(a2.displayRevision + 1L, a3.displayRevision)

            val b1 = requireNotNull(ThumbnailReuseSignals.snapshot(second))
            assertEquals(b0.documentGeneration, b1.documentGeneration)
            assertEquals(b0.displayRevision, b1.displayRevision)
            assertEquals(b0.scaleBits, b1.scaleBits)

            ThumbnailReuseSignals.forget(first)
            assertNull(ThumbnailReuseSignals.snapshot(first))
            assertNotNull(ThumbnailReuseSignals.snapshot(second))
            ThumbnailReuseSignals.forget(second)
        } finally {
            runCatching { activity.finish() }
        }
    }

    @Test
    fun trialOffKeepsLegacyCaptureMetadataListenerAndMarkers() {
        assumeFalse(ThumbnailReuseTrial.ENABLED)
        val f = fixture()
        try {
            val start1 = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            val events1 = eventsSince(f, start1)
            assertEquals(1, f.web.drawCalls)
            assertEquals(1, f.listenerCalls)
            assertEquals(ThumbnailReusePolicy.STATIC_FIXTURE_URL, f.tab.url)
            assertEquals("Fixture", f.tab.title)
            assertEquals(TabReadingPosition(ThumbnailReusePolicy.STATIC_FIXTURE_URL, 0, 0), f.tab.readingPosition)
            val firstBitmap = requireNotNull(f.tab.thumbnail)
            val firstVersion = f.tab.thumbnailVersion
            assertTrue(events1.contains("Summit capture thumbnail"))
            assertTrue(events1.contains("Summit allocate thumbnail bitmap"))
            assertTrue(events1.contains("Summit thumbnail web.draw"))
            assertTrue(events1.contains("Summit publish thumbnail"))
            assertFalse(events1.any { it.contains("Summit thumbnail reuse") })
            assertNull(f.tab.thumbnailReuseSlot.key)

            f.tab.title = "Stale"
            f.tab.readingPosition = TabReadingPosition(ThumbnailReusePolicy.STATIC_FIXTURE_URL, 9, 9)
            f.web.pageTitle = "Second"
            val start2 = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = true, darkTheme = false)
            val events2 = eventsSince(f, start2)
            assertEquals("Second", f.tab.title)
            assertEquals(TabReadingPosition(ThumbnailReusePolicy.STATIC_FIXTURE_URL, 0, 0), f.tab.readingPosition)
            assertEquals(2, f.web.drawCalls)
            assertEquals(2, f.listenerCalls)
            assertNotSame(firstBitmap, f.tab.thumbnail)
            assertTrue(f.tab.thumbnailVersion > firstVersion)
            assertTrue(events2.contains("Summit allocate thumbnail bitmap"))
            assertTrue(events2.contains("Summit thumbnail web.draw"))
            assertTrue(events2.contains("Summit publish thumbnail"))
            assertFalse(events2.any { it.contains("Summit thumbnail reuse") })
            assertNull(f.tab.thumbnailReuseSlot.key)
            assertNull(f.tab.thumbnailReuseSlot.clearedReason)
            assertEquals(0, f.tracer.depth)
        } finally {
            f.close()
        }
    }
}
