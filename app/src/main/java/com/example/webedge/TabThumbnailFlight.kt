package com.example.webedge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.max

/** Draws the same cached bitmap as the selected card, with an interpolated center crop. */
internal class TabThumbnailFlight(
    context: Context,
    private val bitmap: Bitmap,
    private val source: RectF,
    private val destination: RectF,
    private val corner: Float,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val imageBounds = RectF()
    private val path = Path()
    var progress = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }

    init {
        isClickable = true // Consume touches while the selected WebView is being handed off.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        if (bitmap.isRecycled) return
        val t = progress
        fun mix(a: Float, b: Float) = a + (b - a) * t
        bounds.set(mix(source.left, destination.left), mix(source.top, destination.top),
            mix(source.right, destination.right), mix(source.bottom, destination.bottom))
        val scale = max(bounds.width() / bitmap.width, bounds.height() / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        imageBounds.set(bounds.centerX() - w / 2f, bounds.centerY() - h / 2f,
            bounds.centerX() + w / 2f, bounds.centerY() + h / 2f)
        val radius = corner * (1f - t)
        path.reset()
        path.addRoundRect(bounds, radius, radius, Path.Direction.CW)
        val checkpoint = canvas.save()
        canvas.clipPath(path)
        canvas.drawBitmap(bitmap, null, imageBounds, paint)
        canvas.restoreToCount(checkpoint)
    }
}
