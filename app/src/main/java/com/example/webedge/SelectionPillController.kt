package com.example.webedge

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.graphics.RectF
import android.text.TextUtils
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
import org.json.JSONObject
import org.json.JSONTokener
import kotlinx.coroutines.*
import kotlin.math.abs

/** Defaults preserve the V1.2 native-toolbar suppression. Debug probes can isolate each part. */
internal data class SelectionToolbarOptions(
    val suppressWithHide: Boolean = true,
    val parkContentRect: Boolean = true,
    val parkedCoordinate: Int = SelectionNativeToolbarPolicy.parkedCoordinate,
    val observeProviderHide: Boolean = true,
    val trace: ((String) -> Unit)? = null
)

/** Retain native selection handles/actions; replace only the floating toolbar on WebView or Reader text. */
internal class SelectionPillController(
    private val activity: Activity,
    private val root: () -> FrameLayout,
    private val blurTarget: () -> BlurTarget,
    private val density: Float,
    private val allowed: (View) -> Boolean,
    private val translate: (String, String?) -> Unit,
    private val search: (String) -> Unit,
    private val message: (String) -> Unit,
    private val toolbarOptions: SelectionToolbarOptions = SelectionToolbarOptions(),
    private val onWebSelection: (WebView, Boolean) -> Unit = { _, _ -> },
    private val openCurrency: (String) -> Unit = {},
    private val openUnit: (String) -> Unit = {},
    private val openCalculation: (String) -> Unit = {},
    private val openCalendar: (String) -> Unit = {},
    private val openMaps: (String) -> Unit = {},
    private val openNotes: (String) -> Unit = {},
    private val liveAffine: Boolean = false,
    private val surfaceWindow: () -> android.view.Window? = { null }
) {
    private fun dp(v: Int) = (v * density + .5f).toInt()
    private fun traceSmart(event: String) {
        // Debug builds only: never log selected text, context, URLs or translation results.
        if ((activity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
            android.util.Log.e("SummitSA", event)
    }
    private var active: Session? = null
    private var pointerDown = false
    private var pillGesture = false
    private val morphAnchor = SelectionMorphAnchor()

    // The Activity sees ordinary touches. Chromium can hold the toolbar via ActionMode while a
    // handle PopupWindow owns the stream, even with no content-rect or scroll changes.
    fun observeTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                morphAnchor.clear()
                pillGesture = active?.containsPill(event.rawX, event.rawY) == true
                pointerDown = !pillGesture
                if (pointerDown) active?.movement()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasDown = pointerDown
                if (wasDown && event.actionMasked == MotionEvent.ACTION_UP) {
                    morphAnchor.release(event.rawX, event.rawY, event.eventTime)
                } else if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    morphAnchor.clear()
                }
                pointerDown = false; pillGesture = false
                if (wasDown) active?.movement()
            }
        }
    }
    private var retiring: FrameLayout? = null
    private val retireTimeout = Runnable { clearRetiring() }

    private fun removeSurface(view: FrameLayout) {
        GlassSystem.removePageToneObserver(view)
        LiquidMotionEngine.cancel(view)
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
        LiquidMotionEngine.close(view) {
            if (retiring === view) clearRetiring()
        }
    }
    private enum class Action(val title: String) {
        SMART_ACTION(""), COPY("Sao chép"), PASTE("Dán"), ALL("Chọn tất cả"),
        SEARCH("Tìm kiếm"), SHARE("Chia sẻ"), TRANSLATE("Dịch")
    }
    private val webResources by lazy {
        runCatching { WebView.getCurrentWebViewPackage()?.packageName?.let {
            activity.packageManager.getResourcesForApplication(it)
        } }.getOrNull()
    }

    private fun session(source: View, callback: ActionMode.Callback): Session? {
        // Strict Summit-only floating selection: refuse unsupported sessions, never return the OEM callback.
        if (callback !is ActionMode.Callback2 || !allowed(source)) return null
        return Session(source, callback)
    }

    fun wrap(source: View, callback: ActionMode.Callback): ActionMode.Callback? = session(source, callback)

    fun startWebActionMode(
        source: View,
        callback: ActionMode.Callback,
        start: (ActionMode.Callback) -> ActionMode?
    ): ActionMode? {
        val session = session(source, callback) ?: return null
        val platformMode = start(session) ?: return null
        return session.webMode(platformMode)
    }

    val hasActiveSession: Boolean get() = active != null

    /** Match the actual selection owner, not merely an active session on another surface. */
    fun hasActiveSessionFor(source: View): Boolean = active?.owns(source) == true

    fun close() {
        active?.endSession()
        pointerDown = false; pillGesture = false
        morphAnchor.clear()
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
                "select all", "chọn tất cả", "chọn toàn bộ" -> Action.ALL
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
        private var primaryScroll: PullScroll? = null
        private var primaryRow: LinearLayout? = null
        private var pasteLabel: TextView? = null
        private var smartLabel: TextView? = null
        private var smartSlot: NebulaSlot? = null
        private var smartDivider: View? = null
        private var appliedSlotWidth = 0
        private var smartEpoch = 0L
        private var smartRequested = false
        private var smartKind: SmartActionDetector.Kind? = null
        private var smartPage: String? = null
        private var readerRange: Pair<Int, Int>? = null

        private var smartJob: Job? = null
        private var smartThinking = false
        private var smartLanguage: String? = null
        private var smartText: String? = null

        private var smartExit: ValueAnimator? = null

        private fun cancelSmartExit() {
            val old = smartExit ?: return
            smartExit = null
            old.cancel()
            primaryRow?.let { row ->
                for (i in 0 until row.childCount) row.getChildAt(i).translationX = 0f
            }
            smartSlot?.alpha = 1f
            smartDivider?.alpha = 1f
        }

        /** On a negative result, slide the remaining row into place without rebuilding the glass. */
        private fun publishSmartAction() {
            val slot = smartSlot
            val row = primaryRow
            val divider = smartDivider
            val slide = smartKind == null && slot != null && row != null && divider != null &&
                slot.isShown && slot.width > 0 && primaryScroll?.scrollX == 0 &&
                row.childCount >= 3 && ValueAnimator.areAnimatorsEnabled()
            if (!slide || slot == null || row == null || divider == null) {
                smartThinking = false
                syncSmartAction(animateResult = true)
                return
            }
            cancelSmartExit()
            // Freeze the set of children; the normal invalidation/rebuild path cancels this animator.
            val distance = (slot.width + divider.width).toFloat()
            val following = (2 until row.childCount).map { row.getChildAt(it) }
            val animator = AnimationSystem.floatTimeline(0f, 1f, 200L, DecelerateInterpolator()).apply {
                addUpdateListener {
                    val f = it.animatedValue as Float
                    slot.alpha = (1f - f * 2f).coerceAtLeast(0f)
                    divider.alpha = 1f - f
                    following.forEach { child -> child.translationX = -distance * f }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (smartExit !== animation) return
                        smartExit = null
                        smartThinking = false
                        syncSmartAction()
                        slot.alpha = 1f; divider.alpha = 1f
                        following.forEach { it.translationX = 0f }
                    }
                })
            }
            smartExit = animator
            animator.start()
        }

        private fun syncSmartAction(animateResult: Boolean = false) {
            val label = smartLabel ?: return
            val slot = smartSlot ?: return
            val thinking = smartThinking
            // Fixed "Dịch" already exists when there is no Paste; avoid showing two translate buttons.
            val duplicateTranslate = smartKind == SmartActionDetector.Kind.TRANSLATE && Action.PASTE !in items
            val show = thinking || (smartKind != null && !duplicateTranslate)
            val visibility = if (show) View.VISIBLE else View.GONE
            if (slot.visibility != visibility) {
                slot.visibility = visibility
                smartDivider?.visibility = visibility
            }
            val title = when (smartKind) {
                SmartActionDetector.Kind.CURRENCY, SmartActionDetector.Kind.UNIT -> "Quy đổi"
                SmartActionDetector.Kind.CALCULATE -> "Tính toán"
                SmartActionDetector.Kind.CALENDAR -> "Lịch"
                SmartActionDetector.Kind.MAPS -> "Bản đồ"
                SmartActionDetector.Kind.NOTES -> "Ghi chú"
                SmartActionDetector.Kind.TRANSLATE -> "Dịch"
                null -> ""
            }
            if (!thinking && label.text.toString() != title) label.text = title
            label.contentDescription = if (!thinking && show) title else null
            slot.contentDescription = if (thinking) "Nebula đang nhận diện" else null
            label.isEnabled = !thinking && smartKind != null && !duplicateTranslate
            label.isClickable = label.isEnabled
            slot.setThinking(thinking, animateResult && show)
        }

        private fun stopNebula() {
            cancelSmartExit()
            smartSlot?.setThinking(false)
        }

        private fun invalidateSmartAction() {
            if (!smartRequested && !smartThinking && smartKind == null) return
            cancelSmartExit()
            smartEpoch++
            smartJob?.cancel(); smartJob = null
            smartRequested = false; smartThinking = false
            smartKind = null; smartLanguage = null; smartText = null
            smartPage = null; readerRange = null
            syncSmartAction()
        }

        private fun validSmart(ticket: Long): Boolean = !stopped && active === this &&
            smartEpoch == ticket && smartRequested && allowed(source) && source.hasWindowFocus() &&
            stability.canShow(now(), pointerDown) && Action.COPY in items && pill?.visibility == View.VISIBLE &&
            (source !is WebView || source.url == smartPage) &&
            (source !is TextView || readerRange == (source.selectionStart to source.selectionEnd))

        private fun classify(ticket: Long, raw: String?, context: String?, before: String = "", after: String = "") {
            if (!validSmart(ticket)) return
            val text = raw?.trim().orEmpty()
            val decision = SmartActionDetector.decide(raw.orEmpty(), before, after)
            if (decision.kind == null && !decision.identifyLanguage) {
                smartThinking = false; syncSmartAction(); return
            }
            smartText = text
            val diagnosticStart = now()
            smartThinking = true; syncSmartAction()
            smartJob = CoroutineScope(Dispatchers.Main).launch {
                val language = try {
                    if (!decision.identifyLanguage) null else withTimeoutOrNull(2500L) {
                        LinguaLanguageIdentifier.identifySelection(text, context)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
                catch (_: LinkageError) { null }
                traceSmart("recognition complete; animate=${ValueAnimator.areAnimatorsEnabled()}")
                // Never publish a result merely because the old 500ms frame wait expired.
                // Track the current label (the native action menu may rebuild its row).
                if (ValueAnimator.areAnimatorsEnabled() && validSmart(ticket)) {
                    val deadline = now() + 1800L
                    var visibleAt = smartSlot?.firstVisibleAt
                    while (visibleAt == null && now() < deadline && validSmart(ticket)) {
                        delay(16L)
                        visibleAt = smartSlot?.firstVisibleAt
                    }
                    if (validSmart(ticket)) {
                        if (visibleAt == null) traceSmart("visible frame timeout; keeping presentation hold")
                        val started = visibleAt ?: now()
                        delay((750L - (now() - started)).coerceAtLeast(0L))
                    }
                }
                if (!validSmart(ticket)) {
                    if (smartEpoch == ticket) invalidateSmartAction()
                    return@launch
                }
                smartLanguage = language
                smartKind = decision.kind ?: language?.let { SmartActionDetector.Kind.TRANSLATE }
                // Take the snapshot before syncSmartAction stops and clears the spinner.
                if ((activity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                    val slot = smartSlot
                    val ticks = slot?.diagnosticTicks ?: 0
                    val exposure = slot?.firstVisibleAt?.let { now() - it }
                    val diagnostic = "SA-D3: ${smartKind?.name ?: "NONE"} visibilityChecks=$ticks visible=${exposure ?: "no"}ms\n" +
                        "total=${now() - diagnosticStart}ms"
                    traceSmart(diagnostic)
                }
                publishSmartAction()
                traceSmart("result resolved: ${smartKind != null}")
            }
        }

        /** One bounded local snapshot per settled selection; no DOM polling while dragging. */
        private fun requestSmartAction() {
            if (source is TextView) {
                val range = source.selectionStart to source.selectionEnd
                if (smartRequested && readerRange != range) invalidateSmartAction()
                if (smartRequested) return
                smartRequested = true; readerRange = range
                val ticket = ++smartEpoch
                val start = minOf(range.first, range.second)
                val end = maxOf(range.first, range.second)
                if (!source.onCheckIsTextEditor() && start >= 0 && end > start &&
                    end <= source.text.length && end - start <= SmartActionDetector.MAX_SELECTION) {
                    val context = if (end - start <= 32) source.text.subSequence(
                        (start - 96).coerceAtLeast(0), (end + 96).coerceAtMost(source.text.length)).toString() else null
                    classify(ticket, source.text.subSequence(start, end).toString(), context,
                        source.text.subSequence((start - 96).coerceAtLeast(0), start).toString(),
                        source.text.subSequence(end, (end + 96).coerceAtMost(source.text.length)).toString())
                }
                return
            }
            val web = source as? WebView ?: return
            if (smartRequested && smartPage != web.url) invalidateSmartAction()
            if (smartRequested) return
            smartRequested = true
            val ticket = ++smartEpoch
            smartPage = web.url
            val limit = SmartActionDetector.MAX_SELECTION
            val script = """(function(){var e=document.activeElement;if(e&&(e.isContentEditable||/^(INPUT|TEXTAREA|IFRAME)$/i.test(e.tagName)))return null;var s=window.getSelection();if(!s||s.isCollapsed||s.rangeCount!==1)return null;function editable(n){var p=n&&(n.nodeType===1?n:n.parentElement);return p&&(p.isContentEditable||p.closest('input,textarea,iframe'));}if(editable(s.anchorNode)||editable(s.focusNode))return null;var t=String(s);if(t.length>$limit)return null;var c='',b='',a='';var r=s.getRangeAt(0);if(r.startContainer.nodeType===3){var n=r.startContainer;b=n.substringData(Math.max(0,r.startOffset-96),Math.min(96,r.startOffset));}if(r.endContainer.nodeType===3){var n=r.endContainer;a=n.substringData(r.endOffset,Math.min(96,n.length-r.endOffset));}if(t.length<=32&&r.startContainer===r.endContainer&&r.startContainer.nodeType===3)c=b+t+a;return {text:t,context:c,before:b,after:a};})()"""
            runCatching {
                web.evaluateJavascript(script) { raw ->
                    if (!validSmart(ticket)) {
                        if (smartEpoch == ticket) invalidateSmartAction()
                        return@evaluateJavascript
                    }
                    val result = runCatching { JSONObject(raw) }.getOrNull()
                    classify(ticket, result?.optString("text"), result?.optString("context"),
                        result?.optString("before").orEmpty(), result?.optString("after").orEmpty())
                }
            }.onFailure { if (smartEpoch == ticket) invalidateSmartAction() }
        }
        private var stopped = false
        private var generation = 0
        private val stability = SelectionStability()
        private var geometry: List<Int>? = null
        private var lastShownSelection: SelectionMorphAnchor.Bounds? = null
        private var nextNativeHide = 0L
        private fun now() = android.os.SystemClock.uptimeMillis()
        private val settle = Runnable { if (!stopped && active === this) refresh() }

        fun owns(view: View): Boolean = !stopped && source === view

        fun containsPill(x: Float, y: Float): Boolean {
            val v = pill ?: return false
            if (v.visibility != View.VISIBLE) return false
            val r = Rect(); v.getGlobalVisibleRect(r)
            return r.contains(x.toInt(), y.toInt())
        }

        fun movement() {
            if (stopped) return
            stability.changed(now())
            settleSurface()
        }

        private fun settleSurface() {
            hideSurface()
            source.removeCallbacks(settle)
            source.postDelayed(settle, stability.remaining(now()))
        }

        private fun hideSurface() {
            invalidateSmartAction()
            val v = pill ?: return
            if (v.visibility != View.VISIBLE) return
            toolbarOptions.trace?.invoke("pill hidden")
            primaryScroll?.scrollTo(0, 0)
            LiquidMotionEngine.cancel(v)
            AnimationSystem.cancel(v)
            v.visibility = View.INVISIBLE
            v.alpha = 1f; v.scaleX = 1f; v.scaleY = 1f
        }
        private val tick = object : Runnable {
            override fun run() {
                if (stopped || active !== this@Session) return
                refresh()
                if (!stopped) source.postDelayed(this, 100L)
            }
        }
        private val update = Runnable { if (!stopped && active === this) refresh() }

        fun webMode(platformMode: ActionMode): ActionMode {
            suppressNative(platformMode)
            if (!toolbarOptions.observeProviderHide) return platformMode
            return WebSelectionActionMode(platformMode) { duration ->
                if (!stopped && active === this) {
                    toolbarOptions.trace?.invoke("provider hide($duration)")
                    if (stability.providerHide(
                            duration, ViewConfiguration.getDefaultActionModeHideDuration(), now()
                        )) settleSurface()
                }
                // Keep Chromium's own temporary toolbar requests in every comparison mode.
                platformMode.hide(duration)
            }
        }

        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            if (!native.onCreateActionMode(mode, menu)) return false
            active?.endSession()
            clearRetiring()
            active = this
            this.mode = mode
            if (source is WebView) onWebSelection(source, true)
            toolbarOptions.trace?.invoke("action mode created")
            stability.changed(now())
            // Hide before Android first lays out its floating toolbar, not after our view is built.
            // Keep the native toolbar hidden throughout the session, including startup.
            suppressNative(mode)
            source.post(tick)
            return true
        }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            val result = native.onPrepareActionMode(mode, menu)
            // A provider may change selected text without changing the bounding rectangle.
            invalidateSmartAction()
            suppressNative(mode)
            source.removeCallbacks(update); source.post(update)
            return result
        }
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = native.onActionItemClicked(mode, item)
        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            native.onGetContentRect(mode, view, outRect)
            val changed = anchorView !== view || rect != outRect
            anchorView = view; rect.set(outRect)
            // The real selection geometry belongs to Summit. Android's floating toolbar
            // gets a valid but offscreen rectangle, so it stays out-of-bounds even when
            // Chromium shortens its hide timer after dragging/scrolling. Handles and
            // native menu items remain untouched.
            if (toolbarOptions.parkContentRect) {
                val parked = toolbarOptions.parkedCoordinate
                outRect.set(parked, parked, parked + 1, parked + 1)
            }
            if (changed) {
                toolbarOptions.trace?.invoke("selection rect changed")
                movement()
            }
            suppressNative(mode)
            source.removeCallbacks(update); source.post(update)
        }
        private fun suppressNative(mode: ActionMode, force: Boolean = true) {
            if (!toolbarOptions.suppressWithHide || stopped || active !== this) return
            // Some OEMs do not initialize the toolbar until after onCreateActionMode.
            // Retry at prepare/content-rect callbacks; never suppress it for a stopped session.
            if (!force && now() < nextNativeHide) return
            nextNativeHide = now() + 900L
            runCatching { mode.hide(2000L) }
        }
        override fun onDestroyActionMode(mode: ActionMode) {
            toolbarOptions.trace?.invoke("action mode destroyed")
            generation++
            val animate = active === this && source.isAttachedToWindow && source.hasWindowFocus() &&
                runCatching { allowed(source) }.getOrDefault(false)
            try { dispose(animate) } finally { native.onDestroyActionMode(mode) }
        }

        private fun dispose(animate: Boolean = false) {
            stopped = true
            invalidateSmartAction()
            source.removeCallbacks(tick); source.removeCallbacks(update); source.removeCallbacks(settle)
            val view = pill
            pill = null; items = emptyMap()
            primaryScroll = null
            primaryRow = null; pasteLabel = null
            smartLabel = null; smartSlot = null; smartDivider = null
            appliedSlotWidth = 0
            if (active === this) {
                active = null
                if (source is WebView) onWebSelection(source, false)
            }
            if (view != null) {
                if (animate && view.visibility == View.VISIBLE) retire(view) else removeSurface(view)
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
            // A temporary toolbar/layout failure must not destroy the native selection.
            try { refreshSurface() } catch (_: RuntimeException) { hideSurface() }
        }

        private fun refreshSurface() {
            val current = mode ?: return
            suppressNative(current, force = false) // Renew even while hidden or awaiting geometry.
            if (!source.isAttachedToWindow || !source.hasWindowFocus() || !allowed(source)) { endSession(); return }
            val anchor = anchorView ?: run { hideSurface(); return }
            if (!anchor.isAttachedToWindow || rect.height() <= 0) { hideSurface(); return }
            val anchorOrigin = IntArray(2); anchor.getLocationOnScreen(anchorOrigin)
            val hostOrigin = IntArray(2); root().getLocationOnScreen(hostOrigin)
            val window = Rect(); root().getWindowVisibleDisplayFrame(window)
            val signature = listOf(rect.left, rect.top, rect.right, rect.bottom,
                anchorOrigin[0], anchorOrigin[1], source.scrollX, source.scrollY,
                hostOrigin[0], hostOrigin[1], window.left, window.top, window.right, window.bottom,
                root().width, root().height)
            if (geometry != signature) { geometry = signature; movement() }
            if (!stability.canShow(now(), pointerDown)) { hideSurface(); return }
            val available = linkedMapOf<Action, MenuItem>()
            fun collectMenu(menu: Menu) {
                for (i in 0 until menu.size()) {
                    val item = menu.getItem(i)
                    if (!item.isVisible || !item.isEnabled) continue
                    kind(item)?.let { available.putIfAbsent(it, item) }
                    if (item.hasSubMenu()) item.subMenu?.let(::collectMenu)
                }
            }
            collectMenu(current.menu)
            // Native editing commands can be temporarily unavailable while dragging.
            if (available.keys.none { it == Action.COPY || it == Action.PASTE || it == Action.ALL }) {
                hideSurface(); return
            }
            items = available
            // COPY is the native provider's signal that text is selected (not just a caret).
            // Keep the underlying primary row stable; the SA slot itself is toggled in place.
            val hasSelection = Action.COPY in available
            if (!hasSelection) invalidateSmartAction()
            val actions = if (hasSelection) buildList {
                add(Action.SMART_ACTION)
                add(Action.COPY)
                if (Action.PASTE in available) add(Action.PASTE)
                add(Action.ALL)
                if (Action.PASTE !in available) {
                    add(Action.SEARCH)
                    add(Action.TRANSLATE)
                    add(Action.SHARE)
                }
            } else listOf(Action.PASTE, Action.ALL).filter { it in available }

            val host = root()
            val visible = Rect(); host.getWindowVisibleDisplayFrame(visible)
            val base = IntArray(2); host.getLocationOnScreen(base)
            val pos = IntArray(2); anchor.getLocationOnScreen(pos)
            // Both native content rect and view origins are converted to screen coordinates.
            if (!visible.intersect(base[0], base[1], base[0] + host.width, base[1] + host.height)) { hideSurface(); return }
            val selection = Rect(rect).apply {
                if (right <= left) right = left + 1 // insertion caret can be zero-width
                offset(pos[0], pos[1])
            }
            val sourceOrigin = IntArray(2); source.getLocationOnScreen(sourceOrigin)
            // Reader's article TextView can be much taller than the clipped ScrollView viewport.
            // Preserve the original WebView geometry (its own scroll offset is not a viewport origin).
            val sourceBounds = if (source is TextView) {
                Rect().also {
                    if (!source.getLocalVisibleRect(it)) { hideSurface(); return }
                    it.offset(sourceOrigin[0], sourceOrigin[1])
                }
            } else Rect(sourceOrigin[0], sourceOrigin[1], sourceOrigin[0] + source.width, sourceOrigin[1] + source.height)
            if (!sourceBounds.intersect(visible) || !Rect.intersects(selection, sourceBounds)) {
                hideSurface(); return
            }
            selection.intersect(sourceBounds)
            if (host.width <= dp(32) || visible.width() <= dp(32)) { hideSurface(); return }
            val maxWidth = minOf(host.width, visible.width()) - dp(24)
            val changed = pill == null || keys != actions
            if (changed) {
                stopNebula()
                pill?.let(::removeSurface)
                keys = actions
                build(actions, host)
            }
            val surface = pill ?: return
            pasteLabel?.let { label ->
                val enabled = Action.PASTE in available
                if (label.isEnabled != enabled) {
                    label.isEnabled = enabled
                    label.isClickable = enabled
                    label.alpha = if (enabled) 1f else .38f
                }
            }
            if (hasSelection) sizeThreeSlots(maxWidth)
            surface.measure(View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(dp(46), View.MeasureSpec.EXACTLY))
            val w = surface.measuredWidth.coerceIn(1, maxWidth)
            val h = dp(46)
            val left = (selection.centerX() - w / 2).coerceIn(visible.left + dp(12), visible.right - dp(12) - w)
            val top = SelectionPlacement.top(selection.top, selection.bottom,
                sourceBounds.top, sourceBounds.bottom, h, dp(8), dp(12), dp(20))
                ?: run { hideSurface(); return }
            val lp = surface.layoutParams as FrameLayout.LayoutParams
            val x = left - base[0]; val y = top - base[1]
            if (lp.width != w || lp.leftMargin != x || lp.topMargin != y) {
                lp.width = w; lp.height = h; lp.leftMargin = x; lp.topMargin = y
                surface.layoutParams = lp
            }
            val reappearing = surface.visibility != View.VISIBLE
            if (changed || reappearing) {
                toolbarOptions.trace?.invoke("pill shown")
                surface.visibility = View.VISIBLE
                // Only the animation origin follows the release; final placement still follows
                // SelectionPlacement. Chromium handle PopupWindows may bypass Activity touch.
                fun Rect.anchorBounds() = SelectionMorphAnchor.Bounds(left, top, right, bottom)
                val selectionBounds = selection.anchorBounds()
                val seed = morphAnchor.consume(
                    now(), sourceBounds.anchorBounds(), visible.anchorBounds(),
                    selectionBounds, lastShownSelection, dp(24),
                )
                lastShownSelection = selectionBounds
                val half = minOf(dp(14).toFloat(), w / 2f, h / 2f)
                val origin = RectF(seed.x - half, seed.y - half, seed.x + half, seed.y + half)
                LiquidMotionEngine.enter(surface, 18f, 23, LiquidMotionEngine.Preset.CAPSULE,
                    originRect = origin)
            }
            if (hasSelection) requestSmartAction()
        }

        // Exactly three complete labels fit at the leading edge; remaining actions stay
        // in the existing native HorizontalScrollView. No per-frame layout/animation changes.
        private fun sizeThreeSlots(maxWidth: Int) {
            val divider = dp(1)
            val slot = ((minOf(maxWidth, dp(300)) - 2 * divider) / 3).coerceAtLeast(1)
            if (appliedSlotWidth == slot) return
            appliedSlotWidth = slot
            val viewport = 3 * slot + 2 * divider
            for (row in listOfNotNull(primaryRow)) {
                for (i in 0 until row.childCount) {
                    val child = row.getChildAt(i)
                    if (child !is TextView && child !== smartSlot) continue
                    child.layoutParams = LinearLayout.LayoutParams(slot, -1)
                }
            }
            for (scroll in listOfNotNull(primaryScroll)) {
                scroll.layoutParams = FrameLayout.LayoutParams(viewport, -1)
            }
        }

        private fun build(actions: List<Action>, host: FrameLayout) {
            val win = surfaceWindow()
            val initialDark = if (win != null) GlassSystem.isDarkPage() else GlassBackdropSensor.defaultDark()
            val initialTone = GlassBackdropSensor.toneColor(initialDark)
            val surface = GlassSystem.createGlassPill(activity, blurTarget(), density, initialDark,
                liveAffine = liveAffine).apply {
                visibility = View.INVISIBLE
                isFocusable = false; elevation = dp(16).toFloat()
                contentDescription = "Menu văn bản"
            }
            appliedSlotWidth = 0
            pasteLabel = null
            smartLabel = null; smartSlot = null; smartDivider = null
            val labels = mutableListOf<TextView>()
            fun newRow() = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            fun append(row: LinearLayout, title: String, fixedSlots: Boolean, enabled: Boolean = true,
                       nebula: Boolean = false, click: () -> Unit): TextView {
                if (row.childCount > 0) row.addView(View(activity).apply {
                    setBackgroundColor(GlassSystem.pageDividerColor(initialTone))
                }, LinearLayout.LayoutParams(dp(1), dp(20)))
                val label = TextView(activity).apply {
                    text = title; textSize = 14f; gravity = Gravity.CENTER
                    setSingleLine(); ellipsize = TextUtils.TruncateAt.END
                    val padding = dp(if (fixedSlots) 4 else 14)
                    setPadding(padding, 0, padding, 0)
                    setTextColor(GlassSystem.pagePrimaryText(initialTone))
                    isFocusable = false
                    setOnClickListener { click() }
                    setOnTouchListener { v, e ->
                        when (e.actionMasked) {
                            MotionEvent.ACTION_DOWN -> AnimationSystem.pressDown(v, AnimationSystem.GLASS_PRESS_SCALE)
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> AnimationSystem.pressUp(v)
                        }; false
                    }
                    isEnabled = enabled; isClickable = enabled
                    alpha = if (enabled) 1f else .38f
                }
                labels += label
                val child = if (nebula) {
                    NebulaSlot(label) { pill?.let { LiquidMotionEngine.acceptsInput(it) } == true }
                        .also { smartSlot = it }
                } else label
                row.addView(child, LinearLayout.LayoutParams(-2, -1))
                return label
            }
            val pull = ElasticPull.observer(surface)
            fun newScroll(row: LinearLayout) = PullScroll(pull).apply {
                isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
                isFillViewport = false; isFocusable = false
                addView(row, FrameLayout.LayoutParams(-2, -1))
            }
            val fixedSlots = Action.SMART_ACTION in actions
            val row = newRow()
            for (action in actions) {
                val label = append(row, action.title, fixedSlots,
                    action != Action.PASTE || action in items, nebula = action == Action.SMART_ACTION) { choose(action) }
                if (action == Action.SMART_ACTION) {
                    label.contentDescription = "Smart Action"
                    smartLabel = label
                    smartSlot?.visibility = View.GONE
                }
                if (action == Action.PASTE) pasteLabel = label
            }
            if (fixedSlots) {
                smartDivider = row.getChildAt(1)
                smartDivider?.visibility = View.GONE
            }
            primaryRow = row
            val scroll = newScroll(row)
            primaryScroll = scroll
            surface.addView(scroll, FrameLayout.LayoutParams(-2, -1))
            host.addView(surface, FrameLayout.LayoutParams(-2, dp(46), Gravity.TOP or Gravity.LEFT))
            var pillDark = initialDark
            GlassBackdropSensor.attach(surface, window = surfaceWindow()) { dark ->
                if (dark != pillDark) {
                    pillDark = dark
                    val tone = GlassBackdropSensor.toneColor(dark)
                    val textColor = GlassSystem.pagePrimaryText(tone)
                    val divColor = GlassSystem.pageDividerColor(tone)
                    labels.forEach { it.setTextColor(textColor) }
                    for (i in 0 until row.childCount) {
                        val c = row.getChildAt(i)
                        if (c !is TextView && c !== smartSlot) c.setBackgroundColor(divColor)
                    }
                    surface.background = GlassSystem.create(GlassSystem.Preset.TOOLBAR_BUTTON, density, dark)
                }
            }
            pill = surface
            syncSmartAction()
        }

        private fun choose(action: Action) {
            val current = mode ?: return
            if (stopped || !allowed(source)) { endSession(); return }
            if (action == Action.SMART_ACTION) {
                val ticket = smartEpoch
                if (!validSmart(ticket) || smartThinking || smartKind == null) return
                val expected = smartText ?: return
                val lang = smartLanguage
                val kind = smartKind
                fun perform(actual: String) {
                    if (!validSmart(ticket)) return
                    if (actual.trim() != expected) { invalidateSmartAction(); return }
                    when (kind) {
                        SmartActionDetector.Kind.TRANSLATE -> {
                            if (lang == null) return
                            current.finish()
                            translate(expected, lang)
                        }
                        SmartActionDetector.Kind.CURRENCY -> {
                            if (SmartCurrency.parse(expected) == null) return
                            current.finish()
                            openCurrency(expected)
                        }
                        SmartActionDetector.Kind.UNIT -> {
                            if (SmartUnits.parse(expected) == null) return
                            current.finish()
                            openUnit(expected)
                        }
                        SmartActionDetector.Kind.CALCULATE -> {
                            if (SmartCalculation.evaluate(expected) == null) return
                            current.finish()
                            openCalculation(expected)
                        }
                        SmartActionDetector.Kind.CALENDAR -> {
                            if (SmartCalendar.parse(expected) == null) return
                            current.finish()
                            openCalendar(expected)
                        }
                        SmartActionDetector.Kind.MAPS -> {
                            if (SmartMaps.parse(expected) == null) return
                            current.finish()
                            openMaps(expected)
                        }
                        SmartActionDetector.Kind.NOTES -> {
                            if (SmartNotes.parse(expected) == null) return
                            current.finish()
                            openNotes(expected)
                        }
                        null -> Unit
                    }
                }
                if (source is TextView) {
                    val a = minOf(source.selectionStart, source.selectionEnd)
                    val b = maxOf(source.selectionStart, source.selectionEnd)
                    if (a >= 0 && b > a && b <= source.text.length && b-a <= SmartActionDetector.MAX_SELECTION)
                        perform(source.text.subSequence(a, b).toString())
                } else {
                    val web = source as? WebView ?: return
                    runCatching { web.evaluateJavascript("""(function(){var e=document.activeElement;if(e&&(e.isContentEditable||/^(INPUT|TEXTAREA|IFRAME)$/i.test(e.tagName)))return null;var s=window.getSelection();return s&&!s.isCollapsed&&s.rangeCount===1?String(s).slice(0,501):null;})()""") { raw ->
                        val actual = runCatching { JSONTokener(raw).nextValue() }.getOrNull() as? String
                        if (actual != null) perform(actual)
                    } }.onFailure { invalidateSmartAction() }
                }
                return
            }
            if (action == Action.PASTE && action !in items) return
            items[action]?.let { item ->
                if (!runCatching { native.onActionItemClicked(current, item) }.getOrDefault(false)) endSession()
                return
            }
            // Reader is a native, read-only TextView: use its actual selection, not the hidden WebView.
            if (source is TextView) {
                if (action == Action.ALL) {
                    if (!source.onTextContextMenuItem(android.R.id.selectAll)) {
                        (source.text as? android.text.Spannable)?.let { android.text.Selection.selectAll(it) }
                    }
                    return
                }
                val start = minOf(source.selectionStart, source.selectionEnd)
                val end = maxOf(source.selectionStart, source.selectionEnd)
                val content = source.text
                val selected = if (start >= 0 && end > start && end <= content.length)
                    content.subSequence(start, minOf(end, start + (if (action == Action.SHARE) 100_000 else 5000))).toString().trim() else ""
                if (selected.isBlank()) { message("Không lấy được văn bản đã chọn"); endSession(); return }
                current.finish()
                when (action) {
                    Action.TRANSLATE -> translate(selected, null)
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
            if (action == Action.ALL) {
                runCatching {
                    web.evaluateJavascript(
                        "(function(){var e=document.activeElement;if(e&&typeof e.select==='function'&&(e.tagName==='INPUT'||e.tagName==='TEXTAREA')){e.select();return;}var s=window.getSelection();if(s){s.selectAllChildren(document.body);}})()",
                        null
                    )
                }
                return
            }
            // Explicit action reads its own selection; the SA detector uses a separate bounded snapshot.
            // No clipboard harvesting, logs, JS bridge or persistence.
            val ticket = ++generation
            val page = web.url
            web.evaluateJavascript("""(function(){var e=document.activeElement;if(e&&(e.isContentEditable||/^(INPUT|TEXTAREA|IFRAME)$/i.test(e.tagName)))return '';return String(window.getSelection()||'').slice(0,5000);})()""") { raw ->
                if (stopped || generation != ticket || active !== this || !allowed(source) || web.url != page) return@evaluateJavascript
                val text = (runCatching { JSONTokener(raw).nextValue() }.getOrNull() as? String)?.trim().orEmpty()
                if (text.isBlank()) { message("Không lấy được văn bản đã chọn"); endSession(); return@evaluateJavascript }
                current.finish()
                when (action) {
                    Action.TRANSLATE -> translate(text, null)
                    Action.SEARCH -> search(text)
                    Action.SHARE -> runCatching {
                        activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, text)
                        }, null))
                    }.onFailure { message("Không thể chia sẻ văn bản") }
                    else -> Unit
                }
            }
        }
    }

    /** Native ImageView in the same action slot; no custom TextView canvas or shared glass changes. */
    private inner class NebulaSlot(
        private val label: TextView,
        private val surfaceReady: () -> Boolean
    ) : FrameLayout(activity) {
        private val image = androidx.appcompat.widget.AppCompatImageView(activity).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.ic_visual_sense_nebula_orbits)
            imageTintList = android.content.res.ColorStateList.valueOf(0xFFAA94E8.toInt())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isClickable = false
            isFocusable = false
            visibility = View.INVISIBLE
        }
        private var thinking = false
        private var spinEnabled = false
        private var spinAnimator: ObjectAnimator? = null
        private var resolveAnimator: ValueAnimator? = null
        private val visibleRect = Rect()
        var firstVisibleAt: Long? = null
            private set
        var diagnosticTicks = 0
            private set

        init {
            // Keep the horizontal handoff inside the SA slot, away from adjacent actions.
            clipChildren = true
            clipToPadding = true
            addView(label, FrameLayout.LayoutParams(-1, -1))
            addView(image, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
        }

        private val frame = object : Runnable {
            override fun run() {
                if (!thinking || !isAttachedToWindow) return
                val t = android.os.SystemClock.uptimeMillis()
                diagnosticTicks++ // Visibility checks, not GPU-presented frame counts.
                if (firstVisibleAt == null && image.isShown && image.width > 0 &&
                    image.height > 0 && surfaceReady()) {
                    var node: View? = image
                    var opacity = 1f
                    while (node != null && opacity >= .55f) {
                        opacity *= node.alpha
                        node = node.parent as? View
                    }
                    if (opacity >= .55f && getLocalVisibleRect(visibleRect) &&
                        visibleRect.width() >= image.width && visibleRect.height() >= image.height) {
                        firstVisibleAt = t
                        traceSmart("Nebula ImageView visible")
                    }
                }
                if (firstVisibleAt == null) postOnAnimation(this)
            }
        }

        private fun startSpin() {
            if (!spinEnabled || spinAnimator != null || !isAttachedToWindow) return
            spinAnimator = AnimationSystem.rotationLoop(image, 0f, 1200L).also { it.start() }
        }

        private fun stopSpin() {
            spinAnimator?.cancel()
            spinAnimator = null
        }

        private fun cancelResolve() {
            val old = resolveAnimator
            resolveAnimator = null
            old?.cancel()
        }

        private fun showLabel() {
            stopSpin()
            image.visibility = View.INVISIBLE
            image.rotation = 0f; image.alpha = 1f; image.translationX = 0f
            label.translationX = 0f
            label.visibility = View.VISIBLE; label.alpha = 1f
        }

        fun setThinking(value: Boolean, animateResult: Boolean = false) {
            if (thinking == value) {
                if (!value && !animateResult) {
                    cancelResolve(); showLabel()
                }
                return
            }
            thinking = value
            removeCallbacks(frame)
            cancelResolve()
            if (!value) {
                firstVisibleAt = null
                spinEnabled = false
                if (animateResult && image.isShown && width > 0 && ValueAnimator.areAnimatorsEnabled()) {
                    // Same soft slide as the approved preview: both move left together.
                    // Scale travel to the slot so small screens keep the same proportions.
                    val distance = width * .45f
                    image.translationX = 0f; image.alpha = 1f
                    label.translationX = distance
                    label.alpha = 0f; label.visibility = View.VISIBLE
                    val animator = AnimationSystem.languageTransitionAnimator().apply {
                        addUpdateListener {
                            val f = it.animatedValue as Float
                            image.translationX = -distance * f
                            image.alpha = 1f - f
                            label.translationX = distance * (1f - f)
                            label.alpha = f
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: Animator) {
                                if (resolveAnimator !== animation) return
                                resolveAnimator = null
                                showLabel()
                            }
                        })
                    }
                    resolveAnimator = animator
                    animator.start()
                } else showLabel()
                return
            }
            stopSpin()
            firstVisibleAt = null
            diagnosticTicks = 0
            spinEnabled = ValueAnimator.areAnimatorsEnabled()
            label.translationX = 0f
            label.alpha = 1f; label.visibility = View.INVISIBLE
            image.rotation = 0f; image.alpha = 1f; image.translationX = 0f
            image.visibility = View.VISIBLE
            traceSmart("Nebula ImageView start; animate=$spinEnabled")
            if (isAttachedToWindow) {
                startSpin()
                postOnAnimation(frame)
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (thinking) {
                removeCallbacks(frame)
                startSpin()
                postOnAnimation(frame)
            }
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(frame)
            cancelResolve()
            stopSpin()
            if (!thinking) showLabel()
            super.onDetachedFromWindow()
        }
    }

    /** Horizontal scroll remains native; independent observer bends the outer glass in any direction. */
    private inner class PullScroll(private val pull: (MotionEvent) -> Unit) : HorizontalScrollView(activity) {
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
