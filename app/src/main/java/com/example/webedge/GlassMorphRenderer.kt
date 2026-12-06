package com.example.webedge

import android.graphics.Outline
import android.graphics.Path
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.view.View
import android.view.ViewOutlineProvider

internal class GlassMorphRenderer(
    private val view: View,
    private val glass: LiquidGlassBlurView?,
    private val children: List<View>,
) {
    private val originalOutline = view.outlineProvider
    private val originalClip = view.clipToOutline
    private val glassClip = glass?.clipToOutline
    private val rim = view.foreground as? GlassSystem.MorphBoundsTarget
    private val glassRim = glass?.foreground as? GlassSystem.MorphBoundsTarget
    private val originalAlpha = FloatArray(children.size) { children[it].alpha }
    private val contentOptics =
        if (glass != null && OpticalRenderConfig.REFRACT_CONTENT)
            children.filter { it.parent === view }.map { ContentOptics(it) }
        else emptyList()

    private class ContentOptics(val child: View) {
        private var program: RuntimeShader? = null
        private var installed = false
        private var failed = false

        fun draw(c: LiquidGeometry.Contour, strength: Float) {
            if (strength <= .001f || child.alpha <= .001f || !child.isHardwareAccelerated) {
                clear()
                return
            }
            if (failed) return
            try {
                val shader =
                    program
                        ?: RuntimeShader(LiquidGlassBlurView.REFRACTION_AGSL).also {
                            program = it
                            it.setFloatUniform("density", child.resources.displayMetrics.density)
                        }
                shader.setFloatUniform("viewSize", c.right - c.left, c.bottom - c.top)
                shader.setFloatUniform(
                    "surfaceCenter",
                    (c.left + c.right) * .5f - child.x,
                    (c.top + c.bottom) * .5f - child.y,
                )
                shader.setFloatUniform("corner", c.radius)
                shader.setFloatUniform("contentPass", strength)
                child.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "backdrop"))
                installed = true
            } catch (_: RuntimeException) {
                failed = true
                clear()
            }
        }

        fun clear() {
            if (installed) child.setRenderEffect(null)
            installed = false
        }
    }

    var sourceTint: Int? = null
    val baseX = view.translationX
    val baseY = view.translationY
    private val path = Path()
    private var contour: LiquidGeometry.Contour? = null
    private val outline =
        object : ViewOutlineProvider() {
            override fun getOutline(v: View, out: Outline) {
                contour?.let { c ->
                    path.rewind()
                    path.addRoundRect(
                        c.left,
                        c.top,
                        c.right,
                        c.bottom,
                        c.radius,
                        c.radius,
                        Path.Direction.CW,
                    )
                    out.setPath(path)
                }
            }
        }

    fun draw(frame: LiquidGeometry.Frame, contentAlpha: Float, progress: Float) {
        val c = frame.contour
        view.translationX = baseX + frame.x
        view.translationY = baseY + frame.y
        contour = c
        if (view.outlineProvider !== outline) view.outlineProvider = outline
        view.clipToOutline = true
        glass?.clipToOutline = false
        view.invalidateOutline()
        rim?.setMorphBounds(c.left, c.top, c.right, c.bottom, c.radius)
        glassRim?.setMorphBounds(c.left, c.top, c.right, c.bottom, c.radius)
        glass?.setSourceTint(sourceTint, (1f - progress * 2f).coerceIn(0f, 1f))
        glass?.setMovingContour(c)
        children.forEachIndexed { i, child -> child.alpha = contentAlpha * originalAlpha[i] }
        contentOptics.forEach { it.draw(c, .16f * (1f - progress.coerceIn(0f, 1f))) }
    }

    fun restore() {
        contentOptics.forEach { it.clear() }
        view.translationX = baseX
        view.translationY = baseY
        view.outlineProvider = originalOutline
        view.clipToOutline = originalClip
        view.invalidateOutline()
        glassClip?.let { glass?.clipToOutline = it }
        glass?.setSourceTint(null, 0f)
        glass?.setMovingContour(null)
        rim?.clearMorphBounds()
        glassRim?.clearMorphBounds()
        children.forEachIndexed { i, child -> child.alpha = originalAlpha[i] }
    }
}
