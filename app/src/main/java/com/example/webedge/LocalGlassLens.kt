package com.example.webedge

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.content.res.ColorStateList
import android.util.Log

/**
 * The same optical field as LiquidGlassBlurView, for controls which have only a
 * local material/track to sample. Never records an ancestor (which would contain
 * this control and its text). A flat surface has no page details to refract.
 */
internal class LocalGlassLens(private val density: Float) {
    private var lens: RuntimeShader? = null
    private var failed = false
    private var input: Shader? = null
    private var lastShape: LiquidGeometry.Contour? = null

    fun draw(canvas: Canvas, path: Path, shape: LiquidGeometry.Contour, source: Shader,
             paint: Paint): Boolean {
        if (failed || !canvas.isHardwareAccelerated) return false
        val w = shape.right - shape.left
        val h = shape.bottom - shape.top
        if (w <= 0f || h <= 0f) return false
        return try {
            val shader = lens ?: RuntimeShader(LiquidGlassBlurView.REFRACTION_AGSL).also {
                it.setFloatUniform("density", density)
                it.setFloatUniform("contentPass", 0f)
                it.setFloatUniform("contentScale", 1f, 1f)
                it.setFloatUniform("clipContour", 1f)
                it.setFloatUniform("opticalGain", 1f)
                lens = it
            }
            if (input !== source) {
                shader.setInputShader("backdrop", source)
                input = source
            }
            if (lastShape != shape) {
                shader.setFloatUniform("viewSize", w, h)
                shader.setFloatUniform("surfaceCenter", shape.left + w / 2f, shape.top + h / 2f)
                shader.setFloatUniform("corner", shape.radius.coerceIn(0f, minOf(w, h) / 2f))
                shader.setFloatUniform("contourWarp", shape.warpX, shape.warpY)
                lastShape = shape
            }
            paint.shader = shader
            canvas.drawPath(path, paint)
            true
        } catch (e: RuntimeException) {
            failed = true
            lens = null
            input = null
            Log.w("SummitLocalGlass", "Local lens unavailable; using material fallback", e)
            false
        } finally {
            paint.shader = null
        }
    }
}

/** Drawable-only controls keep their existing layout, state list and foreground.
 * The shader sees the known local material, not the entire dialog/window. */
internal class LocalOpticalDrawable(
    density: Float,
    private val radiusPx: Float,
    colors: IntArray,
    private val stateColors: ColorStateList? = null
) : Drawable() {
    private val lens = LocalGlassLens(density)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var source: Shader? = null
    private var contour: LiquidGeometry.Contour? = null
    private var colors = colors.copyOf()
    private var drawableAlpha = 255

    fun setColors(colors: IntArray) {
        if (this.colors.contentEquals(colors)) return
        this.colors = colors.copyOf()
        source = null
        invalidateSelf()
    }

    override fun isStateful() = stateColors?.isStateful == true
    override fun onStateChange(state: IntArray): Boolean {
        val list = stateColors ?: return false
        val color = list.getColorForState(state, list.defaultColor)
        if (colors.all { it == color }) return false
        setColors(intArrayOf(color, color, color))
        return true
    }

    private fun radius() = minOf(radiusPx, minOf(bounds.width(), bounds.height()) * .5f).coerceAtLeast(0f)

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val r = radius()
        contour = LiquidGeometry.Contour(bounds.left.toFloat(), bounds.top.toFloat(),
            bounds.right.toFloat(), bounds.bottom.toFloat(), r)
        path.reset()
        path.addRoundRect(RectF(bounds), r, r, Path.Direction.CW)
        source = null
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        val shape = contour ?: return
        val backdrop = source ?: LinearGradient(0f, shape.top, 0f, shape.bottom,
            colors, null, Shader.TileMode.CLAMP).also { source = it }
        paint.color = Color.WHITE
        paint.alpha = drawableAlpha
        if (!lens.draw(canvas, path, shape, backdrop, paint)) {
            paint.shader = backdrop
            canvas.drawPath(path, paint)
            paint.shader = null
        }
    }

    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, radius())
    override fun setAlpha(alpha: Int) { drawableAlpha = alpha; invalidateSelf() }
    override fun getAlpha() = drawableAlpha
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
