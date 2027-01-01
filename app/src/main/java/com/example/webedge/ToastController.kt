package com.example.webedge

import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import eightbitlab.com.blurview.BlurTarget

/**
 * Thông báo nổi trong app. Dùng chung vỏ banner kính với hộp hỏi xác nhận tải xuống và cũng nằm
 * ở đầu màn hình, cùng vị trí với hộp đó (phía dưới dễ vướng thanh công cụ và ngón tay).
 * Các giá trị thay đổi theo giao diện/inset được đọc lại mỗi lần hiện qua lambda.
 */
class ToastController(
    private val context: Context,
    private val root: () -> FrameLayout,
    private val blurTarget: () -> BlurTarget,
    private val foreground: () -> Int,
    private val density: () -> Float,
    private val isNight: () -> Boolean,
    /** Khoảng chừa phía trên (thanh trạng thái). Lấy lớn hơn giữa giá trị này và inset hệ thống đọc từ cửa sổ. */
    private val topInset: () -> Int,
    /** Phần đầu màn hình đang bị chiếm bởi hộp hỏi tải xuống (px); toast xếp ngay dưới để không đè lên nút bấm. */
    private val occupiedTop: () -> Int = { 0 },
    private val dockEdge: () -> DockEdge = { DockEdge.BOTTOM }
) {
    private var toastView: FrameLayout? = null

    /** The same undo banner may outlive MenuTabs when its last tab closes.
     * Switch the sampler without replacing the banner, action or expiry timer.
     */
    fun rebindBackdrop() {
        val banner = toastView ?: return
        if (!banner.isAttachedToWindow) return
        val glass = GlassSystem.createBlurView(
            context, blurTarget(), GlassSystem.Preset.TOAST, density(), isNight(), rim = false
        ).apply {
            isClickable = false
            isFocusable = false
        }
        banner.removeViewAt(0)
        banner.addView(glass, 0, FrameLayout.LayoutParams(-1, -1))
    }

    /** Remove feedback immediately when its window/Reader goes away. */
    fun clear() {
        val old = toastView ?: return
        toastView = null
        LiquidMotionEngine.cancel(old)
        (old.parent as? ViewGroup)?.removeView(old)
    }

    /**
     * [actionLabel]/[onAction]: nút bấm được ở cuối toast (ví dụ "Hoàn tác"); toast ở lại lâu hơn.
     */
    fun show(msg: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        val host = root()
        clear()
        val initialDark = GlassBackdropSensor.defaultDark()
        val initialTone = GlassBackdropSensor.toneColor(initialDark)
        val label = TextView(context).apply {
            text = msg
            textSize = 14f
            setTextColor(GlassSystem.pagePrimaryText(initialTone))
            typeface = SummitFonts.medium(context)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val t = GlassSystem.createBannerCard(context, blurTarget(), density(), initialDark)
        var actionBtn: TextView? = null
        var dismissed = false
        fun dismiss() {
            if (dismissed) return
            dismissed = true
            LiquidMotionEngine.close(t) {
                host.removeView(t)
                if (toastView === t) toastView = null
            }
        }
        if (actionLabel != null && onAction != null) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            row.addView(label.apply { gravity = Gravity.CENTER_VERTICAL or Gravity.START }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val btn = TextView(context).apply {
                text = actionLabel
                textSize = 14f
                setTextColor(Theme.safariButtonBlue(initialDark))
                typeface = SummitFonts.bold(context)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(12), dp(16), dp(12))
                background = context.roundedPressBackground(initialDark)
                isClickable = true
                isFocusable = true
                contentDescription = actionLabel
                setOnClickListener {
                    if (dismissed || !LiquidMotionEngine.acceptsInput(t)) return@setOnClickListener
                    dismiss()
                    onAction()
                }
            }
            AnimationSystem.press(btn, Constants.PRESS_SCALE_BTN)
            actionBtn = btn
            row.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            t.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else {
            t.addView(
                label,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        var toastDark = initialDark
        GlassBackdropSensor.attach(t, preferBelow = true) { dark ->
            if (dark != toastDark) {
                toastDark = dark
                val tone = GlassBackdropSensor.toneColor(dark)
                label.setTextColor(GlassSystem.pagePrimaryText(tone))
                t.background = GlassSystem.create(GlassSystem.Preset.TOAST, density(), dark)
                t.foreground = GlassSystem.createBorder(GlassSystem.Preset.TOAST.radiusDp, density(), dark)
                actionBtn?.let {
                    it.setTextColor(Theme.safariButtonBlue(dark))
                    it.background = context.roundedPressBackground(dark)
                }
            }
        }
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            leftMargin = dp(14)
            rightMargin = dp(14)
            val systemTop = ViewCompat.getRootWindowInsets(host)?.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )?.top ?: 0
            // Cùng vị trí với hộp hỏi tải xuống: ngay dưới thanh trạng thái.
            topMargin = maxOf(topInset(), systemTop) + dp(12) + occupiedTop()
        }
        host.addView(t, lp)
        CompactBanner.bind(host, t, dockEdge, dp(14))
        toastView = t
        LiquidMotionEngine.enter(t, offsetDp = 36f, preset = LiquidMotionEngine.Preset.TOAST)
        t.postDelayed({ dismiss() },
            if (actionLabel != null) Constants.TOAST_ACTION_DURATION_MS else Constants.TOAST_DURATION_MS)
    }
}
