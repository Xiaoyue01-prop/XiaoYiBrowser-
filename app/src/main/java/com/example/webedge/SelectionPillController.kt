package com.example.webedge

import android.app.Activity
import android.graphics.Rect
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import eightbitlab.com.blurview.BlurTarget
import org.json.JSONTokener
import kotlin.math.abs

/** Retain Chromium's selection/action mode and replace only its floating toolbar on the main tab. */
internal class SelectionPillController(
    private val activity: Activity,
    private val root: () -> FrameLayout,
    private val blurTarget: () -> BlurTarget,
    private val density: Float,
    private val allowed: (WebView) -> Boolean,
    private val translate: (String) -> Unit,
    private val search: (String) -> Unit,
    private val message: (String) -> Unit
) {
    private fun dp(v: Int) = (v * density + .5f).toInt()
    private var active: Session? = null
    private enum class Action(val title: String) {
        COPY("Sao chép"), PASTE("Dán"), ALL("Chọn tất cả"), SHARE("Chia sẻ"),
        TRANSLATE("Dịch"), SEARCH("Tìm kiếm")
    }
    private val webResources by lazy {
        runCatching { WebView.getCurrentWebViewPackage()?.packageName?.let {
            activity.packageManager.getResourcesForApplication(it)
        } }.getOrNull()
    }

    fun wrap(web: WebView, callback: ActionMode.Callback): ActionMode.Callback {
        // OEMs with different callbacks retain their own toolbar. Never replace primary action modes.
        if (callback !is ActionMode.Callback2 || !allowed(web)) return callback
        return Session(web, callback)
    }

    fun close() { active?.fallback() }

    private fun kind(item: MenuItem): Action? {
        val id = item.itemId
        when (id) {
            android.R.id.copy -> return Action.COPY
            android.R.id.paste -> return Action.PASTE
            android.R.id.selectAll -> return Action.ALL
            android.R.id.shareText -> return Action.SHARE
        }
        // WebView uses Chromium resources, not necessarily framework IDs.
        val name = runCatching { webResources?.getResourceEntryName(id) }.getOrNull()
        return when (name) {
            "select_action_menu_copy" -> Action.COPY
            "select_action_menu_paste" -> Action.PASTE
            "select_action_menu_select_all" -> Action.ALL
            "select_action_menu_share" -> Action.SHARE
            else -> when (item.title?.toString()?.trim()?.lowercase(java.util.Locale.ROOT)) {
                "copy", "sao chép" -> Action.COPY
                "paste", "dán" -> Action.PASTE
                "select all", "chọn tất cả" -> Action.ALL
                "share", "chia sẻ" -> Action.SHARE
                else -> null
            }
        }
    }

    private inner class Session(private val web: WebView, private val native: ActionMode.Callback2) : ActionMode.Callback2() {
        private var mode: ActionMode? = null
        private var anchorView: View? = null
        private val rect = Rect()
        private var pill: FrameLayout? = null
        private var keys = emptyList<Action>()
        private var items = emptyMap<Action, MenuItem>()
        private var stopped = false
        private var generation = 0
        private val tick = object : Runnable {
            override fun run() {
                if (stopped || active !== this@Session) return
                refresh()
                if (!stopped) web.postDelayed(this, 600L)
            }
        }
        private val update = Runnable { if (!stopped && active === this) refresh() }

        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            if (!native.onCreateActionMode(mode, menu)) return false
            active?.fallback()
            active = this
            this.mode = mode
            web.post(tick)
            return true
        }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            val result = native.onPrepareActionMode(mode, menu)
            web.removeCallbacks(update); web.post(update)
            return result
        }
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = native.onActionItemClicked(mode, item)
        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            native.onGetContentRect(mode, view, outRect)
            anchorView = view; rect.set(outRect)
            web.removeCallbacks(update); web.post(update)
        }
        override fun onDestroyActionMode(mode: ActionMode) {
            generation++
            dispose()
            native.onDestroyActionMode(mode)
        }

        private fun dispose() {
            stopped = true
            web.removeCallbacks(tick); web.removeCallbacks(update)
            pill?.let { view ->
                GlassSystem.removePageToneObserver(view)
                AnimationSystem.cancel(view)
                (view.parent as? FrameLayout)?.removeView(view)
            }
            pill = null; items = emptyMap()
            if (active === this) active = null
        }
        fun fallback() {
            if (stopped) return
            generation++
            dispose()
            runCatching { mode?.hide(0L) } // restore original toolbar without ending selection
        }

        private fun refresh() {
            // Don't rely on a specific provider implementation; fail back to the native menu.
            try { refreshSurface() } catch (_: RuntimeException) { fallback() }
        }

        private fun refreshSurface() {
            val current = mode ?: return
            if (!web.isAttachedToWindow || !web.hasWindowFocus() || !allowed(web)) { fallback(); return }
            val anchor = anchorView ?: return
            if (!anchor.isAttachedToWindow || rect.height() <= 0) { fallback(); return }
            val available = linkedMapOf<Action, MenuItem>()
            val nativeMenu = current.menu
            for (i in 0 until nativeMenu.size()) {
                val item = nativeMenu.getItem(i)
                if (item.isVisible && item.isEnabled) kind(item)?.let { available.putIfAbsent(it, item) }
            }
            // If Chromium does not expose recognizable native editing commands, retain its toolbar.
            if (available.keys.none { it == Action.COPY || it == Action.PASTE || it == Action.ALL }) {
                fallback(); return
            }
            items = available
            val actions = Action.entries.filter { it in available ||
                ((it == Action.TRANSLATE || it == Action.SEARCH) && Action.COPY in available && Action.PASTE !in available) }
            val host = root()
            val visible = Rect(); host.getWindowVisibleDisplayFrame(visible)
            val base = IntArray(2); host.getLocationOnScreen(base)
            val pos = IntArray(2); anchor.getLocationOnScreen(pos)
            // Both native content rect and view origins are converted to screen coordinates.
            if (!visible.intersect(base[0], base[1], base[0] + host.width, base[1] + host.height)) { fallback(); return }
            val selection = Rect(rect).apply {
                if (right <= left) right = left + 1 // insertion caret can be zero-width
                offset(pos[0], pos[1])
            }
            val webOrigin = IntArray(2); web.getLocationOnScreen(webOrigin)
            val webBounds = Rect(webOrigin[0], webOrigin[1], webOrigin[0] + web.width, webOrigin[1] + web.height)
            if (!webBounds.intersect(visible) || !Rect.intersects(selection, webBounds)) {
                fallback(); return
            }
            if (host.width <= dp(32) || visible.width() <= dp(32)) { fallback(); return }
            val maxWidth = minOf(host.width, visible.width()) - dp(24)
            val changed = pill == null || keys != actions
            if (changed) {
                pill?.let { GlassSystem.removePageToneObserver(it); AnimationSystem.cancel(it); host.removeView(it) }
                keys = actions
                build(actions, host)
            }
            val surface = pill ?: return
            surface.measure(View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(dp(46), View.MeasureSpec.EXACTLY))
            val w = surface.measuredWidth.coerceIn(1, maxWidth)
            val h = dp(46)
            val left = (selection.centerX() - w / 2).coerceIn(visible.left + dp(12), visible.right - dp(12) - w)
            val above = selection.top - h - dp(12)
            val below = selection.bottom + dp(20)
            val top = when {
                above >= visible.top + dp(8) -> above
                below + h <= visible.bottom - dp(8) -> below
                else -> { fallback(); return }
            }
            val lp = surface.layoutParams as FrameLayout.LayoutParams
            val x = left - base[0]; val y = top - base[1]
            if (lp.width != w || lp.leftMargin != x || lp.topMargin != y) {
                lp.width = w; lp.height = h; lp.leftMargin = x; lp.topMargin = y
                surface.layoutParams = lp
            }
            // Public ActionMode.hide is temporary, not destructive. Only hide after our replacement exists.
            current.hide(2000L)
            if (changed) {
                surface.scaleX = .88f; surface.scaleY = .88f; surface.alpha = 0f
                AnimationSystem.scaleTo(surface, 1f, 1f, AnimationSystem.PRESS_RELEASE)
                AnimationSystem.fade(surface, 1f, AnimationSystem.QUICK)
            }
        }

        private fun build(actions: List<Action>, host: FrameLayout) {
            val surface = GlassSystem.createGlassPill(activity, blurTarget(), density, GlassSystem.isDarkPage()).apply {
                isFocusable = false; elevation = dp(16).toFloat()
                contentDescription = "Menu văn bản"
            }
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            for ((index, action) in actions.withIndex()) {
                if (index > 0) row.addView(View(activity).apply {
                    setBackgroundColor(GlassSystem.pageDividerColor())
                }, LinearLayout.LayoutParams(dp(1), dp(20)))
                val label = TextView(activity).apply {
                    text = action.title; textSize = 14f; gravity = Gravity.CENTER
                    setSingleLine(); setPadding(dp(14), 0, dp(14), 0)
                    GlassSystem.setGlassTextPalette(this)
                    isClickable = true; isFocusable = false
                    setOnClickListener { choose(action) }
                    // Text stands in for the usual icon press animation.
                    setOnTouchListener { v, e ->
                        when (e.actionMasked) {
                            MotionEvent.ACTION_DOWN -> AnimationSystem.pressDown(v, AnimationSystem.GLASS_PRESS_SCALE)
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> AnimationSystem.pressUp(v)
                        }; false
                    }
                }
                row.addView(label, LinearLayout.LayoutParams(-2, -1))
            }
            val scroll = PullScroll(surface).apply {
                isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
                isFillViewport = false; isFocusable = false
                addView(row, FrameLayout.LayoutParams(-2, -1))
            }
            surface.addView(scroll, FrameLayout.LayoutParams(-2, -1))
            host.addView(surface, FrameLayout.LayoutParams(-2, dp(46), Gravity.TOP or Gravity.LEFT))
            GlassSystem.bindGlassForegroundHost(surface)
            GlassSystem.observePageTone(surface) { color ->
                for (i in 0 until row.childCount) if (row.getChildAt(i) !is TextView)
                    row.getChildAt(i).setBackgroundColor(GlassSystem.pageDividerColor(color))
            }
            pill = surface
        }

        private fun choose(action: Action) {
            val current = mode ?: return
            if (stopped || !allowed(web)) { fallback(); return }
            items[action]?.let { item ->
                if (!runCatching { native.onActionItemClicked(current, item) }.getOrDefault(false)) fallback()
                return
            }
            // Only user-initiated actions read the DOM selection. No clipboard harvesting, logs, JS bridge or persistence.
            val ticket = ++generation
            val page = web.url
            web.evaluateJavascript("""(function(){var e=document.activeElement;if(e&&(e.isContentEditable||/^(INPUT|TEXTAREA|IFRAME)$/i.test(e.tagName)))return '';return String(window.getSelection()||'').slice(0,5000);})()""") { raw ->
                if (stopped || generation != ticket || active !== this || !allowed(web) || web.url != page) return@evaluateJavascript
                val text = (runCatching { JSONTokener(raw).nextValue() }.getOrNull() as? String)?.trim().orEmpty()
                if (text.isBlank()) { message("Không lấy được văn bản đã chọn"); fallback(); return@evaluateJavascript }
                current.finish()
                if (action == Action.TRANSLATE) translate(text) else if (action == Action.SEARCH) search(text)
            }
        }
    }

    /** Horizontal scroll remains native; independent observer bends the outer glass in any direction. */
    private inner class PullScroll(surface: View) : HorizontalScrollView(activity) {
        private val pull = ElasticPull.observer(surface)
        private val slop = ViewConfiguration.get(activity).scaledTouchSlop
        private var x = 0f; private var y = 0f; private var vertical = false
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            pull(event)
            return super.dispatchTouchEvent(event)
        }
        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x = event.rawX; y = event.rawY; vertical = false }
                MotionEvent.ACTION_MOVE -> if (abs(event.rawY - y) > slop && abs(event.rawY - y) > abs(event.rawX - x)) {
                    vertical = true; return true
                }
            }
            return super.onInterceptTouchEvent(event)
        }
        override fun onTouchEvent(event: MotionEvent): Boolean = if (vertical) true else super.onTouchEvent(event)
    }
}
