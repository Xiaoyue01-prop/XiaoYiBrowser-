package com.example.webedge

import android.animation.ValueAnimator
import android.view.View
import android.widget.FrameLayout
import eightbitlab.com.blurview.BlurView
import kotlin.math.abs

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
    var moving = false
        private set

    init {
        bar.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (l != ol || t != ot || r != or || b != ob) cancel()
            else if (!moving) place(settled)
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

    private fun render(pillLeft: Float, backLeft: Float, fold: Float) {
        val f = fold.coerceIn(0f, 1f)
        setPositions(backLeft, pillLeft)
        backIcon.alpha = 1f - ((f - .25f) / .55f).coerceIn(0f, 1f)
        // One shared optical layer renders the smooth union; no internal rim.
        frame.searchX = backLeft + back.width * .5f - sampler.left
        frame.searchY = back.top + back.height * .5f - sampler.top
        frame.searchRadiusX = back.width * .5f
        frame.searchRadiusY = back.height * .5f
        frame.railX = pillLeft + pill.width * .5f - sampler.left
        frame.railY = pill.top + pill.height * .5f - sampler.top
        frame.railHalfWidth = pill.width * .5f
        frame.railHalfHeight = pill.height * .5f
        frame.railCorner = pill.height * .5f
        // Bridge grows only as the shapes approach. When absorbed, the circle is inside the capsule.
        frame.smoothing = (density * (1f + 13f * (1f - abs(2f * f - 1f)))).coerceAtLeast(1f)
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
        backGlass.alpha = 1f
        backIcon.alpha = 1f
        place(settled)
    }

    fun move(side: GripSide, allowed: () -> Boolean, committed: () -> Unit) {
        if (moving || side == settled || side == GripSide.UNKNOWN || !allowed() ||
            bar.width < back.width + gap + pill.width || back.width == 0 || pill.width == 0) return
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
            animate(AnimationSystem.MENU_MORPH, { t ->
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
        animate(AnimationSystem.MENU_MORPH_CLOSE, { t ->
            render(sourcePill, lerp(sourceBack, absorbed(sourcePill), t), t)
        }, ::slide)
    }
}
