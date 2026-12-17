package com.example.webedge

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.HttpAuthHandler
import android.webkit.WebView
import android.widget.FrameLayout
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
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()
    private val root = FrameLayout(activity)
    private val host = FrameLayout(activity)
    private val main = shadowOf(Looper.getMainLooper())
    private val tabs = TabManager()
    private val tab = tabs.addNew("https://secret.invalid/", "sensitive title")
    private val revealed = mutableListOf<WebView>()
    private var coverAtReveal: Float? = null
    private var onRevealPalette: (() -> Unit)? = null
    private val client = BrowserWebViewClient(TestHost(), object : BrowserNavigationHost {
        override fun handleSpecialUrl(url: String, view: WebView, hasGesture: Boolean) = false
        override fun preparePageNavigation(view: WebView, url: String, isRedirect: Boolean): String? = null
        override fun applyDesktopViewportFallback(view: WebView, url: String) = Unit
        override fun confirmHttpFallback(view: WebView, httpUrl: String) = Unit
        override fun requestHttpAuth(view: WebView, handler: HttpAuthHandler, host: String?, realm: String?) = Unit
    })
    private val preview = TabDestinationPreview(root, tabs, client::hasVisibleDocument, ::recordReveal)

    private fun recordReveal(view: WebView) {
        coverAtReveal = preview.coverAlpha
        revealed.add(view)
        onRevealPalette?.invoke()
    }
    private val callbacks = mutableListOf<() -> Unit>()
    private var loadProgress = 0
    private var webTouches = 0
    private val web = object : WebView(activity) {
        override fun getUrl() = tab.url
        override fun getProgress() = loadProgress
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            webTouches++
            return true
        }
        override fun postVisualStateCallback(requestId: Long, callback: VisualStateCallback) {
            callbacks.add { callback.onComplete(requestId) }
        }
    }
    // Use the browser client's actual page callbacks. The host omits unrelated
    // browser chrome and drives the page alpha explicitly in each test.
    private inner class TestHost : BrowserWebViewHost {
        override fun isMounted(view: WebView) = this@MenuTabsHandoffTest.tabs.getActive()?.webView === view
        override val isDestroyed = false
        override val isUrlBarFocused = false
        override val webDarkMode = false
        override val requestPreferences = object : WebRequestPreferences {
            override val adBlockEnabled = false
            override val youtubeAdBlockEnabled = false
            override val linkProtectionEnabled = false
            override fun isAdBlockDisabledFor(site: String) = false
        }
        override val visitHistory = object : BrowserVisitHistory {
            override val echoDeletionVersion = 0L
            override fun addHistory(title: String, url: String): Entry? = null
            override fun hasEchoVisit(entry: Entry) = false
            override fun indexHistoryArticle(entry: Entry, text: String) = Unit
        }
        override val tabs = object : WebViewTabState {
            override val isPrivateMode get() = this@MenuTabsHandoffTest.tabs.isPrivateMode
            override fun tabId(view: WebView): Long? = null
            override fun tabPrivacy(view: WebView) = false
            override fun updateForWebView(view: WebView, url: String, title: String, documentBoundary: Boolean) = Unit
            override fun releaseRenderer(view: WebView): (() -> Long?)? = null
        }
        override fun startActivePage(view: WebView, url: String) = Unit
        override fun updateActivePageHistory(url: String) = Unit
        override fun revealActivePage(view: WebView) = Unit
        override fun finishActivePage(url: String) = Unit
        override fun toast(msg: String) = Unit
        override fun applyTextZoom(view: WebView, url: String) = Unit
        override fun forgetPageBackground(view: WebView) = preview.documentStarted(view)
        override fun clearWindowPageBackground(url: String?) = Unit
        override fun showDomain() = Unit
        override fun setBarHidden(hide: Boolean) = Unit
        override fun updateNav() = Unit
        override fun adaptiveStart(view: WebView, url: String) = Unit
        override fun adaptiveHistory(view: WebView, url: String) = Unit
        override fun adaptiveReady(view: WebView, url: String, reveal: () -> Unit) = reveal()
        override fun adaptiveForget(view: WebView) = Unit
        override fun updateTabDescription() = Unit
        override fun recreateActiveTab(tabId: Long) = Unit
        override fun checkReaderHint(view: WebView, url: String) = Unit
        override fun canCaptureEchoHistory() = false
        override fun dismissReaderHint() = Unit
    }

    private fun events(): List<String> {
        MenuTabsTrace.stop()
        return MenuTabsTrace.report()!!.trim().lines().drop(1)
    }
    private fun waitMs(ms: Long) = main.idleFor(Duration.ofMillis(ms))

    @Before fun setup() {
        activity.setContentView(root)
        root.addView(host, 64, 64)
        host.addView(web, 64, 64)
        tab.webView = web
        tab.thumbnailUrl = tab.url
        tab.thumbnail = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        waitMs(32)
        // ShadowWebView does not populate its frame on layout.
        web.layout(0, 0, 64, 64)
        web.left = 0
        web.top = 0
        web.right = 64
        web.bottom = 64
        assertTrue("missing attachment", web.isAttachedToWindow)
        assertEquals(64, web.width)
        assertSame(tab, tabs.getActive())
        assertSame(host, web.parent)
        assertSame(root, host.parent)
        assertEquals(tab.url, tab.thumbnailUrl)
        assertTrue(web.layoutParams is FrameLayout.LayoutParams)
        MenuTabsTrace.start()
    }

    @After fun cleanup() {
        GlassSystem.setPageBackground(null, animate = false, resetPillSample = true)
        GlassSystem.unbindForegroundRoot(root)
        controller.pause().stop().destroy()
        if (MenuTabsTrace.count == 0) return
        events().forEach {
            assertTrue(it, it.matches(Regex("""run=\d+ tMs=\d+ dtMs=\d+ .+""")))
            assertFalse(it.contains("secret") || it.contains("sensitive") || it.contains("https"))
        }
    }

    private fun begin(ready: Boolean = true, trace: MenuTabsTrace? = MenuTabsTrace.begin()) {
        preview.prepare(tab, trace)
        assertEquals(2, root.childCount)
        preview.handoff(tab, ready)
        main.idle()
    }

    // Dispatch through the common parent so a missing touch target also fails the test.
    private fun tapViewport() {
        val now = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now, action, 16f, 16f, 0)
            try {
                assertTrue(root.dispatchTouchEvent(event))
            } finally {
                event.recycle()
            }
        }
        main.idle()
    }

    @Test fun tapDuringColdHandoffKeepsPreviewUntilVisualFade() {
        begin(ready = false)
        val image = root.getChildAt(1)
        waitMs(1870)
        tapViewport()
        assertSame(image, root.getChildAt(1))
        assertEquals(0, webTouches)
        assertTrue(callbacks.isEmpty())

        loadProgress = 100
        waitMs(50)
        callbacks.single()()
        web.viewTreeObserver.dispatchOnPreDraw()
        waitMs(300)
        assertEquals(1, root.childCount)
        assertTrue(events().last().endsWith("thumbnail_removed reason=fade_end"))
        tapViewport()
        assertEquals(2, webTouches)
    }

    @Test fun coldCommitRequestsVisualStateWithoutWaitingForAllResources() {
        loadProgress = 65
        begin(ready = false)
        waitMs(225)
        client.onPageStarted(web, tab.url, null)
        web.alpha = 0.6f
        waitMs(65)
        client.onPageCommitVisible(web, tab.url)
        waitMs(50)
        assertTrue(callbacks.isEmpty())
        assertTrue(preview.holdsChrome(web))
        web.alpha = 1f
        waitMs(50)
        assertEquals(65, loadProgress)
        callbacks.single()()
        assertTrue(preview.holdsChrome(web))
        assertTrue(revealed.isEmpty())
        web.viewTreeObserver.dispatchOnPreDraw()
        waitMs(30)
        assertEquals(listOf<WebView>(web), revealed)
        assertFalse(preview.holdsChrome(web))
        assertEquals(1f, coverAtReveal)
        waitMs(300)
        assertEquals(1, root.childCount)
        assertEquals(1, revealed.size)
        assertTrue(events().last().endsWith("reason=fade_end"))
    }

    @Test fun coldCommitWithMissingVisualCallbackStillReleasesAtOriginalDeadline() {
        loadProgress = 65
        begin(ready = false)
        waitMs(290)
        client.onPageCommitVisible(web, tab.url)
        waitMs(2_499L - 290L)
        assertEquals(1, callbacks.size)
        assertTrue(preview.holdsChrome(web))
        assertTrue(revealed.isEmpty())
        waitMs(1)
        assertEquals(1, root.childCount)
        assertEquals(listOf<WebView>(web), revealed)
        callbacks.single()()
        web.viewTreeObserver.dispatchOnPreDraw()
        waitMs(300)
        assertEquals(1, revealed.size)
        assertTrue(events().any { it.endsWith("reason=timeout") })
    }

    @Test fun coldCardSelectionLetsLateLightCanvasReplaceOutgoingDarkSample() {
        val outgoingTab = tabs.addNew("https://outgoing.invalid/", "Outgoing")
        val outgoing = WebView(activity)
        host.removeView(web)
        host.addView(outgoing, 64, 64)
        outgoing.right = 64
        outgoing.bottom = 64
        outgoingTab.webView = outgoing
        tab.webView = null
        GlassSystem.setPageBackground(Color.BLACK, animate = false, resetPillSample = true)
        GlassSystem.setPillBackdropTone(true)
        val menu = TabSwitcherController(
            activity, tabs, Store.get(activity), root, { true }, Color.BLUE,
            captureActiveTab = {},
            onActivateTab = { selected ->
                assertSame(tab, selected)
                host.removeView(outgoing)
                host.addView(web, 64, 64)
                selected.webView = web
                tabs.switchTo(selected.id)
            },
            onCloseTab = {}, onCreateTab = {}, shortUrl = { it },
            hasVisibleDocument = client::hasVisibleDocument,
            onRevealChrome = { GlassSystem.revealMenuTabsPillPalette(null, root) }
        )
        try {
            menu.show(animate = false)
            fun findTitle(view: View): TextView? {
                if (view is TextView && view.text.toString() == tab.title) return view
                if (view is ViewGroup) for (i in 0 until view.childCount) {
                    findTitle(view.getChildAt(i))?.let { return it }
                }
                return null
            }
            assertTrue((checkNotNull(findTitle(root)).parent as View).performClick())
            assertTrue(menu.holdsChrome(web))
            assertTrue(GlassSystem.isDarkPage())
            waitMs(2_500L)
            assertNull(menu.previewCoverAlpha)
            // Without a clear sample band, the canvas is the only fresh tone.
            assertTrue(GlassSystem.isDarkPage())
            GlassSystem.setPageBackground(Color.WHITE, animate = false)
            assertFalse("outgoing dark sample masked the light destination", GlassSystem.isDarkPage())
        } finally {
            menu.destroy()
        }
    }

    @Test fun warmRevealLetsLateDarkCanvasReplaceOutgoingLightSample() {
        GlassSystem.setPageBackground(Color.WHITE, animate = false, resetPillSample = true)
        GlassSystem.setPillBackdropTone(false)
        onRevealPalette = { GlassSystem.revealMenuTabsPillPalette(null, root) }
        begin()
        callbacks.single()()
        web.viewTreeObserver.dispatchOnPreDraw()
        waitMs(300)
        assertFalse(GlassSystem.isDarkPage())
        GlassSystem.setPageBackground(null, animate = false)
        assertFalse(GlassSystem.isDarkPage())
        GlassSystem.setPageBackground(Color.BLACK, animate = false)
        assertTrue("outgoing light sample masked the dark destination", GlassSystem.isDarkPage())
    }

    @Test fun freshDestinationSampleKeepsPriorityEvenWhenItAgreesWithOutgoingTone() {
        GlassSystem.setPageBackground(Color.BLACK, animate = false, resetPillSample = true)
        GlassSystem.setPillBackdropTone(true)
        onRevealPalette = { GlassSystem.revealMenuTabsPillPalette(null, root) }
        begin()
        callbacks.single()()
        web.viewTreeObserver.dispatchOnPreDraw()
        waitMs(300)
        // A fresh sample at the bottom can legitimately disagree with the canvas.
        GlassSystem.setPillBackdropTone(true)
        GlassSystem.setPageBackground(Color.WHITE, animate = false)
        assertTrue(GlassSystem.isDarkPage())
    }

    @Test fun missingCanvasDoesNotDiscardOutgoingCanvasFallback() {
        GlassSystem.setPageBackground(Color.BLACK, animate = false, resetPillSample = true)
        onRevealPalette = { GlassSystem.revealMenuTabsPillPalette(null, root) }
        begin()
        callbacks.single()()
        web.viewTreeObserver.dispatchOnPreDraw()
        waitMs(300)
        GlassSystem.setPageBackground(null, animate = false)
        assertTrue(GlassSystem.isDarkPage())
        GlassSystem.setPillBackdropTone(false)
        assertFalse(GlassSystem.isDarkPage())
    }

    @Test fun navigationInvalidatesOldVisualCallbackBeforeNextDocumentCommits() {
        begin()
        val previous = callbacks.single()
        client.onPageStarted(web, tab.url, null)
        previous()
        web.viewTreeObserver.dispatchOnPreDraw()
        waitMs(100)
        assertTrue(revealed.isEmpty())
        assertTrue(preview.holdsChrome(web))
        assertEquals(1, callbacks.size)
        client.onPageCommitVisible(web, tab.url)
        waitMs(50)
        assertEquals(2, callbacks.size)
        callbacks.last()()
        web.viewTreeObserver.dispatchOnPreDraw()
        waitMs(300)
        assertEquals(listOf<WebView>(web), revealed)
        assertTrue(events().any { it.endsWith("visual_callback stale=true") })
    }

    @Test fun timeoutAndLateCallbackKeepOriginalId() {
        begin()
        waitMs(1199)
        assertEquals(2, root.childCount)
        assertEquals(1, callbacks.size)
        waitMs(1)
        begin()
        callbacks.first()()
        assertEquals(2, root.childCount)
        tabs.addNew()
        preview.syncOwner()
        val log = events()
        assertTrue(log.any { it.startsWith("run=1 ") && it.endsWith("thumbnail_removed reason=timeout") })
        assertTrue(log.any { it.startsWith("run=1 ") && it.endsWith("visual_callback stale=true") })
        assertTrue(log.last().startsWith("run=2 "))
        assertTrue(log.last().endsWith("thumbnail_removed reason=tab_changed"))
        assertEquals(1, root.childCount)
    }

    @Test fun tapDoesNotResetColdTimeoutOrRequestVisualState() {
        begin(ready = false)
        waitMs(1870)
        tapViewport()
        assertEquals(0, webTouches)
        waitMs(2499L - 1870L)
        assertEquals(2, root.childCount)
        waitMs(1)
        assertEquals(1, root.childCount)
        assertTrue(callbacks.isEmpty())
        assertEquals(listOf<WebView>(web), revealed)
        assertFalse(preview.holdsChrome(web))
        assertTrue(events().last().endsWith("thumbnail_removed reason=timeout"))
    }

    @Test fun deadlineWhenMainThreadIsLate() {
        web.alpha = 0.5f
        begin()
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(1300))
        main.idle()
        assertEquals(1, root.childCount)
        assertTrue(events().last(), events().last().endsWith("thumbnail_removed reason=deadline"))
    }

    @Test fun detachWhilePolling() {
        web.alpha = 0.5f
        begin()
        host.removeView(web)
        waitMs(50)
        assertEquals(1, root.childCount)
        assertTrue(events().last().endsWith("thumbnail_removed reason=detached"))
    }

    @Test fun callbackPredrawAndFade() {
        begin()
        callbacks.single()()
        web.viewTreeObserver.dispatchOnPreDraw()
        waitMs(300)
        val labels = events().map { it.split(" ")[3] }
        assertEquals(listOf("select", "thumbnail_added", "handoff", "visual_request",
            "visual_callback", "visual_predraw", "fade_start", "thumbnail_removed"), labels)
        assertTrue(events().last().endsWith("reason=fade_end"))
        assertEquals(1, root.childCount)
    }

    @Test fun tapWithoutRecorderStillBlocksUntilModeChange() {
        begin(ready = false, trace = null)
        waitMs(1870)
        tapViewport()
        assertEquals(0, webTouches)
        assertEquals(2, root.childCount)
        tabs.switchMode(true)
        preview.syncOwner()
        assertEquals(1, root.childCount)
        waitMs(700)
        assertTrue(callbacks.isEmpty())
        assertEquals(0, MenuTabsTrace.count)
        assertTrue(revealed.isEmpty())
    }

    @Test fun nullTraceHasNoOutput() {
        begin(trace = null)
        waitMs(1201)
        assertEquals(0, MenuTabsTrace.count)
        assertEquals(1, root.childCount)
    }
}
