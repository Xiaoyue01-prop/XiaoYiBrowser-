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
        var popProgress = 0f
        var popOffset = DropletMotionGeometry.Offset(0f, 0f)
        var popSpring: AnimationSystem.FloatSpringHandle? = null
        var morphSpring: AnimationSystem.FloatSpringHandle? = null
        var delayedMorph: Runnable? = null
        var popBackStarted = false
        var popBackDone = false
        var morphCloseDone = false
        var closeEnd: (() -> Unit)? = null
        var closing = false
        var prepared = false
        var settled = false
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
            updatePopOffset(m)
            prepare(m)
            render(m)
            AnimationSystem.boostFrameRate(view)
            drivePop(m, 1f, AnimationSystem.MENU_POP)
            // The same overlap and timing as the three-dot menu: launch first, then
            // begin spreading while the pop spring is still travelling.
            val begin = Runnable {
                m.delayedMorph = null
                if (states[view] !== m || m.closing) return@Runnable
                driveMorph(m, 1f, AnimationSystem.MENU_MORPH) {
                    stopSprings(m)
                    settle(m)
                }
            }
            m.delayedMorph = begin
            view.postDelayed(begin, Constants.MENU_POP_DELAY_MS)
        }
    }

    /** Called before handing a suggestion banner to OriginTransitionController. */
    fun finish(view: View) {
        val m = states[view] ?: return
        if (m.closing) return
        m.preDraw?.removeListener(); m.preDraw = null
        stopSprings(m)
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
        stopSprings(m)
        AnimationSystem.cancel(view)
        if (!m.prepared || (m.progress <= 0f && m.popProgress <= 0f)) {
            cancel(view); onEnd(); return
        }
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        // If the settled layout moved (rotation / insets), derive a fresh inward
        // vector. During an interrupted opening keep the actual current vector.
        if (m.settled) updatePopOffset(m)
        prepare(m)
        m.closeEnd = onEnd
        AnimationSystem.boostFrameRate(view)
        render(m)
        if (m.progress <= 0f) {
            m.morphCloseDone = true
            startPopBack(m)
        } else {
            driveMorph(m, 0f, AnimationSystem.MENU_MORPH_CLOSE) {
                m.morphCloseDone = true
                startPopBack(m)
                finishCloseIfReady(m)
            }
        }
    }

    fun cancel(view: View) {
        val m = states.remove(view) ?: return
        m.preDraw?.removeListener(); m.preDraw = null
        stopSprings(m)
        m.closeEnd = null
        m.listener?.let(view::removeOnAttachStateChangeListener)
        settle(m)
    }

    private fun stopSprings(m: Motion) {
        m.delayedMorph?.let(m.view::removeCallbacks)
        m.delayedMorph = null
        m.popSpring?.cancel(); m.popSpring = null
        m.morphSpring?.cancel(); m.morphSpring = null
    }

    private fun updatePopOffset(m: Motion) {
        val v = m.view
        val root = v.rootView
        val cardLocation = IntArray(2)
        val rootLocation = IntArray(2)
        v.getLocationOnScreen(cardLocation)
        root.getLocationOnScreen(rootLocation)
        // Both points use screen coordinates; the root is the full app window,
        // not the local banner holder or the center of the capsule itself.
        m.popOffset = DropletMotionGeometry.inwardOffset(
            cardLocation[0] + v.width / 2f, cardLocation[1] + v.height / 2f,
            rootLocation[0] + root.width / 2f, rootLocation[1] + root.height / 2f,
            m.offsetDp * m.density, Constants.MENU_POP_TOWARD, 4f * m.density
        )
    }

    private fun prepare(m: Motion) {
        val v = m.view
        v.pivotX = v.width / 2f; v.pivotY = v.height / 2f
        v.outlineProvider = m.morphOutline
        v.clipToOutline = true
        m.prepared = true
        m.settled = false
    }

    private fun drivePop(m: Motion, target: Float, spec: AnimationSystem.SpringSpec, done: (() -> Unit)? = null) {
        m.popSpring?.cancel()
        m.popSpring = AnimationSystem.springFloat(
            from = m.popProgress, to = target, spec = spec,
            minimumVisibleChange = AnimationSystem.NORMALIZED_VALUE_MIN_CHANGE,
            onUpdate = { if (states[m.view] === m) { m.popProgress = it; render(m) } },
            onEnd = { canceled, _, _ ->
                if (!canceled && states[m.view] === m) {
                    m.popSpring = null
                    m.popProgress = target
                    render(m)
                    done?.invoke()
                }
            }
        )
    }

    private fun driveMorph(m: Motion, target: Float, spec: AnimationSystem.SpringSpec, done: () -> Unit) {
        m.morphSpring?.cancel()
        m.morphSpring = AnimationSystem.springFloat(
            from = m.progress, to = target, spec = spec,
            minimumVisibleChange = AnimationSystem.NORMALIZED_VALUE_MIN_CHANGE,
            onUpdate = {
                if (states[m.view] === m) {
                    m.progress = it
                    render(m)
                    // As in OriginTransitionController, the return hop begins
                    // before the morph finishes, avoiding a stop in mid-air.
                    if (m.closing && it < .45f) startPopBack(m)
                }
            },
            onEnd = { canceled, _, _ ->
                if (!canceled && states[m.view] === m) {
                    m.morphSpring = null
                    m.progress = target
                    render(m)
                    done()
                }
            }
        )
    }

    private fun startPopBack(m: Motion) {
        if (m.popBackStarted) return
        m.popBackStarted = true
        drivePop(m, 0f, AnimationSystem.MENU_POP_BACK) {
            m.popBackDone = true
            finishCloseIfReady(m)
        }
    }

    private fun finishCloseIfReady(m: Motion) {
        if (!m.morphCloseDone || !m.popBackDone || states[m.view] !== m) return
        val end = m.closeEnd
        m.closeEnd = null
        cancel(m.view)
        end?.invoke()
    }

    private fun render(m: Motion) {
        val v = m.view
        val p = m.progress
        val f = DropletMotionGeometry.frame(m.popProgress, p, v.width.toFloat().coerceAtLeast(1f),
            v.height.toFloat().coerceAtLeast(1f), 28f * m.density, Constants.MENU_POP_SCALE)
        v.scaleX = f.scaleX; v.scaleY = f.scaleY
        v.translationX = m.popOffset.x * f.travel
        v.translationY = m.popOffset.y * f.travel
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
            b.view.translationX = b.tx - v.translationX / f.scaleX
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
        v.scaleX = 1f; v.scaleY = 1f; v.translationX = 0f; v.translationY = 0f; v.alpha = 1f
        v.outlineProvider = m.outline; v.clipToOutline = m.clip
        if (m.pivotSet) { v.pivotX = m.pivotX; v.pivotY = m.pivotY } else v.resetPivot()
        m.blur?.reset(); m.children.forEach { it.reset() }
        v.importantForAccessibility = m.accessibility
        (v.foreground as? GlassSystem.MorphCornerRadiusTarget)
            ?.setMorphCornerRadiusPx(m.radiusDp * m.density)
        v.invalidateOutline()
        AnimationSystem.releaseFrameRate(v)
        m.progress = 1f
        m.popProgress = 1f
        m.settled = true
    }
}
