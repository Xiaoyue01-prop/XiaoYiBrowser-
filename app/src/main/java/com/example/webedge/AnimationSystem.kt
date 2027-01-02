package com.example.webedge

import com.example.webedge.RenderingCounters.Event

import android.animation.ObjectAnimator
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import java.util.WeakHashMap

/**
 * Hệ thống animation kiểu iOS (spring theo vật lý) cho toàn app.
 *
 * iOS mô tả spring bằng "response" (thời gian một chu kỳ, giây) và "damping ratio".
 * Android dùng stiffness, nên đổi: stiffness = (2π / response)².
 * Apple không công bố thông số số học cho từng animation của Safari iOS 27,
 * các preset dưới đây được căn theo cảm giác spring mặc định của iOS (smooth / snappy / bouncy).
 */
object AnimationSystem {

    class SpringSpec(val response: Float, val dampingRatio: Float) {
        val stiffness: Float = run {
            val w = (2.0 * Math.PI / response).toFloat()
            w * w
        }
    }

    // === Preset spring chuẩn iOS 26 (3 tầng nhịp: 0.35s control / 0.45s đóng mượt / 0.50s kính lỏng) ===
    /** Nhấn xuống, fade alpha nhanh: bám tức thì, không nảy. */
    val QUICK = SpringSpec(0.22f, 1.0f)
    /** Nhả tay sau khi nhấn: nảy gọn chắc tay theo chuẩn Liquid Glass control (~0.35s). */
    val PRESS_RELEASE = SpringSpec(0.35f, 0.65f)
    /** Preset mặc định (iOS 26 .snappy 0.5s): bề mặt mở ra/bung từ nút (sheet, thẻ, bảng tab, nút Orb). */
    val SETTLE = SpringSpec(0.50f, 0.78f)
    /** Thanh công cụ, nút bung ra từ viên thuốc địa chỉ, rail (iOS 26 .snappy 0.35s): mượt gọn, không lắc. */
    val MENU_MORPH = SpringSpec(0.35f, 0.85f)
    /** Menu nổi & kính lỏng bung ra từ nút (iOS 26 .bouncy 0.5s): đàn hồi êm kiểu Liquid Glass. */
    val MENU_OPEN = SpringSpec(0.50f, 0.68f)
    /** Menu/panel khi đóng (iOS 26 .smooth 0.45s): thu gọn mượt, không nảy, đồng nhịp với DISMISS. */
    val MENU_MORPH_CLOSE = SpringSpec(0.45f, 0.96f)
    /** Nút nảy mồi sang khung to hơn trước khi menu bung: đồng nhịp control 0.35s. */
    val MENU_POP = SpringSpec(0.35f, 0.68f)
    /** Nút phồng đón khi thẻ thu về kích thước gốc: đồng nhịp control 0.35s. */
    val MENU_POP_BACK = SpringSpec(0.35f, 0.78f)
    /** Viên gạt của công tắc chạy về hai đầu (iOS 26 .snappy 0.35s). */
    val SWITCH = SpringSpec(0.35f, 0.78f)
    /** Đóng lại, thu về nút, trả về vị trí cũ (iOS 26 .smooth 0.45s): không chạy lố qua nút. */
    val DISMISS = SpringSpec(0.45f, 0.96f)

    /** Material changes must not overshoot; respect Android's animator duration scale. */
    const val GLASS_TONE_DURATION_MS = 600L

    fun glassToneAnimator(from: Float, to: Float): ValueAnimator =
        floatTimeline(from, to, GLASS_TONE_DURATION_MS, android.view.animation.PathInterpolator(0.35f, 0f, 0.65f, 1f))

    fun languageTransitionAnimator(): ValueAnimator =
        floatTimeline(0f, 1f, 450L, android.view.animation.PathInterpolator(.25f, .65f, .25f, 1f))

