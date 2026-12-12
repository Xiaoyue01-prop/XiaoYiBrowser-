package com.example.webedge

import android.animation.ValueAnimator
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.widget.FrameLayout
import kotlin.math.roundToInt

/** A transient keeps its own morph transforms. Only its horizontal layout follows the dock. */
internal object CompactBanner {
    data class Position(val left: Int, val width: Int)

    fun position(edge: DockEdge, width: Int, height: Int, left: Int, right: Int, gap: Int, dockWidth: Int): Position {
        val start = left + gap
        val end = width - right - gap
        val size = minOf(height - 2 * gap, end - start - dockWidth).coerceAtLeast(1)
        // Follow the actual dock side, keeping its control strip free for ordinary banners.
        val available = (end - start - size).coerceAtLeast(0)
        val clearance = dockWidth.coerceIn(0, available)
        val x = if (edge == DockEdge.LEFT) start + clearance else maxOf(start, end - clearance - size)
        return Position(x, size)
    }

    fun bind(host: FrameLayout, card: View, edge: () -> DockEdge, gap: Int) {
        val original = card.layoutParams as FrameLayout.LayoutParams
        val portraitWidth = original.width
        val portraitGravity = original.gravity
        val portraitLeft = original.leftMargin
        val portraitRight = original.rightMargin
        val density = host.resources.displayMetrics.density
        val dockWidth = ((DockLayout.TOUCH_DP + DockLayout.SIDE_GAP_DP) * density).roundToInt()
        var previous = DockEdge.BOTTOM
        var destination: Position? = null
        var motion: AnimationSystem.FloatSpringHandle? = null

        fun update() {
            val side = edge()
            if (!side.isSide && previous == DockEdge.BOTTOM || host.width <= 0 || host.height <= 0) return
            val lp = card.layoutParams as FrameLayout.LayoutParams
            if (!side.isSide) {
                motion?.cancel()
                destination = null
                lp.width = portraitWidth
                lp.gravity = portraitGravity
                lp.leftMargin = portraitLeft
                lp.rightMargin = portraitRight
                card.layoutParams = lp
            } else {
                val safe = host.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val next = position(side, host.width, host.height, safe?.left ?: 0, safe?.right ?: 0, gap, dockWidth)
                if (next == destination && side == previous) return
                motion?.cancel()
                val slide = previous.isSide && side != previous && card.isLaidOut && ValueAnimator.areAnimatorsEnabled()
                destination = next
                lp.width = next.width
                lp.gravity = (portraitGravity and Gravity.VERTICAL_GRAVITY_MASK) or Gravity.LEFT
                lp.rightMargin = 0
                lp.leftMargin = if (slide) card.left else next.left
                card.layoutParams = lp
                if (slide) motion = AnimationSystem.springFloat(lp.leftMargin.toFloat(), next.left.toFloat(),
                    onUpdate = { x ->
                        val value = x.roundToInt().coerceIn(safe?.left ?: 0,
                            (host.width - (safe?.right ?: 0) - next.width).coerceAtLeast(safe?.left ?: 0))
                        if (lp.leftMargin != value) { lp.leftMargin = value; card.layoutParams = lp }
                    })
            }
            previous = side
        }

        update()
        val listener = ViewTreeObserver.OnPreDrawListener { update(); true }
        card.viewTreeObserver.addOnPreDrawListener(listener)
        card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                motion?.cancel()
                if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnPreDrawListener(listener)
                v.removeOnAttachStateChangeListener(this)
            }
        })
    }
}
