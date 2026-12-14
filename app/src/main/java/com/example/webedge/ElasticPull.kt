package com.example.webedge

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.graphics.Matrix
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.VelocityTracker
import kotlin.math.abs
import kotlin.math.hypot

/** Bẻ nhẹ bề mặt kính về phía ngón tay. Vị trí bố cục và các spring mở/đóng vẫn do menu quản lý. */
internal object ElasticPull {
    internal const val MENU_LIMIT_DP = 12f
    internal const val REBOUND_DAMPING = 0.58f
    private val rebound = AnimationSystem.SpringSpec(0.32f, REBOUND_DAMPING)

    // The glass itself is transformed while dragging. Track screen coordinates instead
    // of local coordinates, which would feed that deformation back into the velocity.
    private class GestureVelocity(view: View) : View.OnAttachStateChangeListener {
        private var tracker: VelocityTracker? = null
        private var pointerId = -1
        private var lastMove = -1L

        init { view.addOnAttachStateChangeListener(this) }

        fun begin(event: MotionEvent) {
            clear()
            pointerId = event.getPointerId(0)
            tracker = VelocityTracker.obtain()
            sample(event)
        }

        private fun sample(event: MotionEvent) {
            val active = tracker ?: return
            if (event.pointerCount != 1 || event.getPointerId(0) != pointerId) return
            val copy = MotionEvent.obtainNoHistory(event)
            try {
                copy.setLocation(event.rawX, event.rawY)
                active.addMovement(copy)
            } finally { copy.recycle() }
        }

        fun move(event: MotionEvent) {
            sample(event)
            if (tracker != null) lastMove = event.eventTime
        }

        fun finish(event: MotionEvent): ElasticPullPhysics.Vector {
            val active = tracker
            val velocity = if (event.actionMasked == MotionEvent.ACTION_UP && active != null &&
                event.pointerCount == 1 && event.getPointerId(0) == pointerId && lastMove >= 0L &&
                event.eventTime - lastMove in 0L..80L) {
                sample(event)
                active.computeCurrentVelocity(1000)
                ElasticPullPhysics.Vector(active.getXVelocity(pointerId), active.getYVelocity(pointerId))
            } else ElasticPullPhysics.Vector(0f, 0f)
            clear()
            return velocity
        }

        fun clear() {
            tracker?.recycle()
            tracker = null
            pointerId = -1
            lastMove = -1L
        }

        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = clear()
    }

    private class Surface(private val view: View, limitDp: Float) : View.OnAttachStateChangeListener {
        private val limit = limitDp * view.resources.displayMetrics.density
        private val matrix = Matrix()
        private val location = IntArray(2)
        private var offsetX = 0f
        private var offsetY = 0f
        private var animate = true
        private var startX = 0f
        private var startY = 0f
        private var edgeX = 0f
        private var edgeY = 0f
        private var springX: AnimationSystem.FloatSpringHandle? = null
        private var springY: AnimationSystem.FloatSpringHandle? = null
        private var lastDx = 0f
        private var lastDy = 0f
        private var lastSlop = 0f

        private fun cancelRebound() {
            springX?.cancel()
            springY?.cancel()
            springX = null
            springY = null
        }

        init { view.addOnAttachStateChangeListener(this) }

        fun begin(rawX: Float, rawY: Float) {
            cancelRebound()
            lastDx = 0f
            lastDy = 0f
            lastSlop = 0f
            animate = ValueAnimator.areAnimatorsEnabled()
            startX = offsetX
            startY = offsetY
            view.getLocationOnScreen(location)
            edgeX = (2f * (rawX - location[0]) / view.width.coerceAtLeast(1) - 1f).coerceIn(-1f, 1f)
            edgeY = (2f * (rawY - location[1]) / view.height.coerceAtLeast(1) - 1f).coerceIn(-1f, 1f)
        }

        fun move(dx: Float, dy: Float, distance: Float, slop: Float) {
            if (!animate) return
            lastDx = dx
            lastDy = dy
            lastSlop = slop
            // Cùng một bán kính cho mọi hướng, kể cả khi đổi hướng ngay giữa lần kéo.
            val pull = (distance - slop).coerceAtLeast(0f) * GlassSystem.Drag.RUBBER
            val gain = limit * pull / (limit + pull) / distance.coerceAtLeast(1f)
            val x = startX + dx * gain
            val y = startY + dy * gain
            val clamp = limit / hypot(x, y).coerceAtLeast(limit)
            draw(x * clamp, y * clamp)
        }

        fun release(vx: Float = 0f, vy: Float = 0f) {
            cancelRebound()
            if (!view.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || !animate) {
                draw(0f, 0f)
                return
            }
            val velocity = ElasticPullPhysics.releaseVelocity(lastDx, lastDy, lastSlop,
                GlassSystem.Drag.RUBBER, limit, offsetX, offsetY, vx, vy, rebound.stiffness)
            val x = offsetX
            val y = offsetY
            if (x == 0f && y == 0f && velocity.x == 0f && velocity.y == 0f) return
            // Two components of the same spring retain off-axis/reversed flicks.
            // Cancel both together when a new drag takes over the current shape.
            if (x != 0f || velocity.x != 0f) {
                springX = AnimationSystem.springFloat(x, 0f, rebound, minimumVisibleChange = 0.1f,
                    velocity = velocity.x, onUpdate = { value -> draw(value, offsetY) },
                    onEnd = { canceled, _, _ -> if (!canceled) draw(0f, offsetY) })
            }
            if (y != 0f || velocity.y != 0f) {
                springY = AnimationSystem.springFloat(y, 0f, rebound, minimumVisibleChange = 0.1f,
                    velocity = velocity.y, onUpdate = { value -> draw(offsetX, value) },
                    onEnd = { canceled, _, _ -> if (!canceled) draw(offsetX, 0f) })
            }
        }

