package com.example.webedge

import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.dynamicanimation.animation.DynamicAnimation

/** Chuyển động và cấu hình cửa sổ dùng chung cho popup website và các sheet công cụ. */
internal object BrowserSheetMotion {
    const val SCRIM_ALPHA = 0.5f
    const val HEADER_HEIGHT_DP = 69 // tay nắm (13dp) + thanh tiêu đề (56dp)
    private const val CLOSE_FALLBACK_MS = 900L
    private const val DISMISS_DISTANCE_DP = 120
    private const val ENTER_OFFSET_DP = 140
    private const val EXIT_OFFSET_DP = 120

    /**
     * Các nấc chiều cao của sheet, tính theo tỉ lệ phần sheet lộ ra trên màn hình (1 = cao hết cỡ).
     * Sheet luôn được layout ở chiều cao đầy đủ; nấc thấp hơn chỉ là dịch xuống translationY,
     * nên nội dung luôn phủ kín surface và cuộn tới tận mép dưới của khung nổi.
     */
    private val DETENT_FRACTIONS = floatArrayOf(0.48f, 0.75f, 1f)
    private val SHORT_LANDSCAPE_DETENTS = floatArrayOf(0.64f, 0.80f, 1f)
    private const val LOW_DETENT = 0
    private const val DEFAULT_DETENT = 0
    private const val FULL_DETENT = 2
    private const val FLING_PROJECTION_S = 0.2f
    private const val RUBBER_BAND = GlassSystem.Drag.RUBBER

