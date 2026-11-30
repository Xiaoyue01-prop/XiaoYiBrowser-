package com.example.webedge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.view.View
import java.util.WeakHashMap

/** One bounded decision per navigation, not per scroll or toolbar animation. UI-thread only. */
internal class AdaptiveViewportController(context: Context, private val changed: (WebView) -> Unit) {
    private class State(val url: String, val previous: Boolean = false) {
        var loading = true
        var probing = false
        var awaitingLayout = false
        var result: Boolean? = null
        var callbacks = mutableListOf<() -> Unit>()
    }
    private val states = WeakHashMap<WebView, State>()
    private val main = Handler(Looper.getMainLooper())
    private val probe by lazy { context.assets.open("adaptive_bottom_probe.js").bufferedReader().use { it.readText() } }
    fun isAdaptive(view: WebView): Boolean = states[view]?.let { it.result ?: it.previous } == true
    fun forget(view: WebView) { states.remove(view) }
    fun start(view: WebView, url: String) {
        states[view] = State(url, isAdaptive(view))
    }
    private fun eligible(url: String): Boolean =
        ENABLED && (url.startsWith("https://") || url.startsWith("http://")) && !HomePage.isHome(url)

    fun ready(view: WebView, url: String, reveal: () -> Unit) {
        val existing = states[view]
        val state = existing ?: State(url).also { states[view] = it }
        if (state.url != url && view.url != url) return
        if (state.url != url) {
            start(view, url)
            ready(view, url, reveal)
            return
        }
        state.loading = false
        if (state.awaitingLayout) { state.callbacks.add(reveal); return }
        if (state.result != null) { reveal(); return }
        state.callbacks.add(reveal)
        decide(view, state)
    }

    fun history(view: WebView, url: String) {
        val old = states[view] ?: return
        if (old.loading || old.probing || old.awaitingLayout || old.url.substringBefore('#') == url.substringBefore('#')) return
        // SPA navigation: keep old geometry until the new route has had a chance to render.
        val state = State(url, isAdaptive(view)).apply { loading = false; result = old.result }
        states[view] = state
        main.postDelayed({ if (states[view] === state) decide(view, state, force = true) }, 120L)
    }

    private fun decide(view: WebView, state: State, force: Boolean = false) {
        if (state.probing || (!force && state.result != null)) return
        state.probing = true
        var finished = false
        fun finish(value: Boolean) {
            if (finished || states[view] !== state) return
            finished = true
            state.probing = false
            val geometryChanged = (state.result ?: state.previous) != value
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
        main.postDelayed({ finish(state.result ?: state.previous) }, 180L)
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
