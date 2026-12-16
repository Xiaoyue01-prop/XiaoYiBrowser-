package com.example.webedge

import android.app.Activity
import android.graphics.Bitmap
import android.os.Looper
import android.webkit.WebView
import android.widget.FrameLayout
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
    private val controller = Robolectric.buildActivity(Activity::class.java).setup()
    private val activity = controller.get()
    private val root = FrameLayout(activity)
    private val host = FrameLayout(activity)
    private val main = shadowOf(Looper.getMainLooper())
    private val tabs = TabManager()
    private val tab = tabs.addNew("https://secret.invalid/", "sensitive title")
    private val preview = TabDestinationPreview(root, tabs)
    private val callbacks = mutableListOf<() -> Unit>()
    private val web = object : WebView(activity) {
        override fun postVisualStateCallback(requestId: Long, callback: VisualStateCallback) {
            callbacks.add { callback.onComplete(requestId) }
        }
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

    @Test fun unloadedTimeoutDoesNotRequestVisualState() {
        begin(ready = false)
        waitMs(2499)
        assertEquals(2, root.childCount)
        waitMs(1)
        assertEquals(1, root.childCount)
        assertTrue(callbacks.isEmpty())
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

    @Test fun nullTraceHasNoOutput() {
        begin(trace = null)
        waitMs(1201)
        assertEquals(0, MenuTabsTrace.count)
        assertEquals(1, root.childCount)
    }
}
