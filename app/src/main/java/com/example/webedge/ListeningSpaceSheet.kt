package com.example.webedge

import android.app.Activity
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.ceil

/** Library uses the shared opaque sheet and its scrolling header; no custom glass implementation. */
internal class ListeningSpaceSheet(
    private val activity: Activity,
    private val density: Float,
    private val accent: Int,
    private val allowed: () -> Boolean,
    private val onPlay: (ListeningSpaceStore.Item, RectF?) -> Unit,
    private val onToast: (String) -> Unit = { Toast.makeText(activity, it, Toast.LENGTH_SHORT).show() }
) {
    private val sheet = BrowserBottomSheet(activity, density, { GlassSystem.isDarkPage() },
        GlassSystem.pagePrimaryText(), accent)
    private val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private var later = false
    private var pendingPlay: Pair<ListeningSpaceStore.Item, RectF?>? = null
    private fun dp(n: Int) = (n * density + .5f).toInt()
    private fun rounded(color: Int, radius: Int = 16) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun label(value: String, sp: Float, secondary: Boolean = false) = TextView(activity).apply {
        text = value; textSize = sp
        GlassSystem.setGlassTextPalette(this, secondary)
    }
    fun show() {
        if (!allowed()) return
        val content = FrameLayout(activity)
        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(16), dp(4), dp(16), dp(20))
        }
        val scroll = ScrollView(activity).apply {
            isFillViewport = true; isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(list, FrameLayout.LayoutParams(-1, -2))
        }
        content.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val dark = GlassSystem.isDarkPage()
        lateinit var control: GlassSystem.SegmentedControl
        control = GlassSystem.SegmentedControl(
            context = activity, density = density, isNight = dark,
            labels = listOf("Nghe tiếp", "Nghe sau"), initialIndex = if (later) 1 else 0,
            selectedColor = accent, normalColor = GlassSystem.pageSecondaryText(),
            trackFill = GlassSystem.createSegmentedTrack(28, density, dark)
        ) { index ->
            if (allowed()) {
                val nextLater = index == 1
                val dir = if (nextLater == later) 0 else if (nextLater) 1 else -1
                later = nextLater
                render()
                scroll.scrollTo(0, 0)
                AnimationSystem.springSectionReveal(body, dir, dp(16).toFloat())
            } else control.select(if (later) 1 else 0, animate = false)
        }
        // Keep the shared glass thumb attached: only replace the section body.
        list.addView(control.view, LinearLayout.LayoutParams(-2, dp(48)).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(14)
        })
        (body.parent as? android.view.ViewGroup)?.removeView(body)
        list.addView(body, LinearLayout.LayoutParams(-1, -2))
        render()
        sheet.show("Listening Space", content, onDismiss = {
            val request = pendingPlay
            pendingPlay = null
            if (request != null) {
                // A Dialog has its own window; wait for Activity focus, not an arbitrary transition delay.
                val decor = activity.window.decorView
                val deadline = android.os.SystemClock.elapsedRealtime() + 750L
                fun deliver() {
                    if (!allowed() || activity.isFinishing || activity.isDestroyed) return
                    if (activity.hasWindowFocus()) onPlay(request.first, request.second)
                    else if (android.os.SystemClock.elapsedRealtime() < deadline) decor.postDelayed({ deliver() }, 16L)
                }
                decor.post { deliver() }
            }
        }, onPageToneChanged = { color ->
            control.applyPageTone(GlassSystem.isDarkPage(color), accent, GlassSystem.pageSecondaryText(color))
            render()
        })
    }
    private fun render() {
        body.removeAllViews()
        val result = runCatching { ListeningSpaceStore.list(activity) }
        val entries = result.getOrDefault(emptyList()).filter { it.later == later }
        if (entries.isEmpty()) {
            body.addView(label(if (result.isFailure) "Không đọc được thư viện" else if (later) "Chưa có bài nghe sau" else "Chưa có bài nghe tiếp", 14f, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(32), 0, dp(32))
            })
            return
        }
        entries.forEach { item ->
            val row = SwipeRow { remove(item) }.apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(10), dp(4), dp(10))
                minimumHeight = dp(76)
            }
            val host = Uri.parse(item.url).host.orEmpty().removePrefix("www.")
            row.addView(label(host.take(1).uppercase().ifBlank { "•" }, 17f).apply {
                gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
                background = rounded(GlassSystem.pageCardColor(), 10)
            }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
            val words = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            words.addView(label(item.title, 15f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (!item.later && item.durationMs > 0) {
                val progress = (item.positionMs.toDouble() / item.durationMs).coerceIn(0.0, 1.0)
                val track = FrameLayout(activity).apply { background = rounded(GlassSystem.pageSheetButtonColor(), 3) }
                val fill = View(activity).apply { background = rounded(GlassSystem.pagePrimaryText(), 3) }
                track.addView(fill, FrameLayout.LayoutParams(0, -1))
                track.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ ->
                    if (r-l != or-ol) fill.layoutParams = FrameLayout.LayoutParams(((r-l)*progress).toInt(), -1)
                }
                words.addView(track, LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(8); bottomMargin = dp(4) })
                val remaining = ceil((item.durationMs - item.positionMs).coerceAtLeast(0L) / 60000.0).toLong()
                words.addView(label("Còn $remaining phút · $host", 12f, true))
            } else words.addView(label(host, 12f, true))
            row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            fun play() {
                if (!allowed() || pendingPlay != null) return
                // Capture screen coordinates before the sheet's exit detaches the row.
                pendingPlay = item to LiquidMotionEngine.boundsOnScreen(row)
                sheet.dismiss()
            }
            row.setOnClickListener { play() }
            row.addView(ImageView(activity).apply {
                setImageDrawable(PathIcon(Icons.MEDIA_PLAY, GlassSystem.pagePrimaryText()))
                setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Phát ${item.title}"
                background = GlassSystem.sheetControlBackground(density)
                AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
                setOnClickListener { play() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            row.addView(ImageView(activity).apply {
                setImageDrawable(PathIcon(Icons.TRASH, GlassSystem.pageSecondaryText()))
                setPadding(dp(14), dp(14), dp(14), dp(14)); contentDescription = "Xóa ${item.title}"
                background = GlassSystem.sheetControlBackground(density)
                AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
                setOnClickListener { remove(item) }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            body.addView(row, LinearLayout.LayoutParams(-1, -2))
            body.addView(View(activity).apply { setBackgroundColor(GlassSystem.pageDividerColor()) }, LinearLayout.LayoutParams(-1, dp(1)))
        }
    }
    private fun remove(item: ListeningSpaceStore.Item) {
        if (!allowed()) return
        sheet.confirm("Xóa bài nghe?", "Bài viết sẽ được xóa khỏi Listening Space.", "Xóa") {
            if (!allowed()) return@confirm
            val ok = runCatching { ListeningSpaceStore.clear(activity, item.url); ReaderSpeechResume.clear(activity, item.url) }.isSuccess
            if (!ok) onToast("Không xóa được bài nghe")
            render()
        }
    }
    /** Intercept horizontal intent only; vertical scrolling and child buttons stay native. */
    private inner class SwipeRow(private val onSwipe: () -> Unit) : LinearLayout(activity) {
        private var x = 0f; private var y = 0f; private var horizontal = false
        private val slop = ViewConfiguration.get(activity).scaledTouchSlop
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x = e.x; y = e.y; horizontal = false }
                MotionEvent.ACTION_MOVE -> if (abs(e.x - x) > slop && abs(e.x - x) > abs(e.y - y) * 1.5f) {
                    horizontal = true; parent.requestDisallowInterceptTouchEvent(true); return true
                }
            }
            return super.onInterceptTouchEvent(e)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!horizontal) {
                if (e.actionMasked == MotionEvent.ACTION_MOVE && abs(e.x - x) > slop && abs(e.x - x) > abs(e.y - y) * 1.5f) {
                    horizontal = true; parent.requestDisallowInterceptTouchEvent(true)
                    val cancel = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                    super.onTouchEvent(cancel); cancel.recycle()
                } else return super.onTouchEvent(e)
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_UP -> { horizontal = false; parent.requestDisallowInterceptTouchEvent(false); if (abs(e.x - x) >= dp(64)) onSwipe() }
                MotionEvent.ACTION_CANCEL -> { horizontal = false; parent.requestDisallowInterceptTouchEvent(false) }
            }
            return true
        }
    }
}
