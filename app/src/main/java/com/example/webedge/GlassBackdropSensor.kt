package com.example.webedge

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import kotlin.math.roundToInt

/**
 * Reusable per-surface backdrop brightness sensor for floating glass layers
 * (dialogs, toasts, banners, selection pills). Each attached glass surface
 * samples the pixels immediately adjacent to its own window bounds so its
 * foreground/tint matches the real content behind it — even when moved by IME
 * or positioned far from the bottom address pill.
 */
internal class GlassBackdropSensor private constructor(
    private val window: Window,
    private val surface: View,
    private val preferBelow: Boolean,
    private val scrimAlpha: () -> Float,
    private val onToneChanged: (Boolean) -> Unit,
) : ViewTreeObserver.OnDrawListener, View.OnLayoutChangeListener, View.OnAttachStateChangeListener {

    private val main = Handler(Looper.getMainLooper())
    private val detector = PillToneDetector()
    private val bitmap = Bitmap.createBitmap(32, 4, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(bitmap.width * bitmap.height)
    private val stripPx = (4 * surface.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    private val transform = Matrix()
    private val bounds = RectF()
    private val origin = IntArray(2)
    private val surfaceBounds = Rect()
    private val strip = Rect()
    private var nextCopyAt = 0L
    private var generation = 0
    private var queued = false
    private var copying = false
    private var framePending = false
    private var destroyed = false
    private var initialized = false

    private val sample = Runnable {
        queued = false
        framePending = false
        nextCopyAt = SystemClock.uptimeMillis() + SAMPLE_INTERVAL_MS
        if (!canSample() || !findStrip()) {
            detector.update(null)
        } else {
            copy()
        }
    }

    init {
        surface.addOnAttachStateChangeListener(this)
        surface.addOnLayoutChangeListener(this)
        if (surface.isAttachedToWindow) {
            attachDrawListener()
            schedule()
        }
    }

    private fun attachDrawListener() {
        val observer = surface.viewTreeObserver
        if (observer.isAlive) {
            observer.removeOnDrawListener(this)
            observer.addOnDrawListener(this)
        }
    }

    override fun onViewAttachedToWindow(v: View) {
        if (destroyed) return
        attachDrawListener()
        nextCopyAt = 0L
        schedule()
    }

    override fun onViewDetachedFromWindow(v: View) {
        destroy()
    }

    override fun onLayoutChange(
        v: View?, left: Int, top: Int, right: Int, bottom: Int,
        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
    ) {
        if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
            // Position changed (e.g. pushed by IME or moved to a new selection) — sample promptly.
            nextCopyAt = 0L
            framePending = true
            schedule()
        }
    }

    override fun onDraw() {
        framePending = true
        schedule()
    }

    private fun schedule() {
        if (destroyed || queued || copying || !surface.isAttachedToWindow) return
        queued = true
        main.postAtTime(sample, nextCopyAt)
    }

    private fun canSample(): Boolean =
        !destroyed &&
            surface.isAttachedToWindow &&
            surface.isShown &&
            surface.windowVisibility == View.VISIBLE &&
            surface.width > 0 &&
            surface.height > 0 &&
            (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) == 0

    private fun findStrip(): Boolean {
        val decor = window.decorView
        if (decor.width <= 0 || decor.height <= 0) return false
        decor.getLocationInWindow(origin)
        bounds.set(0f, 0f, surface.width.toFloat(), surface.height.toFloat())
        transform.reset()
        surface.transformMatrixToGlobal(transform)
        decor.transformMatrixToLocal(transform)
        transform.mapRect(bounds)
        bounds.offset(origin[0].toFloat(), origin[1].toFloat())
        bounds.round(surfaceBounds)

        val insets = decor.rootWindowInsets?.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.ime()
        ) ?: return false
        val safeLeft = origin[0] + insets.left
        val safeTop = origin[1] + insets.top
        val safeRight = origin[0] + decor.width - insets.right
        val safeBottom = origin[1] + decor.height - insets.bottom
        if (safeRight <= safeLeft || safeBottom <= safeTop) return false

        val inset = surfaceBounds.width() / 8
        val left = (surfaceBounds.left + inset).coerceIn(safeLeft, safeRight)
        val right = (surfaceBounds.right - inset).coerceIn(safeLeft, safeRight)
        if (right - left < stripPx) return false

        fun clearBand(top: Int): Boolean {
            if (top < safeTop || top + stripPx > safeBottom) return false
            strip.set(left, top, right, top + stripPx)
            return true
        }
        val above = surfaceBounds.top - 2 * stripPx
        val below = surfaceBounds.bottom + stripPx
        return if (preferBelow) clearBand(below) || clearBand(above)
        else clearBand(above) || clearBand(below)
    }

    private fun copy() {
        val requested = Rect(strip)
        val version = generation
        copying = true
        try {
            PixelCopy.request(window, Rect(requested), bitmap, { status ->
                copying = false
                if (destroyed) {
                    bitmap.recycle()
                    return@request
                }
                if (version == generation) {
                    val stillValid = canSample() && findStrip() && strip == requested
                    if (status == PixelCopy.SUCCESS && stillValid) {
                        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                        var sum = 0f
                        for (pixel in pixels) sum += GlassTonePalette.brightness(pixel)
                        val rawBrightness = sum / pixels.size
                        val scrim = scrimAlpha().coerceIn(0f, 0.85f)
                        val brightness = if (scrim > 0.01f) {
                            (rawBrightness / (1f - scrim)).coerceIn(0f, 1f)
                        } else {
                            rawBrightness
                        }
                        val allowNeutral = !initialized
                        val tone = detector.update(brightness, allowInitialNeutral = allowNeutral)
                        if (tone != null) {
                            initialized = true
                            onToneChanged(tone)
                        }
                    } else {
                        detector.update(null)
                        if (status != PixelCopy.SUCCESS) {
                            nextCopyAt = SystemClock.uptimeMillis() + BACKOFF_MS
                        }
                    }
                }
                if (framePending || detector.candidate != null) schedule()
            }, main)
        } catch (_: IllegalArgumentException) {
            copying = false
            detector.update(null)
            nextCopyAt = SystemClock.uptimeMillis() + BACKOFF_MS
        }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        generation++
        main.removeCallbacks(sample)
        queued = false
        framePending = false
        surface.removeOnAttachStateChangeListener(this)
        surface.removeOnLayoutChangeListener(this)
        val observer = surface.viewTreeObserver
        if (observer.isAlive) observer.removeOnDrawListener(this)
        if (!copying) bitmap.recycle()
    }

    companion object {
        private const val SAMPLE_INTERVAL_MS = 160L
        private const val BACKOFF_MS = 1000L

        /** Page canvas default dark flag (independent of the bottom address pill sensor). */
        fun defaultDark(): Boolean = GlassSystem.isDarkPageCanvas()

        fun toneColor(dark: Boolean): Int = if (dark) Color.BLACK else Color.WHITE

        fun attach(
            surface: View,
            window: Window? = findWindow(surface.context),
            preferBelow: Boolean = false,
            scrimAlpha: () -> Float = { 0f },
            onToneChanged: (Boolean) -> Unit,
        ): GlassBackdropSensor? {
            val hostWindow = window ?: return null
            return GlassBackdropSensor(hostWindow, surface, preferBelow, scrimAlpha, onToneChanged)
        }

        private fun findWindow(context: Context): Window? {
            var current: Context? = context
            while (current is ContextWrapper) {
                if (current is Activity) return current.window
                current = current.baseContext
            }
            return (current as? Activity)?.window
        }
    }
}
