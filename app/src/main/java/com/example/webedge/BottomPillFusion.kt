package com.example.webedge

import android.animation.ValueAnimator
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import eightbitlab.com.blurview.BlurView

/**
 * Liquid fusion cho thanh dưới dọc: khi cuộn thu gọn (compact) hoặc mở rộng lại,
 * cả hai nút tròn hai bên (Orb bên trái và nút ba chấm bên phải) hút vào / nhả ra khỏi
 * viên thuốc địa chỉ ở giữa qua một lớp kính lỏng AGSL thống nhất không có viền cắt bên trong.
 */
internal class BottomPillFusion(
    private val bar: View,
    private val urlPillFrame: FrameLayout,
    private val urlBar: View,
    private val menuBtn: FrameLayout,
    private val sampler: LiquidGlassBlurView,
    private val density: Float,
    private val orbProvider: () -> FrameLayout?,
) {
    private val frame = RailFusionRenderer.Frame()
    private val samplerLoc = IntArray(2)
    private val pillLoc = IntArray(2)
    private val orbLoc = IntArray(2)
    private val menuLoc = IntArray(2)
    private val pad = (12f * density).toInt()
    private val frameRateOwner = Any()

    private var spring: AnimationSystem.FloatSpringHandle? = null
    private var progress = 0f
    private var optical = false
    private var hiddenOrbGlass: BlurView? = null
    private var hiddenMenuGlass: BlurView? = null
    private var hiddenPillGlass: BlurView? = null
    private var activeOrb: FrameLayout? = null
    private var leftDx = 0f
    private var leftDy = 0f
    private var rightDx = 0f
    private var rightDy = 0f

    val isRunning: Boolean
        get() = spring?.isRunning == true

    init {
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncSamplerBounds() }
    }

    private fun syncSamplerBounds() {
        val barLp = bar.layoutParams as? FrameLayout.LayoutParams ?: return
        val samplerLp = sampler.layoutParams as? FrameLayout.LayoutParams ?: return
        val h = bar.height
        if (h <= 0) return
        val targetHeight = h + 2 * pad
        val targetBottom = (barLp.bottomMargin - pad).coerceAtLeast(0)
        if (samplerLp.height != targetHeight || samplerLp.bottomMargin != targetBottom ||
            samplerLp.gravity != Gravity.BOTTOM) {
            samplerLp.width = FrameLayout.LayoutParams.MATCH_PARENT
            samplerLp.height = targetHeight
            samplerLp.gravity = Gravity.BOTTOM
            samplerLp.bottomMargin = targetBottom
            sampler.layoutParams = samplerLp
        }
    }

    private fun setOptical(active: Boolean) {
        if (active == optical) return
        optical = active
        if (active) {
            val pillGlass = urlPillFrame.getChildAt(0) as? BlurView
            val menuGlass = menuBtn.getChildAt(0) as? BlurView
            val orbGlass = activeOrb?.getChildAt(0) as? BlurView
            hiddenPillGlass = pillGlass
            hiddenMenuGlass = menuGlass
            hiddenOrbGlass = orbGlass
            pillGlass?.let { it.visibility = View.INVISIBLE; it.setBlurAutoUpdate(false) }
            menuGlass?.let { it.visibility = View.INVISIBLE; it.setBlurAutoUpdate(false) }
            orbGlass?.let { it.visibility = View.INVISIBLE; it.setBlurAutoUpdate(false) }
            sampler.visibility = View.VISIBLE
        } else {
            sampler.visibility = View.INVISIBLE
            sampler.clearFusionFrame()
            hiddenPillGlass?.let { it.visibility = View.VISIBLE; it.setBlurAutoUpdate(true) }
            hiddenMenuGlass?.let { it.visibility = View.VISIBLE; it.setBlurAutoUpdate(true) }
            hiddenOrbGlass?.let { it.visibility = View.VISIBLE; it.setBlurAutoUpdate(true) }
            hiddenPillGlass = null
            hiddenMenuGlass = null
            hiddenOrbGlass = null
        }
    }

    private fun layoutDelta(view: View, anchor: View, outViewLoc: IntArray, outAnchorLoc: IntArray): Pair<Float, Float> {
        val vx = view.translationX; val vy = view.translationY
        val vsx = view.scaleX; val vsy = view.scaleY
        val ax = anchor.translationX; val ay = anchor.translationY
        val asx = anchor.scaleX; val asy = anchor.scaleY
        view.translationX = 0f; view.translationY = 0f; view.scaleX = 1f; view.scaleY = 1f
        anchor.translationX = 0f; anchor.translationY = 0f; anchor.scaleX = 1f; anchor.scaleY = 1f
        view.getLocationInWindow(outViewLoc)
        anchor.getLocationInWindow(outAnchorLoc)
        view.translationX = vx; view.translationY = vy; view.scaleX = vsx; view.scaleY = vsy
        anchor.translationX = ax; anchor.translationY = ay; anchor.scaleX = asx; anchor.scaleY = asy
        val dx = (outAnchorLoc[0] + anchor.width * .5f) - (outViewLoc[0] + view.width * .5f)
        val dy = (outAnchorLoc[1] + anchor.height * .5f) - (outViewLoc[1] + view.height * .5f)
        return dx to dy
    }

    private fun setChildrenAlpha(container: FrameLayout, alpha: Float) {
        for (i in 1 until container.childCount) {
            container.getChildAt(i).alpha = alpha
        }
    }

    private fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun render(value: Float) {
        val p = value.coerceIn(0f, 1f)
        progress = p
        // Giữ mép pill gần nguyên trong đoạn đầu để 2 orb chạm vào và kéo cầu kính lỏng rõ rệt.
        val pillShrink = smooth((p - 0.14f) / 0.86f)
        val pillScaleX = 1f - 0.42f * pillShrink
        val pillScaleY = 1f - 0.38f * pillShrink
        urlPillFrame.pivotX = urlPillFrame.width * .5f
        urlPillFrame.pivotY = urlPillFrame.height * .5f
        urlPillFrame.scaleX = pillScaleX
        urlPillFrame.scaleY = pillScaleY
        val barScale = 1f + 0.20f * pillShrink
        urlBar.scaleX = barScale
        urlBar.scaleY = barScale

        val orb = activeOrb?.takeIf { it.isAttachedToWindow && it.visibility == View.VISIBLE }
        val iconAlpha = 1f - ((p - 0.18f) / 0.42f).coerceIn(0f, 1f)
        // Giữ gần nguyên bán kính khi băng qua khe hở để tạo cầu kính lỏng dày, rồi thu gọn khi chìm vào pill.
        val orbScale = 1f - 0.46f * ((p - 0.48f) / 0.52f).coerceIn(0f, 1f)

        menuBtn.translationX = rightDx * p
        menuBtn.translationY = rightDy * p
        menuBtn.scaleX = orbScale
        menuBtn.scaleY = orbScale
        setChildrenAlpha(menuBtn, iconAlpha)

        if (orb != null) {
            orb.translationX = leftDx * p
            orb.translationY = leftDy * p
            orb.scaleX = orbScale
            orb.scaleY = orbScale
            setChildrenAlpha(orb, iconAlpha)
        }

        if (p <= 0.001f || p >= 0.999f) {
            setOptical(false)
            val compact = p >= 0.999f
            if (compact) {
                menuBtn.alpha = 0f
                menuBtn.scaleX = AnimationSystem.COLLAPSE_SCALE
                menuBtn.scaleY = AnimationSystem.COLLAPSE_SCALE
                setChildrenAlpha(menuBtn, 1f)
                if (orb != null) {
                    orb.alpha = 0f
                    orb.scaleX = AnimationSystem.COLLAPSE_SCALE
                    orb.scaleY = AnimationSystem.COLLAPSE_SCALE
                    setChildrenAlpha(orb, 1f)
                }
            } else {
                menuBtn.translationX = 0f
                menuBtn.translationY = 0f
                menuBtn.scaleX = 1f
                menuBtn.scaleY = 1f
                menuBtn.alpha = 1f
                setChildrenAlpha(menuBtn, 1f)
                if (orb != null) {
                    orb.translationX = 0f
                    orb.translationY = 0f
                    orb.scaleX = 1f
                    orb.scaleY = 1f
                    orb.alpha = 1f
                    setChildrenAlpha(orb, 1f)
                }
            }
            return
        }

        sampler.translationY = bar.translationY
        sampler.getLocationInWindow(samplerLoc)
        urlPillFrame.getLocationInWindow(pillLoc)
        menuBtn.getLocationInWindow(menuLoc)

        val pillHalfVisualW = urlPillFrame.width * pillScaleX * .5f
        val pillCenterX = pillLoc[0] + pillHalfVisualW - samplerLoc[0]
        val pillCenterY = pillLoc[1] + urlPillFrame.height * pillScaleY * .5f - samplerLoc[1]
        val menuRadius = menuBtn.width * .5f * orbScale
        val menuCenterX = menuLoc[0] + menuRadius - samplerLoc[0]
        val menuCenterY = menuLoc[1] + menuBtn.height * .5f * orbScale - samplerLoc[1]
        val rightGap = ((menuCenterX - menuRadius) - (pillCenterX + pillHalfVisualW)) / menuRadius.coerceAtLeast(1f)

        var activeGap = rightGap
        var orbCenterX = 0f
        var orbCenterY = 0f
        var orbRadius = menuRadius
        if (orb != null) {
            orb.getLocationInWindow(orbLoc)
            orbRadius = orb.width * .5f * orbScale
            orbCenterX = orbLoc[0] + orbRadius - samplerLoc[0]
            orbCenterY = orbLoc[1] + orb.height * .5f * orbScale - samplerLoc[1]
            val leftGap = ((pillCenterX - pillHalfVisualW) - (orbCenterX + orbRadius)) / orbRadius.coerceAtLeast(1f)
            activeGap = minOf(leftGap, rightGap)
        }

        // Độ căng bề mặt theo khoảng hở mép-tới-mép giống RailFusionGeometry:
        // tạo cổ đồng hồ cát dày và kéo giọt nước hướng về mép pill.
        val approach = smooth(1f - (activeGap + 0.05f) / 0.72f)
        val inside = smooth((activeGap + 0.75f) / 0.55f)
        val bridge = approach * inside
        val stretch = orbRadius * 0.24f * bridge
        val pinch = 1f - 0.04f * bridge

        if (orb != null) {
            frame.searchX = orbCenterX + stretch * .5f
            frame.searchY = orbCenterY
            frame.searchRadiusX = orbRadius + stretch * .5f
            frame.searchRadiusY = orbRadius * pinch
            frame.search2X = menuCenterX - stretch * .5f
            frame.search2Y = menuCenterY
            frame.search2RadiusX = menuRadius + stretch * .5f
            frame.search2RadiusY = menuRadius * pinch
        } else {
            frame.searchX = menuCenterX - stretch * .5f
            frame.searchY = menuCenterY
            frame.searchRadiusX = menuRadius + stretch * .5f
            frame.searchRadiusY = menuRadius * pinch
            frame.search2RadiusX = 0f
            frame.search2RadiusY = 0f
        }

        frame.railX = pillCenterX
        frame.railY = pillCenterY
        frame.railHalfWidth = urlPillFrame.width * .5f
        frame.railHalfHeight = urlPillFrame.height * .5f
        frame.railScaleX = pillScaleX
        frame.railScaleY = pillScaleY
        frame.railWarpX = 0f
        frame.railWarpY = 0f
        frame.railCorner = urlPillFrame.height * .5f
        frame.smoothing = (orbRadius * (0.10f + 0.88f * bridge)).coerceAtLeast(1f)
        frame.opticalGain = LiquidGeometry.opticalGain(1f - p)

        val ok = sampler.setFusionFrame(frame, GlassSystem.glassRimColor())
        setOptical(ok)
        val fallbackAlpha = if (ok) 1f else 1f - ((p - 0.15f) / 0.70f).coerceIn(0f, 1f)
        menuBtn.alpha = fallbackAlpha
        if (orb != null) orb.alpha = fallbackAlpha
        if (ok) sampler.invalidate()
    }

    /** Chạy hiệu ứng hút/nhả 2 nút tròn vào/khỏi viên thuốc. Trả về true nếu đã đảm nhận animation. */
    fun animateTo(compact: Boolean, onSettled: () -> Unit): Boolean {
        if (!urlPillFrame.isAttachedToWindow || urlPillFrame.width <= 0 || menuBtn.width <= 0) return false
        syncSamplerBounds()
        spring?.cancel()
        spring = null
        AnimationSystem.cancel(urlPillFrame)
        AnimationSystem.cancel(urlBar)
        AnimationSystem.cancel(menuBtn)
        val orb = orbProvider()?.takeIf { it.isAttachedToWindow && it.width > 0 && it.visibility == View.VISIBLE }
        activeOrb = orb
        if (orb != null) {
            AnimationSystem.cancel(orb)
            val (dx, dy) = layoutDelta(orb, urlPillFrame, orbLoc, pillLoc)
            leftDx = dx
            leftDy = dy
        }
        val (rdx, rdy) = layoutDelta(menuBtn, urlPillFrame, menuLoc, pillLoc)
        rightDx = rdx
        rightDy = rdy

        val target = if (compact) 1f else 0f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            render(target)
            onSettled()
            return true
        }
        // Nhịp êm kiểu thanh dọc xoay ngang để mắt nhìn rõ cầu kính lỏng kéo giãn và tách giọt.
        val spec = if (compact) AnimationSystem.SpringSpec(0.56f, 0.88f) else AnimationSystem.SpringSpec(0.60f, 0.82f)
        AnimationSystem.boostFrameRate(bar, frameRateOwner)
        spring = AnimationSystem.springFloat(
            from = progress,
            to = target,
            spec = spec,
            minimumVisibleChange = AnimationSystem.NORMALIZED_VALUE_MIN_CHANGE,
            onUpdate = { render(it) },
            onEnd = { canceled, _, _ ->
                AnimationSystem.releaseFrameRate(bar, frameRateOwner)
                if (!canceled) {
                    render(target)
                    onSettled()
                }
            }
        )
        return true
    }

    fun cancel(resetProgress: Boolean = false) {
        spring?.cancel()
        spring = null
        AnimationSystem.releaseFrameRate(bar, frameRateOwner)
        setOptical(false)
        setChildrenAlpha(menuBtn, 1f)
        activeOrb?.let { setChildrenAlpha(it, 1f) }
        activeOrb = null
        if (resetProgress) progress = 0f
    }
}
