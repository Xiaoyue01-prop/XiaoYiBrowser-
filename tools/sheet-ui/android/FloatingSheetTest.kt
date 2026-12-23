package com.example.webedge

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import eightbitlab.com.blurview.BlurView
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.util.WeakHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE, qualifiers = "w420dp-h880dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FloatingSheetTest {
    private val main = shadowOf(Looper.getMainLooper())
    private val insetsListeners = WeakHashMap<View, View.OnApplyWindowInsetsListener>()

    @After fun clearTone() {
        GlassSystem.overrideTone(null)
        GlassSystem.setPageBackground(null, animate = false)
    }

    @Test fun downloadsOpensAndClosesFromTheSideGapInBothPalettes() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val tools = BrowserToolsController(activity, Store.get(activity), { error("No page needed") },
                { emptyList() }, { "" }, CookieManager::getInstance, WebStorage::getInstance,
                { false }, 1f, GlassSystem::isDarkPage, Color.BLACK, Color.BLUE, {})
            for (tone in listOf(Color.WHITE, Color.BLACK)) {
                GlassSystem.setPageBackground(tone, animate = false)
                tools.showDownloads()
                val frame = latestFrame()
                layout(frame, 420, 880, insets(nav = 24, gestures = 28))
                assertEquals(10, frame.left)
                assertEquals(410, frame.right)
                assertEquals(880, frame.bottom)
                assertEquals(842, frame.contentBottom)
                assertOutline(frame, .48f)
                assertEquals(GlassSystem.pageSurfaceColor(tone),
                    (frame.surface.background as GradientDrawable).color!!.defaultColor)
                assertTrue(descendants(frame).filterIsInstance<TextView>().any { it.text.toString() == "Tải xuống" })
                val root = sheetRoot(frame)
                val down = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(down, down, action, 5f, (frame.bottom - 30).toFloat(), 0)
                    root.dispatchTouchEvent(event)
                    event.recycle()
                }
                main.idleFor(Duration.ofMillis(1100))
                assertFalse(ShadowDialog.getLatestDialog().isShowing)
            }
        }
    }

    @Test fun downloadHandleSettlesLowerBeforeAnotherPullCloses() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val tools = BrowserToolsController(activity, Store.get(activity), { error("No page needed") },
                { emptyList() }, { "" }, CookieManager::getInstance, WebStorage::getInstance,
                { false }, 1f, GlassSystem::isDarkPage, Color.BLACK, Color.BLUE, {})
            tools.showDownloads()
            val frame = latestFrame()
            val gestureInsets = insets(nav = 24, gestures = 28, tappable = 22, backGesture = 22)
            layout(frame, 420, 880, gestureInsets)
            val body = frame.surface.getChildAt(0)
            val openingTop = frame.surface.y
            assertTrue(openingTop > 420f)
            val title = descendants(frame).filterIsInstance<TextView>().single { it.text.toString() == "Tải xuống" }
            val handle = title.parent.parent as View
            val screenEdge = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, frame.width / 2f, frame.height - 1f, 0)
            assertFalse(frame.dispatchTouchEvent(screenEdge))
            screenEdge.recycle()
            drag(handle, 65f, fast = true) { assertContentAboveGestures(frame, body) }
            layout(frame, 420, 880, gestureInsets)
            assertTrue(ShadowDialog.getLatestDialog().isShowing)
            assertTrue(frame.surface.y - openingTop > 28)
            assertOutline(frame, .44f)
            assertContentAboveGestures(frame, body)
            assertEquals(880, frame.bottom)
            assertInWindow(ShadowDialog.getLatestDialog().window!!, frame, 420, 880)
            drag(handle, 155f)
            main.idleFor(Duration.ofMillis(1100))
            assertFalse(ShadowDialog.getLatestDialog().isShowing)

            tools.showDownloads()
            val openedAgain = latestFrame()
            layout(openedAgain, 420, 880, gestureInsets)
            assertOutline(openedAgain, .48f)
            assertTrue(descendants(openedAgain).single { it.contentDescription == "Đóng" }.performClick())
            main.idleFor(Duration.ofMillis(1100))
            assertFalse(ShadowDialog.getLatestDialog().isShowing)
        }
    }

    @Test
    @Config(qualifiers = "w420dp-h680dp-port-mdpi")
    fun linguaSenseModelListBlendsIntoTheSurfaceAndCanScrollToTheLastButton() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            GlassSystem.setPageBackground(Color.BLACK, animate = false)
            val owner = LinguaSenseSheetController(activity, 1f, GlassSystem::isDarkPage,
                Color.WHITE, Color.BLUE) { false }
            owner.showModels()
            val frame = latestFrame()
            val gestureInsets = insets(nav = 28, gestures = 28, tappable = 18, backGesture = 22)
            layout(frame, 420, 680, gestureInsets)
            val heading = descendants(frame).filterIsInstance<TextView>().single { it.text == "LinguaSense" }
            val scroll = descendants(frame).filterIsInstance<ScrollView>().single()
            val refresh = descendants(scroll).filterIsInstance<TextView>()
                .single { it.text == "Làm mới danh sách" }
            scroll.isSmoothScrollingEnabled = false
            assertOutline(frame, .48f)
            drag(heading.parent.parent as View, 65f)
            layout(frame, 420, 680, gestureInsets)
            assertOutline(frame, .44f)
            val body = frame.surface.getChildAt(0)
            assertContentAboveGestures(frame, body)
            assertInWindow(ShadowDialog.getLatestDialog().window!!, frame, 420, 680)

            // Put the last button across the same viewport boundary seen in the Honor photo.
            val button = Rect(0, 0, refresh.width, refresh.height)
            scroll.offsetDescendantRectToMyCoords(refresh, button)
            scroll.scrollTo(0, button.centerY() - scroll.height)
            assertTrue(scroll.canScrollVertically(1))
            val root = sheetRoot(frame)
            val pixels = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            // Sample the card gutter, away from button borders and lettering.
            val cardX = 32
            val safeEdge = frame.contentBottom
            val surface = GlassSystem.pageSurfaceColor(Color.BLACK)
            val card = SenseSheetStyle.cardColor(Color.BLACK)
            // A software bitmap has no RenderScript driver for the header control's
            // blur. The content, its clipping, and the fallback surface still draw.
            descendants(frame).filterIsInstance<BlurView>().forEach { it.setBlurEnabled(false) }
            val contentTarget = scroll.parent.parent as View
            contentTarget.isVerticalFadingEdgeEnabled = false
            root.draw(Canvas(pixels))
            assertEquals(card, pixels.getPixel(cardX, safeEdge - 2))
            assertEquals(surface, pixels.getPixel(cardX, safeEdge + 1))

            pixels.eraseColor(Color.TRANSPARENT)
            contentTarget.isVerticalFadingEdgeEnabled = true
            root.draw(Canvas(pixels))
            assertEquals(surface, pixels.getPixel(210, 678))
            assertEquals(surface, pixels.getPixel(cardX, safeEdge + 1))
            assertEquals(card, pixels.getPixel(cardX, safeEdge - 22))
            val transition = Color.red(pixels.getPixel(cardX, safeEdge - 9))
            assertTrue("Expected a blend between the card and the sheet, got $transition",
                transition in (Color.red(surface) + 1) until Color.red(card))
            pixels.recycle()

            scroll.fullScroll(View.FOCUS_DOWN)
            assertFalse(scroll.canScrollVertically(1))
            val visible = Rect()
            assertTrue(refresh.getGlobalVisibleRect(visible))
            // getGlobalVisibleRect rounds the translated top and bottom independently.
            assertEquals(refresh.height.toFloat(), visible.height().toFloat(), 1f)
            assertTrue(visible.bottom <= frame.contentBottom)
            owner.dismiss()
        }
    }

    @Test fun scrollAndSearchStayInsideTheFrameWhenTheKeyboardOpens() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val page = FrameLayout(activity)
            val scroll = ScrollView(activity).apply { isSmoothScrollingEnabled = false }
            val items = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            repeat(40) { index ->
                items.addView(TextView(activity).apply { text = "Row $index" },
                    LinearLayout.LayoutParams(-1, 52))
            }
            scroll.addView(items)
            page.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            val owner = BrowserBottomSheet(activity, 1f, { false }, Color.BLACK, Color.BLUE)
            owner.show("Tools", page)
            val frame = latestFrame()
            layout(frame, 420, 880, insets(nav = 48))
            assertOutline(frame, .48f)
            val openingTop = frame.surface.y
            assertTrue(scroll.canScrollVertically(1))
            drag(scroll, -140f)
            assertTrue(scroll.scrollY > 0)
            assertEquals(openingTop, frame.surface.y, 0f)
            scroll.fullScroll(View.FOCUS_DOWN)
            assertTrue(scroll.scrollY > 0)
            assertFalse(scroll.canScrollVertically(1))
            assertEquals(0, scroll.paddingBottom)

            owner.choosePage("Languages", listOf("Vietnamese", "English"), 0) {}
            main.idleFor(Duration.ofMillis(400))
            val search = descendants(frame).filterIsInstance<EditText>().single()
            assertTrue(search.requestFocus())
            layout(frame, 420, 880, insets(nav = 48, ime = 310))
            assertOutline(frame, 1f)
            assertEquals(560, frame.bottom)
            assertTrue(search.isFocused)
            val handle = (descendants(frame).single { it.contentDescription == "Quay lại" }.parent.parent) as View
            drag(handle, 75f)
            layout(frame, 420, 880, insets(nav = 48, ime = 310))
            assertOutline(frame, 1f)
            search.setText("English")
            assertTrue(descendants(frame).filterIsInstance<TextView>().any { it.text.toString() == "English" })
            layout(frame, 420, 880, insets(nav = 48))
            assertEquals(822, frame.bottom)
            assertOutline(frame, 1f)
            assertTrue(descendants(frame).any { it.contentDescription == "Quay lại" && it.performClick() })
            main.idleFor(Duration.ofMillis(400))
            assertTrue(descendants(frame).none { it is EditText })
            assertTrue(scroll.isShown)
            owner.dismiss(immediate = true)
        }
    }

    @Test
    @Config(qualifiers = "w800dp-h350dp-land-mdpi")
    fun landscapeCentersAcrossTheCutoutAndKeepsTheHigherDetents() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val owner = BrowserBottomSheet(activity, 1f, { false }, Color.BLACK, Color.BLUE)
            lateinit var chrome: BrowserBottomSheet.Chrome
            owner.show("Tools", FrameLayout(activity), onChromeReady = { chrome = it })
            val frame = latestFrame()
            val gestureInsets = insets(nav = 24, gestures = 24, side = 54)
            layout(frame, 800, 350, gestureInsets)
            assertEquals(64, frame.left)
            assertEquals(736, frame.right)
            assertEquals(350, frame.bottom)
            assertOutline(frame, .64f)
            val dragZone = chrome.header.parent as View
            drag(dragZone, 42f)
            layout(frame, 800, 350, gestureInsets)
            assertOutline(frame, .56f)
            assertContentAboveGestures(frame, chrome.sheet)
            drag(dragZone, -frame.surface.height * .24f)
            layout(frame, 800, 350, gestureInsets)
            assertOutline(frame, .8f)
            drag(dragZone, -frame.surface.height * .2f)
            layout(frame, 800, 350, gestureInsets)
            assertOutline(frame, 1f)
            drag(dragZone, 300f)
            main.idleFor(Duration.ofMillis(1100))
            assertFalse(owner.isShowing)
        }
    }

    @Test fun websitePopupUsesItsRealWindowOpenPathAndOpaqueSurface() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val opener = WebView(activity)
            val owner = PopupWindowController(activity, { opener }, { WebChromeClient() },
                { _, _, _ -> false }, {}, attachDownloads = { _, _, _ -> })
            val transport = opener.WebViewTransport()
            assertTrue(owner.create(Handler(Looper.getMainLooper()).obtainMessage(1, transport), opener, true))
            val popup = checkNotNull(transport.webView)
            val url = "https://example.org/"
            popup.webViewClient.onPageCommitVisible(popup, url)
            val frame = latestFrame()
            layout(frame, 420, 880, insets(nav = 24))
            assertOutline(frame, .48f)
            assertTrue(descendants(frame).any { it === popup })
            assertEquals(GlassSystem.pageSurfaceColor(Color.WHITE), (frame.surface.background as ColorDrawable).color)
            GlassSystem.setPageBackground(Color.BLACK, animate = false)
            assertEquals(GlassSystem.pageSurfaceColor(Color.BLACK), (frame.surface.background as ColorDrawable).color)
            assertTrue(owner.closeWindow(popup))
            main.idleFor(Duration.ofMillis(1100))
            assertFalse(owner.isShowing)
            opener.destroy()
        }
    }

    @Test fun externalLinkUsesItsActualIntentAndKeepsWebViewAndCloseAction() {
        val url = "https://example.org/article"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        Robolectric.buildActivity(OverlayBrowserActivity::class.java, intent).setup().use { controller ->
            val activity = controller.get()
            val frame = descendants(activity.window.decorView).filterIsInstance<FloatingSheetFrame>().single()
            layout(frame, 420, 880, insets(nav = 24))
            assertOutline(frame, .48f)
            val web = descendants(frame).filterIsInstance<WebView>().single()
            assertEquals(url, shadowOf(web).lastLoadedUrl)
            assertEquals(GlassSystem.pageSurfaceColor(Color.WHITE), (frame.surface.background as ColorDrawable).color)
            val close = descendants(frame).single { it.contentDescription == "Đóng" }
            assertTrue(close.performClick())
            main.idleFor(Duration.ofMillis(1100))
            assertTrue(activity.isFinishing)
        }
    }

    @Test fun pinnedOrganizerViewportScrollsAndBothActionsReceiveTouches() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val owner = BrowserBottomSheet(activity, 1f, GlassSystem::isDarkPage, Color.BLACK, Color.BLUE)
            val page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val scroll = ScrollView(activity)
            val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            repeat(40) { index ->
                body.addView(TextView(activity).apply { text = "Tab $index"; minHeight = 48 })
            }
            scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
            page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            var applied = 0
            var discarded = 0
            val footer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 8, 12, 12) }
            val actions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val discard = TextView(activity).apply {
                text = "Bỏ đề xuất"
                minHeight = 48
                gravity = android.view.Gravity.CENTER
                setOnClickListener { discarded++ }
            }
            actions.addView(discard, LinearLayout.LayoutParams(0, -1, 1f))
            val button = TextView(activity).apply {
                text = "Sắp xếp"
                minHeight = 48
                gravity = android.view.Gravity.CENTER
                setOnClickListener { applied++ }
            }
            actions.addView(button, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = 8 })
            footer.addView(actions, LinearLayout.LayoutParams(-1, -2))
            page.addView(footer, LinearLayout.LayoutParams(-1, -2))
            owner.show("Smart Organizer", page, pinnedFooter = footer)
            val frame = latestFrame()
            layout(frame, 420, 880, insets(nav = 24, gestures = 28))
            val root = sheetRoot(frame)
            fun relayout() {
                root.measure(View.MeasureSpec.makeMeasureSpec(420, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(880, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 420, 880)
            }
            fun assertViewport() {
                // Test real measured bounds, not only the translated footer's visual position.
                val surfacePos = IntArray(2)
                val footerPos = IntArray(2)
                frame.surface.getLocationOnScreen(surfacePos)
                footer.getLocationOnScreen(footerPos)
                val expected = frame.surface.height - frame.contentBottomInset -
                    frame.surface.translationY.coerceIn(0f, frame.slideLimit)
                assertEquals(surfacePos[1] + expected, (footerPos[1] + footer.height).toFloat(), 1f)
                assertEquals(0f, footer.translationY, 0f)
                assertEquals(footer.top, scroll.bottom)
                assertEquals(0, scroll.paddingBottom)
                assertTrue(scroll.height > 0)
            }
            relayout()
            assertTrue(frame.surface.translationY > 0f)
            assertViewport()
            fun swipeList() {
                scroll.scrollTo(0, 0)
                assertTrue("Compact detent must expose a real scroll range", scroll.canScrollVertically(1))
                val rootPos = IntArray(2)
                val scrollPos = IntArray(2)
                root.getLocationOnScreen(rootPos)
                scroll.getLocationOnScreen(scrollPos)
                val x = scrollPos[0] - rootPos[0] + scroll.width / 2f
                val y = scrollPos[1] - rootPos[1]
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, dt: Long, fraction: Float) {
                    val e = MotionEvent.obtain(down, down + dt, action, x, y + scroll.height * fraction, 0)
                    assertTrue(root.dispatchTouchEvent(e))
                    e.recycle()
                }
                send(MotionEvent.ACTION_DOWN, 0, .82f)
                send(MotionEvent.ACTION_MOVE, 120, .60f)
                send(MotionEvent.ACTION_MOVE, 240, .30f)
                send(MotionEvent.ACTION_UP, 420, .30f)
                assertTrue("A real swipe must move the list", scroll.scrollY > 0)
                // Reach the end; the entire last item must be above both buttons.
                scroll.scrollTo(0, body.height + scroll.paddingTop)
                assertFalse(scroll.canScrollVertically(1))
                val last = body.getChildAt(body.childCount - 1)
                val lastRect = Rect()
                val footerRect = Rect()
                assertTrue(last.getGlobalVisibleRect(lastRect))
                assertTrue(footer.getGlobalVisibleRect(footerRect))
                assertEquals(last.height.toFloat(), lastRect.height().toFloat(), 1f)
                assertTrue(lastRect.bottom <= footerRect.top)
            }
            swipeList()
            // A list short enough to fit the full sheet still needs to scroll at 48%.
            body.removeViews(8, body.childCount - 8)
            relayout()
            swipeList()
            fun tapButton(target: TextView) {
                val rootPos = IntArray(2)
                val buttonPos = IntArray(2)
                root.getLocationOnScreen(rootPos)
                target.getLocationOnScreen(buttonPos)
                val x = buttonPos[0] - rootPos[0] + target.width / 2f
                val y = buttonPos[1] - rootPos[1] + target.height / 2f
                val down = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(down, down, action, x, y, 0)
                    assertTrue(root.dispatchTouchEvent(event))
                    event.recycle()
                }
                main.idleFor(Duration.ofMillis(50))
            }
            assertEquals(2, actions.childCount)
            assertEquals(discard.height, button.height)
            tapButton(discard)
            tapButton(button)
            assertEquals(1, discarded)
            assertEquals(1, applied)
            AnimationSystem.cancel(frame.surface)
            for (translation in listOf(frame.slideLimit / 2f, 0f, frame.slideLimit + 40f)) {
                frame.surface.translationY = translation
                relayout()
                assertViewport()
                if (translation == 0f) assertFalse(scroll.canScrollVertically(1))
            }
            layout(frame, 420, 880, insets(nav = 24, gestures = 28, ime = 300))
            relayout()
            assertViewport()
            owner.dismiss(immediate = true)
        }
    }

    private fun latestFrame() = descendants(ShadowDialog.getLatestDialog().window!!.decorView)
        .filterIsInstance<FloatingSheetFrame>().single()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    private fun sheetRoot(frame: FloatingSheetFrame) = frame.parent.parent as View

    private fun layout(frame: FloatingSheetFrame, width: Int, height: Int, insets: WindowInsetsCompat) {
        val root = sheetRoot(frame)
        // Keep ViewRoot's asynchronous insets dispatch on the same synthetic configuration.
        val listener = insetsListeners.getOrPut(root) {
            val info = ReflectionHelpers.getField<Any>(root, "mListenerInfo")
            ReflectionHelpers.getField(info, "mOnApplyWindowInsetsListener")
        }
        root.setOnApplyWindowInsetsListener { view, _ -> listener.onApplyWindowInsets(view, insets.toWindowInsets()!!) }
        ViewCompat.dispatchApplyWindowInsets(root, insets)
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        main.idleFor(Duration.ofMillis(950))
    }

    private fun insets(
        nav: Int,
        gestures: Int = 0,
        side: Int = 0,
        ime: Int = 0,
        tappable: Int = if (gestures == 0) nav else 0,
        backGesture: Int = 0
    ) = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24, 0, 0))
        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, nav))
        .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(side, 0, 0, 0))
        .setInsets(WindowInsetsCompat.Type.mandatorySystemGestures(), Insets.of(0, 0, 0, gestures))
        .setInsets(WindowInsetsCompat.Type.tappableElement(), Insets.of(0, 0, 0, tappable))
        .setInsets(WindowInsetsCompat.Type.systemGestures(), Insets.of(backGesture, 0, backGesture, gestures))
        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, ime))
        .setVisible(WindowInsetsCompat.Type.ime(), ime > 0)
        .build()

    private fun assertOutline(frame: FloatingSheetFrame, fraction: Float) {
        val surface = frame.surface
        val outline = Outline()
        surface.outlineProvider.getOutline(surface, outline)
        val rect = Rect()
        assertTrue("Empty outline: height=${surface.height}, translation=${surface.translationY}, frame=${frame.height}",
            outline.getRect(rect))
        assertTrue(surface.clipToOutline)
        assertEquals(36f, outline.radius, 0f)
        assertEquals(0, rect.top)
        assertEquals(surface.width, rect.right)
        assertEquals(surface.height * fraction, rect.height().toFloat(), 2f)
        assertEquals(frame.bottom.toFloat(), surface.y + rect.bottom, 1f)
    }

    private fun assertContentAboveGestures(frame: FloatingSheetFrame, content: View) {
        val clip = checkNotNull(content.clipBounds)
        assertEquals(frame.contentBottom.toFloat(), frame.surface.y + clip.bottom, 1f)
    }

    private fun assertInWindow(window: Window, frame: FloatingSheetFrame, width: Int, height: Int) {
        val display = Rect(0, 0, width, height)
        val stateType = Class.forName("android.view.InsetsState")
        val state = stateType.getConstructor().newInstance()
        stateType.getMethod("setDisplayFrame", Rect::class.java).invoke(state, display)
        val sourceType = Class.forName("android.view.InsetsSource")
        val navigation = sourceType.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .newInstance(42, WindowInsets.Type.navigationBars())
        sourceType.getMethod("setFrame", Rect::class.java).invoke(navigation, Rect(0, height - 28, width, height))
        sourceType.getMethod("updateSideHint", Rect::class.java).invoke(navigation, display)
        sourceType.getMethod("setVisible", Boolean::class.javaPrimitiveType).invoke(navigation, true)
        stateType.getMethod("addSource", sourceType).invoke(state, navigation)

        fun platformFrame(attrs: WindowManager.LayoutParams): Rect {
            val layoutType = Class.forName("android.view.WindowLayout")
            val framesType = Class.forName("android.window.ClientWindowFrames")
            val frames = framesType.getConstructor().newInstance()
            val int = Int::class.javaPrimitiveType
            val method = layoutType.getMethod("computeFrames", WindowManager.LayoutParams::class.java, stateType,
                Rect::class.java, Rect::class.java, int, int, int, int, Float::class.javaPrimitiveType, framesType)
            // Fullscreen windowing mode on a simulated physical display.
            method.invoke(layoutType.getConstructor().newInstance(), attrs, state, display, display,
                1, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, frames)
            return framesType.getField("frame").get(frames) as Rect
        }

        val fitted = WindowManager.LayoutParams().apply {
            copyFrom(window.attributes)
            fitInsetsTypes = WindowInsets.Type.systemBars()
            fitInsetsSides = WindowInsets.Side.all()
        }
        assertEquals(height - 28, platformFrame(fitted).bottom)
        assertEquals(display, platformFrame(window.attributes))
        assertEquals(display.bottom, frame.bottom)
    }

    private fun drag(view: View, offset: Float, fast: Boolean = false, duringDrag: () -> Unit = {}) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, dt: Long, y: Float) {
            val event = MotionEvent.obtain(down, down + dt, action, view.width / 2f, y, 0)
            assertTrue(view.dispatchTouchEvent(event))
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, 0, 4f)
        send(MotionEvent.ACTION_MOVE, if (fast) 20 else 160, 4f + offset)
        duringDrag()
        if (fast) {
            send(MotionEvent.ACTION_UP, 25, 4f + offset)
        } else {
            send(MotionEvent.ACTION_MOVE, 400, 4f + offset)
            send(MotionEvent.ACTION_MOVE, 440, 4f + offset)
            send(MotionEvent.ACTION_UP, 460, 4f + offset)
        }
    }
}
