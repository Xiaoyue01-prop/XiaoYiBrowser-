package com.example.webedge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.webkit.WebView
import android.widget.ImageView
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt

/** A viewport-sized display of a small, independently owned, prefiltered snapshot. */
internal class TabBackdrop(private val tabs: TabManager, private val image: ImageView) {
    private var revision = 0L
    private var ownerId: Long? = null
    private var ownerWeb: WebView? = null
    private var privateMode = tabs.isPrivateMode

    fun syncOwner() {
        val tab = tabs.getActive()
        if (ownerId != tab?.id || ownerWeb !== tab?.webView || tabs.isPrivateMode != privateMode)
            refresh()
    }

    fun refresh(freshThumbnail: Bitmap? = null) {
        val token = ++revision
        image.setImageDrawable(null)
        val active = tabs.getActive()
        ownerId = active?.id
        ownerWeb = active?.webView
        privateMode = tabs.isPrivateMode
        val tab = active ?: return
        val web = tab.webView ?: return
        if (!web.isAttachedToWindow || tab.isPrivate != tabs.isPrivateMode) return
        fun capture(source: Bitmap?) {
            if (
                revision != token ||
                    tabs.getActive() !== tab ||
                    tab.webView !== web ||
                    tab.isPrivate != tabs.isPrivateMode ||
                    !web.isAttachedToWindow ||
                    web.width <= 0 ||
                    web.height <= 0
            )
                return
            val scale = minOf(1f, 256f / maxOf(web.width, web.height))
            val w = (web.width * scale).roundToInt().coerceAtLeast(1)
            val h = (web.height * scale).roundToInt().coerceAtLeast(1)
            val bitmap = createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            if (source != null && !source.isRecycled) {
                canvas.drawBitmap(source, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            } else {
                canvas.drawColor(GlassSystem.pageSurfaceColor())
                canvas.scale(w.toFloat() / web.width, h.toFloat() / web.height)
                canvas.translate(-web.scrollX.toFloat(), -web.scrollY.toFloat())
                try {
                    web.draw(canvas)
                } catch (error: RuntimeException) {
                    android.util.Log.w("TabBackdrop", "Browser frame unavailable", error)
                    return
                }
            }
            // Separable box blur on at most 256 x 256 pixels, once per snapshot.
            val pixels = IntArray(w * h)
            val scratch = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val radius =
                (GlassSystem.GLASS_BLUR_RADIUS_DP * web.resources.displayMetrics.density * scale)
                    .roundToInt()
                    .coerceIn(1, 6)
            fun pass(input: IntArray, output: IntArray, width: Int, height: Int) {
                val count = radius * 2 + 1
                for (y in 0 until height) for (x in 0 until width) {
                    var r = 0
                    var g = 0
                    var b = 0
                    for (i in -radius..radius) {
                        val c = input[y * width + (x + i).coerceIn(0, width - 1)]
                        r += Color.red(c)
                        g += Color.green(c)
                        b += Color.blue(c)
                    }
                    output[x * height + y] = Color.rgb(r / count, g / count, b / count)
                }
            }
            pass(pixels, scratch, w, h)
            pass(scratch, pixels, h, w)
            bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
            image.setImageBitmap(bitmap)
            AnimationSystem.recordBackdropUpdate()
        }
        if (freshThumbnail != null) capture(freshThumbnail)
        else
            androidx.core.view.OneShotPreDrawListener.add(web) {
                if (revision == token && web.isAttachedToWindow) {
                    web.postVisualStateCallback(
                        token,
                        object : WebView.VisualStateCallback() {
                            override fun onComplete(requestId: Long) {
                                capture(null)
                            }
                        },
                    )
                }
            }
    }

    fun clear() {
        revision++
        ownerWeb = null
        image.setImageDrawable(null)
    }
}
