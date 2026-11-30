package com.example.webedge

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.webkit.WebView

/** Native backdrop inside BlurTarget. Tiny transient samples; no image storage or network. */
internal class AmbientBottomView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var colors = IntArray(5) { Color.BLACK }
    private var target = colors.copyOf()
    private var animation: ValueAnimator? = null
    private var owner: WebView? = null
    private var nextAt = 0L
    private var pending = false
    private var generation = 0
    private val main = Handler(Looper.getMainLooper())
    private var shader: Shader? = null
    private var fallbackColor = Color.BLACK
    private var sampled = false

    fun bind(web: WebView?, fallback: Int) {
        if (owner !== web) {
            generation++
            owner = web
            nextAt = 0L
            sampled = false
            fallbackColor = fallback
            animation?.cancel()
            colors = IntArray(5) { fallback }
            target = colors.copyOf()
            rebuild()
        } else if (fallbackColor != fallback) {
            fallbackColor = fallback
            if (!sampled) setPalette(IntArray(5) { fallback })
        }
    }

    fun sample(window: Window, web: WebView, allowed: () -> Boolean) {
        if (owner !== web || pending || !isShown || !allowed() || web.alpha < .95f ||
            (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0 ||
            SystemClock.uptimeMillis() < nextAt || web.width < 40 || web.height < 24) return
        nextAt = SystemClock.uptimeMillis() + 850L
        val loc = IntArray(2)
        web.getLocationInWindow(loc)
        val dp = resources.displayMetrics.density
        val pad = (8 * dp).toInt().coerceAtLeast(2)
        val band = (18 * dp).toInt().coerceAtLeast(4)
        val bottom = loc[1] + web.height - pad
        val rect = Rect(loc[0] + pad, (bottom - band).coerceAtLeast(loc[1]), loc[0] + web.width - pad, bottom)
        if (rect.width() < 20 || rect.height() < 2) return
        val bmp = Bitmap.createBitmap(40, 4, Bitmap.Config.ARGB_8888)
        val version = generation
        pending = true
        try {
            PixelCopy.request(window, rect, bmp, { status ->
                pending = false
                try {
                    if (status != PixelCopy.SUCCESS || generation != version || owner !== web || !allowed() ||
                        (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0) return@request
                    val result = IntArray(5) { group ->
                        var r = 0; var g = 0; var b = 0
                        for (x in group * 8 until group * 8 + 8) for (y in 0 until 4) {
                            val pixel = bmp.getPixel(x, y)
                            r += Color.red(pixel); g += Color.green(pixel); b += Color.blue(pixel)
                        }
                        Color.rgb(r / 32, g / 32, b / 32)
                    }
                    sampled = true
                    val mean = result.map { GlassTonePalette.brightness(it) }.average()
                    val tint = if (mean < .52) Color.BLACK else Color.WHITE
                    setPalette(IntArray(5) { GlassTonePalette.blend(result[it], tint, .22f) })
                } finally { bmp.recycle() }
            }, main)
        } catch (_: RuntimeException) { pending = false; bmp.recycle() }
    }

    private fun setPalette(next: IntArray) {
        if (target.contentEquals(next)) return
        animation?.cancel()
        target = next
        val from = colors.copyOf()
        animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                colors = IntArray(5) { GlassTonePalette.blend(from[it], next[it], t) }
                rebuild()
            }
            start()
        }
    }

    private fun rebuild() {
        shader = LinearGradient(0f, 0f, width.coerceAtLeast(1).toFloat(), 0f, colors, null, Shader.TileMode.CLAMP)
        invalidate()
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { rebuild() }
    override fun onDraw(canvas: Canvas) {
        paint.shader = shader
        paint.color = colors[0]
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
    }
    fun dispose() { generation++; owner = null; animation?.cancel() }
}
