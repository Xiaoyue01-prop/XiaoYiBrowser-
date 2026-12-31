package com.example.webedge

import android.animation.ValueAnimator
import android.view.View
import android.widget.FrameLayout
import eightbitlab.com.blurview.BlurView

/** Reader's horizontal adapter for the same two-shape optical sampler used by rail fusion.
 * Real controls stay in a fixed-size overlay; the article and its viewport are never resized.
 */
internal class ReaderReachFusion(
    private val bar: FrameLayout,
    private val back: FrameLayout,
    private val pill: FrameLayout,
    private val sampler: LiquidGlassBlurView,
    private val gap: Int,
    private val density: Float,
    initial: GripSide,
) {
    private val backGlass = back.getChildAt(0) as BlurView
    private val pillGlass = pill.getChildAt(0) as BlurView
    private val backIcon = back.getChildAt(1)
    private val frame = RailFusionRenderer.Frame()
    private var settled = initial
    private var generation = 0
    private var spring: AnimationSystem.FloatSpringHandle? = null
    private var optical = false
    private var compactProgress = 0f
    var moving = false
        private set

    init {
        bar.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (l != ol || t != ot || r != or || b != ob) cancel()
            else if (!moving) applyCompact(compactProgress)
        }
    }

    private fun position(side: GripSide) = ReaderReachPlacement.at(side, bar.width, back.width, pill.width, gap)
    private fun setPositions(b: Float, p: Float) {
        back.translationX = b - back.left
        pill.translationX = p - pill.left
    }
    private fun place(side: GripSide) {
        if (bar.width == 0 || back.width == 0 || pill.width == 0) return
        val pos = position(side)
        setPositions(pos.back, pos.pill)
    }

    private fun setOptical(active: Boolean) {
        if (active == optical) return
        optical = active
        backGlass.visibility = if (active) View.INVISIBLE else View.VISIBLE
        pillGlass.visibility = if (active) View.INVISIBLE else View.VISIBLE
        backGlass.setBlurAutoUpdate(!active)
        pillGlass.setBlurAutoUpdate(!active)
        sampler.visibility = if (active) View.VISIBLE else View.INVISIBLE
        if (!active) sampler.clearFusionFrame()
    }

    private val bridge = LiquidFusionGeometry.Bridge()

    /** Hút nút Back vào viên thuốc Reader (và nhả ngược ra) bằng cầu kính lỏng chung. */
    fun applyCompact(progress: Float) {
        if (moving) return
        val p = progress.coerceIn(0f, 1f)
        compactProgress = p
        if (bar.width == 0 || back.width == 0 || pill.width == 0) return
        val pos = position(settled)
        val scale = 1f - .14f * LiquidFusionGeometry.pillShrink(p)
        pill.pivotX = if (settled == GripSide.LEFT) 0f else pill.width.toFloat()
        pill.pivotY = pill.height * .5f
        pill.scaleX = scale
        pill.scaleY = scale

        val pillVisualWidth = pill.width * scale
        val pillVisualLeft = if (settled == GripSide.LEFT) pos.pill else pos.pill + pill.width * (1f - scale)
        val pillCenterX = pillVisualLeft + pillVisualWidth * .5f
        val pillCenterY = pill.top + pill.height * .5f
        val absorbedBackLeft = pillCenterX - back.width * .5f
        val backLeft = lerp(pos.back, absorbedBackLeft, p)

        setPositions(backLeft, pos.pill)
        backIcon.alpha = LiquidFusionGeometry.iconAlpha(p)
        val clickable = p < .5f
        back.isClickable = clickable
        back.isEnabled = clickable

        if (p <= .001f || p >= .999f) {
            setOptical(false)
            val absorbed = p >= .999f
            backGlass.visibility = if (absorbed) View.INVISIBLE else View.VISIBLE
            backGlass.setBlurAutoUpdate(!absorbed)
            backGlass.alpha = if (absorbed) 0f else 1f
            return
        }

        val backScale = LiquidFusionGeometry.orbScale(p)
        val backRadius = back.width * .5f * backScale
        val backCenterX = backLeft + back.width * .5f - sampler.left
        val backCenterY = back.top + back.height * .5f - sampler.top
        val pillCenterInSampler = pillCenterX - sampler.left
        val pillHalfVisualW = pillVisualWidth * .5f
        val dir = if (backCenterX < pillCenterInSampler) 1f else -1f
        val edgeGap = if (dir > 0f) {
            ((pillCenterInSampler - pillHalfVisualW) - (backCenterX + backRadius)) / backRadius.coerceAtLeast(1f)
        } else {
            ((backCenterX - backRadius) - (pillCenterInSampler + pillHalfVisualW)) / backRadius.coerceAtLeast(1f)
        }
        LiquidFusionGeometry.evaluate(edgeGap, backRadius, bridge)

        frame.searchX = backCenterX + dir * bridge.stretchPx * .5f
        frame.searchY = backCenterY
        frame.searchRadiusX = backRadius + bridge.stretchPx * .5f
        frame.searchRadiusY = backRadius * bridge.pinchScale
        frame.search2RadiusX = 0f
        frame.search2RadiusY = 0f
        frame.railX = pillCenterInSampler
        frame.railY = pillCenterY - sampler.top
        frame.railHalfWidth = pill.width * .5f
        frame.railHalfHeight = pill.height * .5f
        frame.railScaleX = scale
        frame.railScaleY = scale
        frame.railWarpX = 0f
        frame.railWarpY = 0f
        frame.railCorner = pill.height * .5f
        frame.smoothing = bridge.smoothingPx
        frame.opticalGain = LiquidGeometry.opticalGain(1f - p)
        val ok = sampler.setFusionFrame(frame, GlassSystem.glassRimColor())
        setOptical(ok)
        backGlass.alpha = if (ok) 1f else 1f - ((p - .15f) / .70f).coerceIn(0f, 1f)
        sampler.invalidate()
    }

    private fun render(pillLeft: Float, backLeft: Float, fold: Float) {
        val f = fold.coerceIn(0f, 1f)
        setPositions(backLeft, pillLeft)
        backIcon.alpha = LiquidFusionGeometry.iconAlpha(f)
        val backScale = LiquidFusionGeometry.orbScale(f)
        val backRadius = back.width * .5f * backScale
        val backCenterX = backLeft + back.width * .5f - sampler.left
        val backCenterY = back.top + back.height * .5f - sampler.top
        val pillCenterX = pillLeft + pill.width * .5f - sampler.left
        val pillHalfW = pill.width * .5f
        val dir = if (backCenterX < pillCenterX) 1f else -1f
        val edgeGap = if (dir > 0f) {
            ((pillCenterX - pillHalfW) - (backCenterX + backRadius)) / backRadius.coerceAtLeast(1f)
        } else {
            ((backCenterX - backRadius) - (pillCenterX + pillHalfW)) / backRadius.coerceAtLeast(1f)
        }
        LiquidFusionGeometry.evaluate(edgeGap, backRadius, bridge)

        // One shared optical layer renders the smooth union; no internal rim.
        frame.searchX = backCenterX + dir * bridge.stretchPx * .5f
        frame.searchY = backCenterY
        frame.searchRadiusX = backRadius + bridge.stretchPx * .5f
        frame.searchRadiusY = backRadius * bridge.pinchScale
        frame.search2RadiusX = 0f
        frame.search2RadiusY = 0f
        frame.railX = pillCenterX
        frame.railY = pill.top + pill.height * .5f - sampler.top
        frame.railHalfWidth = pillHalfW
        frame.railHalfHeight = pill.height * .5f
        frame.railScaleX = 1f
        frame.railScaleY = 1f
        frame.railWarpX = 0f
        frame.railWarpY = 0f
        frame.railCorner = pill.height * .5f
        frame.smoothing = bridge.smoothingPx
        frame.opticalGain = LiquidGeometry.opticalGain(1f - f)
        val ok = sampler.setFusionFrame(frame, GlassSystem.glassRimColor())
        setOptical(ok)
        // Software/unsupported GPU: retain real glass; fade only the absorbed Back surface.
        backGlass.alpha = if (ok) 1f else 1f - ((f - .15f) / .70f).coerceIn(0f, 1f)
        sampler.invalidate()
    }

    private val frameRateOwner = Any()

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    fun cancel() {
        generation++
        spring?.cancel(); spring = null
        if (moving) AnimationSystem.releaseFrameRate(bar, frameRateOwner)
        moving = false
        setOptical(false)
        applyCompact(compactProgress)
    }

    fun move(side: GripSide, allowed: () -> Boolean, committed: () -> Unit) {
        if (moving || side == settled || side == GripSide.UNKNOWN || !allowed() ||
            bar.width < back.width + gap + pill.width || back.width == 0 || pill.width == 0) return
        compactProgress = 0f
        pill.scaleX = 1f
        pill.scaleY = 1f
        back.isClickable = true
        back.isEnabled = true
        backGlass.visibility = View.VISIBLE
        backGlass.setBlurAutoUpdate(true)
        backGlass.alpha = 1f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            settled = side; place(side); committed(); return
        }
        val source = position(settled)
        val target = position(side)
        val sourcePill = source.pill
        val sourceBack = source.back
        val targetPill = target.pill
        val targetBack = target.back
        fun absorbed(p: Float) = ReaderReachPlacement.absorbedBack(p, back.width, pill.width)
        val transfer = ReachTransfer(reopen = true)
        val id = ++generation
        moving = true
        AnimationSystem.boostFrameRate(bar, frameRateOwner)
        fun valid(): Boolean {
            if (generation != id || !moving) return false
            if (!allowed() || !bar.isAttachedToWindow) { cancel(); return false }
            return true
        }
        fun animate(spec: AnimationSystem.SpringSpec, draw: (Float) -> Unit, done: () -> Unit) {
            if (!valid()) return
            spring = AnimationSystem.springFloat(0f, 1f, spec,
                minimumVisibleChange = AnimationSystem.NORMALIZED_VALUE_MIN_CHANGE,
                onUpdate = { if (valid()) draw(it.coerceIn(0f, 1f)) },
                onEnd = { canceled, _, _ -> if (!canceled && valid()) { draw(1f); done() } })
        }
        fun unfold() {
            if (!transfer.land() || !transfer.commit(true) || !transfer.layoutReady(true)) return
            animate(LiquidFusionGeometry.EXPAND_SPEC, { t ->
                render(targetPill, lerp(absorbed(targetPill), targetBack, t), 1f - t)
            }) {
                if (transfer.opened()) {
                    settled = side
                    cancel()
                    committed()
                }
            }
        }
        fun slide() {
            if (!transfer.startSlide()) return
            animate(AnimationSystem.SETTLE, { t ->
                val p = lerp(sourcePill, targetPill, t)
                render(p, absorbed(p), 1f)
            }, ::unfold)
        }
        animate(LiquidFusionGeometry.COMPACT_SPEC, { t ->
            render(sourcePill, lerp(sourceBack, absorbed(sourcePill), t), t)
        }, ::slide)
    }
}
