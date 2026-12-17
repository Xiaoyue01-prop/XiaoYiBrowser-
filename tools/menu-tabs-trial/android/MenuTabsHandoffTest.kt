package com.example.webedge

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class MenuTabsHandoffTest {
    private val activityController = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = activityController.get()
    private val main = shadowOf(Looper.getMainLooper())
    private val root = FrameLayout(activity)
    private val pageHost = FrameLayout(activity)
    private val surface = TabLoadingSurface(activity)
    private val tabs = TabManager()
    private var active: Page? = null
    private var state = TabPagePresentation.Surface.NONE
    private val frames = ArrayDeque<() -> Unit>()
    private val menuAtActivation = mutableListOf<Boolean>()
    private val created = mutableListOf<Page>()
    private val presented = mutableListOf<WebView>()
    private val eligible = mutableListOf<WebView>()
    private lateinit var menu: TabSwitcherController
    private val lifecycle = TabWebViewLifecycleController(
        createWebView = { Page().also(created::add) }, configureWebView = { _, _ -> }
    )
    private val handoff = TabPagePresentation(
        Handler(Looper.getMainLooper()), { it === active && tabs.getActive()?.webView === it },
        { menu.isShowing }, { value, retry ->
            state = value
            surface.show(value, false, retry)
        }, presented::add, eligible::add,
        awaitFrame = { _, submit ->
            frames.addLast(submit)
            // A compositor completion can still arrive after cancellation.
            val cancel = {}
            cancel
        }
    )

    private inner class Page : WebView(activity) {
        var location: String? = null
        val loads = mutableListOf<String>()
        val dom = ArrayDeque<ValueCallback<String>>()
        val visual = ArrayDeque<() -> Unit>()
        var touches = 0
        override fun getUrl() = location
        override fun getProgress() = 100
        override fun loadUrl(url: String) {
            location = url
            loads.add(url)
            handoff.documentStarted(this)
        }
        override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
            resultCallback?.let(dom::addLast)
        }
        override fun postVisualStateCallback(requestId: Long, callback: VisualStateCallback) {
            visual.addLast { callback.onComplete(requestId) }
        }
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            touches++
            return true
        }
    }

    @Before fun setup() {
        activity.setContentView(root)
        root.addView(pageHost, 250, 250)
        root.addView(surface, 250, 250)
        menu = TabSwitcherController(
            activity, tabs, Store.get(activity), root, { GlassSystem.isDarkPage() }, Color.BLUE,
            captureActiveTab = {}, onActivateTab = ::activate, onCloseTab = { tabs.close(it.id) },
            onCreateTab = {}, shortUrl = { it }, onOverlayClosed = { root.post { handoff.overlayClosed() } }
        )
        MenuTabsTrace.start()
        main.idleFor(Duration.ofMillis(32))
    }

    @After fun cleanup() {
        handoff.cancel()
        menu.destroy()
        lifecycle.destroyAll(tabs)
        MenuTabsTrace.reset()
        GlassSystem.setPageBackground(null, animate = false, resetPillSample = true)
        activityController.pause().stop().destroy()
    }

    private fun activate(tab: TabManager.Tab) {
        menuAtActivation.add(menu.isShowing)
        val web = lifecycle.attach(tab, pageHost, active) as Page
        active = web
        tabs.switchTo(tab.id)
        web.right = 250
        web.bottom = 250
        handoff.select(web, tab.readingPosition, menu.activatingTrace) { web.loadUrl(tab.url) }
        if (web.url.isNullOrBlank()) web.loadUrl(tab.url)
    }

    private fun restart(): List<TabManager.Tab> {
        val previous = TabManager()
        previous.restoreTabs((0..3).map { i ->
            val url = "https://example.invalid/page-$i"
            PersistedTab(
                i + 1L, url, "Trang $i", i == 0,
                thumbnail = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(if (i % 2 == 0) Color.WHITE else Color.BLACK)
                }, thumbnailUrl = url, readingPosition = TabReadingPosition(url, 0, 140 + i)
            )
        })
        tabs.restoreTabs(previous.snapshotForPersistence().tabs, sharedPreviews = true)
        assertTrue(tabs.getAll().all { it.webView == null && it.thumbnail != null })
        activate(checkNotNull(tabs.getActive()))
        return tabs.getAll()
    }

    private fun openCard(tab: TabManager.Tab, dark: Boolean, close: Boolean = true) {
        val tone = if (dark) Color.BLACK else Color.WHITE
        GlassSystem.setPageBackground(tone, animate = false, resetPillSample = true)
        menu.show(animate = false)
        val sheet = menu.samplingTarget!!.getChildAt(0)
        assertEquals(GlassSystem.pageSurfaceColor(tone), (sheet.background as ColorDrawable).color)
        if (close) {
            val label = descendants(root).filterIsInstance<TextView>().single { it.text.toString() == tab.title }
            assertTrue((label.parent as View).performClick())
            main.idle()
            assertFalse(menu.isShowing)
            assertTrue(descendants(root).none { it is ImageView && it.drawable is android.graphics.drawable.BitmapDrawable })
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    private fun tapPage() {
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, action, 16f, 16f, 0)
            root.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    private fun commit(web: Page, domReady: Boolean = true) {
        handoff.documentAvailable(web, checkNotNull(web.url), finished = false)
        web.dom.removeFirst().onReceiveValue(domReady.toString())
    }

    private fun finishCold(web: Page, reading: TabReadingPosition?) {
        assertEquals(TabPagePresentation.Surface.LOADING, state)
        assertFalse(handoff.canSample(web))
        main.idleFor(Duration.ofMillis(32))
        tapPage()
        assertEquals(0, web.touches)
        // A completed progress bar, finish, or the initial paint of the canvas cannot release the cover.
        handoff.documentAvailable(web, checkNotNull(web.url), finished = true)
        assertTrue(web.dom.isEmpty())
        commit(web, domReady = false)
        assertTrue(web.visual.isEmpty())
        main.idleFor(Duration.ofMillis(100))
        web.dom.removeFirst().onReceiveValue("true")
        assertEquals(TabPagePresentation.Surface.LOADING, state)
        web.visual.removeFirst().invoke()
        assertEquals(TabPagePresentation.Surface.LOADING, state)
        frames.removeFirst().invoke()
        if (state != TabPagePresentation.Surface.NONE) frames.removeFirst().invoke()
        assertEquals(TabPagePresentation.Surface.NONE, state)
        assertSame(web, presented.last())
        if (reading != null) assertEquals(reading.y, web.scrollY)
        assertFalse(handoff.canSample(web))
        tapPage()
        assertEquals(2, web.touches)
        frames.removeFirst().invoke()
        assertTrue(handoff.canSample(web))
        assertSame(web, eligible.last())
    }

    @Test fun fourRestoredTabsLoadOnDemandThenSwitchImmediatelyWhenWarm() {
        val restored = restart()
        assertEquals(1, created.size)
        finishCold(active!!, restored.first().readingPosition)
        for (i in 1..3) {
            openCard(restored[i], dark = i % 2 == 1)
            assertEquals(i + 1, created.size)
            finishCold(active!!, restored[i].readingPosition)
        }
        restored.reversed().drop(1).forEachIndexed { i, tab ->
            openCard(tab, dark = i % 2 == 0)
            val web = active!!
            assertEquals(TabPagePresentation.Surface.NONE, state)
            assertSame(web, presented.last())
            assertTrue(web.visual.isEmpty())
            assertEquals(1, web.loads.size)
            frames.removeFirst().invoke()
        }
        assertEquals(4, created.size)
        assertEquals(listOf(false, true, true, true, true, true, true), menuAtActivation)
    }

    @Test fun sameUrlReloadAndRapidSelectionsRejectOldDomAndFrameCallbacks() {
        val restored = restart()
        val first = active!!
        commit(first)
        first.visual.removeFirst().invoke()
        first.loadUrl(first.url!!)
        frames.removeFirst().invoke()
        assertTrue(presented.isEmpty())
        handoff.documentAvailable(first, first.url!!, finished = false)
        val oldDom = first.dom.removeFirst()
        openCard(restored[1], dark = true)
        val second = active!!
        commit(second)
        val lateVisual = second.visual.removeFirst()
        openCard(restored[2], dark = false)
        val third = active!!
        oldDom.onReceiveValue("true")
        lateVisual()
        assertTrue(frames.isEmpty())
        assertTrue(presented.isEmpty())
        assertEquals(TabPagePresentation.Surface.LOADING, state)
        finishCold(third, restored[2].readingPosition)
    }

    @Test fun slowAndFailedPageOfferRetryAndCanStillPresentValidContent() {
        restart()
        val web = active!!
        main.idleFor(Duration.ofMillis(2500))
        assertEquals(TabPagePresentation.Surface.SLOW, state)
        assertTrue(handoff.waitsForPage(web))
        handoff.failed(web)
        assertEquals(TabPagePresentation.Surface.FAILED, state)
        assertTrue(descendants(surface).filterIsInstance<Button>().single().performClick())
        assertEquals(2, web.loads.size)
        finishCold(web, checkNotNull(tabs.getActive()).readingPosition)
    }

    @Test fun readingPositionSchemaAcceptsOldRecordsAndRejectsAnotherDocumentsOffset() {
        val basic = """"id":1,"url":"https://example.invalid/","title":"Example","active":true"""
        RecordSchema.validate("saved_tabs", "[{$basic}]")
        RecordSchema.validate("saved_tabs", """[{$basic,"readingUrl":"https://example.invalid/","scrollX":0,"scrollY":420}]""")
        assertThrows(IllegalArgumentException::class.java) {
            RecordSchema.validate("saved_tabs", """[{$basic,"readingUrl":"https://other.invalid/","scrollX":0,"scrollY":420}]""")
        }
    }

    @Test fun privateTabsNeverEnterTheRestoredSnapshotOrRecordHandoff() {
        val restored = restart()
        val regular = active!!
        commit(regular)
        val lateVisual = regular.visual.removeFirst()
        tabs.switchMode(true)
        val one = tabs.addNew("https://private.invalid/first", "Riêng tư 1")
        val two = tabs.addNew("https://private.invalid/", "Riêng tư 2")
        activate(two)
        val logRows = MenuTabsTrace.count
        openCard(one, dark = true)
        lateVisual()
        assertEquals(logRows, MenuTabsTrace.count)
        assertTrue(presented.isEmpty())
        assertEquals(restored.map { it.id }, tabs.snapshotForPersistence().tabs.map { it.id })
        assertTrue(tabs.snapshotForPersistence().tabs.none { it.url.contains("private.invalid") })
    }
}