    /** Quản lý các nấc chiều cao + vị trí nghỉ của một sheet (dùng chung cho popup, overlay và sheet công cụ). */
    class SheetDetents(
        private val frame: FloatingSheetFrame,
        private val scrim: View,
        private val dp: (Int) -> Int,
        private val isClosing: () -> Boolean
    ) {
        private val surface = frame.surface
        private var imeVisible = false
        private var index = DEFAULT_DETENT
        private var restOffset = 0f
        private var shown = false
        private var dragging = false
        private var scrollBasePadding = 0

        /**
         * Danh sách/ScrollView chính của sheet (nếu có). Nội dung vẫn tràn tới mép dưới của surface,
         * padding đáy chỉ để dòng cuối cuộn được vào vùng nhìn thấy khi sheet đang ở nấc thấp.
         */
        var scroll: ViewGroup? = null
            set(value) {
                field = value
                scrollBasePadding = value?.paddingBottom ?: 0
            }

        init {
            fun refreshGeometry() {
                if (shown && !dragging && !isClosing()) {
                    val offset = offsetOf(index)
                    syncSlideLimit()
                    if (offset != restOffset) moveTo(index, 0f)
                }
            }
            surface.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop) refreshGeometry()
            }
            // Settings and a proposal use different footer heights. Recompute
            // the detent limit when the row changes without resizing the shell.
            frame.observePinnedFooterHeight { refreshGeometry() }
        }

        private fun fullHeight() = surface.height.coerceAtLeast(1).toFloat()

        private fun syncSlideLimit() {
            frame.slideLimit = offsetOf(LOW_DETENT)
        }

        private fun applyScrollPadding(offset: Float) {
            // A pinned page already has a real, measured viewport. Adding the
            // hidden shell height again as ScrollView padding breaks its range.
            if (frame.hasPinnedFooter) return
            val view = scroll ?: return
            val bottom = scrollBasePadding + frame.contentBottomInset + offset.toInt()
            if (view.paddingBottom != bottom) {
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bottom)
            }
        }

        private fun offsetOf(i: Int): Float {
            // Chiều cao thẻ thực sự (không tính vùng an toàn phía dưới mà thẻ không phủ tới).
            val height = (fullHeight() - frame.contentBottomInset).coerceAtLeast(1f)
            val landscape = surface.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val fractions = if (landscape && height < dp(420)) SHORT_LANDSCAPE_DETENTS else DETENT_FRACTIONS
            // Keep room for header, a short scroll region and the opted-in primary action.
            val minVisibleHeight = dp(HEADER_HEIGHT_DP + 56) + frame.pinnedFooterHeight
            return (height - maxOf(height * fractions[i], minVisibleHeight.toFloat())).coerceAtLeast(0f)
        }

        fun onInsets(insets: WindowInsetsCompat) {
            val oldBottomInset = frame.contentBottomInset
            imeVisible = frame.applyInsets(insets)
            val bottomChanged = oldBottomInset != frame.contentBottomInset
            if (bottomChanged && !dragging) {
                syncSlideLimit()
                applyScrollPadding(restOffset)
            }
            // Bàn phím hiện: bung hết cỡ để ô nhập không bị che.
            if (shown && !dragging && !isClosing()) {
                if (imeVisible && index != FULL_DETENT) {
                    moveTo(FULL_DETENT, 0f)
                } else if (bottomChanged && offsetOf(index) != restOffset) {
                    moveTo(index, 0f)
                }
            }
        }

        /** Hiện sheet ở nấc mặc định (mềm mại với spring SETTLE + nở nhẹ từ đáy như MagicOS/iOS). */
        fun show() {
            val run = {
                shown = true
                index = if (imeVisible) FULL_DETENT else DEFAULT_DETENT
                restOffset = offsetOf(index)
                syncSlideLimit()
                applyScrollPadding(restOffset)
                surface.translationY = minOf(surface.translationY, restOffset + dp(ENTER_OFFSET_DP))
                surface.pivotX = surface.width * 0.5f
                surface.pivotY = (surface.height - restOffset).coerceAtLeast(1f)
                surface.scaleX = AnimationSystem.SURFACE_SCALE
                surface.scaleY = AnimationSystem.SURFACE_SCALE
                surface.alpha = 0f
                AnimationSystem.spring(surface, DynamicAnimation.TRANSLATION_Y, restOffset, AnimationSystem.SETTLE)
                AnimationSystem.spring(surface, DynamicAnimation.SCALE_X, 1f, AnimationSystem.SETTLE)
                AnimationSystem.spring(surface, DynamicAnimation.SCALE_Y, 1f, AnimationSystem.SETTLE)
                AnimationSystem.fade(surface, 1f, AnimationSystem.QUICK)
                AnimationSystem.fade(scrim, SCRIM_ALPHA, AnimationSystem.SETTLE)
            }
            if (surface.height > 0) run()
            else surface.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(
                    v: View, left: Int, top: Int, right: Int, bottom: Int,
                    oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
                ) {
                    if (v.height <= 0) return
                    v.removeOnLayoutChangeListener(this)
                    if (!isClosing()) run()
                }
            })
        }

        internal fun hold() { dragging = true }

        internal fun scrimAlphaFor(translation: Float): Float {
            val lowest = offsetOf(LOW_DETENT)
            val span = (fullHeight() - lowest).coerceAtLeast(1f)
            val fraction = ((translation - lowest) / span).coerceIn(0f, 1f)
            return SCRIM_ALPHA * (1f - fraction)
        }

        private fun moveTo(i: Int, velocity: Float) {
            index = i
            restOffset = offsetOf(i)
            applyScrollPadding(restOffset)
            AnimationSystem.spring(
                surface, DynamicAnimation.TRANSLATION_Y, restOffset, AnimationSystem.SETTLE, velocity
            )
            AnimationSystem.fade(scrim, SCRIM_ALPHA, AnimationSystem.SETTLE)
        }

        /** Thả tay: đóng nếu kéo/vuốt đủ xa dưới nấc thấp nhất, ngược lại bám vào nấc gần nhất theo đà vuốt. */
        internal fun settle(translation: Float, velocity: Float, canDismiss: Boolean, onDismiss: (Float) -> Unit) {
            dragging = false
            val projected = translation + velocity * FLING_PROJECTION_S
            val dismissAt = offsetOf(LOW_DETENT) + dp(DISMISS_DISTANCE_DP)
            // A short, fast pull from a higher detent can collapse to the low detent.
            // A long pull can still close directly, and a fling from the low detent can close.
            if (canDismiss && (translation > dismissAt || (index == LOW_DETENT && projected > dismissAt))) {
                onDismiss(velocity.coerceAtLeast(0f))
                return
            }
            if (imeVisible) {
                moveTo(FULL_DETENT, velocity)
                return
            }
            var best = LOW_DETENT
            for (i in DETENT_FRACTIONS.indices) {
                if (kotlin.math.abs(offsetOf(i) - projected) < kotlin.math.abs(offsetOf(best) - projected)) best = i
            }
            moveTo(best, velocity)
        }
    }

    /** Cài vùng kéo: kéo lên/xuống để đổi nấc chiều cao, kéo xuống dưới nấc thấp nhất để đóng. */
    @Suppress("ClickableViewAccessibility")
    fun bindDragZone(
        dragZone: View,
        sheet: View,
        scrim: View,
        detents: SheetDetents,
        onDismiss: (Float) -> Unit
    ) {
        var downY = 0f
        var startTranslation = 0f
        var tracker: VelocityTracker? = null

        dragZone.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    startTranslation = sheet.translationY
                    tracker?.recycle()
                    tracker = VelocityTracker.obtain().also { it.addMovement(event) }
                    detents.hold()
                    AnimationSystem.cancel(sheet)
                    sheet.scaleX = 1f
                    sheet.scaleY = 1f
                    sheet.alpha = 1f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(event)
                    val raw = startTranslation + (event.rawY - downY)
                    // Kéo vượt nấc cao nhất thì có lực cản, không cho sheet bay lên khỏi vị trí hết cỡ.
                    sheet.translationY = if (raw < 0f) raw * RUBBER_BAND else raw
                    scrim.alpha = detents.scrimAlphaFor(sheet.translationY)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracker?.addMovement(event)
                    tracker?.computeCurrentVelocity(1000)
                    val velocity = tracker?.yVelocity ?: 0f
                    tracker?.recycle()
                    tracker = null
                    detents.settle(
                        sheet.translationY, velocity,
                        canDismiss = event.actionMasked == MotionEvent.ACTION_UP,
                        onDismiss = onDismiss
                    )
                    true
                }
                else -> false
            }
        }
    }

    /** Gọi sau khi caller đã đặt cờ closing để ngăn nhiều lần đóng chồng nhau. */
    fun close(
        dialog: Dialog,
        sheet: View?,
        scrim: View?,
        dp: (Int) -> Int,
        velocity: Float = 0f
    ) {
        if (sheet == null || scrim == null || !dialog.isShowing || sheet.height <= 0) {
            dialog.dismiss()
            return
        }
        sheet.pivotX = sheet.width * 0.5f
        sheet.pivotY = (sheet.height - sheet.translationY.coerceAtLeast(0f)).coerceAtLeast(1f)
        val offscreen = sheet.height.toFloat() + dp(EXIT_OFFSET_DP)
        val targetY = if (velocity > 0f) offscreen else minOf(offscreen, sheet.translationY + dp(ENTER_OFFSET_DP))
        AnimationSystem.fade(scrim, 0f, AnimationSystem.DISMISS)
        AnimationSystem.fade(sheet, 0f, AnimationSystem.DISMISS)
        if (velocity <= 0f) {
            AnimationSystem.spring(sheet, DynamicAnimation.SCALE_X, AnimationSystem.SURFACE_SCALE, AnimationSystem.DISMISS)
            AnimationSystem.spring(sheet, DynamicAnimation.SCALE_Y, AnimationSystem.SURFACE_SCALE, AnimationSystem.DISMISS)
        }
        AnimationSystem.spring(
            sheet,
            DynamicAnimation.TRANSLATION_Y,
            targetY,
            AnimationSystem.DISMISS,
            velocity
        ) { if (dialog.isShowing) dialog.dismiss() }
        // Fallback nếu view rời cửa sổ hoặc spring bị hủy giữa chừng.
        scrim.postDelayed({ if (dialog.isShowing) dialog.dismiss() }, CLOSE_FALLBACK_MS)
    }

    /** Cấu hình trong suốt/edge-to-edge giống nhau cho mọi cửa sổ sheet của Summit. */
    fun configureWindow(window: Window, contentRoot: View, isNight: Boolean) {
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setWindowAnimations(0)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Decor fitting controls the content inside the window. The WindowManager must
        // also lay out the window itself behind the system bars, including for dialogs.
        val attrs = window.attributes
        if (attrs.fitInsetsTypes != 0 ||
            attrs.layoutInDisplayCutoutMode != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        ) {
            attrs.setFitInsetsTypes(0)
            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            window.attributes = attrs
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, contentRoot).isAppearanceLightNavigationBars = !isNight
    }
}
