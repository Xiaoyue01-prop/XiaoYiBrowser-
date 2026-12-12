package com.example.webedge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.view.View
import java.util.WeakHashMap

/** One bounded decision per navigation, not per scroll or toolbar animation. UI-thread only. */
internal class AdaptiveViewportController(context: Context, private val changed: (WebView) -> Unit) {
    private class State(val url: String, locked: Boolean = false) {
        var loading = true
        var probing = false
        var awaitingLayout = false
        var result: Boolean? = if (locked) true else null
        var callbacks = mutableListOf<() -> Unit>()
    }
    private val states = WeakHashMap<WebView, State>()
    private val main = Handler(Looper.getMainLooper())
    private val probe by lazy { context.assets.open("adaptive_bottom_probe.js").bufferedReader().use { it.readText() } }
    fun isAdaptive(view: WebView): Boolean = ENABLED && states[view]?.result == true
    fun forget(view: WebView) { states.remove(view) }

    private fun newState(view: WebView, url: String): State {
        val old = states[view]
        val locked = eligible(url) && (AdaptiveViewportPolicy.forced(url) ||
            (old?.result == true && AdaptiveViewportPolicy.sameSite(old.url, url)))
        return State(url, locked).also { states[view] = it }
    }

    fun start(view: WebView, url: String) {
        newState(view, url)
    }

    private fun eligible(url: String): Boolean =
        ENABLED && AdaptiveViewportPolicy.site(url) != null && !HomePage.isHome(url)

    fun ready(view: WebView, url: String, reveal: () -> Unit) {
        val existing = states[view]
        if (existing != null && existing.url != url && view.url != url) return
        val state = if (existing == null || existing.url != url) {
            val before = isAdaptive(view)
            newState(view, url).also { if (before != isAdaptive(view)) changed(view) }
        } else existing
        state.loading = false
        if (state.awaitingLayout) { state.callbacks.add(reveal); return }
        if (state.result != null) { reveal(); return }
        state.callbacks.add(reveal)
        decide(view, state)
    }

    fun history(view: WebView, url: String) {
        val old = states[view] ?: return
        if (old.url.substringBefore('#') == url.substringBefore('#')) return
        // Once positive, never ask again within the same website (including SPA and Back).
        // Keep the state object alive if a reveal/renderer callback is still outstanding.
        if (old.result == true && eligible(url) && AdaptiveViewportPolicy.sameSite(old.url, url)) return
        if (old.loading || old.probing || old.awaitingLayout) return
        val before = isAdaptive(view)
        val state = newState(view, url).apply { loading = false }
        if (before != isAdaptive(view)) changed(view)
        if (state.result == true) return
        // Only an as-yet unprotected site can get a new bounded detection on a SPA route.
        main.postDelayed({ if (states[view] === state) decide(view, state) }, 120L)
    }

    private fun decide(view: WebView, state: State) {
        if (state.probing || state.result != null) return
        state.probing = true
        var finished = false
        fun finish(value: Boolean) {
            if (finished || states[view] !== state) return
            finished = true
            state.probing = false
            val geometryChanged = (state.result == true) != value
            state.result = value
            changed(view)
            fun revealAll() {
                val callbacks = state.callbacks.toList()
                state.callbacks.clear()
                callbacks.forEach { it() }
            }
            // Allow the native layout and the WebView renderer to commit the resize before reveal.
            if (geometryChanged && state.callbacks.isNotEmpty()) {
                state.awaitingLayout = true
                var revealed = false
                fun release() {
                    if (revealed || states[view] !== state) return
                    revealed = true
                    state.awaitingLayout = false
                    revealAll()
                }
                fun waitForPaint() {
                    if (states[view] === state) {
                        runCatching { view.postVisualStateCallback(0L, object : WebView.VisualStateCallback() {
                            override fun onComplete(requestId: Long) = release()
                        }) }
                    }
                }
                val listener = object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int,
                                                oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
                        v.removeOnLayoutChangeListener(this)
                        waitForPaint()
                    }
                }
                if (view.isLayoutRequested) view.addOnLayoutChangeListener(listener) else view.post { waitForPaint() }
                main.postDelayed({ view.removeOnLayoutChangeListener(listener); release() }, 120L)
            } else revealAll()
        }
        if (!eligible(state.url)) { finish(false); return }
        // A slow/unresponsive renderer cannot block the existing reveal indefinitely.
        main.postDelayed({ finish(false) }, 180L)
        fun scan(retry: Boolean) {
            if (finished || states[view] !== state) return
            try {
                view.evaluateJavascript(probe) { result ->
                    if (finished || states[view] !== state) return@evaluateJavascript
                    if (result == "true") finish(true)
                    else if (retry) main.postDelayed({ scan(false) }, 85L)
                    else finish(false)
                }
            } catch (_: RuntimeException) { finish(false) }
        }
        scan(true)
    }

    private companion object {
        // Experimental rollback switch: false restores the legacy bottom Edge JS path.
        const val ENABLED = true
    }
}
