package com.example.webedge

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.TrialWebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import eightbitlab.com.blurview.BlurTarget
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.lang.reflect.Proxy
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE, shadows = [DelayedPillPixelCopy::class])
class MenuTabsHandoffTest {
    private val activityController = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = activityController.get()
    private val main = shadowOf(Looper.getMainLooper())
    private val root = FrameLayout(activity)
    private val pageHost = BlurTarget(activity)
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
    private var orb: OrbMenuController? = null
    private var toolbar: ToolbarController? = null
    private var animationScale: Float? = 0f
    private var glassFrameCallback: Choreographer.FrameCallback? = null
    private var glassFrameNanos = 0L
    private val tabGlassFade = TabGlassFade(
        animationScale = { animationScale ?: ValueAnimator.getDurationScale() },
        postFrameCallback = {
            check(glassFrameCallback == null)
            glassFrameCallback = it
        },
        removeFrameCallback = { if (glassFrameCallback === it) glassFrameCallback = null }
    )
    private var darkTheme = false
    private val orbSampleStates = mutableListOf<String>()
    private val lifecycle = TabWebViewLifecycleController(
        createWebView = { Page().also(created::add) }, configureWebView = { _, _ -> }
    )
    private val handoff = TabPagePresentation(
        Handler(Looper.getMainLooper()), { it === active && tabs.getActive()?.webView === it },
        { menu.isShowing }, { value, retry ->
            state = value
            surface.show(value, darkTheme, retry)
        }, presented::add, { web ->
            eligible.add(web)
            orb?.onTabFrameExposed(web)
        },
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
            onCreateTab = {}, shortUrl = { it },
            onOverlayOpened = { orb?.setTemporarilyHidden(true) },
            onOverlayClosed = {
                orb?.setTemporarilyHidden(false)
                root.post { handoff.overlayClosed() }
            }
        )
        MenuTabsTrace.start()
        main.idleFor(Duration.ofMillis(32))
    }

    @After fun cleanup() {
        handoff.cancel()
        orb?.destroy()
        orb = null
        toolbar?.setTabGlassFallback(null)
        toolbar?.dispose()
        val requests = DelayedPillPixelCopy.requests
        while (requests.isNotEmpty()) requests.removeFirst()(Color.WHITE)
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
        orb?.beginTabBackdrop(web, darkTheme)
        toolbar?.setTabGlassFallback(darkTheme)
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
            val event = MotionEvent.obtain(now, now, action, 120f, 120f, 0)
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

    private fun installOrb(): FrameLayout {
        val anchor = View(activity)
        root.addView(anchor, FrameLayout.LayoutParams(46, 46).apply {
            leftMargin = 26
            topMargin = 180
        })
        orb = OrbMenuController(root, pageHost, 1f, false, 46, {}, {}, {}, { _, _ -> }, {}, LiveRailCover {},
            tabGlassFade = tabGlassFade).also {
            it.alignWith(anchor)
            it.bindTabBackdrop(activity.window, { owner ->
                owner.takeIf { it === active && handoff.canSample(it) && !menu.isShowing }
            }, orbSampleStates::add)
        }
        activityController.windowFocusChanged(true)
        // Robolectric's window session has no system app-visibility callback.
        val viewRoot = ReflectionHelpers.callInstanceMethod<Any>(root, "getViewRootImpl")
        ReflectionHelpers.callInstanceMethod<Void>(viewRoot, "dispatchAppVisibility",
            ClassParameter.from(Boolean::class.javaPrimitiveType!!, true))
        main.idleFor(Duration.ofMillis(32))
        return descendants(root).filterIsInstance<FrameLayout>().single {
            it.contentDescription == "Mở điều hướng nhanh"
        }
    }

    private fun assertOrbSolid(button: FrameLayout, dark: Boolean) {
        assertEquals(View.INVISIBLE, button.getChildAt(0).visibility)
        val expected = GlassSystem.pageSurfaceColor(if (dark) Color.BLACK else Color.WHITE)
        assertEquals(expected, (button.background as? GradientDrawable)?.color?.defaultColor)
        assertEquals(dark, GlassTonePalette.brightness(orbInk(button)) > 0.5f)
    }

    private fun orbInk(button: FrameLayout): Int =
        ((button.getChildAt(1) as ImageView).drawable as OrbGlyphDrawable).menuTabsPaintColor

    private fun nextOrbCopy(button: FrameLayout): DelayedPillPixelCopy.Companion.Request {
        root.viewTreeObserver.dispatchOnDraw()
        main.idleFor(Duration.ofMillis(150))
        val requests = DelayedPillPixelCopy.requests
        val web = active!!
        val info = "samples=$orbSampleStates orb(shown=${button.isShown}, focus=${button.hasWindowFocus()}, " +
            "window=${button.windowVisibility}, alpha=${button.alpha}, bounds=${button.width}x${button.height}) " +
            "web(shown=${web.isShown}, alpha=${web.alpha}, eligible=${handoff.canSample(web)}) menu=${menu.isShowing}"
        assertEquals(info, 1, requests.size)
        return requests.removeFirst().also { request ->
            val location = IntArray(2)
            button.getLocationInWindow(location)
            assertTrue(request.rect.left >= location[0] && request.rect.right <= location[0] + button.width)
            assertTrue(request.rect.bottom <= location[1] || request.rect.top >= location[1] + button.height)
        }
    }

    private fun confirmOrb(button: FrameLayout, dark: Boolean) {
        val source = if (dark) Color.BLACK else Color.WHITE
        nextOrbCopy(button)(source)
        assertOrbSolid(button, darkTheme)
        nextOrbCopy(button)(source)
        assertEquals(View.VISIBLE, button.getChildAt(0).visibility)
        assertNull(button.background)
        assertEquals(dark, GlassTonePalette.brightness(orbInk(button)) > 0.5f)
    }

    @Test fun coldActiveRestoreKeepsOrbGlassOutOfTheUnreadyWindow() {
        val button = installOrb()
        restart()
        assertFalse(handoff.canSample(active!!))
        assertOrbSolid(button, dark = false)
        root.viewTreeObserver.dispatchOnDraw()
        main.idleFor(Duration.ofMillis(150))
        assertTrue(DelayedPillPixelCopy.requests.isEmpty())
        finishCold(active!!, tabs.getActive()?.readingPosition)
        assertOrbSolid(button, dark = false)
        nextOrbCopy(button)(Color.WHITE, PixelCopy.ERROR_SOURCE_NO_DATA)
        assertOrbSolid(button, dark = false)
        main.idleFor(Duration.ofSeconds(1))
        confirmOrb(button, dark = false)
    }

    @Test fun coldMenuCardKeepsOrbGlassOutOfTheUnreadyWindow() {
        val button = installOrb()
        val restored = restart()
        finishCold(active!!, restored.first().readingPosition)
        confirmOrb(button, dark = false)
        val oldCopy = nextOrbCopy(button)
        darkTheme = true
        openCard(restored[1], dark = true)
        assertFalse(handoff.canSample(active!!))
        assertOrbSolid(button, dark = true)
        finishCold(active!!, restored[1].readingPosition)
        oldCopy(Color.WHITE)
        assertEquals("sample_old_generation", orbSampleStates.last())
        assertOrbSolid(button, dark = true)
        main.idleFor(Duration.ofMillis(400)) // Allow the ordinary orb reattach animation to finish.
        confirmOrb(button, dark = true)
    }

    @Test fun fourRestoredTabsLoadOnDemandThenSwitchImmediatelyWhenWarm() {
        val button = installOrb()
        val restored = restart()
        assertEquals(1, created.size)
        finishCold(active!!, restored.first().readingPosition)
        confirmOrb(button, dark = false)
        for (i in 1..3) {
            openCard(restored[i], dark = i % 2 == 1)
            assertEquals(i + 1, created.size)
            assertOrbSolid(button, dark = false)
            finishCold(active!!, restored[i].readingPosition)
            main.idleFor(Duration.ofMillis(400))
            confirmOrb(button, dark = i % 2 == 1)
        }
        restored.reversed().drop(1).forEachIndexed { i, tab ->
            openCard(tab, dark = i % 2 == 0)
            val web = active!!
            assertEquals(TabPagePresentation.Surface.NONE, state)
            assertSame(web, presented.last())
            assertTrue(web.visual.isEmpty())
            assertEquals(1, web.loads.size)
            assertOrbSolid(button, dark = false)
            frames.removeFirst().invoke()
            main.idleFor(Duration.ofMillis(400))
            val dark = restored.indexOf(tab) % 2 == 1
            confirmOrb(button, dark)
            val glass = button.getChildAt(0) as LiquidGlassBlurView
            val ownTint = glass.menuTabsOverlayColor
            GlassSystem.setPillBackdropTone(!dark, animate = false)
            assertEquals(ownTint, glass.menuTabsOverlayColor)
            assertEquals(dark, GlassTonePalette.brightness(orbInk(button)) > 0.5f)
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

    private fun retryButton(): Button = descendants(surface).filterIsInstance<Button>().single()

    @Test fun slowRestoreAndColdCardKeepThemedSurfaceAndRevealWithoutRetry() {
        val restored = restart()
        for (i in 0..1) {
            darkTheme = i == 1
            if (i > 0) openCard(restored[i], dark = true)
            val web = active!!
            // A main document can report an incomplete DOM well beyond the old deadline.
            commit(web, domReady = false)
            main.idleFor(Duration.ofMillis(6_000))
            assertEquals(TabPagePresentation.Surface.LOADING, state)
            assertFalse(retryButton().isShown)
            val tone = if (darkTheme) Color.BLACK else Color.WHITE
            assertEquals(GlassSystem.pageSurfaceColor(tone), (surface.background as ColorDrawable).color)
            web.dom.removeFirst().onReceiveValue("true")
            web.visual.removeFirst().invoke()
            frames.removeFirst().invoke()
            if (state != TabPagePresentation.Surface.NONE) frames.removeFirst().invoke()
            assertEquals(TabPagePresentation.Surface.NONE, state)
            assertFalse(handoff.canSample(web))
            tapPage()
            assertEquals(2, web.touches)
            frames.removeFirst().invoke()
            assertTrue(handoff.canSample(web))
        }
    }

    @Test fun onlyRealMainFrameErrorOffersRetry() {
        val restored = restart()
        openCard(restored[1], dark = true)
        val web = active!!
        val host = Proxy.newProxyInstance(BrowserWebViewHost::class.java.classLoader,
            arrayOf(BrowserWebViewHost::class.java)) { _, method, args ->
            when (method.name) {
                "isMounted" -> args!!.single() === active
                "isDestroyed" -> false
                "onActiveMainFrameError" -> handoff.failed(args!!.single() as WebView)
                else -> error(method.name)
            }
        } as BrowserWebViewHost
        val navigation = Proxy.newProxyInstance(BrowserNavigationHost::class.java.classLoader,
            arrayOf(BrowserNavigationHost::class.java)) { _, method, _ -> error(method.name) } as BrowserNavigationHost
        val client = BrowserWebViewClient(host, navigation)
        fun error(mainFrame: Boolean, description: String) {
            client.onReceivedError(web, object : WebResourceRequest {
                override fun getUrl() = Uri.parse(if (mainFrame) web.url else "https://example.invalid/image.png")
                override fun isForMainFrame() = mainFrame
                override fun isRedirect() = false
                override fun hasGesture() = false
                override fun getMethod() = "GET"
                override fun getRequestHeaders() = emptyMap<String, String>()
            }, TrialWebResourceError(WebViewClient.ERROR_HOST_LOOKUP, description))
        }
        error(mainFrame = false, "ERR_NAME_NOT_RESOLVED")
        error(mainFrame = true, "ERR_ABORTED")
        assertEquals(TabPagePresentation.Surface.LOADING, state)
        assertFalse(retryButton().isShown)
        error(mainFrame = true, "ERR_NAME_NOT_RESOLVED")
        main.idle()
        assertEquals(TabPagePresentation.Surface.FAILED, state)
        assertTrue(retryButton().isShown)
        assertTrue(retryButton().performClick())
        assertEquals(2, web.loads.size)
        assertFalse(retryButton().isShown)
        finishCold(web, restored[1].readingPosition)
    }

    private fun installToolbar(): ToolbarController {
        val bottomFade = View(activity)
        val host = Proxy.newProxyInstance(ToolbarHost::class.java.classLoader, arrayOf(ToolbarHost::class.java)) { _, method, _ ->
            when (method.name) {
                "getBlurTarget" -> pageHost
                "getDensity" -> 1f
                "getForeground" -> Color.rgb(28, 28, 32)
                "getCurrentUrl" -> active?.url.orEmpty()
                "getRootView" -> root
                "getBottomFade" -> bottomFade
                "getImeBottom" -> 0
                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Void.TYPE -> null
                    else -> error(method.name)
                }
            }
        } as ToolbarHost
        root.isFocusableInTouchMode = true
        root.requestFocus()
        return ToolbarController(activity, host, 46, Color.BLUE, tabGlassFade).also {
            toolbar = it
            it.createToolbar()
            it.addGlassLayer(it.backBtn, GlassSystem.Preset.TOOLBAR_BUTTON)
            it.addGlassLayer(it.menuBtn, GlassSystem.Preset.ORB_BUTTON)
            it.addGlassLayer(it.urlPillFrame, GlassSystem.Preset.ADDRESS_BAR)
            root.addView(it.bar, FrameLayout.LayoutParams(-1, 46, Gravity.BOTTOM))
            main.idleFor(Duration.ofMillis(32))
        }
    }

    private fun cover(control: FrameLayout): GradientDrawable? {
        val overlay = control.getChildAt(0).overlay
        val overlayView = ReflectionHelpers.getField<Any>(overlay, "mOverlayViewGroup")
        return ReflectionHelpers.getField<List<GradientDrawable>?>(overlayView, "mDrawables")?.singleOrNull()
    }

    private fun confirmGlassAndPill(orbButton: FrameLayout, toolbar: ToolbarController, dark: Boolean) {
        val source = if (dark) Color.BLACK else Color.WHITE
        nextOrbCopy(orbButton)(source)
        nextOrbCopy(orbButton)(source)
        GlassSystem.setPillBackdropTone(dark, animate = false)
        toolbar.revealTabGlass(dark)
    }

    private fun glassFrameAfter(ms: Long) {
        val callback = checkNotNull(glassFrameCallback)
        glassFrameCallback = null
        glassFrameNanos += ms * 1_000_000L
        callback.doFrame(glassFrameNanos)
    }

    @Test fun readyOrbAndPillsFadeTogetherAndRapidSwitchCutsOffTheOldFade() {
        animationScale = 1f
        val button = installOrb()
        val toolbar = installToolbar()
        toolbar.urlBar.setText("example.invalid")
        val controls = listOf(button, toolbar.backBtn, toolbar.urlPillFrame, toolbar.menuBtn)
        val restored = restart()
        finishCold(active!!, restored.first().readingPosition)
        confirmGlassAndPill(button, toolbar, dark = true)
        val originalSizes = controls.map { it.width to it.height }
        assertTrue(controls.all { it.getChildAt(0).visibility == View.VISIBLE && cover(it)?.alpha == 255 })
        assertTrue(GlassTonePalette.brightness(orbInk(button)) < 0.2f)
        assertTrue(GlassTonePalette.brightness(toolbar.urlBar.currentTextColor) < 0.2f)
        glassFrameAfter(0L)
        glassFrameAfter(160L)
        val partial = controls.map { cover(it)?.alpha }
        assertEquals(partial.toString(), 1, partial.distinct().size)
        assertTrue(partial.toString(), (partial.first() ?: 0) in 1..254)
        assertTrue(GlassTonePalette.brightness(orbInk(button)) > 0.8f)
        assertTrue(GlassTonePalette.brightness(toolbar.urlBar.currentTextColor) > 0.8f)
        assertEquals(originalSizes, controls.map { it.width to it.height })

        // A new selection must replace the old opacity and cancel its pending completion.
        darkTheme = true
        openCard(restored[1], dark = true)
        assertTrue(controls.all { cover(it) == null && it.getChildAt(0).visibility == View.INVISIBLE })
        assertNull(glassFrameCallback)
        main.idleFor(Duration.ofMillis(400))
        assertTrue(controls.all { it.getChildAt(0).visibility == View.INVISIBLE })
        finishCold(active!!, restored[1].readingPosition)
        confirmGlassAndPill(button, toolbar, dark = false)
        assertTrue(GlassTonePalette.brightness(orbInk(button)) > 0.8f)
        glassFrameAfter(0L)
        glassFrameAfter(230L)
        assertTrue(controls.all { cover(it) == null && it.getChildAt(0).visibility == View.VISIBLE })
        assertTrue(GlassTonePalette.brightness(orbInk(button)) < 0.2f)
        assertTrue(GlassTonePalette.brightness(toolbar.urlBar.currentTextColor) < 0.2f)

        openCard(restored[0], dark = false)
        assertEquals(TabPagePresentation.Surface.NONE, state)
        assertEquals(1, active!!.loads.size)
        frames.removeFirst().invoke()
        main.idleFor(Duration.ofMillis(400))
        confirmGlassAndPill(button, toolbar, dark = true)
        assertTrue(controls.all { it.getChildAt(0).visibility == View.VISIBLE && cover(it)?.alpha == 255 })
        glassFrameAfter(0L)
        glassFrameAfter(110L)
        assertTrue(controls.all { (cover(it)?.alpha ?: 0) in 1..254 })
        glassFrameAfter(120L)
        assertTrue(controls.all { cover(it) == null })
    }

    @Test fun systemAnimationScaleZeroInstallsReadyGlassImmediately() {
        val previousScale = ValueAnimator.getDurationScale()
        fun setScale(scale: Float) = ReflectionHelpers.callStaticMethod<Void>(ValueAnimator::class.java,
            "setDurationScale", ClassParameter.from(Float::class.javaPrimitiveType!!, scale))
        try {
            setScale(0f)
            animationScale = null
            val button = installOrb()
            val toolbar = installToolbar()
            val restored = restart()
            finishCold(active!!, restored.first().readingPosition)
            confirmGlassAndPill(button, toolbar, dark = true)
            assertTrue(listOf(button, toolbar.backBtn, toolbar.urlPillFrame, toolbar.menuBtn).all {
                cover(it) == null && it.getChildAt(0).visibility == View.VISIBLE
            })
            assertTrue(GlassTonePalette.brightness(orbInk(button)) > 0.8f)
        } finally {
            setScale(previousScale)
        }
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
