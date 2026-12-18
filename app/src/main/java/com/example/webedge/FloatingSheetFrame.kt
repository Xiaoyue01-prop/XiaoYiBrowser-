package com.example.webedge

import android.content.Context
import android.graphics.Outline
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.core.view.WindowInsetsCompat

/** The rounded surface can extend under the gesture bar while its content stays above it. */
internal class FloatingSheetFrame(context: Context, private val dp: (Int) -> Int) : FrameLayout(context) {
    private val surfaceParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
        topMargin = dp(TOP_GAP_DP)
    }
    var contentBottomInset = 0
        private set
    val contentBottom: Int get() = bottom - contentBottomInset

    val surface: FrameLayout = object : FrameLayout(context) {
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            invalidateOutline()
        }
    }.apply {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                // Round the entire surface at full height. Detents only shift the surface by
                // translationY; the off-screen bottom is clipped by the window, not this outline.
                if (view.width <= 0 || view.height <= 0) {
                    outline.setEmpty()
                    return
                }
                val radius = minOf(dp(CORNER_RADIUS_DP).toFloat(), view.width / 2f, view.height / 2f)
                outline.setRoundRect(0, 0, view.width, view.height, radius)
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

    fun setContent(view: View) {
        surface.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.y >= height - contentBottomInset) return false
        return super.dispatchTouchEvent(event)
    }

    /** Keep the surface clear of the IME and tappable system buttons. */
    fun applyInsets(insets: WindowInsetsCompat): Boolean {
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val gestures = insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
        val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
        val tappable = insets.getInsets(WindowInsetsCompat.Type.tappableElement())
        val systemGestures = insets.getInsets(WindowInsetsCompat.Type.systemGestures())
        // Insets can report a tappable bottom on gesture navigation too. The Back
        // gesture zones extend past any bar/cutout/mandatory inset on at least one side.
        val hasBackGesture = systemGestures.left > maxOf(bars.left, gestures.left) ||
            systemGestures.right > maxOf(bars.right, gestures.right)
        val side = maxOf(bars.left, bars.right, gestures.left, gestures.right, ime.left, ime.right) + dp(GAP_DP)
        val navigationButtons = if (hasBackGesture) 0 else tappable.bottom
        val systemControls = maxOf(cutout.bottom, navigationButtons, ime.bottom)
        val bottom = if (systemControls > 0) systemControls + dp(GAP_DP) else 0
        contentBottomInset = (maxOf(bars.bottom, gestures.bottom) + dp(GAP_DP) - bottom).coerceAtLeast(0)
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
