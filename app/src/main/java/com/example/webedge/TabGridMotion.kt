package com.example.webedge

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator

/** One layout pass, one clock. Departing cards stay in a transient overlay, not in the columns. */
internal class TabGridMotion(private val surface: ViewGroup) {
    private data class Ghost(val view: View, val release: () -> Unit)
    private data class Point(val x: Float, val y: Float)
    private val ghosts = mutableListOf<Ghost>()
    private val anchors = LinkedHashMap<View, Point>()
    private var preDraw: ViewTreeObserver.OnPreDrawListener? = null
    private var clock: ValueAnimator? = null
    private val loc = IntArray(2)
    private val origin = IntArray(2)

    private fun position(view: View): Point {
        surface.getLocationOnScreen(origin)
        view.getLocationOnScreen(loc)
        return Point((loc[0] - origin[0]).toFloat(), (loc[1] - origin[1]).toFloat())
    }

    private fun stopClock() {
        clock?.removeAllListeners()
        clock?.removeAllUpdateListeners()
        clock?.cancel()
        clock = null
    }

    fun run(survivors: Collection<View>, removed: List<Pair<View, () -> Unit>>, layout: () -> Unit) {
        stopClock()
        // Keep the first anchors if another tap arrives before this batch is laid out.
        val old = anchors.toMap()
        anchors.clear()
        survivors.filter { it.isAttachedToWindow }.forEach { v ->
            anchors[v] = old[v] ?: position(v)
            AnimationSystem.cancel(v, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_X)
            AnimationSystem.cancel(v, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y)
        }
        removed.forEach { (v, release) ->
            if (!v.isAttachedToWindow || v.width == 0 || v.height == 0) {
                (v.parent as? ViewGroup)?.removeView(v)
                release()
            } else {
                val p = old[v] ?: position(v)
                val w = v.width
                val h = v.height
                // Reset press/translation before moving into the overlay; old visual position is retained.
                AnimationSystem.cancel(v)
                v.translationX = 0f
                v.translationY = 0f
                v.scaleX = 1f
                v.scaleY = 1f
                v.pivotX = w / 2f
                v.pivotY = h / 2f
                (v.parent as? ViewGroup)?.removeView(v)
                v.layout(p.x.toInt(), p.y.toInt(), p.x.toInt() + w, p.y.toInt() + h)
                surface.overlay.add(v)
                ghosts.add(Ghost(v, release))
            }
        }
        layout()
        if (!surface.isAttachedToWindow) { clear(); return }
        if (preDraw != null) return
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                removePreDraw()
                val moves = anchors.mapNotNull { (v, p) ->
                    if (!v.isAttachedToWindow) null else {
                        val now = position(v)
                        v.translationX += p.x - now.x
                        v.translationY += p.y - now.y
                        Triple(v, v.translationX, v.translationY)
                    }
                }
                anchors.clear()
                val exits = ghosts.map { Triple(it.view, it.view.alpha, it.view.scaleX) }
                AnimationSystem.probeFrames(surface)
                AnimationSystem.boostFrameRate(surface)
                val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 320L
                    interpolator = PathInterpolator(.22f, .78f, .24f, 1f)
                    addUpdateListener { a ->
                        val t = a.animatedValue as Float
                        moves.forEach { (v, x, y) ->
                            v.translationX = x * (1f - t)
                            v.translationY = y * (1f - t)
                        }
                        exits.forEach { (v, alpha, scale) ->
                            v.alpha = alpha * (1f - t)
                            val s = scale + (.83f - scale) * t
                            v.scaleX = s
                            v.scaleY = s
                        }
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (clock !== animation) return
                            clock = null
                            releaseGhosts()
                            AnimationSystem.releaseFrameRate(surface)
                        }
                    })
                }
                clock = animator
                animator.start()
                return true
            }
        }
        preDraw = listener
        surface.viewTreeObserver.addOnPreDrawListener(listener)
        surface.invalidate()
    }

    private fun removePreDraw() {
        preDraw?.let { if (surface.viewTreeObserver.isAlive) surface.viewTreeObserver.removeOnPreDrawListener(it) }
        preDraw = null
    }

    private fun releaseGhosts() {
        ghosts.forEach { g -> surface.overlay.remove(g.view); g.release() }
        ghosts.clear()
    }

    fun clear() {
        stopClock()
        removePreDraw()
        anchors.clear()
        releaseGhosts()
        AnimationSystem.releaseFrameRate(surface)
    }
}