    /** Returns the native animator unstarted. The caller still owns listeners, start and handoff. */
    fun floatTimeline(from: Float, to: Float, durationMs: Long, easing: TimeInterpolator): ValueAnimator =
        ValueAnimator.ofFloat(from, to).apply {
            duration = durationMs
            interpolator = easing
        }

    /** Native rotation timeline. Callers own its lifetime and the initial angle. */
    internal fun rotationLoop(view: View, from: Float, durationMs: Long): ObjectAnimator =
        ObjectAnimator.ofFloat(view, View.ROTATION, from, from + 360f).apply {
            duration = durationMs
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = android.view.animation.LinearInterpolator()
        }

    /** Disposal for owners that do not want cancel/end callbacks from a superseded timeline. */
    fun discardTimeline(animator: ValueAnimator?) {
        animator?.let {
            it.removeAllListeners()
            it.removeAllUpdateListeners()
            it.cancel()
        }
    }

    // === Hằng số ===
    /** Nút kính phồng lên +20% khi nhấn (như Liquid Glass của iOS 26). */
    const val GLASS_PRESS_SCALE = 1.20f

    /** Scale đầu/cuối chung của mọi bề mặt hiện/ẩn (menu, dialog, thẻ, thanh...). Chỉ truyền 1f khi muốn thuần fade/trượt. */
    const val SURFACE_SCALE = 0.94f

    /** Scale khi nút/thẻ thu gần về một điểm (về viên thuốc, hút vào Orb) trước khi mờ hẳn. */
    const val COLLAPSE_SCALE = 0.08f

    /** Ngưỡng kết thúc phù hợp cho tiến độ chuẩn hoá (0..1), như morph và resize. */
    val NORMALIZED_VALUE_MIN_CHANGE = DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE

    /**
     * Android 15+ có thể hạ tần số quét khi không có thao tác chạm, làm animation tự chạy
     * (bung menu, morph) chỉ ~60Hz trên màn 120Hz nên kém mượt hơn iOS. Xin tần số cao trong lúc chạy.
     */
    private val frameRateOwners = WeakHashMap<View, MutableSet<Any>>()
    private val frameRateDetach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit

