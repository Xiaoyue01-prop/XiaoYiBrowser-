package com.example.webedge

import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.AnimationUtils
import android.widget.ScrollView

/** Keep Android's touch tracking, accessibility and OverScroller. Only the direct
 * content child moves outside the range, so its screen coordinates stay real. */
internal open class ElasticScrollView(context: Context) : ScrollView(context) {
    private val physics = ElasticScrollPhysics()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val maxStretch = 112f * resources.displayMetrics.density
    private val limit get() = minOf(maxStretch, height * 0.35f)
    private var spring: AnimationSystem.FloatSpringHandle? = null
    private var lastFrame = 0L
    private var downX = 0f
    private var downY = 0f
    private var horizontal = false
    private var catching = false

    init { overScrollMode = OVER_SCROLL_NEVER }

    // Match ScrollView.getScrollRange even when the tab grid uses large insets
    // for fixed chrome. ElasticPull consults this same answer at either edge.
    private val range: Int
        get() {
            val child = getChildAt(0) ?: return 0
            return (child.height - (height - paddingTop - paddingBottom)).coerceAtLeast(0)
        }

    override fun canScrollVertically(direction: Int): Boolean =
        if (direction < 0) scrollY > 0 else scrollY < range

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = ev.x
            downY = ev.y
            horizontal = false
            catching = spring != null
            lastFrame = 0L
            if (catching) {
                stopSpring()
                physics.resume(getChildAt(0)?.translationY ?: 0f, limit)
            }
        }
        val handled = super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (physics.offset != 0f) rebound(0f)
            catching = false
        }
        return handled
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        // Decide before ScrollView sees a large diagonal MOVE. Child swipe and
        // ElasticPull keep the stream, including any later changes of direction.
        if (ev.actionMasked == MotionEvent.ACTION_MOVE) {
            if (ev.pointerCount == 1 && ElasticScrollPhysics.horizontal(ev.x - downX, ev.y - downY, slop)) {
                horizontal = true
            }
            if (horizontal) return false
        }
        return super.onInterceptTouchEvent(ev) || catching
    }

    override fun fling(velocityY: Int) {
        if (physics.offset != 0f) return
        lastFrame = AnimationUtils.currentAnimationTimeMillis()
        super.fling(velocityY)
    }

    override fun overScrollBy(
        deltaX: Int, deltaY: Int, scrollX: Int, scrollY: Int,
        scrollRangeX: Int, scrollRangeY: Int, maxOverScrollX: Int, maxOverScrollY: Int,
        isTouchEvent: Boolean
    ): Boolean {
        var dy = deltaY
        if (scrollRangeY > 0 && ValueAnimator.areAnimatorsEnabled()) {
            if (isTouchEvent) {
                dy = physics.drag(scrollY, deltaY, scrollRangeY, limit)
                getChildAt(0).translationY = physics.offset
            } else if (lastFrame != 0L) {
                val now = AnimationUtils.currentAnimationTimeMillis()
                if (scrollY + deltaY !in 0..scrollRangeY) {
                    rebound(ElasticScrollPhysics.impact(deltaY, now - lastFrame, limit))
                    lastFrame = 0L
                } else lastFrame = now
            }
        }
        // Leave fling clamping to ScrollView.onOverScrolled so it stops its scroller.
        return super.overScrollBy(deltaX, dy, scrollX, scrollY, scrollRangeX, scrollRangeY, 0, 0, isTouchEvent)
    }

    private fun rebound(velocity: Float) {
        val child = getChildAt(0) ?: return
        physics.reset()
        stopSpring()
        if (!isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            child.translationY = 0f
            return
        }
        spring = AnimationSystem.springFloat(child.translationY, 0f, AnimationSystem.DISMISS,
            minimumVisibleChange = 0.1f, velocity = velocity,
            onUpdate = { child.translationY = it },
            onEnd = { canceled, _, _ ->
                if (!canceled) child.translationY = 0f
                spring = null
            })
    }

    private fun stopSpring() {
        spring?.cancel()
        spring = null
    }

    private fun resetStretch() {
        stopSpring()
        physics.reset()
        lastFrame = 0L
        getChildAt(0)?.translationY = 0f
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val child = getChildAt(0)
        if (changed || child == null || range == 0 ||
            (child.translationY > 0f && scrollY != 0) ||
            (child.translationY < 0f && canScrollVertically(1))) resetStretch()
    }

    override fun onDetachedFromWindow() {
        resetStretch()
        super.onDetachedFromWindow()
    }
}