        private fun draw(x: Float, y: Float) {
            offsetX = x
            offsetY = y
            if (x == 0f && y == 0f) {
                LiveAffineCoordinates.publish(view, null)
                view.setAnimationMatrix(null)
                return
            }
            val w = view.width.coerceAtLeast(1).toFloat()
            val h = view.height.coerceAtLeast(1).toFloat()
            matrix.setSkew(x * edgeY / h, y * edgeX / w, w / 2f, h / 2f)
            matrix.postScale(1f + abs(x) * 0.35f / w, 1f + abs(y) * 0.35f / h, w / 2f, h / 2f)
            matrix.postTranslate(x * 0.75f, y * 0.75f)
            LiveAffineCoordinates.publish(view, matrix)
            view.setAnimationMatrix(matrix)
        }

        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            cancelRebound()
            draw(0f, 0f)
        }
    }

    /** Observe an existing gesture without owning it. Used by the address and horizontal selection pills. */
    fun observer(view: View, canStart: (MotionEvent) -> Boolean = { true },
                 onMotion: () -> Unit = {}): (MotionEvent) -> Unit {
        val surface = Surface(view, MENU_LIMIT_DP)
        val velocity = GestureVelocity(view)
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
        var tracking = false
        var dragging = false
        var x = 0f
        var y = 0f
        return { e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (dragging) surface.release()
                    tracking = canStart(e)
                    if (tracking) velocity.begin(e) else velocity.clear()
                    dragging = false
                    x = e.rawX; y = e.rawY
                }
                MotionEvent.ACTION_MOVE -> if (tracking) {
                    velocity.move(e)
                    val dx = e.rawX - x; val dy = e.rawY - y
                    val distance = hypot(dx, dy)
                    if (!dragging && distance > slop) {
                        dragging = true
                        surface.begin(x, y)
                    }
                    if (dragging) { surface.move(dx, dy, distance, slop); onMotion() }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    val speed = velocity.finish(e)
                    if (dragging) { surface.release(speed.x, speed.y); onMotion() }
                    tracking = false; dragging = false
                }
            }
        }
    }

    fun menu(view: View) {
        view.setTag(R.id.elastic_menu_pull, Surface(view, MENU_LIMIT_DP))
        bind(view)
    }

    private fun menuOf(view: View): Surface? {
        var node: View? = view
        while (node != null) {
            (node.getTag(R.id.elastic_menu_pull) as? Surface)?.let { return it }
            node = node.parent as? View
        }
        return null
    }

    private fun hasVerticalGesture(view: View): Boolean {
        var node: View? = view
        while (node != null) {
            if (node.canScrollVertically(1) || node.canScrollVertically(-1)) return true
            node = node.parent as? View
        }
        return false
    }

    /** Chỉ theo dõi vùng bấm đã đăng ký. Ô nhập, công tắc và các vùng vuốt riêng giữ trình xử lý của chúng. */
    @SuppressLint("ClickableViewAccessibility")
    fun bind(
        touch: View,
        target: View = touch,
        standalone: Boolean = false,
        canPull: () -> Boolean = { true },
        press: (View, MotionEvent) -> Unit = { _, _ -> }
    ) {
        val slop = ViewConfiguration.get(touch.context).scaledTouchSlop.toFloat()
        val button by lazy { Surface(target, 7f) }
        val velocity = GestureVelocity(touch)
        var surface: Surface? = null
        var downX = 0f
        var downY = 0f
        var dragging = false
        touch.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    surface = menuOf(target) ?: if (standalone) button else null
                    if (surface != null) velocity.begin(event) else velocity.clear()
                    downX = event.rawX
                    downY = event.rawY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val active = surface
                    if (active != null) {
                        velocity.move(event)
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        val distance = hypot(dx, dy)
                        if (!dragging && distance > slop) {
                            if (abs(dy) >= abs(dx) && hasVerticalGesture(v)) {
                                surface = null
                                velocity.clear()
                            } else if (canPull()) {
                                dragging = true
                                active.begin(downX, downY)
                                v.cancelLongPress()
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                        }
                        if (dragging) active.move(dx, dy, distance, slop)
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    velocity.clear()
                    if (dragging) surface?.release()
                    surface = null
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val speed = velocity.finish(event)
                    if (dragging) {
                        surface?.release(speed.x, speed.y)
                        surface = null
                        dragging = false
                        // Android nhận CANCEL thay UP để bỏ trạng thái nhấn, kể cả tap đang chờ trong ScrollView.
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        press(v, cancel)
                        v.onTouchEvent(cancel)
                        cancel.recycle()
                        return@setOnTouchListener true
                    }
                    surface = null
                }
            }
            if (!dragging) press(v, event)
            dragging
        }
    }
}
