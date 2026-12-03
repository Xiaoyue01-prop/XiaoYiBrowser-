package com.example.webedge

import android.app.Activity
import android.content.Intent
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

/** Retain native selection handles/actions; replace only the floating toolbar on WebView or Reader text. */
internal class SelectionPillController(
    private val activity: Activity,
    private val root: () -> FrameLayout,
    private val blurTarget: () -> BlurTarget,
    private val density: Float,
    private val allowed: (View) -> Boolean,
    private val translate: (String) -> Unit,
    private val search: (String) -> Unit,
    private val message: (String) -> Unit
) {
    private fun dp(v: Int) = (v * density + .5f).toInt()
    private var active: Session? = null
    private var retiring: FrameLayout? = null
    private val retireTimeout = Runnable { clearRetiring() }

    private fun removeSurface(view: FrameLayout) {
        GlassSystem.removePageToneObserver(view)
        AnimationSystem.cancel(view)
        (view.parent as? FrameLayout)?.removeView(view)
    }

    private fun clearRetiring() {
        val view = retiring ?: return
        retiring = null
        view.removeCallbacks(retireTimeout)
        removeSurface(view)
    }

    private fun retire(view: FrameLayout) {
        clearRetiring()
        GlassSystem.removePageToneObserver(view)
        // Selection ended: keep only a visual surface until the shared close spring completes.
        // Disable input/accessibility immediately; do not block a new selection below it.
        view.isClickable = false
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        for (i in 0 until view.childCount) {
            (view.getChildAt(i) as? PullScroll)?.retireInput()
        }
        if (!view.isAttachedToWindow || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            removeSurface(view)
            return
        }
        retiring = view
        view.postDelayed(retireTimeout, 500L)
        AnimationSystem.exit(view, toScale = .82f, spec = AnimationSystem.MENU_MORPH_CLOSE) {
            if (retiring === view) clearRetiring()
        }
    }
    private enum class Action(val title: String) {
        COPY("Sao chép"), PASTE("Dán"), ALL("Chọn tất cả"), SHARE("Chia sẻ"),
        TRANSLATE("Dịch"), SEARCH("Tìm kiếm")
    }
    private val webResources by lazy {
        runCatching { WebView.getCurrentWebViewPackage()?.packageName?.let {
            activity.packageManager.getResourcesForApplication(it)
        } }.getOrNull()
    }

    fun wrap(source: View, callback: ActionMode.Callback): ActionMode.Callback? {
        // Strict Summit-only floating selection: refuse unsupported sessions, never return the OEM callback.
        if (callback !is ActionMode.Callback2 || !allowed(source)) return null
        return Session(source, callback)
    }

    val hasActiveSession: Boolean get() = active != null

    fun close() {
        active?.endSession()
        clearRetiring()
    }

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

    private inner class Session(private val source: View, private val native: ActionMode.Callback2) : ActionMode.Callback2() {
        private var mode: ActionMode? = null
        private var anchorView: View? = null
        private val rect = Rect()
        private var pill: FrameLayout? = null
        private var keys = emptyList<Action>()
        private var items = emptyMap<Action, MenuItem>()
        private var stopped = false
        private var generation = 0
        private var startupAt = 0L
        private val tick = object : Runnable {
            override fun run() {
                if (stopped || active !== this@Session) return
                refresh()
                if (!stopped) source.postDelayed(this, 600L)
            }
        }
        private val update = Runnable { if (!stopped && active === this) refresh() }

        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            if (!native.onCreateActionMode(mode, menu)) return false
            active?.endSession()
            clearRetiring()
            active = this
            this.mode = mode
            startupAt = android.os.SystemClock.uptimeMillis()
            // Hide before Android first lays out its floating toolbar, not after our view is built.
            // Keep the native toolbar hidden throughout the session, including startup.
            suppressNative(mode)
            source.post(tick)
            return true
        }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            val result = native.onPrepareActionMode(mode, menu)
            suppressNative(mode)
            source.removeCallbacks(update); source.post(update)
            return result
        }
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = native.onActionItemClicked(mode, item)
        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            native.onGetContentRect(mode, view, outRect)
            anchorView = view; rect.set(outRect)
            suppressNative(mode)
            source.removeCallbacks(update); source.post(update)
        }
        private fun suppressNative(mode: ActionMode) {
            if (stopped || active !== this) return
            // Some OEMs do not initialize the toolbar until after onCreateActionMode.
            // Retry at prepare/content-rect callbacks; never suppress it for a stopped session.
            runCatching { mode.hide(2000L) }
        }
        override fun onDestroyActionMode(mode: ActionMode) {
            generation++
            val animate = active === this && source.isAttachedToWindow && source.hasWindowFocus() &&
                runCatching { allowed(source) }.getOrDefault(false)
            try { dispose(animate) } finally { native.onDestroyActionMode(mode) }
        }

        private fun dispose(animate: Boolean = false) {
            stopped = true
            source.removeCallbacks(tick); source.removeCallbacks(update)
            val view = pill
            pill = null; items = emptyMap()
            if (active === this) active = null
            if (view != null) {
                if (animate) retire(view) else removeSurface(view)
            }
        }
        fun endSession() {
            if (stopped) return
            generation++
            val current = mode
            // Finish the native selection session rather than reviving its toolbar.
            dispose()
            runCatching { current?.finish() }
        }

        private fun refresh() {
            // Unsupported providers/geometry end the session; never restore the OEM menu.
            try { refreshSurface() } catch (_: RuntimeException) { endSession() }
        }

        private fun refreshSurface() {
            val current = mode ?: return
            suppressNative(current) // Renew even while waiting for the initial content rect.
            if (!source.isAttachedToWindow || !source.hasWindowFocus() || !allowed(source)) { endSession(); return }
            val anchor = anchorView ?: run {
                if (android.os.SystemClock.uptimeMillis() - startupAt >= 700L) endSession()
                return
            }
            if (!anchor.isAttachedToWindow || rect.height() <= 0) { endSession(); return }
            val available = linkedMapOf<Action, MenuItem>()
            val nativeMenu = current.menu
            for (i in 0 until nativeMenu.size()) {
                val item = nativeMenu.getItem(i)
                if (item.isVisible && item.isEnabled) kind(item)?.let { available.putIfAbsent(it, item) }
            }
            // If Chromium does not expose recognizable editing commands, end selection.
            if (available.keys.none { it == Action.COPY || it == Action.PASTE || it == Action.ALL }) {
                endSession(); return
            }
            items = available
            val actions = Action.entries.filter { it in available ||
                ((it == Action.TRANSLATE || it == Action.SEARCH || (it == Action.SHARE && source is TextView)) &&
                    Action.COPY in available && Action.PASTE !in available) }
            val host = root()
            val visible = Rect(); host.getWindowVisibleDisplayFrame(visible)
            val base = IntArray(2); host.getLocationOnScreen(base)
            val pos = IntArray(2); anchor.getLocationOnScreen(pos)
            // Both native content rect and view origins are converted to screen coordinates.
            if (!visible.intersect(base[0], base[1], base[0] + host.width, base[1] + host.height)) { endSession(); return }
            val selection = Rect(rect).apply {
                if (right <= left) right = left + 1 // insertion caret can be zero-width
                offset(pos[0], pos[1])
            }
            val sourceOrigin = IntArray(2); source.getLocationOnScreen(sourceOrigin)
            // Reader's article TextView can be much taller than the clipped ScrollView viewport.
            // Preserve the original WebView geometry (its own scroll offset is not a viewport origin).
            val sourceBounds = if (source is TextView) {
                Rect().also {
                    if (!source.getLocalVisibleRect(it)) { endSession(); return }
                    it.offset(sourceOrigin[0], sourceOrigin[1])
                }
            } else Rect(sourceOrigin[0], sourceOrigin[1], sourceOrigin[0] + source.width, sourceOrigin[1] + source.height)
            if (!sourceBounds.intersect(visible) || !Rect.intersects(selection, sourceBounds)) {
                endSession(); return
            }
            if (source is TextView) selection.intersect(sourceBounds)
            if (host.width <= dp(32) || visible.width() <= dp(32)) { endSession(); return }
            val maxWidth = minOf(host.width, visible.width()) - dp(24)
            val changed = pill == null || keys != actions
            if (changed) {
                pill?.let(::removeSurface)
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
                // Select All in a long Reader article can span the entire viewport.
                source is TextView && visible.height() >= h + dp(16) -> visible.top + dp(8)
                else -> { endSession(); return }
            }
            val lp = surface.layoutParams as FrameLayout.LayoutParams
            val x = left - base[0]; val y = top - base[1]
            if (lp.width != w || lp.leftMargin != x || lp.topMargin != y) {
                lp.width = w; lp.height = h; lp.leftMargin = x; lp.topMargin = y
                surface.layoutParams = lp
            }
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
            if (stopped || !allowed(source)) { endSession(); return }
            items[action]?.let { item ->
                if (!runCatching { native.onActionItemClicked(current, item) }.getOrDefault(false)) endSession()
                return
            }
            // Reader is a native, read-only TextView: use its actual selection, not the hidden WebView.
            if (source is TextView) {
                val start = minOf(source.selectionStart, source.selectionEnd)
                val end = maxOf(source.selectionStart, source.selectionEnd)
                val content = source.text
                val selected = if (start >= 0 && end > start && end <= content.length)
                    content.subSequence(start, minOf(end, start + (if (action == Action.SHARE) 100_000 else 5000))).toString().trim() else ""
                if (selected.isBlank()) { message("Không lấy được văn bản đã chọn"); endSession(); return }
                current.finish()
                when (action) {
                    Action.TRANSLATE -> translate(selected)
                    Action.SEARCH -> search(selected)
                    Action.SHARE -> runCatching {
                        activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, selected)
                        }, null))
                    }.onFailure { message("Không thể chia sẻ văn bản") }
                    else -> Unit
                }
                return
            }
            val web = source as? WebView ?: run { endSession(); return }
            // Only user-initiated actions read the DOM selection. No clipboard harvesting, logs, JS bridge or persistence.
            val ticket = ++generation
            val page = web.url
            web.evaluateJavascript("""(function(){var e=document.activeElement;if(e&&(e.isContentEditable||/^(INPUT|TEXTAREA|IFRAME)$/i.test(e.tagName)))return '';return String(window.getSelection()||'').slice(0,5000);})()""") { raw ->
                if (stopped || generation != ticket || active !== this || !allowed(source) || web.url != page) return@evaluateJavascript
                val text = (runCatching { JSONTokener(raw).nextValue() }.getOrNull() as? String)?.trim().orEmpty()
                if (text.isBlank()) { message("Không lấy được văn bản đã chọn"); endSession(); return@evaluateJavascript }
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
        fun retireInput() {
            val now = android.os.SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try { dispatchTouchEvent(cancel) } finally { cancel.recycle() }
            isEnabled = false
        }
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (!isEnabled) return false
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