        override fun onViewDetachedFromWindow(view: View) {
            clearFrameRate(view)
        }
    }

    // Owners are plain identity tokens and must not retain the View.
    internal fun boostFrameRate(view: View, owner: Any) {
        val owners = frameRateOwners[view]
        if (owners != null) {
            owners.add(owner)
            return
        }
        val newOwners = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>())
        newOwners.add(owner)
        frameRateOwners[view] = newOwners
        view.addOnAttachStateChangeListener(frameRateDetach)
        view.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH)
        if (DeveloperTools.ENABLED) RenderingCounters.add(Event.VIEW_VOTE_HIGH)
    }

    internal fun releaseFrameRate(view: View, owner: Any) {
        val owners = frameRateOwners[view] ?: return
        owners.remove(owner)
        if (owners.isEmpty()) clearFrameRate(view)
    }

    private fun clearFrameRate(view: View) {
        if (frameRateOwners.remove(view) == null) return
        view.removeOnAttachStateChangeListener(frameRateDetach)
        view.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT)
        if (DeveloperTools.ENABLED) RenderingCounters.add(Event.VIEW_VOTE_DEFAULT)
    }

    private val probedWindows = WeakHashMap<android.view.Window, Unit>()
    internal var backdropUpdates = 0
        private set

    internal fun recordBackdropUpdate() {
        if (!DeveloperTools.ENABLED) return
        backdropUpdates++
        RenderingCounters.add(Event.TAB_BACKDROP_PUBLISHED)
    }

    /** Opt in on a debug build with adb shell setprop log.tag.SummitMotion DEBUG. */
    fun probeFrames(view: View, durationMs: Long = 900) {
        if (!DeveloperTools.ENABLED) return
        val tag = "SummitMotion"
        if (view.context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0 ||
            !android.util.Log.isLoggable(tag, android.util.Log.DEBUG)) return
        var context = view.context
        while (context is android.content.ContextWrapper && context !is android.app.Activity) context = context.baseContext
        val window = (context as? android.app.Activity)?.window ?: return
        if (probedWindows.put(window,Unit) != null) return
        val durations = ArrayList<Long>()
        val gpu = ArrayList<Long>()
        val draw = ArrayList<Long>()
        val issue = ArrayList<Long>()
        var late = 0
        var missed = 0L
        var droppedMetrics = 0
        var peakTransitions = 0
        fun allocated() = android.os.Debug.getRuntimeStat("art.gc.bytes-allocated")?.toLongOrNull() ?: 0L
        val before = allocated()
        val listener = android.view.Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
            val total = frame.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
            val budget = frame.getMetric(android.view.FrameMetrics.DEADLINE)
            durations.add(total)
            frame.getMetric(android.view.FrameMetrics.GPU_DURATION).takeIf { it >= 0 }?.let(gpu::add)
            frame.getMetric(android.view.FrameMetrics.DRAW_DURATION).takeIf { it >= 0 }?.let(draw::add)
            frame.getMetric(android.view.FrameMetrics.COMMAND_ISSUE_DURATION).takeIf { it >= 0 }?.let(issue::add)
            droppedMetrics += dropped
            if (budget > 0 && total > budget) {
                late++
                missed += (total-1)/budget
            }
            peakTransitions = maxOf(peakTransitions, LiquidMotionEngine.activeTransitions)
        }
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        window.addOnFrameMetricsAvailableListener(listener,handler)
        handler.postDelayed({
            window.removeOnFrameMetricsAvailableListener(listener)
            probedWindows.remove(window)
            if (durations.isNotEmpty()) {
                durations.sort()
                gpu.sort()
                draw.sort()
                issue.sort()
                fun ms(data: List<Long>, percent: Int) =
                    if (data.isEmpty()) null else data[((data.size - 1) * percent) / 100] / 1e6
                android.util.Log.d(tag,"frames=${durations.size} p50=${ms(durations,50)} p90=${ms(durations,90)} p95=${ms(durations,95)} " +
                    "p99=${ms(durations,99)} gpuP95=${ms(gpu,95)} drawP95=${ms(draw,95)} " +
                    "commandIssueP95=${ms(issue,95)} ms late=$late missedEstimate=$missed " +
                    "lostMetrics=$droppedMetrics backdropTotal=$backdropUpdates peakTransitions=$peakTransitions " +
                    "processAllocatedBytes=${allocated()-before}")
            }
        }, durationMs)
    }

    private val running =
        WeakHashMap<View, HashMap<DynamicAnimation.ViewProperty, SpringAnimation>>()

    /**
     * Handle cho spring của một giá trị không gắn trực tiếp với View (ví dụ tiến độ morph hoặc kích thước thẻ).
     * Controller chỉ giữ handle để huỷ/kiểm tra; việc tạo, cấu hình và chạy spring luôn thuộc AnimationSystem.
     */
    class FloatSpringHandle internal constructor(private val animation: SpringAnimation) {
        var velocity: Float = 0f
            internal set
        val isRunning: Boolean
            get() = animation.isRunning

        /** Preserve velocity when a drag changes target between frames. */
        internal fun retarget(target: Float) = animation.animateToFinalPosition(target)

        fun cancel() {
            animation.cancel()
        }
    }

    /** Cấu hình vật lý duy nhất cho mọi spring, bất kể đang animate View hay một giá trị thuần. */
    private fun springForce(target: Float, spec: SpringSpec): SpringForce =
        SpringForce(target).apply {
            stiffness = spec.stiffness
            dampingRatio = spec.dampingRatio
        }

    /**
     * Chạy spring cho một giá trị thuần. Dùng chung preset và cấu hình vật lý với spring trên View.
     * Nhờ vậy Origin Morph, đổi kích thước menu và các hiệu ứng View không tự tạo engine riêng.
     */
    fun springFloat(
        from: Float,
        to: Float,
        spec: SpringSpec = SETTLE,
        minimumVisibleChange: Float = DynamicAnimation.MIN_VISIBLE_CHANGE_PIXELS,
        onUpdate: (Float) -> Unit,
        onEnd: ((canceled: Boolean, value: Float, velocity: Float) -> Unit)? = null
    ): FloatSpringHandle = springFloat(
        from, to, spec, minimumVisibleChange, velocity = 0f, onUpdate = onUpdate, onEnd = onEnd
    )

    /** Same spring engine, with optional gesture momentum supplied by the caller. */
    fun springFloat(
        from: Float,
        to: Float,
        spec: SpringSpec = SETTLE,
        minimumVisibleChange: Float = DynamicAnimation.MIN_VISIBLE_CHANGE_PIXELS,
        velocity: Float,
        onUpdate: (Float) -> Unit,
        onEnd: ((canceled: Boolean, value: Float, velocity: Float) -> Unit)? = null
    ): FloatSpringHandle {
        val animation = SpringAnimation(FloatValueHolder(from)).apply {
            spring = springForce(to, spec)
            setStartVelocity(velocity)
            setMinimumVisibleChange(minimumVisibleChange)
            addEndListener { _, canceled, value, velocity ->
                onEnd?.invoke(canceled, value, velocity)
            }
        }
        val handle = FloatSpringHandle(animation)
        animation.addUpdateListener { _, value, speed ->
            handle.velocity = speed
            onUpdate(value)
        }
        animation.start()
        return handle
    }

    /** Chạy một spring cho một thuộc tính của view; spring cũ cùng thuộc tính bị huỷ. */
    fun spring(
        view: View,
        prop: DynamicAnimation.ViewProperty,
        target: Float,
        spec: SpringSpec = SETTLE,
        velocity: Float = 0f,
        onEnd: (() -> Unit)? = null
    ) {
        val map = running.getOrPut(view) { HashMap() }
        val anim = SpringAnimation(view, prop)
        anim.spring = springForce(target, spec)
        anim.setStartVelocity(velocity)
        if (prop === DynamicAnimation.ALPHA) {
            anim.setMinValue(0f)
            anim.setMaxValue(1f)
        } else if (prop === DynamicAnimation.SCALE_X || prop === DynamicAnimation.SCALE_Y) {
            anim.setMinValue(0f) // spring nảy qua 0 sẽ làm view bị lật ngược
        }
        val vote = Any()
        anim.addEndListener { _, canceled, _, _ ->
            if (map[prop] === anim) map.remove(prop)
            if (map.isEmpty() && running[view] === map) running.remove(view)
            releaseFrameRate(view, vote)
            if (!canceled) onEnd?.invoke()
        }
        boostFrameRate(view, vote)
        map.put(prop, anim)?.cancel()
        anim.start()
    }

    /** Chỉ huỷ spring của một thuộc tính (vd. để tay kéo trực tiếp mà không dừng các spring khác). */
    fun cancel(view: View, prop: DynamicAnimation.ViewProperty) {
        running[view]?.remove(prop)?.cancel()
    }

    /** Huỷ mọi animation (spring và ViewPropertyAnimator) đang chạy trên view. */
    fun cancel(view: View) {
        running.remove(view)?.values?.toList()?.forEach { it.cancel() }
        view.animate().cancel()
    }

    /** Có đang chạy spring cho thuộc tính này về đúng đích đó không (để khỏi khởi động lại giữa chừng). */
    private fun isSpringingTo(view: View, prop: DynamicAnimation.ViewProperty, target: Float): Boolean {
        val anim = running[view]?.get(prop) ?: return false
        return anim.isRunning && anim.spring.finalPosition == target
    }

    fun fade(view: View, to: Float, spec: SpringSpec = QUICK, onEnd: (() -> Unit)? = null) {
        // Hai sự kiện liên tiếp cùng yêu cầu fade về một giá trị (vd. tải trang xong) không được làm đổi tốc độ giữa chừng.
        if (onEnd == null && isSpringingTo(view, DynamicAnimation.ALPHA, to)) return
        spring(view, DynamicAnimation.ALPHA, to, spec, onEnd = onEnd)
    }

    /** Transfer only a returning press scale to a real-source morph. Static scale
     * and unrelated animations remain untouched; the morph owns the next pop. */
    internal fun settlePressScaleForMorph(view: View) {
        if (isSpringingTo(view, DynamicAnimation.SCALE_X, 1f)) {
            cancel(view, DynamicAnimation.SCALE_X)
            view.scaleX = 1f
        }
        if (isSpringingTo(view, DynamicAnimation.SCALE_Y, 1f)) {
            cancel(view, DynamicAnimation.SCALE_Y)
            view.scaleY = 1f
        }
    }

    fun scaleTo(view: View, sx: Float, sy: Float = sx, spec: SpringSpec = SETTLE) {
        spring(view, DynamicAnimation.SCALE_X, sx, spec)
        spring(view, DynamicAnimation.SCALE_Y, sy, spec)
    }

    /** Nhấn xuống: đổi kích thước nhanh (scale < 1 là co lại, > 1 là phồng lên). */
    fun pressDown(view: View, scale: Float) = scaleTo(view, scale, scale, QUICK)

    /**
     * Gắn hiệu ứng nhấn theo loại view: nút kính (scale <= PRESS_SCALE_PILL) phồng lên khi nhấn,
     * hàng danh sách/thẻ co lại. Cả hai nhả ra nảy.
     */
    fun press(v: View, scale: Float) {
        if (scale <= Constants.PRESS_SCALE_PILL) attachGlassPress(v) else attachPress(v, v, scale)
    }

    /** Nhả tay: bật về kích thước gốc, nảy mạnh. */
    fun pressUp(view: View) = scaleTo(view, 1f, 1f, PRESS_RELEASE)

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPress(touch: View, target: View = touch, scale: Float) {
        ElasticPull.bind(touch, target, standalone = scale == GLASS_PRESS_SCALE) { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Chỉ áp dụng Spatial Awareness (bung từ điểm chạm) cho hiệu ứng co lại (scale < 1).
                    // Các nút kính phồng lên (scale > 1) giữ pivot ở tâm để phồng đều, tránh cảm giác "bay".
                    if (scale < 1f) {
                        target.pivotX = ev.x.coerceIn(0f, target.width.toFloat())
                        target.pivotY = ev.y.coerceIn(0f, target.height.toFloat())
                    }
                    unclipParents(target)
                    pressDown(target, scale)
                }
                MotionEvent.ACTION_UP -> {
                    // Chạm nhanh thì spring nhấn chưa kịp tới đích: đẩy tới ~70% để lần nhả luôn nảy rõ.
                    val mid = 1f + (scale - 1f) * 0.7f
                    if (Math.abs(target.scaleX - 1f) < Math.abs(mid - 1f)) {
                        target.scaleX = mid
                        target.scaleY = mid
                    }
                    pressUp(target)
                    if (scale < 1f) resetPivotLater(target)
                    if (ev.x >= 0f && ev.x <= v.width && ev.y >= 0f && ev.y <= v.height) {
                        v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    pressUp(target)
                    if (scale < 1f) resetPivotLater(target)
                }
            }
        }
    }

    private fun resetPivotLater(target: View) {
        target.post {
            target.pivotX = target.width / 2f
            target.pivotY = target.height / 2f
        }
    }

    /**
     * View cha mặc định cắt phần con vẽ tràn ra ngoài (kể cả theo padding), làm nút phồng lên bị lẹm.
     * Dừng ở khung cuộn: ScrollView phải giữ cắt nội dung trong khung của nó, nếu không phần cuộn
     * sẽ tràn lên đè tiêu đề.
     */
    fun unclipParents(view: View) {
        var p = view.parent
        while (p is android.view.ViewGroup) {
            if (p is android.widget.ScrollView || p is android.widget.HorizontalScrollView ||
                p is android.widget.AbsListView
            ) break
            p.clipChildren = false
            p.clipToPadding = false
            p = p.parent
        }
    }

    /** Nút kính: phồng lên khi nhấn rồi nảy về. */
    fun attachGlassPress(touch: View, target: View = touch) =
        attachPress(touch, target, GLASS_PRESS_SCALE)

    /**
     * Hiện một bề mặt: bắt đầu từ trạng thái đầu (alpha 0, scale [fromScale], lệch Y [offsetY]) rồi fade + phồng + trượt về nghỉ.
     * Dùng cho dialog, thẻ, menu, toast. [toAlpha] là độ mờ lúc nghỉ. Muốn bung từ góc thì đặt pivot trước khi gọi.
     * Không đụng tới visibility; xem [appear] cho view đang GONE.
     */
    fun enter(
        view: View,
        offsetY: Float = 0f,
        fromScale: Float = SURFACE_SCALE,
        toAlpha: Float = 1f,
        spec: SpringSpec = SETTLE
    ) {
        view.alpha = 0f
        view.scaleX = fromScale
        view.scaleY = fromScale
        fade(view, toAlpha, QUICK)
        scaleTo(view, 1f, 1f, spec)
        if (offsetY != 0f) {
            view.translationY = offsetY
            spring(view, DynamicAnimation.TRANSLATION_Y, 0f, spec)
        }
    }

    /** Đóng một bề mặt: thu về [toScale], trượt tới [offsetY] (nếu khác 0) và fade ra; [onEnd] chạy khi fade xong. */
    fun exit(
        view: View,
        offsetY: Float = 0f,
        toScale: Float = SURFACE_SCALE,
        spec: SpringSpec = DISMISS,
        onEnd: (() -> Unit)? = null
    ) {
        scaleTo(view, toScale, toScale, spec)
        if (offsetY != 0f) spring(view, DynamicAnimation.TRANSLATION_Y, offsetY, spec)
        fade(view, 0f, spec, onEnd)
    }

    /**
     * [enter] cho một thanh/bề mặt đang ẩn (GONE): đặt VISIBLE rồi chạy [enter].
     * Đang hiện thì không làm gì; đang ẩn dở thì đảo chiều từ đúng vị trí hiện tại, không nhảy về đầu.
     */
    fun appear(view: View, offsetY: Float = 0f, fromScale: Float = SURFACE_SCALE, toAlpha: Float = 1f) {
        if (view.visibility == View.VISIBLE) {
            if (isSpringingTo(view, DynamicAnimation.ALPHA, 0f)) {
                fade(view, toAlpha, QUICK)
                spring(view, DynamicAnimation.TRANSLATION_Y, 0f, SETTLE)
                scaleTo(view, 1f, 1f, SETTLE)
            }
            return
        }
        cancel(view)
        view.visibility = View.VISIBLE
        enter(view, offsetY, fromScale, toAlpha)
    }

    /**
     * [exit] rồi mới đặt [View.GONE] và trả thuộc tính về gốc.
     * Nếu trong lúc đó [appear] được gọi lại thì việc ẩn bị huỷ và không đụng vào view.
     */
    fun disappear(view: View, offsetY: Float = 0f, toScale: Float = SURFACE_SCALE, onEnd: (() -> Unit)? = null) {
        if (view.visibility != View.VISIBLE) {
            onEnd?.invoke()
            return
        }
        exit(view, offsetY, toScale) {
            view.visibility = View.GONE
            view.alpha = 1f
            view.translationY = 0f
            view.scaleX = 1f
            view.scaleY = 1f
            onEnd?.invoke()
        }
    }

    /**
     * Khi [change] làm các view trong [views] đổi chỗ (xoá một thẻ, sắp xếp lại), cho từng view trượt từ vị trí cũ
     * về vị trí mới bằng spring thay vì nhảy cóc (kỹ thuật FLIP). Vị trí lấy theo màn hình, tính cả transform đang chạy.
     */
    fun reflow(container: android.view.ViewGroup, views: Collection<View>, spec: SpringSpec = SETTLE, change: () -> Unit) {
        val before = HashMap<View, IntArray>()
        val loc = IntArray(2)
        for (v in views) {
            if (!v.isAttachedToWindow) continue
            v.getLocationOnScreen(loc)
            before[v] = intArrayOf(loc[0], loc[1])
        }
        change()
        val observer = container.viewTreeObserver
        if (!observer.isAlive) return
        observer.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (container.viewTreeObserver.isAlive) container.viewTreeObserver.removeOnPreDrawListener(this)
                val now = IntArray(2)
                for ((v, old) in before) {
                    if (!v.isAttachedToWindow) continue
                    v.getLocationOnScreen(now)
                    val dx = old[0] - now[0]
                    val dy = old[1] - now[1]
                    if (dx == 0 && dy == 0) continue
                    v.translationX += dx
                    v.translationY += dy
                    spring(v, DynamicAnimation.TRANSLATION_X, 0f, spec)
                    spring(v, DynamicAnimation.TRANSLATION_Y, 0f, spec)
                }
                return true
            }
        })
    }

    /** Directional spring reveal for section bodies controlled by a SegmentedControl. */
    fun springSectionReveal(view: View, direction: Int, distancePx: Float) {
        if (direction == 0) return
        cancel(view)
        view.alpha = 0f
        view.translationX = direction * distancePx
        fade(view, 1f, QUICK)
        spring(view, DynamicAnimation.TRANSLATION_X, 0f, MENU_MORPH)
    }

    /** Smooth Summit spring height + alpha reveal/collapse for expandable disclosure blocks. */
    fun springDisclosure(
        view: View,
        expanded: Boolean,
        currentAnim: FloatSpringHandle?,
        isStillExpanded: () -> Boolean,
    ): FloatSpringHandle? {
        currentAnim?.cancel()
        val lp = view.layoutParams
        val parentW = (view.parent as? View)?.let { it.width - it.paddingLeft - it.paddingRight }?.takeIf { it > 0 } ?: 0
        if (lp == null || parentW <= 0) {
            cancel(view)
            view.visibility = if (expanded) View.VISIBLE else View.GONE
            view.alpha = if (expanded) 1f else 0f
            return null
        }
        val fromH = if (view.visibility == View.VISIBLE) view.height else 0
        if (expanded) {
            view.visibility = View.VISIBLE
            view.measure(
                View.MeasureSpec.makeMeasureSpec(parentW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val targetH = view.measuredHeight
            lp.height = fromH
            view.layoutParams = lp
            if (fromH == 0) view.alpha = 0f
            fade(view, 1f, QUICK)
            return springFloat(
                from = fromH.toFloat(),
                to = targetH.toFloat(),
                spec = SETTLE,
                onUpdate = { h ->
                    val nh = h.toInt().coerceAtLeast(0)
                    if (lp.height != nh) {
                        lp.height = nh
                        view.layoutParams = lp
                    }
                },
                onEnd = { canceled, _, _ ->
                    if (!canceled && isStillExpanded()) {
                        lp.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                        view.layoutParams = lp
                    }
                }
            )
        }
        if (fromH <= 0) {
            view.visibility = View.GONE
            view.alpha = 0f
            lp.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            view.layoutParams = lp
            return null
        }
        lp.height = fromH
        view.layoutParams = lp
        fade(view, 0f, QUICK)
        return springFloat(
            from = fromH.toFloat(),
            to = 0f,
            spec = DISMISS,
            onUpdate = { h ->
                val nh = h.toInt().coerceAtLeast(0)
                if (lp.height != nh) {
                    lp.height = nh
                    view.layoutParams = lp
                }
            },
            onEnd = { canceled, _, _ ->
                if (!canceled && !isStillExpanded()) {
                    view.visibility = View.GONE
                    lp.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    view.layoutParams = lp
                }
            }
        )
    }
}
