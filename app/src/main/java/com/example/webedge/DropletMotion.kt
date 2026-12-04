package com.example.webedge

import android.animation.ValueAnimator
import android.graphics.Outline
import android.graphics.Path
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import androidx.core.view.OneShotPreDrawListener
import java.util.WeakHashMap

/** In-app banners use Summit's spring engine, with a virtual seed rather than an origin button. */
internal object DropletMotion {
    private val states = WeakHashMap<View, Motion>()

    private class Motion(val view: ViewGroup, val offsetDp: Float, val radiusDp: Int) {
        val density = view.resources.displayMetrics.density
        val outline = view.outlineProvider
        val clip = view.clipToOutline
        val pivotSet = view.isPivotSet
        val pivotX = view.pivotX
        val pivotY = view.pivotY
        val accessibility = view.importantForAccessibility
        val children = (1 until view.childCount).map { Child(view.getChildAt(it)) }
        val blur = view.getChildAt(0)?.let(::Child)
        var progress = 0f
        var spring: AnimationSystem.FloatSpringHandle? = null
        var closing = false
        var prepared = false
        var preDraw: OneShotPreDrawListener? = null
        var listener: View.OnAttachStateChangeListener? = null
        val path = Path()
        var rx = 0f
        var ry = 0f
        val morphOutline = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width <= 0 || view.height <= 0) return
                path.rewind()
                path.addRoundRect(0f, 0f, view.width.toFloat(), view.height.toFloat(), rx, ry, Path.Direction.CW)
                outline.setPath(path)
            }
        }
    }

    private class Child(val view: View) {
        val alpha = view.alpha
        val sx = view.scaleX
        val sy = view.scaleY
        val tx = view.translationX
        val ty = view.translationY
        val pivotSet = view.isPivotSet
        val px = view.pivotX
        val py = view.pivotY
        fun reset() {
            view.alpha = alpha; view.scaleX = sx; view.scaleY = sy
            view.translationX = tx; view.translationY = ty
            if (pivotSet) { view.pivotX = px; view.pivotY = py } else view.resetPivot()
        }
    }

    fun enter(view: ViewGroup, offsetDp: Float, radiusDp: Int = GlassSystem.Preset.TOAST.radiusDp) {
        cancel(view)
        AnimationSystem.cancel(view)
        val m = Motion(view, offsetDp, radiusDp)
        states[view] = m
        view.alpha = 0f
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        m.listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { cancel(v) }
        }.also(view::addOnAttachStateChangeListener)
        m.preDraw = OneShotPreDrawListener.add(view) {
            m.preDraw = null
            if (states[view] !== m || m.closing) return@add
            if (view.width <= 0 || view.height <= 0 || !ValueAnimator.areAnimatorsEnabled()) {
                settle(m)
                return@add
            }
            prepare(m)
            render(m, 0f)
            drive(m, 1f, AnimationSystem.SETTLE) { settle(m) }
        }
    }

    /** Called before handing a suggestion banner to OriginTransitionController. */
    fun finish(view: View) {
        val m = states[view] ?: return
        if (m.closing) return
        m.preDraw?.removeListener(); m.preDraw = null
        m.spring?.cancel(); m.spring = null
        settle(m)
    }

    fun exit(view: View, onEnd: () -> Unit) {
        val m = states[view]
        if (m == null || !view.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            cancel(view)
            onEnd()
            return
        }
        if (m.closing) return
        m.closing = true
        m.preDraw?.removeListener(); m.preDraw = null
        m.spring?.cancel(); m.spring = null
        AnimationSystem.cancel(view)
        if (!m.prepared || m.progress <= 0f) {
            cancel(view); onEnd(); return
        }
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        prepare(m)
        render(m, m.progress)
        drive(m, 0f, AnimationSystem.MENU_MORPH_CLOSE) {
            cancel(view)
            onEnd()
        }
    }

    fun cancel(view: View) {
        val m = states.remove(view) ?: return
        m.preDraw?.removeListener(); m.preDraw = null
        m.spring?.cancel(); m.spring = null
        m.listener?.let(view::removeOnAttachStateChangeListener)
        settle(m)
    }

    private fun prepare(m: Motion) {
        val v = m.view
        v.pivotX = v.width / 2f; v.pivotY = v.height / 2f
        v.outlineProvider = m.morphOutline
        v.clipToOutline = true
        m.prepared = true
    }

    private fun drive(m: Motion, target: Float, spec: AnimationSystem.SpringSpec, done: () -> Unit) {
        AnimationSystem.boostFrameRate(m.view)
        m.spring = AnimationSystem.springFloat(
            from = m.progress, to = target, spec = spec,
            minimumVisibleChange = AnimationSystem.NORMALIZED_VALUE_MIN_CHANGE,
            onUpdate = { if (states[m.view] === m) render(m, it) },
            onEnd = { canceled, _, _ ->
                if (!canceled && states[m.view] === m) {
                    m.spring = null
                    render(m, target)
                    AnimationSystem.releaseFrameRate(m.view)
                    done()
                }
            }
        )
    }

    private fun render(m: Motion, p: Float) {
        val v = m.view
        m.progress = p
        val f = DropletMotionGeometry.frame(p, v.width.toFloat().coerceAtLeast(1f),
            v.height.toFloat().coerceAtLeast(1f), 28f * m.density,
            Constants.MENU_POP_SCALE, Constants.MENU_POP_TOWARD)
        v.scaleX = f.scaleX; v.scaleY = f.scaleY
        v.translationY = m.offsetDp * m.density * f.travel
        v.alpha = f.shellAlpha
        val visibleRadius = minOf(v.width * f.scaleX, v.height * f.scaleY) / 2f
        val t = ((p - .35f) / .65f).coerceIn(0f, 1f)
        val radius = visibleRadius + (minOf(m.radiusDp * m.density, visibleRadius) - visibleRadius) * t
        m.rx = radius / f.scaleX; m.ry = radius / f.scaleY
        v.invalidateOutline()
        (v.foreground as? GlassSystem.MorphCornerRadiusTarget)
            ?.setMorphCornerRadiiPx(m.rx, m.ry)
        // Keep the blur sample fixed in window space, as in the existing Origin morph.
        m.blur?.let { b ->
            b.view.pivotX = v.pivotX - b.view.left; b.view.pivotY = v.pivotY - b.view.top
            b.view.scaleX = b.sx / f.scaleX; b.view.scaleY = b.sy / f.scaleY
            b.view.translationY = b.ty - v.translationY / f.scaleY
        }
        // Content remains proportional and only becomes visible once the shell is wide enough.
        m.children.forEach { c ->
            val uniform = minOf(f.scaleX, f.scaleY)
            c.view.pivotX = v.pivotX - c.view.left; c.view.pivotY = v.pivotY - c.view.top
            c.view.scaleX = c.sx * uniform / f.scaleX; c.view.scaleY = c.sy * uniform / f.scaleY
            c.view.alpha = c.alpha * f.contentAlpha
        }
    }

    private fun settle(m: Motion) {
        val v = m.view
        v.scaleX = 1f; v.scaleY = 1f; v.translationY = 0f; v.alpha = 1f
        v.outlineProvider = m.outline; v.clipToOutline = m.clip
        if (m.pivotSet) { v.pivotX = m.pivotX; v.pivotY = m.pivotY } else v.resetPivot()
        m.blur?.reset(); m.children.forEach { it.reset() }
        v.importantForAccessibility = m.accessibility
        (v.foreground as? GlassSystem.MorphCornerRadiusTarget)
            ?.setMorphCornerRadiusPx(m.radiusDp * m.density)
        v.invalidateOutline()
        AnimationSystem.releaseFrameRate(v)
        m.progress = 1f
    }
}
