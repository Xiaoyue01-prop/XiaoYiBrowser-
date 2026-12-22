package com.example.webedge

import android.app.Activity
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat

/**
 * Dải thanh trạng thái: tràn viền thì dùng lớp mờ (hoặc màu thanh menu của trang nếu có),
 * không tràn viền thì luôn là màu đặc theo mép trên của trang.
 */
class TopFadeController(
    private val activity: Activity,
    private val root: () -> View,
    private val isEdgeMode: () -> Boolean,
    private val insetTop: () -> Int,
    private val pageBackground: () -> Int,
    private val isNight: () -> Boolean,
    private val pageToneForTab: (TabManager.Tab?) -> Int?
) {
    private class TopState(val color: Int?)

    /** Màu thanh menu cố định mà từng WebView đã báo về (kể cả báo "không có"). */
    private val reported = java.util.WeakHashMap<WebView, TopState>()

    private var swipeHidden = false
    internal var onTraceUpdate: (() -> Unit)? = null
    internal var holdsChrome: () -> Boolean = { false }
    // The underlying WebView may still update its top edge while MenuTabs owns the window.
    internal var statusBarLightOverride: () -> Boolean? = { null }

    private fun applyStatusBarLight(light: Boolean) {
        WindowCompat.getInsetsController(activity.window, root()).isAppearanceLightStatusBars =
            statusBarLightOverride() ?: light
    }

    lateinit var view: View
        private set
    lateinit var fadeDrawable: GradientDrawable
        private set

    /** Màu thanh menu cố định của trang đang xem; null = dùng lớp mờ mặc định. */
    var solidTop: Int? = null

    /** Lớp mờ dần dưới thanh trạng thái, theo tông của trang chứ không theo theme hệ thống. */
    fun create() {
        val pageIsDark = isNight()
        fadeDrawable = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Theme.fadeStart(pageIsDark), Theme.fadeEnd(pageIsDark))
        )
        view = View(activity)
        view.background = fadeDrawable
    }

    fun refreshPalette() {
        if (!::fadeDrawable.isInitialized || holdsChrome()) return
        val dark = isNight()
        fadeDrawable.colors = intArrayOf(Theme.fadeStart(dark), Theme.fadeEnd(dark))
        if (::view.isInitialized) update()
    }

    fun update() {
        if (holdsChrome()) return
        val lp = view.layoutParams as FrameLayout.LayoutParams
        val c = solidTop
        val lightBar: Boolean
        if (isEdgeMode() && c == null) {
            view.background = fadeDrawable
            lp.height = insetTop() + dp(16)
            lightBar = !isNight()
        } else {
            val col = c ?: pageBackground()
            view.setBackgroundColor(col)
            lp.height = insetTop()
            lightBar = ColorUtils.calculateLuminance(col) > 0.5
        }
        view.requestLayout()
        if (!swipeHidden) {
            applyStatusBarLight(lightBar)
        }
        if (MenuTabsTrace.ENABLED) onTraceUpdate?.invoke()
    }

    fun recordColor(owner: WebView, color: Int?) {
        reported[owner] = TopState(color)
    }

    fun forgetColor(owner: WebView) {
        reported.remove(owner)
    }

    /** Màu đã báo của WebView; null nếu chưa báo hoặc trang không có thanh menu cố định. */
    fun recordedColor(view: WebView): Int? = reported[view]?.color

    /** Dải thanh trạng thái dùng cho cử chỉ vuốt viên thuốc đổi tab. */
    val swipeStrip: TabSwipeStatusStrip = object : TabSwipeStatusStrip {
        override val enabled: Boolean get() = isEdgeMode()
        override val solidPx: Int get() = insetTop()
        override val fadePx: Int get() = insetTop() + dp(16)

        override fun colorFor(tab: TabManager.Tab?, current: Boolean): Int? {
            if (current) return solidTop
            if (tab == null) return null
            val wv = tab.webView
            val state = if (wv != null) reported[wv] else null
            if (state != null) return state.color
            // Chưa có báo cáo: lấy màu điểm giữa mép trên của ảnh chụp tab đó.
            return thumbnailTopColor(tab) ?: pageToneForTab(tab)
        }

        override fun isDarkPage(tab: TabManager.Tab?, current: Boolean): Boolean {
            if (current) return isNight()
            val tone = pageToneForTab(tab) ?: thumbnailTopColor(tab)
            return GlassSystem.isDarkPage(tone)
        }

        // Each moving card owns its own gradient. Cloning the current gradient gives
        // the neighbour the wrong tone until activateTab() reports its canvas colour.
        override fun newFade(dark: Boolean): Drawable = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Theme.fadeStart(dark), Theme.fadeEnd(dark))
        )

        override fun isLightBar(color: Int?, dark: Boolean): Boolean =
            if (color == null) !dark else ColorUtils.calculateLuminance(color) > 0.5

        override fun setLightBar(light: Boolean) {
            applyStatusBarLight(light)
        }

        override fun setHidden(hidden: Boolean) {
            swipeHidden = hidden
            view.alpha = 1f
            view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
            if (!hidden) update()
        }

        override fun setRevealProgress(progress: Float) {
            // The existing reveal spring owns the handoff; no extra timer/animator.
            if (swipeHidden) {
                swipeHidden = false
                view.alpha = 0f
                view.visibility = View.VISIBLE
                update()
            }
            view.alpha = progress.coerceIn(0f, 1f)
        }
    }

    private fun thumbnailTopColor(tab: TabManager.Tab?): Int? {
        val bmp = tab?.thumbnail?.takeUnless { it.isRecycled } ?: return null
        return runCatching { bmp.getPixel(bmp.width / 2, minOf(1, bmp.height - 1)) }.getOrNull()
    }

    /** Tô dải thanh trạng thái theo màu thanh menu của trang; null = dùng lớp mờ mặc định. */
    fun applyColor(c: Int?) {
        if (c == solidTop) return
        solidTop = c
        update()
    }
}
