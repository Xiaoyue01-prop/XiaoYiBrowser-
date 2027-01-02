package com.example.webedge

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.dynamicanimation.animation.DynamicAnimation
import eightbitlab.com.blurview.BlurTarget
import java.util.Locale
import kotlin.math.abs

internal class LiveActivityCard(
    context: Context,
    blurTarget: BlurTarget,
    private val d: Float,
    isNight: Boolean,
    private val onMediaAction: (LiveEvent, LiveMediaAction) -> Unit,
    private val onOpen: (LiveEvent) -> Unit
) : FrameLayout(context) {
    private enum class CapsuleLayout(val heightDp: Int) {
        MEDIA(104), DOWNLOAD(96), STATUS(88);

        companion object {
            fun forKind(kind: LiveKind) = when (kind) {
                LiveKind.MUSIC, LiveKind.VIDEO, LiveKind.READER_AUDIO -> MEDIA
                LiveKind.DOWNLOAD -> DOWNLOAD
                LiveKind.FOOTBALL, LiveKind.READER, LiveKind.ORGANIZER, LiveKind.ASSISTANT -> STATUS
            }
        }
    }

    private var layout = CapsuleLayout.STATUS
    private var shown: LiveEvent? = null
    private var index = 0
    private var pageCount = 0
    val preferredHeightPx: Int get() = dp(layout.heightDp)
    var onHeightChanged: (() -> Unit)? = null
    var acceptsInput = true
    var openingDownloadInput = false

    private val surface = GlassSystem.Preset.TOOLBAR_BUTTON
    private val glass = GlassSystem.createBlurView(context, blurTarget, surface, d, isNight, rim = false)
    val glassView: View get() = glass

    private val contrastScrim = View(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val heading = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val icon = ImageView(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val title = label(16f).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val caption = label(12f)
    private val progress = PassiveProgress()
    private val seek = MediaSeekBar()
    private val play = button()
    private val cancel = button()
    private val dots = PageDots()
    val contentViews: List<View> = listOf(contrastScrim, row, dots)

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var touchActive = false
    private var tapMoved = false
    private var touchSequence = 0
    private var touchEvent: LiveEvent? = null
    private var downX = 0f
    private var downY = 0f
    private var swiped = false
    private var downloadBody = false
    private val cancelBounds = android.graphics.Rect()


    init {
        GlassSystem.preserveForegroundPalette(this)
        background = GlassSystem.create(surface, d, isNight)
        foreground = GlassSystem.createBorder(surface.radiusDp, d, isNight)
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        glass.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(glass, LayoutParams(-1, -1))
        addView(contrastScrim, LayoutParams(-1, -1))

        heading.addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
        heading.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        column.addView(heading, LinearLayout.LayoutParams(-1, -2))
        column.addView(caption, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        column.addView(seek, LinearLayout.LayoutParams(-1, dp(36)))
        column.addView(progress, LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(8) })
        row.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(play, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(4) })
        row.addView(cancel, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(4) })
        addView(row, LayoutParams(-1, -2, Gravity.CENTER_VERTICAL).apply {
            marginStart = dp(28)
            marginEnd = dp(24)
        })
        addView(dots, LayoutParams(dp(8), -1, Gravity.END).apply { marginEnd = dp(13) })

        isFocusable = true
        setOnClickListener { eventForClick()?.let(onOpen) }
        play.setOnClickListener {
            eventForClick()?.takeIf(::canPlay)?.let { onMediaAction(it, LiveMediaAction.Toggle) }
        }
        cancel.setImageDrawable(PathIcon(Icons.CLOSE, Color.WHITE))
        cancel.contentDescription = "Hủy tải xuống"
        cancel.setOnClickListener {
            val event = eventForClick()?.takeIf { it.kind == LiveKind.DOWNLOAD } ?: return@setOnClickListener
            if (!event.key.startsWith("dl:")) return@setOnClickListener
            val id = event.key.removePrefix("dl:").toLongOrNull() ?: return@setOnClickListener
            DownloadLiveUpdate.cancel(context, id, event.title)
        }
    }

    private fun label(sp: Float) = TextView(context).apply {
        textSize = sp
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun button() = ImageView(context).apply {
        isFocusable = true
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(13), dp(13), dp(13), dp(13))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        GlassSystem.observePageTone(this, ::applyPalette)
    }

    override fun onDetachedFromWindow() {
        cancelGesture()
        GlassSystem.removePageToneObserver(this)
        super.onDetachedFromWindow()
    }

    private fun applyPalette(pageColor: Int?) {
        val dark = GlassSystem.isDarkPage(pageColor)
        val primary = GlassSystem.pagePrimaryText(pageColor)
        val secondary = GlassTonePalette.blend(primary, GlassSystem.pageSecondaryText(pageColor), 0.45f)
        title.setTextColor(primary)
        caption.setTextColor(secondary)
        // The optical glass can sample a bright image on a dark page (and vice versa).
        // Keep the foreground legible while leaving the rounded ends clear for refraction.
        val scrim = if (dark) 0x77000000 else 0x77FFFFFF
        val clear = scrim and 0x00FFFFFF
        contrastScrim.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, null).apply {
            setColors(intArrayOf(clear, scrim, scrim, clear), floatArrayOf(0f, 0.06f, 0.94f, 1f))
        }
        icon.setColorFilter(primary)
        play.setColorFilter(primary)
        cancel.setColorFilter(primary)
        play.background = context.roundedPressBackground(dark, insetHDp = 3f, insetVDp = 4f)
        cancel.background = context.roundedPressBackground(dark, insetHDp = 3f, insetVDp = 4f)
        val track = GlassSystem.pageDividerColor(pageColor)
        progress.setColors(primary, track)
        seek.setColors(primary, track)
        dots.color = primary
    }

    fun refresh(events: List<LiveEvent>): Boolean {
        if (events.isEmpty()) {
            cancelGesture()
            shown = null
            return false
        }
        val selected = events.indexOfFirst { it.key == shown?.key }
        index = if (selected >= 0) selected else index.coerceIn(0, events.lastIndex)
        updatePages(events.size)
        bind(events[index])
        return true
    }

    private fun bind(event: LiveEvent) {
        val previous = shown
        if (previous != null && !previous.sameActivity(event)) cancelGesture()
        shown = event
        val previousLayout = layout
        layout = CapsuleLayout.forKind(event.kind)
        if (previous?.kind != event.kind) {
            icon.setImageDrawable(PathIcon(Icons.live(event.kind), Color.WHITE))
        }
        title.updateText(event.title.ifBlank { labelOf(event.kind) })
        seek.visibility = if (layout == CapsuleLayout.MEDIA) VISIBLE else GONE
        play.visibility = seek.visibility
        cancel.visibility = if (layout == CapsuleLayout.DOWNLOAD) VISIBLE else GONE
        when (layout) {
            CapsuleLayout.MEDIA -> bindMedia(event)
            CapsuleLayout.DOWNLOAD -> bindDownload(event)
            CapsuleLayout.STATUS -> bindStatus(event)
        }
        if (layout != previousLayout) onHeightChanged?.invoke()
    }

    private fun bindMedia(event: LiveEvent) {
        val media = event.media
        val canPlay = canPlay(event)
        val canSeek = canPlay && media?.canSeek == true && media.durationMs > 0L
        if (!canSeek) seek.cancelTracking()
        seek.isEnabled = canSeek
        seek.thumb.alpha = if (canSeek) 255 else 0
        if (!seek.isTracking) {
            val fraction = if (media != null && media.durationMs > 0L) {
                (media.positionMs.toDouble() / media.durationMs).coerceIn(0.0, 1.0)
            } else 0.0
            seek.progress = (fraction * seek.max).toInt()
        }

        play.isEnabled = canPlay
        play.alpha = if (canPlay) 1f else 0.45f
        val description = if (event.paused) "Phát" else "Tạm dừng"
        if (play.contentDescription != description) {
            play.contentDescription = description
            play.setImageDrawable(PathIcon(if (event.paused) Icons.PLAY_OUTLINE else Icons.PAUSE_OUTLINE, Color.WHITE))
        }

        if (event.preparing) {
            caption.updateText(event.subtitle.ifBlank { "Đang chuẩn bị" })
            // Preparation uses the same track with no thumb or interaction.
            seek.progress = ((event.progress ?: 0f).coerceIn(0f, 1f) * seek.max).toInt()
        } else {
            val time = media?.takeIf { it.durationMs > 0L }?.let {
                "${formatTime(it.positionMs.coerceAtMost(it.durationMs))} / ${formatTime(it.durationMs)}"
            }
            val parts = listOfNotNull(time, event.subtitle.takeIf(String::isNotBlank))
            caption.updateText(parts.joinToString(" · ").ifBlank { if (event.paused) "Đã tạm dừng" else "Đang phát" })
        }
        progress.visibility = GONE
    }

    private fun bindDownload(event: LiveEvent) {
        val percent = event.progress?.let { "${(it.coerceIn(0f, 1f) * 100).toInt()}%" }
        val state = if (event.paused) event.subtitle.ifBlank { "Tạm dừng" } else "Đang tải"
        caption.updateText(listOfNotNull(state, percent).joinToString(" · "))
        bindProgress(event.progress)
    }

    private fun bindStatus(event: LiveEvent) {
        val reading = event.kind == LiveKind.READER
        val detail = if (reading && event.progress != null) {
            "Đã đọc ${(event.progress.coerceIn(0f, 1f) * 100).toInt()}%"
        } else event.subtitle.ifBlank { if (reading) "Đang đọc" else "Đang theo dõi" }
        caption.updateText(detail)
        bindProgress(if (reading) event.progress else null)
    }

    private fun bindProgress(fraction: Float?) {
        progress.visibility = if (fraction == null) GONE else VISIBLE
        progress.fraction = fraction ?: 0f
    }

    private fun TextView.updateText(value: String) {
        if (!TextUtils.equals(text, value)) text = value
    }

    private fun canPlay(event: LiveEvent): Boolean = !event.preparing && event.media?.sessionKey != null

    private fun visible(snapshot: LiveEvent?): LiveEvent? {
        if (!acceptsInput || snapshot == null || shown?.sameActivity(snapshot) != true) return null
        return LiveEventHub.findVisible(snapshot.key)?.takeIf(snapshot::sameActivity)
    }

    private fun eventForClick(): LiveEvent? {
        if (!touchActive) return visible(shown)
        return if (tapMoved) null else visible(touchEvent)
    }

    fun cancelGesture() {
        touchEvent = null
        isPressed = false
        play.isPressed = false
        cancel.isPressed = false
        seek.cancelTracking()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // Keep taps on the visible capsule away from the outside-dismiss scrim
        // while the spring settles. Never enable input during close.
        if (!acceptsInput && openingDownloadInput && shown?.kind == LiveKind.DOWNLOAD) {
            if (ev.actionMasked != MotionEvent.ACTION_DOWN || !LiquidMotionEngine.acceptsInput(this)) return true
            acceptsInput = true
        }
        if (!acceptsInput) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchSequence++
                touchActive = true
                tapMoved = false
                touchEvent = shown
                downX = ev.x
                downY = ev.y
                swiped = false
                downloadBody = shown?.kind == LiveKind.DOWNLOAD
                if (downloadBody && cancel.isShown) {
                    cancel.getDrawingRect(cancelBounds)
                    offsetDescendantRectToMyCoords(cancel, cancelBounds)
                    downloadBody = !cancelBounds.contains(ev.x.toInt(), ev.y.toInt())
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (maxOf(abs(ev.x - downX), abs(ev.y - downY)) > touchSlop) tapMoved = true
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> cancelGesture()
        }
        // Own the download body from DOWN through UP. The cancel button keeps
        // native dispatch, and paging cancels the snapshot before any click.
        val handled = if (downloadBody) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (!swiped) captureSwipe(ev)
                MotionEvent.ACTION_UP -> {
                    downloadBody = false
                    if (!swiped && !tapMoved && touchEvent?.kind == LiveKind.DOWNLOAD &&
                        maxOf(abs(ev.x - downX), abs(ev.y - downY)) <= touchSlop &&
                        ev.x >= 0 && ev.y >= 0 && ev.x < width && ev.y < height) {
                        performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL -> downloadBody = false
            }
            true
        } else super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            // View may post performClick after dispatch returns. Keep the down snapshot until then.
            val sequence = touchSequence
            post {
                if (touchSequence == sequence) {
                    touchActive = false
                    touchEvent = null
                }
            }
        }
        return handled
    }

    private fun isPageSwipe(ev: MotionEvent): Boolean =
        pageCount > 1 && abs(ev.y - downY) > dp(24) && abs(ev.y - downY) > abs(ev.x - downX)

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = captureSwipe(ev)

    override fun onTouchEvent(ev: MotionEvent): Boolean =
        swiped || captureSwipe(ev) || super.onTouchEvent(ev)

    private fun captureSwipe(ev: MotionEvent): Boolean {
        if (touchEvent == null || ev.actionMasked != MotionEvent.ACTION_MOVE || !isPageSwipe(ev)) return false
        swiped = true
        cancelGesture()
        step(if (ev.y < downY) 1 else -1)
        return true
    }

    override fun canScrollVertically(direction: Int): Boolean =
        if (direction < 0) index > 0 else index + 1 < pageCount

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = pageCount > 1
        if (canScrollVertically(-1)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        if (canScrollVertically(1)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> step(1)
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> step(-1)
        else -> super.performAccessibilityAction(action, arguments)
    }

    private fun updatePages(count: Int) {
        if (pageCount != count) {
            pageCount = count
            dots.visibility = if (count > 1) VISIBLE else GONE
            row.layoutParams = (row.layoutParams as LayoutParams).apply {
                marginEnd = dp(if (count > 1) 29 else 24)
            }
        }
        dots.invalidate()
    }

    private fun step(delta: Int): Boolean {
        if (!acceptsInput) return false
        val events = LiveEventHub.visible()
        if (events.size < 2) return false
        val current = events.indexOfFirst { it.key == shown?.key }.takeIf { it >= 0 } ?: index
        val next = (current + delta).coerceIn(0, events.lastIndex)
        if (next == current) return false
        cancelGesture()
        index = next
        updatePages(events.size)
        bind(events[next])
        for (view in listOf(row, dots)) {
            AnimationSystem.cancel(view, DynamicAnimation.TRANSLATION_Y)
            AnimationSystem.cancel(view, DynamicAnimation.ALPHA)
            view.translationY = (-delta * dp(14)).toFloat()
            view.alpha = 0.25f
            AnimationSystem.spring(view, DynamicAnimation.TRANSLATION_Y, 0f, AnimationSystem.SETTLE)
            AnimationSystem.fade(view, 1f, AnimationSystem.QUICK)
        }
        return true
    }

    private inner class MediaSeekBar : AppCompatSeekBar(this@LiveActivityCard.context) {
        private var inTouch = false
        private var tracked: LiveEvent? = null
        val isTracking: Boolean get() = tracked != null

        init {
            max = 1000
            contentDescription = "Vị trí phát"
            splitTrack = false
            val track = GradientDrawable().apply { cornerRadius = dp(2).toFloat() }
            val fill = GradientDrawable().apply { cornerRadius = dp(2).toFloat() }
            progressDrawable = LayerDrawable(arrayOf(
                track, ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)
            )).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
                for (i in 0..1) {
                    setLayerHeight(i, dp(3))
                    setLayerGravity(i, Gravity.FILL_HORIZONTAL or Gravity.CENTER_VERTICAL)
                }
            }
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(dp(11), dp(11))
            }
            setPadding(dp(6), 0, dp(6), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(view: SeekBar) = Unit
                override fun onStopTrackingTouch(view: SeekBar) = Unit
                override fun onProgressChanged(view: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser && !inTouch) commit(shown)
                }
            })
        }

        fun setColors(primary: Int, track: Int) {
            val tint = ColorStateList.valueOf(primary)
            progressTintList = tint
            thumbTintList = tint
            progressBackgroundTintList = ColorStateList.valueOf(track)
        }

        fun cancelTracking() {
            tracked = null
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!isEnabled) return false
                    tracked = visible(touchEvent) ?: return false
                    inTouch = true
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_POINTER_DOWN -> cancelTracking()
            }
            if (!inTouch) return false
            val action = ev.actionMasked
            if (action == MotionEvent.ACTION_MOVE && tracked == null) return true
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
                val target = tracked
                val commitGesture = action == MotionEvent.ACTION_UP && target != null && isEnabled
                if (commitGesture) {
                    super.onTouchEvent(ev)
                    commit(target)
                } else {
                    val cancelEvent = MotionEvent.obtain(ev)
                    cancelEvent.action = MotionEvent.ACTION_CANCEL
                    super.onTouchEvent(cancelEvent)
                    cancelEvent.recycle()
                    isPressed = false
                }
                inTouch = false
                tracked = null
                parent.requestDisallowInterceptTouchEvent(false)
                if (!commitGesture && layout == CapsuleLayout.MEDIA) shown?.let(::bindMedia)
                return true
            }
            super.onTouchEvent(ev)
            return true
        }

        private fun commit(snapshot: LiveEvent?) {
            val event = visible(snapshot) ?: return
            val media = event.media?.takeIf { it.canSeek && it.durationMs > 0L } ?: return
            if (!canPlay(event)) return
            val position = (media.durationMs.toDouble() * progress / max).toLong()
            onMediaAction(event, LiveMediaAction.Seek(position))
        }
    }

    private inner class PageDots : View(this@LiveActivityCard.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var color = Color.BLACK
            set(value) { field = value; invalidate() }

        init {
            visibility = GONE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            if (pageCount < 2) return
            val step = minOf(dp(10).toFloat(), height * 0.52f / pageCount)
            val radius = minOf(dp(2).toFloat(), step * 0.34f)
            val first = height / 2f - step * (pageCount - 1) / 2f
            paint.color = color
            repeat(pageCount) { page ->
                paint.alpha = if (page == index) 255 else 77
                canvas.drawCircle(width / 2f, first + page * step, radius, paint)
            }
        }
    }

    private inner class PassiveProgress : View(this@LiveActivityCard.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var fill = Color.BLACK
        private var track = Color.GRAY
        var fraction = 0f
            set(value) {
                val bounded = value.coerceIn(0f, 1f)
                if (field != bounded) { field = bounded; invalidate() }
            }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun setColors(fill: Int, track: Int) {
            this.fill = fill
            this.track = track
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val radius = height / 2f
            paint.color = track
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
            if (fraction == 0f) return
            paint.color = fill
            val extent = maxOf(height.toFloat(), width * fraction).coerceAtMost(width.toFloat())
            val left = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - extent else 0f
            canvas.drawRoundRect(left, 0f, left + extent, height.toFloat(), radius, radius, paint)
        }
    }

    private fun dp(value: Int): Int = (value * d).toInt()

    private fun formatTime(ms: Long): String {
        val seconds = ms / 1000
        return if (seconds >= 3600) {
            "%d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
        } else "%d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
    }

    private fun labelOf(kind: LiveKind): String = when (kind) {
        LiveKind.DOWNLOAD -> "Tải xuống"
        LiveKind.READER -> "Đọc sách"
        LiveKind.READER_AUDIO -> "Nghe bài viết"
        LiveKind.FOOTBALL -> "Bóng đá"
        LiveKind.VIDEO -> "Video"
        LiveKind.MUSIC -> "Âm nhạc"
        LiveKind.ORGANIZER -> "Phân loại tab"
        LiveKind.ASSISTANT -> "Trợ lý Summit"
    }

    companion object {
        // The morph clamps this radius to the current bounds throughout the animation.
        const val MAX_RADIUS_DP = 52
    }
}
