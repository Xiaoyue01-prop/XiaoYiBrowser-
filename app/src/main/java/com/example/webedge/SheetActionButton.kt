package com.example.webedge

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import kotlin.math.roundToInt

/** Standalone sheet action. Keep the whole touch target in the press/pull animation. */
internal class SheetActionButton(context: Context) : AppCompatButton(context, null, android.R.attr.textViewStyle) {
    private fun pixels(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()

    init {
        backgroundTintList = null
        isAllCaps = false
        isSingleLine = false
        gravity = Gravity.CENTER
        minHeight = pixels(48)
        minWidth = pixels(48)
    }

    fun setSurface(surface: Drawable) {
        // Inset only the glass, including when the primary palette is replaced.
        val inset = pixels(4)
        background = InsetDrawable(surface, 0, inset, 0, inset)
        setPadding(pixels(20), pixels(8), pixels(20), pixels(8))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.AT_MOST) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        // Leave room for ElasticPull translation and shear on each side after press scaling.
        val available = MeasureSpec.getSize(widthMeasureSpec)
        val cap = ((available - 2 * pixels(12)) / AnimationSystem.GLASS_PRESS_SCALE).toInt()
        val width = cap.coerceAtLeast(minWidth).coerceAtMost(available)
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), heightMeasureSpec)
    }
}

internal fun TextView.setActionSurface(surface: Drawable) {
    if (this is SheetActionButton) setSurface(surface) else background = surface
}

internal fun sheetActionParams() = LinearLayout.LayoutParams(-2, -2).apply {
    gravity = Gravity.CENTER_HORIZONTAL
}

internal fun View.sheetItemParams(height: Int = -2) =
    if (this is SheetActionButton) sheetActionParams() else LinearLayout.LayoutParams(-1, height)
