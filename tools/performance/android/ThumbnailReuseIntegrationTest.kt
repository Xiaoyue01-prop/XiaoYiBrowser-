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
 * Robolectric integration coverage for the R3 representative thumbnail grid path.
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

    private fun assertNoCapture(events: List<String>) {
        assertFalse(events.any { it in setOf(
            "Summit capture thumbnail", "Summit allocate thumbnail bitmap",
            "Summit thumbnail web.draw", "Summit publish thumbnail"
        ) })
    }

    @Test fun gridMissingUsesFallbackThenDeparturePublishesAndLaterGridHits() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val f = fixture()
        try {
            val url = "https://example.test/real"
            f.web.location = url
            val first = f.tracer.events.size
            f.manager.saveStateForGrid(f.web)
            assertEquals(url, f.tab.url)
            assertEquals(TabReadingPosition(url, 0, 0), f.tab.readingPosition)
            assertEquals(0, f.web.drawCalls)
            assertNull(f.tab.previewForDisplay())
            assertTrue(eventsSince(f, first).contains("Summit thumbnail reuse miss thumbnail missing"))
            assertNoCapture(eventsSince(f, first))
            f.manager.saveState(f.web)
            val bitmap = requireNotNull(f.tab.previewForDisplay())
            val version = f.tab.thumbnailVersion
            assertEquals(1, f.web.drawCalls)
            // Dynamic content/scroll/reload do not make the old representative image invalid.
            f.web.pageTitle = "Changed"
            ThumbnailReuseSignals.invalidateDocument(f.web)
            ThumbnailReuseSignals.invalidateDisplay(f.web)
            f.manager.setForeground(false)
            f.manager.setForeground(true)
            repeat(5) {
                val start = f.tracer.events.size
                f.manager.saveStateForGrid(f.web, captureContent = it % 2 == 0)
                assertTrue(eventsSince(f, start).contains("Summit thumbnail reuse hit"))
                assertNoCapture(eventsSince(f, start))
                assertSame(bitmap, f.tab.previewForDisplay())
                assertEquals(version, f.tab.thumbnailVersion)
            }
            assertEquals("Changed", f.tab.title)
            assertEquals(1, f.web.drawCalls)
            f.manager.saveState(f.web)
            assertEquals(2, f.web.drawCalls)
            assertNotSame(bitmap, f.tab.previewForDisplay())
            assertTrue(f.tab.thumbnailVersion > version)
            assertEquals(0, f.tracer.depth)
        } finally { f.close() }
    }

    @Test fun wrongUrlRecycledAndFailedCaptureNeverDrawDuringGridOpen() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val f = fixture()
        try {
            f.manager.saveState(f.web)
            val previous = requireNotNull(f.tab.previewForDisplay())
            f.web.location = "https://example.test/other"
            val start = f.tracer.events.size
            f.manager.saveStateForGrid(f.web)
            assertNull(f.tab.previewForDisplay())
            assertTrue(eventsSince(f, start).contains("Summit thumbnail reuse miss document changed"))
            assertNoCapture(eventsSince(f, start))
            f.web.failDraw = true
            f.manager.saveState(f.web)
            assertSame(previous, f.tab.thumbnail)
            assertNull(f.tab.previewForDisplay())
            f.web.failDraw = false
            f.manager.saveState(f.web)
            requireNotNull(f.tab.previewForDisplay()).recycle()
            val recycled = f.tracer.events.size
            f.manager.saveStateForGrid(f.web)
            assertNull(f.tab.previewForDisplay())
            assertTrue(eventsSince(f, recycled).contains("Summit thumbnail reuse miss thumbnail recycled"))
            assertNoCapture(eventsSince(f, recycled))
            assertEquals(2, f.web.drawCalls)
        } finally { f.close() }
    }

    @Test fun changedDocumentDuringDepartureDoesNotPublishWrongPixels() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val f = fixture()
        try {
            f.manager.saveState(f.web)
            val previous = requireNotNull(f.tab.previewForDisplay())
            val version = f.tab.thumbnailVersion
            f.web.duringDraw = { ThumbnailReuseSignals.invalidateDocument(f.web) }
            f.manager.saveState(f.web)
            assertSame(previous, f.tab.previewForDisplay())
            assertEquals(version, f.tab.thumbnailVersion)
            f.web.duringDraw = {
                f.web.location = "https://example.test/new"
                f.tab.url = "https://example.test/new"
            }
            f.manager.saveState(f.web)
            assertSame(previous, f.tab.thumbnail)
            assertNull(f.tab.previewForDisplay())
            assertEquals(version, f.tab.thumbnailVersion)
        } finally { f.close() }
    }

    @Test fun privatePreviewStaysInMemoryAndIsNeverPersisted() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val f = fixture(privateMode = true)
        try {
            assertTrue(f.tab.isPrivate)
            f.manager.saveStateForGrid(f.web)
            assertEquals(0, f.web.drawCalls)
            assertNull(f.tab.previewForDisplay())
            f.manager.saveState(f.web)
            val bitmap = requireNotNull(f.tab.previewForDisplay())
            val start = f.tracer.events.size
            f.manager.saveStateForGrid(f.web)
            assertSame(bitmap, f.tab.previewForDisplay())
            assertNoCapture(eventsSince(f, start))
            assertEquals(1, f.web.drawCalls)
            assertNull(f.tab.readingPosition)
            assertTrue(f.manager.snapshotForPersistence().tabs.none { it.id == f.tab.id || it.thumbnail === bitmap })
        } finally { f.close() }
    }

    @Test fun diskRestoredPreviewHitsBeforeFirstNewCaptureEvenIfCold() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val url = ThumbnailReusePolicy.STATIC_FIXTURE_URL
        val bitmap = Bitmap.createBitmap(180, 270, Bitmap.Config.RGB_565)
        val f = fixture(restored = listOf(PersistedTab(
            id = 42L, url = url, title = "Restored", isActive = true,
            thumbnail = bitmap, thumbnailUrl = url, thumbnailVersion = 77L
        )))
        try {
            f.web.progressValue = 10
            f.web.location = "about:blank"
            assertNull(f.tab.thumbnailReuseSlot.key)
            assertSame(bitmap, f.tab.previewForDisplay())
            val start = f.tracer.events.size
            f.manager.saveStateForGrid(f.web, captureContent = false)
            assertTrue(eventsSince(f, start).contains("Summit thumbnail reuse hit"))
            assertNoCapture(eventsSince(f, start))
            assertEquals(0, f.web.drawCalls)
            assertSame(bitmap, f.tab.previewForDisplay())
            assertEquals(77L, f.tab.thumbnailVersion)
            f.web.location = url
            f.web.progressValue = 100
            f.manager.saveState(f.web)
            assertEquals(1, f.web.drawCalls)
            assertNotSame(bitmap, f.tab.previewForDisplay())
        } finally { f.close() }
    }

    @Test fun unownedViewCannotOverwriteAnotherTabsPreview() {
        assumeTrue(ThumbnailReuseTrial.ENABLED)
        val f = fixture()
        try {
            f.manager.saveState(f.web)
            val bitmap = requireNotNull(f.tab.previewForDisplay())
            val foreign = FakePage(f.activity)
            try {
                foreign.location = f.tab.url
                f.manager.refreshThumbnail(foreign)
                assertSame(bitmap, f.tab.previewForDisplay())
                assertEquals(0, foreign.drawCalls)
            } finally { foreign.destroy() }
        } finally { f.close() }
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
