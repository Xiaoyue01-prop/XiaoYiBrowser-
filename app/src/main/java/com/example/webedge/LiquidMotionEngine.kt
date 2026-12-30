package com.example.webedge

import android.animation.ValueAnimator
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import androidx.core.view.OneShotPreDrawListener
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.abs

/** One transition owner per surface, including the interval before its first layout. */
internal object LiquidMotionEngine {
    enum class Preset(
        val open: AnimationSystem.SpringSpec,
        val close: AnimationSystem.SpringSpec,
        val pop: AnimationSystem.SpringSpec,
    ) {
        MENU(
            AnimationSystem.MENU_MORPH,
            AnimationSystem.MENU_MORPH_CLOSE,
            AnimationSystem.MENU_POP,
        ),
        CAPSULE(
            AnimationSystem.SETTLE,
            AnimationSystem.MENU_MORPH_CLOSE,
            AnimationSystem.MENU_POP,
        ),
        BANNER(
            AnimationSystem.SpringSpec(.60f, .85f),
            AnimationSystem.SpringSpec(.46f, 1f),
            AnimationSystem.SpringSpec(.34f, .67f),
        ),
        TOAST(
            AnimationSystem.SpringSpec(.40f, .85f),
            AnimationSystem.SpringSpec(.30f, 1f),
            AnimationSystem.SpringSpec(.25f, .80f),
        ),
        DIALOG(
            AnimationSystem.SpringSpec(.54f, .85f),
            AnimationSystem.DISMISS,
            AnimationSystem.SpringSpec(.30f, .78f),
        ),
    }

    private val Preset.isTransient: Boolean
        get() = this == Preset.BANNER || this == Preset.TOAST || this == Preset.DIALOG

    private val sessions = mutableMapOf<View, Session>()
    private val pending = mutableMapOf<View, OneShotPreDrawListener>()
    private val droplets = mutableMapOf<View, DropletRun>()
    private val hidden = WeakHashMap<View, Source>()

    private class DropletRun(
        val droplet: View,
        val parent: ViewGroup,
        val animator: ValueAnimator,
        val frameRateOwner: Any,
        var cancelled: Boolean = false,
    )

    private class Source(val alpha: Float, var owners: Int = 0)

    private class Session(
        val view: View,
        val renderer: GlassMorphRenderer,
        var anchor: RectF,
        var source: WeakReference<View>?,
        val radius: Float,
        val capsule: Boolean,
        val preset: Preset,
        val growth: Float,
        val fraction: Float,
        val cap: Float,
        val start: Float,
        val span: Float,
        // A geometric seed, never a real source: the search pill must stay visible.
        val upperEdgeAnchor: WeakReference<View>?,
        val hideVirtualSeed: Boolean,
        val followLayout: Boolean,
        val finishWhenSourceLands: Boolean,
        val allowSoftDeformation: Boolean = true,
    ) : View.OnAttachStateChangeListener {
        var originRadius = minOf(anchor.width(), anchor.height()) / 2
        var dirty = false
        val preDraw =
            android.view.ViewTreeObserver.OnPreDrawListener {
                if (dirty || followLayout) {
                    dirty = false
                    // The IME can move the pill during the same morph.
                    if (upperEdgeAnchor != null || followLayout) refresh(this)
                    draw(this)
                    if (finishWhenSourceLands && dismissing && sourceHasLanded()) {
                        completion?.invoke()
                    }
                }
                true
            }

        private fun sourceHasLanded(): Boolean {
            val src = source?.get() ?: return false
            val base = sourceBase ?: return false
            val pixel = view.resources.displayMetrics.density
            // The source is fully opaque and already within one dp of its resting shape.
            return view.alpha <= .001f && abs(src.translationX - base[0]) <= pixel &&
                abs(src.translationY - base[1]) <= pixel &&
                abs(src.scaleX - base[2]) * src.width <= pixel &&
                abs(src.scaleY - base[3]) * src.height <= pixel
        }

        fun changed() {
            if (!dirty) view.invalidate()
            dirty = true
        }

        var followsCenter = false
        val layoutListener =
            View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                if (l != oldL || t != oldT || r != oldR || b != oldB) {
                    refresh(this)
                    if (p != 1f || direction == 0f) draw(this)
                }
            }
        val target = RectF()
        val locationScratch = IntArray(2)
        val visibleFrameScratch = Rect()
        var offset = LiquidGeometry.Offset(0f, 0f)
        var p = 0f
        var q = 0f
        val completionGate = MotionCompletion()
        val frameRateOwner = Any()
        var direction = 1f
        var morphStartVelocity = 0f
        var pop: AnimationSystem.FloatSpringHandle? = null
        var morph: AnimationSystem.FloatSpringHandle? = null
        var delayed: Runnable? = null
        var dismissing = false
        var sourceBase: FloatArray? = null
        var sourceFadeActive = false
        // A closing handoff stays active on reversal until both layers have crossed back.
        var handoffStart = 0f
        var held = false
        var sourceScaleX = 1f
        var sourceScaleY = 1f
        var clips: List<ViewGroup> = emptyList()
        var completion: (() -> Unit)? = null

