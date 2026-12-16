package com.example.webedge

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver
import kotlin.math.roundToInt

/** Observes the existing traversal. Neither forces a draw nor waits on one. */
internal class MenuTabsChromeTrace(
    private val trace: MenuTabsTrace,
    private val pill: View,
    private val topFade: View,
    private val coverAlpha: () -> Float?,
    private val isCurrent: (SummitWebView) -> Boolean
) : ViewTreeObserver.OnPreDrawListener {
    private val main = Handler(Looper.getMainLooper())
    private val stop = Runnable {
        mark("chrome_observation_timeout")
        close()
    }
    private var observer: ViewTreeObserver? = null
    private var target: SummitWebView? = null
    private var closed = false
    private var firstDraw = true
    private var firstExposedDraw = true
    private var firstCommit = true
    private var firstExposedCommit = true
    private var commitCallback: Runnable? = null
    private var frame = 0
    private var previousPill: String? = null
    private var previousTop: String? = null
    private var previousTopColor: Int? = null
    private var previousSample: String? = null

    fun attach(web: SummitWebView) {
        if (closed || !trace.isActive || !isCurrent(web) || !web.isAttachedToWindow) {
            close()
            return
        }
        target = web
        observer = web.viewTreeObserver.also { it.addOnPreDrawListener(this) }
        web.menuTabsDrawObserver = ::onWebDraw
        trace.mark("chrome_observation_attached hardware=${web.isHardwareAccelerated}")
        main.postDelayed(stop, 4_000L)
    }

    private fun live(web: SummitWebView): Boolean =
        !closed && trace.isActive && target === web && web.isAttachedToWindow && isCurrent(web)

    private fun visible(web: SummitWebView) = web.isShown && web.width > 0 && web.height > 0 && web.alpha > 0f

    override fun onPreDraw(): Boolean {
        val web = target
        if (web == null || !live(web)) {
            close()
            return true
        }
        frame++
        snapshot("predraw")
        if (!visible(web) || !web.isHardwareAccelerated || commitCallback != null) return true
        val cover = coverAlpha()
        val exposed = cover == null || cover < 1f
        if (firstCommit || (exposed && firstExposedCommit)) {
            // Capture traversal state here. A later callback can run after the thumbnail
            // or active WebView changed. On pause, switch and expiry, close invalidates it.
            val submittedFrame = frame
            val observer = observer?.takeIf { it.isAlive } ?: return true
            val callback = Runnable {
                commitCallback = null
                if (live(web)) {
                    val event = if (firstCommit) "window_first_commit" else "window_first_exposed_commit"
                    trace.mark("$event predrawFrame=$submittedFrame preview=${coverState(cover)}")
                    firstCommit = false
                    if (exposed) firstExposedCommit = false
                }
            }
            commitCallback = callback
            observer.registerFrameCommitCallback(callback)
        }
        return true
    }

    private fun onWebDraw(web: SummitWebView) {
        if (!live(web) || !visible(web)) return
        val cover = coverAlpha()
        val exposed = cover == null || cover < 1f
        if (firstDraw || (exposed && firstExposedDraw)) {
            val event = if (firstDraw) "webview_first_draw" else "webview_first_exposed_draw"
            trace.mark("$event frame=$frame preview=${coverState(cover)} alphaStep=${step(web.alpha)}")
            firstDraw = false
            if (exposed) firstExposedDraw = false
        }
    }

    fun snapshot(source: String) {
        if (!canRecord()) return
        val pillState = "${GlassSystem.pillTraceState()} shown=${pill.isShown} alphaStep=${step(pill.alpha)}"
        if (pillState != previousPill) {
            trace.mark("pill_material source=$source frame=$frame $pillState")
            previousPill = pillState
        }
        val background = topFade.background
        val color = when (background) {
            is ColorDrawable -> background.color
            is GradientDrawable -> background.colors?.firstOrNull()
            else -> null
        }
        val shape = when (background) {
            is ColorDrawable -> "solid"
            is GradientDrawable -> "gradient"
            else -> "other"
        }
        val opacity = step(topFade.alpha * (background?.alpha ?: 0) / 255f)
        val paintAlpha = color?.let { step(Color.alpha(it) / 255f) } ?: 0
        val topState = "shape=$shape tone=${tone(color)} shown=${topFade.isShown} " +
            "alphaStep=$opacity paintAlphaStep=$paintAlpha"
        if (topState != previousTop || color != previousTopColor) {
            trace.mark("top_fade source=$source frame=$frame $topState")
            previousTop = topState
            previousTopColor = color
        }
    }

    fun sample(state: String) {
        if (!canRecord() || state == previousSample) return
        previousSample = state
        trace.mark("pill_backdrop state=$state")
    }

    fun mark(event: String) {
        if (canRecord()) trace.mark(event)
    }

    private fun canRecord(): Boolean = !closed && trace.isActive && (target?.let(::live) ?: true)

    fun close() {
        if (closed) return
        closed = true
        main.removeCallbacks(stop)
        val currentObserver = observer
        if (currentObserver?.isAlive == true) {
            currentObserver.removeOnPreDrawListener(this)
            commitCallback?.let { currentObserver.unregisterFrameCommitCallback(it) }
        }
        commitCallback = null
        observer = null
        target?.menuTabsDrawObserver = null
        target = null
    }

    private fun coverState(alpha: Float?) = when {
        alpha == null || alpha <= 0f -> "none"
        alpha >= 1f -> "covered"
        else -> "fading"
    }

    private fun step(alpha: Float) = (alpha * 8).roundToInt().coerceIn(0, 8)

    private fun tone(color: Int?): String = when {
        color == null -> "none"
        color == Color.WHITE -> "white"
        GlassSystem.isDarkPage(color) -> "dark"
        else -> "light"
    }
}
