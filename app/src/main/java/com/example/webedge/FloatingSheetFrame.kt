package com.example.webedge

import android.content.Context
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.core.view.WindowInsetsCompat

/** A fixed safe area with a moving, rounded surface for the existing sheet detents. */
internal class FloatingSheetFrame(context: Context, private val dp: (Int) -> Int) : FrameLayout(context) {
    private val surfaceParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
        topMargin = dp(TOP_GAP_DP)
    }

    val surface: FrameLayout = object : FrameLayout(context) {
        override fun setTranslationY(translationY: Float) {
            if (this.translationY == translationY) return
            super.setTranslationY(translationY)
            invalidateOutline()
        }
    }.apply {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                // Detents translate the surface without resizing its children on every spring frame.
                // Round the part actually inside the safe area, including its bottom edge.
                val bottom = (view.height - view.translationY.coerceAtLeast(0f)).toInt()
                if (view.width <= 0 || bottom <= 0) {
                    outline.setEmpty()
                    return
                }
                val radius = minOf(dp(CORNER_RADIUS_DP).toFloat(), view.width / 2f, bottom / 2f)
                outline.setRoundRect(0, 0, view.width, bottom, radius)
            }
        }
        clipToOutline = true
        translationY = resources.displayMetrics.heightPixels.toFloat()
    }

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            val gap = dp(GAP_DP)
            setMargins(gap, 0, gap, gap)
        }
        addView(surface, surfaceParams)
    }

    /** Position the whole panel above navigation and the IME, with a gap on each exposed edge. */
    fun applyInsets(insets: WindowInsetsCompat): Boolean {
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val gestures = insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
        val side = maxOf(bars.left, bars.right, gestures.left, gestures.right, ime.left, ime.right) + dp(GAP_DP)
        val bottom = maxOf(bars.bottom, gestures.bottom, ime.bottom) + dp(GAP_DP)
        val top = bars.top + dp(TOP_GAP_DP)
        val lp = layoutParams as LayoutParams
        if (lp.leftMargin != side || lp.rightMargin != side || lp.bottomMargin != bottom) {
            lp.setMargins(side, 0, side, bottom)
            layoutParams = lp
        }
        if (surfaceParams.topMargin != top) {
            surfaceParams.topMargin = top
            surface.layoutParams = surfaceParams
        }
        return ime.bottom > 0
    }

    companion object {
        const val GAP_DP = 10
        const val CORNER_RADIUS_DP = 36
        private const val TOP_GAP_DP = 10
    }
}
