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
    private var frozen = false
    private var privateMode = tabs.isPrivateMode

    fun syncOwner() {
        // An open MenuTabs keeps its opening image even when the active tab changes.
        // A normal/private boundary is the only exception: never retain the other mode's pixels.
        if (tabs.isPrivateMode != privateMode) {
            if (frozen) image.setImageDrawable(null) else refresh()
        }
    }

    // Only used after an explicit normal/private mode switch, when the new WebView
    // may not have been attached at the time the mode-change listener ran.
    fun ensureModeSnapshot() {
        syncOwner()
        if (!frozen && image.drawable == null && tabs.getActive()?.webView?.isAttachedToWindow == true) refresh()
    }

    fun refresh(freshThumbnail: Bitmap? = null) {
        if (frozen) return
        val token = ++revision
        if (privateMode != tabs.isPrivateMode) image.setImageDrawable(null)
        val active = tabs.getActive()
        privateMode = tabs.isPrivateMode
        val tab = active ?: return
        val web = tab.webView
        if (tab.isPrivate != tabs.isPrivateMode) return
        fun capture(source: Bitmap?) {
            if (
                revision != token ||
                    tabs.getActive() !== tab ||
                    tab.webView !== web ||
                    tab.isPrivate != tabs.isPrivateMode
            )
                return
            val cached = source?.takeUnless { it.isRecycled }
            val live = web?.takeIf { it.isAttachedToWindow && it.width > 0 && it.height > 0 }
            val width = cached?.width ?: live?.width ?: return
            val height = cached?.height ?: live?.height ?: return
            val scale = minOf(1f, 256f / maxOf(width, height))
            val w = (width * scale).roundToInt().coerceAtLeast(1)
            val h = (height * scale).roundToInt().coerceAtLeast(1)
            val bitmap = createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            if (cached != null) {
                canvas.drawBitmap(cached, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            } else {
                val web = live ?: return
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
                (GlassSystem.GLASS_BLUR_RADIUS_DP * image.resources.displayMetrics.density *
                    minOf(1f, 256f / maxOf(live?.width ?: image.resources.displayMetrics.widthPixels,
                        live?.height ?: image.resources.displayMetrics.heightPixels)))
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
        val cached = freshThumbnail ?: tab.thumbnail?.takeIf {
            !it.isRecycled && tab.thumbnailUrl == tab.url
        }
        if (cached != null) capture(cached)
        else if (web != null && web.isAttachedToWindow)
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

    /** Cancel pending capture, but keep the existing image until morph detaches. */
    fun freeze() {
        frozen = true
        revision++
    }

    fun clear() {
        freeze()
        image.setImageDrawable(null)
    }
}
