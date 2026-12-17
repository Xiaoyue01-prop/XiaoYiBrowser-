package com.example.webedge

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.view.OneShotPreDrawListener

/** A single borrowed thumbnail beneath MenuTabs, never a second morph or a new capture. */
internal class TabDestinationPreview(
    private val root: FrameLayout,
    private val tabs: TabManager,
    private val hasVisibleDocument: (WebView) -> Boolean = { false },
    private val onRevealChrome: (WebView) -> Unit = {},
) {
    private val handler = Handler(Looper.getMainLooper())
    private var layer: ImageView? = null
    private var owner: TabManager.Tab? = null
    private var web: WebView? = null
    private var generation = 0L
    private var deadline = 0L
    private var waitForLoad = false
    private var visualRequested = false
    private var revealing = false
    private val poll = Runnable { checkReady() }
    private val timeout = Runnable { clear { "timeout" } }
    private var trace: MenuTabsTrace? = null
    internal val hasLayer get() = layer != null
    internal val coverAlpha get() = layer?.takeIf { it.isShown }?.alpha
    internal val handoffTrace get() = if (web != null) trace else null

    fun prepare(tab: TabManager.Tab, transition: MenuTabsTrace?) {
        clear { "superseded" }
        val thumbnail = tab.thumbnail?.takeIf {
            !it.isRecycled && tab.thumbnailUrl == tab.url && tab.isPrivate == tabs.isPrivateMode
        } ?: return
        val current = tabs.getActive()?.webView ?: return
        val host = current.parent as? FrameLayout ?: return
        // The web sampler can be nested inside the composite address-menu target.
        val previewHost = host.parent as? FrameLayout ?: return
        if (previewHost !== root && previewHost.parent !== root) return
        val index = previewHost.indexOfChild(host)
        if (index < 0 || !current.isAttachedToWindow || current.width <= 0 || current.height <= 0) return
        val params = current.layoutParams as? FrameLayout.LayoutParams ?: return
        val preview = ImageView(root.context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(thumbnail)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isSaveEnabled = false
            // Consume touches without dismissing the image or passing them to the WebView.
            isClickable = true
        }
        trace = transition
        owner = tab
        layer = preview
        // Sibling of the web sampler, below browser chrome and MenuTabs: do not feed a
        // new page tone into the moving menu or the original Tab-button glass.
        previewHost.addView(preview, index + 1, FrameLayout.LayoutParams(params))
        trace?.mark("thumbnail_added")
    }

    fun syncOwner() {
        val tab = owner ?: return
        val target = web
        when {
            tab.isPrivate != tabs.isPrivateMode -> clear { "mode_change" }
            tabs.getAll().none { it === tab } -> clear { "tab_removed" }
            target != null && tabs.getActive() !== tab -> clear { "tab_changed" }
            target != null && tab.webView !== target -> clear { "webview_replaced" }
        }
    }

    fun holdsChrome(target: WebView): Boolean =
        layer != null && !revealing && owner?.webView === target

    fun documentStarted(target: WebView) {
        if (web !== target || revealing) return
        // A callback for the preceding document cannot reveal the new one.
        generation++
        waitForLoad = true
        visualRequested = false
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    fun handoff(tab: TabManager.Tab, wasReady: Boolean) {
        if (owner !== tab || layer == null) return
        val target = tab.webView
        when {
            tabs.getActive() !== tab -> return clear { "tab_changed" }
            target == null -> return clear { "no_webview" }
            !target.isAttachedToWindow -> return clear { "detached" }
        }
        web = target
        waitForLoad = !wasReady
        val maxWait = if (wasReady) 1200L else 2500L
        deadline = SystemClock.uptimeMillis() + maxWait
        handler.postDelayed(timeout, maxWait)
        trace?.mark("handoff wasReady=$wasReady maxWaitMs=$maxWait")
        // A cold WebView may report a visual state for an empty page. Wait for
        // the main document to commit, with the existing completed-load fallback.
        handler.post(poll)
    }

    private fun checkReady() {
        val target = web ?: return
        val preview = layer ?: return
        syncOwner()
        if (layer !== preview) return
        if (!target.isAttachedToWindow) return clear { "detached" }
        if (SystemClock.uptimeMillis() >= deadline) return clear { "deadline" }
        if (visualRequested) return
        if (target.width <= 0 || target.height <= 0 || target.alpha < .98f ||
            (waitForLoad && !hasVisibleDocument(target) &&
                (target.url.isNullOrBlank() || target.progress < 100))) {
            handler.postDelayed(poll, 50L)
            return
        }
        visualRequested = true
        val token = generation
        val requestTrace = trace
        requestTrace?.mark("visual_request")
        try {
            target.postVisualStateCallback(token, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (!isCurrent(token, preview, target)) {
                        requestTrace?.mark("visual_callback stale=true")
                        return
                    }
                    requestTrace?.mark("visual_callback stale=false")
                    // The draw *after* this callback is the one guaranteed to include the state.
                    OneShotPreDrawListener.add(target) {
                        if (!isCurrent(token, preview, target)) return@add
                        requestTrace?.mark("visual_predraw")
                        target.postOnAnimation {
                            if (isCurrent(token, preview, target)) {
                                revealing = true
                                onRevealChrome(target)
                                requestTrace?.mark("fade_start")
                                preview.animate().alpha(0f).setDuration(90L).withEndAction {
                                    if (generation == token) clear { "fade_end" }
                                }.start()
                            }
                        }
                    }
                    target.invalidate()
                }
            })
        } catch (_: RuntimeException) {
            clear { "visual_request_error" }
        }
    }

    private fun isCurrent(token: Long, preview: ImageView, target: WebView): Boolean {
        val tab = owner ?: return false
        return generation == token && layer === preview && web === target &&
            target.isAttachedToWindow && tab.webView === target &&
            tabs.getActive() === tab && tab.isPrivate == tabs.isPrivateMode
    }

    // Inline at each call site so the ordinary Release never receives diagnostic labels.
    internal inline fun clear(reason: () -> String) = removeLayer(if (MenuTabsTrace.ENABLED) reason() else "")

    private fun removeLayer(reason: String) {
        generation++
        handler.removeCallbacks(poll)
        handler.removeCallbacks(timeout)
        val old = layer
        val removedTrace = trace
        val tab = owner
        val target = tab?.webView
        val releaseChrome = !revealing && old != null && tab != null && target != null && target.isAttachedToWindow &&
            tabs.getActive() === tab && tab.isPrivate == tabs.isPrivateMode && (web == null || web === target)
        trace = null
        layer = null
        owner = null
        web = null
        visualRequested = false
        revealing = false
        old?.let {
            it.animate().cancel()
            it.setImageDrawable(null)
            (it.parent as? FrameLayout)?.removeView(it)
            removedTrace?.mark("thumbnail_removed reason=$reason")
        }
        if (releaseChrome) onRevealChrome(target)
        // Thumbnail ownership belongs to TabManager; never recycle it here.
    }
}
