package com.example.webedge

import com.example.webedge.RenderingCounters.Event

import android.graphics.Outline
import android.graphics.Path
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import kotlin.math.roundToInt

internal class GlassMorphRenderer(
    private val view: View,
    private val glass: LiquidGlassBlurView?,
    private val contentViews: (() -> List<View>)?,
    private val fillContent: Boolean = false,
    private val proportionalContentViews: (() -> List<View>)? = null,
    private val surfaceEffect: SurfaceEffect? = null,
) {
    /** Opt-in shell drawing. The engine still owns the contour and all content transforms. */
    interface SurfaceEffect {
        fun draw(contour: LiquidGeometry.Contour, progress: Float, velocity: Float): Boolean
        fun clear()
    }

    private val originalOutline = view.outlineProvider
    private val originalClip = view.clipToOutline
    private val glassOutline = glass?.outlineProvider
    private val glassClip = glass?.clipToOutline
    private val rim = view.foreground as? GlassSystem.MorphBoundsTarget
    private val glassRim = glass?.foreground as? GlassSystem.MorphBoundsTarget
    private val content = LinkedHashMap<View, ContentState>()
    private val proportional = LinkedHashMap<View, ContentState>()
    private var active = false

    private class ContentState(val child: View, optics: Boolean) {
        val alpha = child.alpha
        val scaleX = child.scaleX
        val scaleY = child.scaleY
        val x = child.translationX
        val y = child.translationY
        val optical = if (optics) ContentOptics(child) else null

        fun transform(sx: Float, sy: Float, centerX: Float, centerY: Float, opacity: Float) {
            child.scaleX = scaleX * sx
            child.scaleY = scaleY * sy
            child.translationX = LiquidGeometry.contentTranslation(x, child.left + child.pivotX, centerX, sx)
            child.translationY = LiquidGeometry.contentTranslation(y, child.top + child.pivotY, centerY, sy)
            child.alpha = alpha * opacity
        }

        fun restore() {
            optical?.clear()
            child.scaleX = scaleX
            child.scaleY = scaleY
            child.translationX = x
            child.translationY = y
            child.alpha = alpha
        }
    }

    private class ContentOptics(val child: View) {
        private var program: RuntimeShader? = null
        private var installed = false
        private var failed = false

        fun draw(c: LiquidGeometry.Contour, strength: Float, gain: Float) {
            if (strength <= .001f || child.alpha <= .001f || !child.isHardwareAccelerated ||
                child.scaleX <= .001f || child.scaleY <= .001f) {
                clear()
                return
            }
            if (failed) return
            try {
                val shader = program ?: RuntimeShader(LiquidGlassBlurView.REFRACTION_AGSL).also {
                    program = it
                    it.setFloatUniform("density", child.resources.displayMetrics.density)
                    it.setFloatUniform("clipContour", 0f)
                }
                // Shader local pixels -> parent surface pixels, including the content-only scale.
                val originX = child.left + child.translationX + child.pivotX * (1f - child.scaleX)
                val originY = child.top + child.translationY + child.pivotY * (1f - child.scaleY)
                shader.setFloatUniform("viewSize", c.right - c.left, c.bottom - c.top)
                shader.setFloatUniform("surfaceCenter", (c.left + c.right) * .5f - originX,
                    (c.top + c.bottom) * .5f - originY)
                shader.setFloatUniform("corner", c.radius)
                shader.setFloatUniform("contentPass", strength)
                shader.setFloatUniform("contentScale", child.scaleX, child.scaleY)
                shader.setFloatUniform("contourWarp", c.warpX, c.warpY)
                shader.setFloatUniform("opticalGain", gain)
                child.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "backdrop"))
                if (DeveloperTools.ENABLED) RenderingCounters.add(Event.CONTENT_INSTALL)
                installed = true
            } catch (_: RuntimeException) {
                failed = true
                clear()
            }
        }

        fun clear() {
            if (installed) {
                child.setRenderEffect(null)
                if (DeveloperTools.ENABLED) RenderingCounters.add(Event.CONTENT_CLEAR)
            }
            installed = false
        }
    }

    var sourceTint: Int? = null
    val baseX = view.translationX
    val baseY = view.translationY
    private val baseScaleX = view.scaleX
    private val baseScaleY = view.scaleY
    private var contour: LiquidGeometry.Contour? = null
    private var localGlassContour: LiquidGeometry.Contour? = null

    private fun roundOutline(out: Outline, c: LiquidGeometry.Contour?, path: Path) {
        if (c == null) { out.setEmpty(); return }
        if (c.isWarped) {
            LiquidContourPath.build(path, c)
            out.setPath(path)
            return
        }
        val left = c.left.roundToInt()
        val top = c.top.roundToInt()
        val right = c.right.roundToInt().coerceAtLeast(left + 1)
        val bottom = c.bottom.roundToInt().coerceAtLeast(top + 1)
        out.setRoundRect(left, top, right, bottom,
            c.radius.coerceIn(0f, minOf(right - left, bottom - top) * .5f))
    }

    private val outline = object : ViewOutlineProvider() {
        private val path = Path()
        override fun getOutline(v: View, out: Outline) = roundOutline(out, contour, path)
    }
    private val movingGlassOutline = object : ViewOutlineProvider() {
        private val path = Path()
        override fun getOutline(v: View, out: Outline) = roundOutline(out, localGlassContour, path)
    }

    /** Re-capture the active page on close/reopen; a session can outlive menu page swaps. */
    fun begin() {
        if (active) return // reversal must keep the original transforms
        active = true
        captureContent()
    }

    private fun captureContent() {
        val selected = contentViews?.invoke() ?: emptyList()
        for (child in selected) {
            if (child !== glass && child.parent === view && child !in content) {
                content[child] = ContentState(child,
                    glass != null && OpticalRenderConfig.REFRACT_CONTENT && !fillContent)
            }
        }
        proportionalContentViews?.invoke()?.forEach { child ->
            if ((child.parent as? View)?.let { it in content } == true && child !in proportional)
                proportional[child] = ContentState(child, false)
        }
    }

    fun draw(frame: LiquidGeometry.Frame, contentAlpha: Float, progress: Float, velocity: Float) {
        if (DeveloperTools.ENABLED) RenderingCounters.add(Event.MORPH_DRAW)
        // Outline, rim and shader use the same bounded warp of a rounded rectangle.
        val f = frame.contour
        val l = f.left.roundToInt(); val t = f.top.roundToInt()
        val r = f.right.roundToInt().coerceAtLeast(l + 1); val b = f.bottom.roundToInt().coerceAtLeast(t + 1)
        val c = LiquidGeometry.Contour(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(),
            f.radius.coerceIn(0f, minOf(r - l, b - t) * .5f), f.warpX, f.warpY)
        view.translationX = baseX + frame.x
        view.translationY = baseY + frame.y
        val overshoot = (progress - 1f).coerceIn(0f, 0.25f)
        val swell = 1f + overshoot * 0.72f
        view.scaleX = baseScaleX * swell
        view.scaleY = baseScaleY * swell
        contour = c
        if (view.outlineProvider !== outline) view.outlineProvider = outline
        view.clipToOutline = true
        view.invalidateOutline()
        rim?.setMorphBounds(c)
        val drawsGlass = surfaceEffect?.draw(c, progress, velocity) == true
        val opticalGain = LiquidGeometry.opticalGain(progress)
        glass?.let { g ->
            val gc = if (g.parent === view) c.translated(-g.x, -g.y) else c
            localGlassContour = gc
            g.outlineProvider = movingGlassOutline
            g.clipToOutline = true
            g.invalidateOutline()
            glassRim?.setMorphBounds(gc)
            g.setSourceTint(sourceTint, (1f - progress * 2f).coerceIn(0f, 1f))
            if (!drawsGlass) g.setMovingContour(gc, opticalGain)
        }
        // Never scale the live backdrop sampler. Only its sibling content is transformed.
        val scale = LiquidGeometry.contentScale(view.width.toFloat(), view.height.toFloat(), c, fillContent)
        // Give glyphs a little breathing room inside the rounded intermediate shape.
        val padding = 1f - .16f * ((opticalGain - 1f) / .25f)
        val glyphX = if (fillContent) scale.x else scale.x * padding
        val glyphY = if (fillContent) scale.y else scale.y * padding
        val contentRefraction = if (glass != null && OpticalRenderConfig.REFRACT_CONTENT &&
            !fillContent && content.isNotEmpty()) LiquidGeometry.contentRefraction(progress) else 0f
        val centerX = view.width / 2f
        val centerY = view.height / 2f
        val opacity = if (fillContent) 1f else contentAlpha
        content.values.forEach { state ->
            state.transform(glyphX, glyphY, centerX, centerY, opacity)
            state.optical?.draw(c, contentRefraction, opticalGain)
        }
        // Full-screen backdrop fills the contour; compensate nested grid/control layers so
        // their combined scale stays uniform even when the shell aspect ratio changes.
        val uniform = minOf(scale.x, scale.y) * padding
        proportional.values.forEach { state ->
            val parent = state.child.parent as? ViewGroup ?: return@forEach
            state.transform(uniform / scale.x, uniform / scale.y,
                parent.width / 2f, parent.height / 2f, contentAlpha)
        }
    }

    fun restore() {
        if (!active) return
        surfaceEffect?.clear()
        proportional.values.forEach { it.restore() }
        content.values.forEach { it.restore() }
        proportional.clear()
        content.clear()
        active = false
        view.translationX = baseX
        view.translationY = baseY
        view.scaleX = baseScaleX
        view.scaleY = baseScaleY
        view.outlineProvider = originalOutline
        view.clipToOutline = originalClip
        view.invalidateOutline()
        glass?.let { g ->
            g.outlineProvider = glassOutline
            glassClip?.let { g.clipToOutline = it }
            g.invalidateOutline()
            g.setSourceTint(null, 0f)
            g.setMovingContour(null)
        }
        contour = null
        localGlassContour = null
        rim?.clearMorphBounds()
        glassRim?.clearMorphBounds()
    }
}
