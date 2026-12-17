package com.example.webedge

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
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
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class MenuTabsChromeTraceTest {
    private val controller = Robolectric.buildActivity(Activity::class.java).setup()
    private val activity = controller.get()
    private val root = FrameLayout(activity)
    private val pill = FrameLayout(activity)
    private val web = SummitWebView(activity)
    private val fade = TopFadeController(
        activity, { root }, { true }, { 24 }, { Color.WHITE },
        GlassSystem::isDarkPageCanvas, { null }
    )
    private var cover: Float? = 1f
    private var current: SummitWebView? = web
    private var probe: MenuTabsChromeTrace? = null

    @Before fun setup() {
        MenuTabsTrace.start()
        activity.setContentView(root)
        fade.create()
        root.addView(web, 64, 64)
        root.addView(fade.view, 64, 24)
        root.addView(pill, 64, 24)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
        // ShadowWebView does not set its frame through layout.
        web.right = 64
        web.bottom = 64
    }

    @After fun finish() {
        probe?.close()
        MenuTabsTrace.reset()
        GlassSystem.setPageBackground(null, animate = false, resetPillSample = true)
        GlassSystem.unbindForegroundRoot(root)
        controller.pause().stop().destroy()
    }

    private fun begin() {
        probe = MenuTabsChromeTrace(MenuTabsTrace.begin()!!, pill, fade.view, { cover }, { it === current })
        fade.onTraceUpdate = { probe?.snapshot("top_fade_update") }
        probe!!.attach(web)
    }

    private fun setPalette(color: Int) {
        GlassSystem.setPageBackground(color, animate = false, resetPillSample = true)
        fade.refreshPalette()
        web.viewTreeObserver.dispatchOnPreDraw()
    }

    @Test fun recordsLightToDarkAndDarkToLightWithIndependentLayerStates() {
        begin()
        setPalette(Color.WHITE)
        probe!!.sample("no_clear_band")
        GlassSystem.setPillBackdropTone(true)
        web.viewTreeObserver.dispatchOnPreDraw()
        setPalette(Color.BLACK)
        fade.view.alpha = 0.5f
        web.viewTreeObserver.dispatchOnPreDraw()
        setPalette(Color.WHITE)
        MenuTabsTrace.stop()
        val rows = MenuTabsTrace.report()!!.lines()
        val pillRows = rows.filter { "pill_material " in it }
        assertEquals(listOf(false, true, true, false), pillRows.map { "effectiveDark=true" in it })
        assertTrue(pillRows[1].contains("backdrop=dark canvas=light"))
        assertTrue(rows.any { "pill_backdrop state=no_clear_band" in it })
        val fadeRows = rows.filter { "top_fade " in it }
        // Only the pill reacted to the sample. Top Fade still followed the page canvas.
        assertEquals(listOf(false, true, true, false), fadeRows.map { "tone=dark" in it })
        assertTrue(fadeRows[2].contains("alphaStep=4"))
    }

    @Test fun recordsPaintAndVisibilityForEachBottomPill() {
        val target = BlurTarget(activity)
        fun addGlass(host: FrameLayout) {
            host.addView(GlassSystem.createBlurView(
                activity, target, GlassSystem.Preset.ADDRESS_BAR, 1f, false
            ), 64, 24)
        }
        fun button(icon: String) = FrameLayout(activity).apply {
            addGlass(this)
            addView(ImageView(activity).apply { setImageDrawable(PathIcon(icon, Color.BLACK)) })
            root.addView(this, 24, 24)
        }
        val back = button(Icons.ARROW_BACK)
        val menu = button(Icons.MORE_HORIZ)
        val address = TextView(activity).apply { setTextColor(Color.BLACK) }
        root.addView(target, 64, 64)
        addGlass(pill)
        pill.addView(address, 64, 24)
        begin()
        probe!!.observeBottomPills(back, address, menu)
        GlassSystem.setPageBackground(Color.WHITE, root, animate = false, resetPillSample = true)
        probe!!.snapshot("light")
        GlassSystem.setPageBackground(Color.BLACK, root, animate = false, resetPillSample = true)
        menu.alpha = 0.5f
        cover = null
        probe!!.snapshot("dark")
        probe!!.snapshot("duplicate")
        MenuTabsTrace.stop()
        val rows = MenuTabsTrace.report()!!.lines().filter { "bottom_glass " in it }
        assertEquals(2, rows.size)
        assertEquals(3, Regex("inkLumaStep=0").findAll(rows[0]).count())
        assertEquals(3, Regex("inkLumaStep=8").findAll(rows[1]).count())
        assertTrue(rows[0].contains("preview=covered glassSource=web_target"))
        assertTrue(rows[1].contains("preview=none glassSource=web_target"))
        assertTrue(rows[1].contains("menu[shown=true,hostAlphaStep=4,"))
    }

    @Test fun solidPillInkStaysReadableWhileThePageToneChanges() {
        val label = TextView(activity).apply { setTextColor(Color.BLACK) }
        val icon = PathIcon(Icons.TABS, Color.BLACK)
        pill.addView(label)
        pill.addView(ImageView(activity).apply { setImageDrawable(icon) })
        GlassSystem.setOpaqueToolbarTone(pill, false)
        GlassSystem.setPageBackground(Color.BLACK, root, animate = false, resetPillSample = true)
        assertEquals(Color.BLACK, label.currentTextColor)
        assertEquals(Color.BLACK, icon.menuTabsPaintColor)
        GlassSystem.setOpaqueToolbarTone(pill, true)
        GlassSystem.setPageBackground(Color.WHITE, root, animate = false, resetPillSample = true)
        assertEquals(Color.WHITE, label.currentTextColor)
        assertEquals(Color.WHITE, icon.menuTabsPaintColor)
        GlassSystem.setOpaqueToolbarTone(pill, null)
        assertEquals(Color.BLACK, label.currentTextColor)
        assertEquals(Color.BLACK, icon.menuTabsPaintColor)
    }

    @Test fun topFadeRetainsCurrentDrawableWhileCoveredAndAppliesReportedWhiteOnRelease() {
        fade.update()
        val old = fade.view.background
        assertTrue(old is GradientDrawable)
        var covered = true
        fade.holdsChrome = { covered }
        fade.recordColor(web, Color.WHITE)
        fade.solidTop = fade.recordedColor(web)
        fade.refreshPalette()
        assertSame(old, fade.view.background)
        covered = false
        fade.refreshPalette()
        assertEquals(Color.WHITE, (fade.view.background as ColorDrawable).color)
        fade.forgetColor(web)
        assertNull(fade.recordedColor(web))
    }

    @Test fun firstDrawLabelsDistinguishCoveredAndExposed() {
        begin()
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            web.draw(canvas)
            web.draw(canvas)
            cover = 0.5f
            web.draw(canvas)
            cover = null
            web.draw(canvas)
        } finally {
            bitmap.recycle()
        }
        MenuTabsTrace.stop()
        val report = MenuTabsTrace.report()!!
        assertEquals(1, report.lines().count { "webview_first_draw " in it && "preview=covered" in it })
        assertEquals(1, report.lines().count { "webview_first_exposed_draw " in it && "preview=fading" in it })
    }

    @Test fun staleDrawAfterSwitchOrStopDoesNotAppend() {
        begin()
        val oldDraw = web.menuTabsDrawObserver!!
        current = null
        val before = MenuTabsTrace.count
        oldDraw(web)
        assertEquals(before, MenuTabsTrace.count)
        web.viewTreeObserver.dispatchOnPreDraw()
        assertNull(web.menuTabsDrawObserver)
        current = web
        begin()
        val newDraw = web.menuTabsDrawObserver!!
        oldDraw(web)
        val after = MenuTabsTrace.count
        newDraw(web)
        assertEquals(after + 1, MenuTabsTrace.count)
        MenuTabsTrace.stop()
        MenuTabsTrace.start()
        newDraw(web)
        assertEquals(0, MenuTabsTrace.count)
    }

    @Test fun stopsObservingAfterBoundedWindow() {
        begin()
        assertNotNull(web.menuTabsDrawObserver)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))
        assertNull(web.menuTabsDrawObserver)
        assertTrue(MenuTabsTrace.recording)
    }
}
