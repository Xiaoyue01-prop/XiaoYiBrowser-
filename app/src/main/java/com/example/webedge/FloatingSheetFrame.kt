package com.example.webedge

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.drawable.Drawable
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

    // Opt-in footer: size the whole content viewport to the visible rounded shell.
    // The footer remains in its normal layout slot BELOW the weighted ScrollView.
    // Counter-translating the footer alone creates an overlapping hit region and
    // leaves ScrollView measuring against a height that is not actually visible.
    private var pinnedFooter: View? = null
    private var contentView: View? = null
    val hasPinnedFooter: Boolean get() = pinnedFooter != null
    val pinnedFooterHeight: Int get() = pinnedFooter?.height ?: 0

    fun pinFooter(view: View?) {
        pinnedFooter = view
        updateContentViewport(surface.translationY)
    }

    fun observePinnedFooterHeight(onChanged: () -> Unit) {
        pinnedFooter?.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) onChanged()
        }
    }

    private fun updateContentViewport(translation: Float) {
        val content = contentView ?: return
        val params = content.layoutParams as LayoutParams
        // Before the first detent is resolved, measure the ordinary full-height
        // page so the footer obtains its intrinsic height. Afterwards use the
        // exact same clamped offset as the rim/outline (round up excluded pixels).
        val margin = when {
            !hasPinnedFooter -> 0
            slideLimit == Float.MAX_VALUE -> contentBottomInset
            else -> kotlin.math.ceil(visibleBottomOffset(translation)).toInt()
        }
        if (params.bottomMargin != margin) {
            params.bottomMargin = margin
            content.layoutParams = params
        }
    }

    /**
     * Khoảng dịch xuống tối đa mà khung còn "co" theo màn hình (= offset của nấc thấp nhất).
     * Trong khoảng này đáy khung luôn nằm trên mép màn hình và được bo tròn, nội dung tràn tới đáy khung.
     * Kéo thêm xuống dưới nấc thấp thì khung giữ nguyên hình dạng và tụt ra khỏi màn hình.
     */
    var slideLimit: Float = Float.MAX_VALUE
        set(value) {
            if (field == value) return
            field = value
            updateContentViewport(surface.translationY)
            surface.invalidateOutline()
        }

    /** Viền kính Summit (cùng GlassRimDrawable với thanh địa chỉ, nút, menu): vạch mảnh + ánh sáng chéo. */
    private val rim: Drawable = GlassSystem.createBorder(
        CORNER_RADIUS_DP, context.resources.displayMetrics.density, GlassSystem.isDarkPage()
    )

    /** Đáy nhìn thấy của thẻ, dùng chung cho outline cắt nội dung và viền kính để hai thứ luôn khớp nhau. */
    private fun visibleBottomOffset(translation: Float): Float =
        contentBottomInset + translation.coerceIn(0f, slideLimit)

    private fun shellBottom(view: View): Int =
        (view.height - visibleBottomOffset(view.translationY)).toInt()

    val surface: FrameLayout = object : FrameLayout(context) {
        init {
            rim.callback = this
        }

        override fun verifyDrawable(who: Drawable): Boolean = who === rim || super.verifyDrawable(who)

        override fun invalidateOutline() {
            super.invalidateOutline()
            // Đáy thẻ đổi (kéo giữa các nấc, bàn phím, vùng an toàn) thì viền phải vẽ lại theo.
            invalidate()
        }

        override fun onDrawForeground(canvas: Canvas) {
            super.onDrawForeground(canvas)
            val bottom = shellBottom(this)
            if (width <= 0 || bottom <= 0) return
            rim.setBounds(0, 0, width, bottom)
            rim.draw(canvas)
        }

        override fun setTranslationY(translationY: Float) {
            if (this.translationY == translationY) return
            super.setTranslationY(translationY)
            updateContentViewport(translationY)
            invalidateOutline()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            invalidateOutline()
        }
    }.apply {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                // Đáy khung bo tròn nằm đúng mép màn hình khi sheet ở giữa các nấc; quá nấc thấp
                // nhất thì giữ nguyên hình dạng và để cả khối trượt ra ngoài.
                // Khung phủ kín màn hình; đáy thẻ được nâng lên đúng bằng vùng an toàn (contentBottomInset)
                // nên khi kéo tụt xuống thẻ trượt thẳng ra khỏi màn hình, không bị cắt ở giữa chừng.
                val bottom = shellBottom(view)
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
        // Khung nằm trên thanh điều hướng; khi kéo xuống dưới nấc thấp, sheet được phép trượt
        // qua thanh điều hướng tới mép màn hình thay vì bị cắt ở đáy khung.
        clipChildren = false
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            val gap = dp(GAP_DP)
            setMargins(gap, 0, gap, 0)
        }
        addView(surface, surfaceParams)
    }

    fun setContent(view: View) {
        surface.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        contentView = view
        updateContentViewport(surface.translationY)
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
        val side = maxOf(bars.left, bars.right, gestures.left, gestures.right, ime.left, ime.right) + dp(GAP_DP)
        // Khung phủ kín màn hình. Đáy thẻ nổi cao hơn mép màn hình đúng bằng vùng an toàn dưới cùng
        // (thanh điều hướng/vạch cử chỉ). Khi có bàn phím thì thẻ nằm ngay trên bàn phím.
        val imeUp = ime.bottom > bars.bottom
        val bottom = if (imeUp) ime.bottom + dp(GAP_DP) else 0
        val newInset = if (imeUp) 0 else bars.bottom
        if (newInset != contentBottomInset) {
            contentBottomInset = newInset
            updateContentViewport(surface.translationY)
            surface.invalidateOutline()
        }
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
