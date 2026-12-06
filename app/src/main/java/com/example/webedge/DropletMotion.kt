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

    /** One contour renderer; only the spring and material tune differ by role. */
    enum class Preset(popResponse: Float, popDamping: Float, openResponse: Float,
                      closeResponse: Float, returnResponse: Float, val delayMs: Long,
                      val blurDp: Float) {
        TOAST(.25f, .80f, .40f, .30f, .26f, 85L, 3.5f),
        BANNER(.34f, .67f, .60f, .46f, .34f, 130L, 5f),
        DIALOG(.30f, .78f, .54f, .40f, .30f, 100L, 5f);

        val pop = AnimationSystem.SpringSpec(popResponse, popDamping)
        val open = AnimationSystem.SpringSpec(openResponse, .85f)
        val close = AnimationSystem.SpringSpec(closeResponse, 1f)
        val back = AnimationSystem.SpringSpec(returnResponse, .78f)
    }

    private class Motion(val view: ViewGroup, val offsetDp: Float, val radiusDp: Int,
                         val preset: Preset) {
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
        var contour: DropletMotionGeometry.Contour? = null
        val blurClip = blur?.view?.clipToOutline
        val morphOutline = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width <= 0 || view.height <= 0) return
                path.rewind()
                val c = contour
                if (c != null) {
                    path.addRoundRect(c.left, c.top, c.right, c.bottom, c.radius, c.radius, Path.Direction.CW)
                } else {
                    path.addRoundRect(0f, 0f, view.width.toFloat(), view.height.toFloat(), radiusDp * density, radiusDp * density, Path.Direction.CW)
                }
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

    fun enter(view: ViewGroup, offsetDp: Float, radiusDp: Int = GlassSystem.Preset.TOAST.radiusDp,
              preset: Preset = Preset.BANNER) {
        cancel(view)
        AnimationSystem.cancel(view)
        val m = Motion(view, offsetDp, radiusDp, preset)
        states[view] = m
        (m.blur?.view as? LiquidGlassBlurView)?.configureTransientMaterial(preset.blurDp)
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
            drivePop(m, 1f, m.preset.pop)
            // The same overlap and timing as the three-dot menu: launch first, then
            // begin spreading while the pop spring is still travelling.
            val begin = Runnable {
                m.delayedMorph = null
                if (states[view] !== m || m.closing) return@Runnable
                driveMorph(m, 1f, m.preset.open) {
                    stopSprings(m)
                    settle(m)
                }
            }
            m.delayedMorph = begin
            view.postDelayed(begin, m.preset.delayMs)
        }
    }

    fun acceptsInput(view: View): Boolean = states[view]?.let {
        !it.closing && (it.settled || it.progress >= .90f)
    } ?: true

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
            driveMorph(m, 0f, m.preset.close) {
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
        m.blur?.view?.clipToOutline = false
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
        drivePop(m, 0f, m.preset.back) {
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
        renderContour(m, f)
    }

    /** One moving contour for clip, rim and optics; blur stays at its real window position. */
    private fun renderContour(m: Motion, f: DropletMotionGeometry.Frame) {
        val v = m.view
        val w = v.width.toFloat().coerceAtLeast(1f)
        val h = v.height.toFloat().coerceAtLeast(1f)
        val c = DropletMotionGeometry.contour(f, w, h, m.progress, m.popOffset, m.radiusDp * m.density)
        m.contour = c
        v.alpha = f.shellAlpha
        v.invalidateOutline()
        (v.foreground as? GlassSystem.MorphBoundsTarget)?.setMorphBounds(c.left, c.top, c.right, c.bottom, c.radius)
        (m.blur?.view as? LiquidGlassBlurView)?.setMovingContour(c)
        val uniform = minOf((c.right - c.left) / w, (c.bottom - c.top) / h)
        val dx = (c.left + c.right - w) / 2f
        val dy = (c.top + c.bottom - h) / 2f
        m.children.forEach { child ->
            child.view.pivotX = w / 2f - child.view.left
            child.view.pivotY = h / 2f - child.view.top
            child.view.scaleX = child.sx * uniform
            child.view.scaleY = child.sy * uniform
            child.view.translationX = child.tx + dx
            child.view.translationY = child.ty + dy
            child.view.alpha = child.alpha * f.contentAlpha
        }
    }

    private fun settle(m: Motion) {
        val v = m.view
        v.scaleX = 1f; v.scaleY = 1f; v.translationX = 0f; v.translationY = 0f; v.alpha = 1f
        v.outlineProvider = m.outline; v.clipToOutline = m.clip
        if (m.pivotSet) { v.pivotX = m.pivotX; v.pivotY = m.pivotY } else v.resetPivot()
        m.contour = null
        (v.foreground as? GlassSystem.MorphBoundsTarget)?.clearMorphBounds()
        (m.blur?.view as? LiquidGlassBlurView)?.setMovingContour(null)
        m.blurClip?.let { m.blur?.view?.clipToOutline = it }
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
