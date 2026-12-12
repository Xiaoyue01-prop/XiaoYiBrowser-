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
) {
    private val handler = Handler(Looper.getMainLooper())
    private var layer: ImageView? = null
    private var owner: TabManager.Tab? = null
    private var web: WebView? = null
    private var generation = 0L
    private var deadline = 0L
    private var waitForLoad = false
    private var visualRequested = false
    private val poll = Runnable { checkReady() }
    private val timeout = Runnable { clear() }

    fun prepare(tab: TabManager.Tab) {
        clear()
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
            // Do not send gestures through a cached image into a different live page.
            setOnClickListener { if (web != null) clear() }
        }
        owner = tab
        layer = preview
        // Sibling of the web sampler, below browser chrome and MenuTabs: do not feed a
        // new page tone into the moving menu or the original Tab-button glass.
        previewHost.addView(preview, index + 1, FrameLayout.LayoutParams(params))
    }

    fun syncOwner() {
        val tab = owner ?: return
        val target = web
        if (tab.isPrivate != tabs.isPrivateMode || tabs.getAll().none { it === tab } ||
            (target != null && (tabs.getActive() !== tab || tab.webView !== target))) clear()
    }

    fun handoff(tab: TabManager.Tab, wasReady: Boolean) {
        if (owner !== tab || layer == null) return
        val target = tab.webView
        if (tabs.getActive() !== tab || target == null || !target.isAttachedToWindow) {
            clear()
            return
        }
        web = target
        waitForLoad = !wasReady
        val maxWait = if (wasReady) 1200L else 2500L
        deadline = SystemClock.uptimeMillis() + maxWait
        handler.postDelayed(timeout, maxWait)
        // A recreated WebView may report a visual state for an empty page; wait for
        // navigation to settle first. Never leave an old thumbnail covering the page forever.
        handler.post(poll)
    }

    private fun checkReady() {
        val target = web ?: return
        val preview = layer ?: return
        syncOwner()
        if (layer !== preview) return
        if (!target.isAttachedToWindow || SystemClock.uptimeMillis() >= deadline) {
            clear()
            return
        }
        if (visualRequested) return
        if (target.width <= 0 || target.height <= 0 || target.alpha < .98f ||
            (waitForLoad && (target.url.isNullOrBlank() || target.progress < 100))) {
            handler.postDelayed(poll, 50L)
            return
        }
        visualRequested = true
        val token = generation
        try {
            target.postVisualStateCallback(token, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (generation != token || layer !== preview || web !== target) return
                    // The draw *after* this callback is the one guaranteed to include the state.
                    OneShotPreDrawListener.add(target) {
                        target.postOnAnimation {
                            if (generation == token && layer === preview && web === target) {
                                preview.animate().alpha(0f).setDuration(90L).withEndAction {
                                    if (generation == token) clear()
                                }.start()
                            }
                        }
                    }
                    target.invalidate()
                }
            })
        } catch (_: RuntimeException) {
            clear()
        }
    }

    fun clear() {
        generation++
        handler.removeCallbacks(poll)
        handler.removeCallbacks(timeout)
        val old = layer
        layer = null
        owner = null
        web = null
        visualRequested = false
        old?.let {
            it.animate().cancel()
            it.setImageDrawable(null)
            (it.parent as? FrameLayout)?.removeView(it)
        }
        // Thumbnail ownership belongs to TabManager; never recycle it here.
    }
}
