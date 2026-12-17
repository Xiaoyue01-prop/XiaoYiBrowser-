package com.example.webedge

import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Choreographer
import android.view.View
import kotlin.math.roundToInt

/** One frame clock for the orb and the toolbar. Each cover joins as soon as its own glass is ready. */
internal class TabGlassFade(
    private val animationScale: () -> Float = ValueAnimator::getDurationScale,
    private val postFrameCallback: (Choreographer.FrameCallback) -> Unit = { Choreographer.getInstance().postFrameCallback(it) },
    private val removeFrameCallback: (Choreographer.FrameCallback) -> Unit = { Choreographer.getInstance().removeFrameCallback(it) }
) : Choreographer.FrameCallback {
    private class Fade(val render: (Float) -> Unit, var startNanos: Long = -1)
    private val running = mutableMapOf<TabGlassCover, Fade>()
    private var posted = false

    fun start(cover: TabGlassCover, render: (Float) -> Unit) {
        if (animationScale() <= 0f) {
            render(1f)
        } else {
            running[cover] = Fade(render)
            postFrame()
        }
    }

    fun cancel(cover: TabGlassCover) {
        running.remove(cover)
        if (running.isEmpty() && posted) {
            removeFrameCallback(this)
            posted = false
        }
    }

    private fun postFrame() {
        if (posted || running.isEmpty()) return
        posted = true
        postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        posted = false
        val duration = 220_000_000f * animationScale()
        for ((cover, fade) in running.toList()) {
            if (running[cover] !== fade) continue
            if (fade.startNanos < 0) fade.startNanos = frameTimeNanos
            val progress = if (duration <= 0f) 1f else ((frameTimeNanos - fade.startNanos) / duration).coerceIn(0f, 1f)
            if (progress == 1f) running.remove(cover)
            fade.render(progress)
        }
        postFrame()
    }
}

/** Draws the temporary fill over the glass and below its existing foreground siblings. */
internal class TabGlassCover(
    private val clock: TabGlassFade,
    private val host: View,
    private val glass: View,
    private val radius: Float
) {
    private var heldTone: Boolean? = null
    private var originalBackground: Drawable? = null
    private var originalGlassVisibility = View.VISIBLE
    private var overlay: GradientDrawable? = null
    private val layout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> resizeOverlay() }

    private fun surface(dark: Boolean): Int = GlassSystem.pageSurfaceColor(if (dark) Color.BLACK else Color.WHITE)

    fun hold(dark: Boolean) {
        clear()
        heldTone = dark
        originalBackground = host.background
        originalGlassVisibility = glass.visibility
        host.background = roundedDrawable(radius, surface(dark))
        glass.visibility = View.INVISIBLE
        GlassSystem.setOpaqueToolbarTone(host, dark)
    }

    /** Glass is configured by the owner before calling this method. */
    fun reveal(dark: Boolean, keepTone: Boolean = false) {
        val from = heldTone
        if (from == null || overlay != null) {
            clear(if (keepTone) dark else null)
            return
        }
        if (!host.isShown || !host.isAttachedToWindow || originalGlassVisibility != View.VISIBLE) {
            clear(if (keepTone) dark else null)
            return
        }
        val fill = roundedDrawable(radius, surface(from))
        overlay = fill
        resizeOverlay()
        glass.addOnLayoutChangeListener(layout)
        glass.overlay.add(fill)
        restoreBackground()

        var ink = from
        val tonePortion = if (from == dark) 0f else 0.45f
        clock.start(this) { progress ->
            if (progress == 1f || !host.isAttachedToWindow) {
                clear(if (keepTone) dark else null)
            } else if (progress < tonePortion) {
                // Keep the fill opaque while changing polarity. Each side of the ink
                // switch uses a neutral gray with contrast for that side's glyphs.
                val phase = progress / tonePortion
                val second = phase >= 0.5f
                val nextInk = if (second) dark else from
                val gray = if (nextInk) 0xff707072.toInt() else 0xff878789.toInt()
                val color = if (second) GlassTonePalette.blend(gray, surface(dark), ease(phase * 2f - 1f))
                else GlassTonePalette.blend(surface(from), gray, ease(phase * 2f))
                fill.setColor(color)
                if (ink != nextInk) {
                    ink = nextInk
                    GlassSystem.setOpaqueToolbarTone(host, ink)
                }
            } else {
                if (ink != dark) {
                    ink = dark
                    GlassSystem.setOpaqueToolbarTone(host, dark)
                }
                fill.setColor(surface(dark))
                val phase = (progress - tonePortion) / (1f - tonePortion)
                fill.alpha = ((1f - ease(phase)) * 255f).roundToInt()
            }
            glass.invalidate()
        }
    }

    fun clear(keepTone: Boolean? = null) {
        clock.cancel(this)
        val fill = overlay
        if (heldTone != null && fill == null) restoreBackground()
        if (fill != null) {
            glass.removeOnLayoutChangeListener(layout)
            glass.overlay.remove(fill)
            glass.invalidate()
        }
        overlay = null
        heldTone = null
        originalBackground = null
        GlassSystem.setOpaqueToolbarTone(host, keepTone)
    }

    private fun restoreBackground() {
        host.background = originalBackground
        if (glass.visibility == View.INVISIBLE) glass.visibility = originalGlassVisibility
    }

    private fun resizeOverlay() {
        overlay?.setBounds(0, 0, glass.width, glass.height)
    }

    private fun ease(progress: Float): Float = progress * progress * (3f - 2f * progress)
}