        override fun onViewAttachedToWindow(v: View) = Unit

        override fun onViewDetachedFromWindow(v: View) {
            val dismissed = if (direction == 0f) completion else null
            cancel(v)
            dismissed?.invoke()
        }
    }

    fun boundsOnScreen(view: View): RectF? {
        if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return null
        return RectF().also { readBoundsOnScreen(view, it, IntArray(2)) }
    }

    private fun readBoundsOnScreen(view: View, out: RectF, location: IntArray) {
        view.getLocationOnScreen(location)
        val x = location[0] - view.translationX - view.pivotX * (1f - view.scaleX)
        val y = location[1] - view.translationY - view.pivotY * (1f - view.scaleY)
        out.set(x, y, x + view.width, y + view.height)
    }

    private fun upperEdgeSeed(source: View, target: RectF): RectF? {
        val pill = boundsOnScreen(source) ?: return null
        val half = minOf(
            14f * source.resources.displayMetrics.density,
            pill.width() / 2f,
            pill.height() / 2f,
            target.width() / 2f,
            target.height() / 2f,
        )
        if (half <= 0f) return null
        // The bottom of the invisible seed touches the upper edge of Search Pill.
        return RectF(pill.centerX() - half, pill.top - 2f * half,
            pill.centerX() + half, pill.top)
    }

    fun open(
        view: View,
        origin: View?,
        endCornerRadiusPx: Float = 0f,
        onEnd: (() -> Unit)? = null,
        glass: View? = null,
        springSpec: AnimationSystem.SpringSpec? = null,
        contentViews: (() -> List<View>)? = null,
        contentStart: Float = .22f,
        contentSpan: Float = .45f,
        popScale: Float = Constants.MENU_POP_SCALE,
        popTowardTarget: Float = Constants.MENU_POP_TOWARD,
        popDelayMs: Long = 48L,
        popMaxDistancePx: Float = Float.MAX_VALUE,
        originRect: RectF? = null,
        stableCapsule: Boolean = false,
        preset: Preset = Preset.MENU,
        fillContent: Boolean = false,
        proportionalContentViews: (() -> List<View>)? = null,
        upperEdgeAnchor: View? = null,
        hideVirtualSeed: Boolean = false,
        surfaceEffect: GlassMorphRenderer.SurfaceEffect? = null,
        followLayout: Boolean = false,
        finishWhenSourceLands: Boolean = false,
        allowSoftDeformation: Boolean = true,
    ): Boolean {
        val target = boundsOnScreen(view) ?: return false
        sessions[view]?.let {
            return expandFromSource(view, springSpec ?: preset.open, onEnd)
        }
        AnimationSystem.cancel(view)
        val half =
            minOf(
                14f * view.resources.displayMetrics.density,
                target.width() / 2,
                target.height() / 2,
            )
        val anchor =
            origin?.let(::boundsOnScreen)
                ?: upperEdgeAnchor?.let { upperEdgeSeed(it, target) }
                ?: originRect
                ?: RectF(
                    target.centerX() - half,
                    target.centerY() - half,
                    target.centerX() + half,
                    target.centerY() + half,
                )
        val renderer =
            GlassMorphRenderer(
                view,
                glass as? LiquidGlassBlurView,
                contentViews,
                fillContent,
                proportionalContentViews,
                surfaceEffect,
            )
        val s =
            Session(
                view,
                renderer,
                anchor,
                origin?.let { WeakReference(it) },
                endCornerRadiusPx,
                stableCapsule,
                preset,
                popScale,
                popTowardTarget,
                popMaxDistancePx,
                contentStart,
                contentSpan,
                upperEdgeAnchor?.let { WeakReference(it) },
                hideVirtualSeed,
                followLayout,
                finishWhenSourceLands,
                allowSoftDeformation,
            )
        s.followsCenter = originRect == null && origin == null && upperEdgeAnchor == null
        sessions[view] = s
        view.addOnLayoutChangeListener(s.layoutListener)
        view.addOnAttachStateChangeListener(s)
        drive(s, 1f, springSpec ?: preset.open, popDelayMs.coerceIn(0L, 70L), onEnd)
        return true
    }

    private fun refresh(s: Session) {
        val v = s.view
        if (!v.isAttachedToWindow || v.width <= 0 || v.height <= 0) return
        val target = s.target
        readBoundsOnScreen(v, target, s.locationScratch)
        target.offset(s.renderer.baseX, s.renderer.baseY)
        if (s.followsCenter)
            s.anchor.offset(
                target.centerX() - s.anchor.centerX(),
                target.centerY() - s.anchor.centerY(),
            )
        s.upperEdgeAnchor?.get()?.let { source ->
            upperEdgeSeed(source, target)?.let {
                s.anchor = it
                s.originRadius = minOf(it.width(), it.height()) / 2f
            }
        }
        s.source?.get()?.let { source ->
            boundsOnScreen(source)?.let {
                it.inset(
                    it.width() * (1 - s.sourceScaleX) / 2,
                    it.height() * (1 - s.sourceScaleY) / 2,
                )
                s.anchor = it
                val outline = android.graphics.Outline()
                source.outlineProvider?.getOutline(source, outline)
                s.originRadius = LiquidGeometry.sourceRadius(
                    it.width(), it.height(), if (outline.isEmpty) -1f else outline.radius,
                )
                s.renderer.sourceTint =
                    when (val bg = source.background) {
                        is android.graphics.drawable.ColorDrawable -> bg.color
                        is android.graphics.drawable.GradientDrawable -> bg.color?.defaultColor
                        else -> null
                    }?.takeIf { color -> android.graphics.Color.alpha(color) > 0 }
            }
        }
        val safe = s.visibleFrameScratch
        safe.setEmpty()
        v.getWindowVisibleDisplayFrame(safe)
        val a = s.anchor
        val limit =
            minOf(
                s.cap,
                minOf(a.width(), a.height()) * 1.6f,
                minOf(safe.width(), safe.height()) * .16f,
            )
        s.offset = if (s.upperEdgeAnchor != null) {
            // Search suggestions always pop upwards, even when the keyboard puts
            // the pill above the screen's centre. Keep the existing pop limits.
            val travel = (a.centerY() - target.centerY()).coerceAtLeast(0f)
            LiquidGeometry.Offset(0f, -minOf(limit, travel * s.fraction.coerceIn(0f, 1f)))
        } else {
            LiquidGeometry.inwardOffset(
                a.centerX(),
                a.centerY(),
                safe.exactCenterX(),
                safe.exactCenterY(),
                limit,
                s.fraction,
                2f * v.resources.displayMetrics.density,
            )
        }
    }

    internal fun resolveSoftDeformation(
        allowSoftDeformation: Boolean,
        globalSoftMorph: Boolean = OpticalRenderConfig.SOFT_MORPH,
    ): Boolean = globalSoftMorph && allowSoftDeformation

    internal fun frameFor(
        width: Float,
        height: Float,
        sourceWidth: Float,
        sourceHeight: Float,
        sourceX: Float,
        sourceY: Float,
        offset: LiquidGeometry.Offset,
        pop: Float,
        progress: Float,
        growth: Float,
        radius: Float,
        capsule: Boolean,
        originRadius: Float,
        allowSoftDeformation: Boolean,
        globalSoftMorph: Boolean = OpticalRenderConfig.SOFT_MORPH,
    ): LiquidGeometry.Frame =
        LiquidGeometry.frame(
            width,
            height,
            sourceWidth,
            sourceHeight,
            sourceX,
            sourceY,
            offset,
            pop,
            progress,
            growth,
            radius,
            capsule,
            originRadius,
            resolveSoftDeformation(allowSoftDeformation, globalSoftMorph),
        )

    private fun draw(s: Session) {
        val a = s.anchor
        val v = s.view
        val f =
            frameFor(
                v.width.coerceAtLeast(1).toFloat(),
                v.height.coerceAtLeast(1).toFloat(),
                a.width(),
                a.height(),
                a.centerX() - s.target.centerX(),
                a.centerY() - s.target.centerY(),
                s.offset,
                s.q,
                s.p,
                s.growth,
                s.radius,
                s.capsule,
                s.originRadius,
                s.allowSoftDeformation,
            )
        val content = ((s.p - s.start) / s.span.coerceAtLeast(.001f)).coerceIn(0f, 1f)
        s.renderer.draw(f, content * content * (3f - 2f * content), s.p,
            s.morph?.velocity ?: s.morphStartVelocity)
        val src = s.source?.get()
        val othersHolding = (hidden[src]?.owners ?: 0) > (if (s.held) 1 else 0)
        val sourceAlpha = s.sourceBase?.get(4) ?: hidden[src]?.alpha ?: src?.alpha ?: 0f
        val canShowSource = !othersHolding && src?.isShown == true && sourceAlpha > .01f
        // All real-source menus share the same reverse handoff. Virtual origins and the
        // special compact-toolbar whole-pill anchor retain the regular contour close.
        if (s.direction == 1f && s.p >= s.handoffStart) s.handoffStart = 0f
        val earlyClose = s.handoffStart > 0f && canShowSource
        val iconAlpha = if (earlyClose)
            LiquidGeometry.sourceCloseIconAlpha(s.p, s.handoffStart) else 0f
        val atSource = canShowSource && (s.p <= .001f || iconAlpha > 0f)
        // Restore the real icon before acquiring a new hide lease, including on reversal.
        if (!atSource) restoreSourceTransform(s)
        sourceVisible(s, atSource)
        if (atSource && src != null) {
            val base =
                s.sourceBase
                    ?: floatArrayOf(src.translationX, src.translationY, src.scaleX, src.scaleY, src.alpha)
                        .also { s.sourceBase = it }
            if (earlyClose) {
                // Track the shrinking surface centre, not a separate animated path.
                src.translationX = base[0] + f.x - (a.centerX() - s.target.centerX())
                src.translationY = base[1] + f.y - (a.centerY() - s.target.centerY())
                src.alpha = base[4] * iconAlpha
                s.sourceFadeActive = true
            } else {
                if (s.sourceFadeActive) src.alpha = base[4]
                s.sourceFadeActive = false
                src.translationX = base[0] + s.offset.x * s.q
                src.translationY = base[1] + s.offset.y * s.q
            }
            src.scaleX = base[2] * (1f + (s.growth - 1f) * s.q)
            src.scaleY = base[3] * (1f + (s.growth - 1f) * s.q)
        }
        // Transients, Search Pill suggestions and touch-anchored selection hide their virtual seed.
        // Use the morph progress, not a separate animator, so reversal retraces the fade.
        val virtualTransient = s.source == null && (s.hideVirtualSeed || s.upperEdgeAnchor != null || s.preset.isTransient)
        v.alpha = when {
            earlyClose -> 1f - iconAlpha
            atSource -> 0f
            virtualTransient -> LiquidGeometry.virtualTransientAlpha(s.p)
            else -> 1f
        }
    }

    private fun restoreSourceTransform(s: Session) {
        val base = s.sourceBase ?: return
        s.sourceBase = null
        s.source?.get()?.let {
            it.translationX = base[0]
            it.translationY = base[1]
            it.scaleX = base[2]
            it.scaleY = base[3]
            if (s.sourceFadeActive && hidden[it] == null) it.alpha = base[4]
        }
        s.sourceFadeActive = false
    }

    private fun sourceVisible(s: Session, visible: Boolean) {
        val src = s.source?.get() ?: return
        if (!visible && !s.held) {
            val lease = hidden.getOrPut(src) { Source(src.alpha) }
            lease.owners++
            src.alpha = 0f
            s.held = true
        } else if (visible && s.held) {
            s.held = false
            val lease = hidden[src] ?: return
            if (--lease.owners == 0) {
                src.alpha = lease.alpha
                hidden.remove(src)
            }
        }
    }

    private fun stop(s: Session) {
        if (s.view.viewTreeObserver.isAlive)
            s.view.viewTreeObserver.removeOnPreDrawListener(s.preDraw)
        s.dirty = false
        s.completionGate.cancel()
        s.delayed?.let(s.view::removeCallbacks)
        s.delayed = null
        s.completion = null
        s.pop?.cancel()
        s.morph?.cancel()
        s.pop = null
        s.morph = null
    }

    private fun drive(
        s: Session,
        to: Float,
        spec: AnimationSystem.SpringSpec,
        delay: Long,
        end: (() -> Unit)?,
    ) {
        val popVelocity = s.pop?.takeIf { it.isRunning }?.velocity ?: 0f
        val morphVelocity = s.morph?.takeIf { it.isRunning }?.velocity ?: 0f
        stop(s)
        s.morphStartVelocity = morphVelocity
        if (to == 1f) s.dismissing = false
        s.direction = to
        if (to == 0f && s.source?.get() != null && s.sourceScaleX == 1f && s.sourceScaleY == 1f) {
            // Closing during an unfinished open starts the fade at the current progress,
            // rather than jumping immediately to an icon that was not yet visible.
            if (s.handoffStart == 0f) s.handoffStart = LiquidGeometry.sourceHandoffStart(s.p)
        }
        s.completion = end
        s.renderer.begin()
        refresh(s)
        if (s.clips.isEmpty())
            s.clips = holdUnclipped(s.view) + s.source?.get()?.let(::holdUnclipped).orEmpty()
        AnimationSystem.probeFrames(s.view)
        AnimationSystem.boostFrameRate(s.view, s.frameRateOwner)
        draw(s)
        s.view.viewTreeObserver.addOnPreDrawListener(s.preDraw)
        val generation =
            s.completionGate.start {
                if (s.view.viewTreeObserver.isAlive)
                    s.view.viewTreeObserver.removeOnPreDrawListener(s.preDraw)
                s.dirty = false
                s.p = to
                s.q = to
                draw(s)
                if (to == 1f) {
                    s.renderer.restore()
                    s.view.alpha = 1f
                }
                releaseUnclipped(s.clips)
                s.clips = emptyList()
                AnimationSystem.releaseFrameRate(s.view, s.frameRateOwner)
                s.completion = null
                end?.invoke()
            }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            s.p = to
            s.q = to
            draw(s)
            s.completionGate.arrived(generation)
            s.completionGate.arrived(generation)
            return
        }
        // Only this engine's menu/capsule transitions need more time for the seven-stage
        // geometry. Callers can still request a slower spring; leave shared press,
        // gesture, toast/banner and dialog timing unchanged.
        val paced = s.preset == Preset.MENU || s.preset == Preset.CAPSULE
        // Symmetric response and damping for menu/capsule open and close.
        // Keep the existing pop/morph phase order and real-source handoff.
        val morphSpec = if (paced) AnimationSystem.SpringSpec(
            .64f, .90f,
        ) else spec
        val basePopSpec = if (to == 1f) s.preset.pop else AnimationSystem.MENU_POP_BACK
        val popSpec = if (paced) AnimationSystem.SpringSpec(
            .32f, .67f,
        ) else basePopSpec
        var popStarted = false
        fun startPop() {
            if (popStarted) return
            popStarted = true
            s.pop =
                AnimationSystem.springFloat(
                    s.q,
                    to,
                    popSpec,
                    AnimationSystem.NORMALIZED_VALUE_MIN_CHANGE,
                    velocity = popVelocity,
                    onUpdate = {
                        s.q = it
                        s.changed()
                    },
                    onEnd = { canceled, _, _ ->
                        if (!canceled) s.completionGate.arrived(generation)
                    },
                )
        }
        if (to == 1f || s.p <= .45f) startPop()
        val morph = Runnable {
            if (s.completionGate.generation != generation) return@Runnable
            s.delayed = null
            s.morph =
                AnimationSystem.springFloat(
                    s.p,
                    to,
                    morphSpec,
                    AnimationSystem.NORMALIZED_VALUE_MIN_CHANGE,
                    velocity = morphVelocity,
                    onUpdate = {
                        s.p = it
                        s.changed()
                        if (to == 0f && it <= .45f) startPop()
                    },
                    onEnd = { canceled, _, _ ->
                        if (!canceled) s.completionGate.arrived(generation)
                    },
                )
        }
        if (delay > 0) {
            s.delayed = morph
            s.view.postDelayed(morph, delay)
        } else morph.run()
    }

    fun enter(
        view: ViewGroup,
        offsetDp: Float,
        radiusDp: Int = GlassSystem.Preset.TOAST.radiusDp,
        preset: Preset = Preset.BANNER,
        upperEdgeAnchor: View? = null,
        originRect: RectF? = null,
    ) {
        if (expandFromSource(view, preset.open)) return
        cancel(view)
        val d = view.resources.displayMetrics.density
        val glass = view.getChildAt(0) as? LiquidGlassBlurView
        if (preset.isTransient) glass?.useTransientFallback()
        view.alpha = 0f
        fun launchMorph(seedRect: RectF?, popDelayMs: Long) {
            if (
                !open(
                    view,
                    null,
                    radiusDp * d,
                    glass = glass,
                    preset = preset,
                    popDelayMs = popDelayMs,
                    popMaxDistancePx = abs(offsetDp) * d,
                    upperEdgeAnchor = upperEdgeAnchor,
                    originRect = seedRect?.let { RectF(it) },
                    hideVirtualSeed = seedRect != null,
                    contentViews = {
                        (0 until view.childCount)
                            .map { view.getChildAt(it) }
                            .filter { it !== glass }
                    },
                )
            )
                view.alpha = 1f
        }
        val listener =
            OneShotPreDrawListener.add(view) {
                view.removeOnAttachStateChangeListener(pendingDetach)
                pending.remove(view)
                val parent = view.parent as? android.widget.FrameLayout
                val target = if (preset.isTransient && originRect == null && upperEdgeAnchor == null) {
                    boundsOnScreen(view)
                } else null
                if (parent == null || target == null || parent.height <= 0) {
                    launchMorph(originRect, 48L)
                    return@add
                }
                val safe = Rect()
                view.getWindowVisibleDisplayFrame(safe)
                val fromTop = target.centerY() < safe.centerY()
                val dropletW = (54f * d).toInt()
                val dropletH = (32f * d).toInt()
                val centerX = view.left + view.width * 0.5f
                val startY = if (fromTop) -(dropletH + 10f * d) else parent.height + 10f * d
                val arriveY = if (fromTop) {
                    (view.top - 10f * d).coerceAtLeast(0f)
                } else {
                    (view.bottom - dropletH + 10f * d).coerceAtMost((parent.height - dropletH).toFloat())
                }
                val droplet = View(view.context).apply {
                    background = GlassSystem.sheetControlBackground(d)
                    isClickable = false
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    elevation = view.elevation
                    translationX = centerX - dropletW * 0.5f
                    translationY = startY
                    scaleX = 0.86f
                    scaleY = 0.86f
                    alpha = 0f
                }
                parent.addView(
                    droplet,
                    android.widget.FrameLayout.LayoutParams(
                        dropletW, dropletH, android.view.Gravity.TOP or android.view.Gravity.START
                    ),
                )
                val frameRateOwner = Any()
                AnimationSystem.boostFrameRate(view, frameRateOwner)
                val animator = AnimationSystem.floatTimeline(
                    0f, 1f, 140L, android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)
                )
                val run = DropletRun(droplet, parent, animator, frameRateOwner)
                droplets[view] = run
                view.addOnAttachStateChangeListener(pendingDetach)
                animator.addUpdateListener { anim ->
                    if (run.cancelled) return@addUpdateListener
                    val t = anim.animatedValue as Float
                    droplet.translationY = startY + (arriveY - startY) * t
                    val s = 0.86f + 0.14f * t
                    droplet.scaleX = s
                    droplet.scaleY = s
                    droplet.alpha = (t * 2.6f).coerceAtMost(1f)
                }
                animator.addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        if (run.cancelled) return
                        droplets.remove(view)
                        view.removeOnAttachStateChangeListener(pendingDetach)
                        AnimationSystem.releaseFrameRate(view, frameRateOwner)
                        val pLoc = IntArray(2)
                        parent.getLocationOnScreen(pLoc)
                        val left = pLoc[0] + droplet.translationX
                        val top = pLoc[1] + droplet.translationY
                        val seedRect = RectF(left, top, left + dropletW, top + dropletH)
                        parent.removeView(droplet)
                        if (view.isAttachedToWindow) launchMorph(seedRect, 0L)
                        else view.alpha = 1f
                    }
                })
                animator.start()
            }
        pending[view] = listener
        view.addOnAttachStateChangeListener(pendingDetach)
    }

    private val pendingDetach =
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit

            override fun onViewDetachedFromWindow(v: View) {
                cancelPending(v)
            }
        }

    private fun cancelPending(v: View) {
        pending.remove(v)?.let {
            it.removeListener()
            v.alpha = 1f
        }
        droplets.remove(v)?.let { run ->
            run.cancelled = true
            AnimationSystem.discardTimeline(run.animator)
            run.parent.removeView(run.droplet)
            AnimationSystem.releaseFrameRate(v, run.frameRateOwner)
            v.alpha = 1f
        }
        v.removeOnAttachStateChangeListener(pendingDetach)
    }

    /** True only for the source whose hide lease is owned by this transition. */
    fun isSourceHiddenBy(view: View, source: View): Boolean =
        sessions[view]?.let { it.held && it.source?.get() === source } == true

    fun acceptsInput(v: View) =
        v !in pending && v !in droplets && sessions[v]?.let { it.direction == 1f && it.p >= .9f } != false

    fun finish(v: View) {
        cancelPending(v)
        val s = sessions[v] ?: return
        stop(s)
        s.p = 1f
        s.q = 1f
        s.renderer.restore()
        v.alpha = 1f
        releaseUnclipped(s.clips)
        s.clips = emptyList()
        AnimationSystem.releaseFrameRate(v, s.frameRateOwner)
    }

    fun close(
        view: View,
        springSpec: AnimationSystem.SpringSpec? = null,
        onEnd: (() -> Unit)? = null,
    ) {
        val s = sessions[view]
        if (s == null || !view.isAttachedToWindow) {
            cancel(view)
            onEnd?.invoke()
            return
        }
        if (s.dismissing) return
        s.dismissing = true
        drive(s, 0f, springSpec ?: s.preset.close, 0) {
            cancel(view)
            onEnd?.invoke()
        }
    }

    fun cancel(view: View) {
        cancelPending(view)
        val s = sessions.remove(view) ?: return
        stop(s)
        view.removeOnAttachStateChangeListener(s)
        view.removeOnLayoutChangeListener(s.layoutListener)
        s.renderer.restore()
        view.alpha = 1f
        restoreSourceTransform(s)
        sourceVisible(s, true)
        releaseUnclipped(s.clips)
        AnimationSystem.releaseFrameRate(view, s.frameRateOwner)
    }

    fun retargetSource(
        view: View,
        newSource: View,
        hideNewSource: Boolean = false,
        sourceScaleX: Float = 1f,
        sourceScaleY: Float = 1f,
    ): Boolean {
        val s = sessions[view] ?: return false
        if (boundsOnScreen(newSource) == null) return false
        restoreSourceTransform(s)
        sourceVisible(s, true)
        s.followsCenter = false
        s.source = WeakReference(newSource)
        s.handoffStart = 0f
        s.sourceScaleX = sourceScaleX
        s.sourceScaleY = sourceScaleY
        sourceVisible(s, !hideNewSource)
        return true
    }

    fun collapseToSource(
        view: View,
        springSpec: AnimationSystem.SpringSpec = AnimationSystem.DISMISS,
        onEnd: (() -> Unit)? = null,
    ): Boolean {
        val s = sessions[view] ?: return false
        drive(s, 0f, springSpec, 0, onEnd)
        return true
    }

    fun expandFromSource(
        view: View,
        springSpec: AnimationSystem.SpringSpec = AnimationSystem.SETTLE,
        onEnd: (() -> Unit)? = null,
    ): Boolean {
        val s = sessions[view] ?: return false
        drive(s, 1f, springSpec, 0, onEnd)
        return true
    }

    fun popCenterOnScreen(view: View): PointF? =
        sessions[view]?.let {
            PointF(it.anchor.centerX() + it.offset.x, it.anchor.centerY() + it.offset.y)
        }

    val activeTransitions
        get() =
            sessions.values.count {
                it.delayed != null || it.pop?.isRunning == true || it.morph?.isRunning == true
            }

    private val clipCount = WeakHashMap<ViewGroup, Int>()
    private val clipOriginal = WeakHashMap<ViewGroup, Boolean>()

    /**
     * Tắt clipChildren của mọi view cha của [src] để [src] có thể dịch ra ngoài khung cha mà không
     * bị cắt. Đếm tham chiếu để nhiều hiệu ứng (nút nảy, viên thuốc bị hút) dùng chung mà không ghi
     * đè trạng thái gốc. Trả về danh sách để gọi [releaseUnclipped] sau.
     */
    fun holdUnclipped(src: View): List<ViewGroup> {
        val list = mutableListOf<ViewGroup>()
        var parent = src.parent
        while (parent is ViewGroup) {
            val c = clipCount[parent] ?: 0
            if (c == 0) clipOriginal[parent] = parent.clipChildren
            clipCount[parent] = c + 1
            parent.clipChildren = false
            list.add(parent)
            parent = parent.parent
        }
        return list
    }

    fun releaseUnclipped(groups: List<ViewGroup>) {
        groups.forEach { g ->
            val c = (clipCount[g] ?: 1) - 1
            if (c <= 0) {
                clipCount.remove(g)
                clipOriginal.remove(g)?.let { g.clipChildren = it }
            } else {
                clipCount[g] = c
            }
        }
    }
}
