package com.example.webedge

import android.webkit.WebView
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Per-WebView lifecycle signals for the R3.2 thumbnail reuse trial.
 *
 * Only primitives are stored; values never keep a WebView, Activity or Bitmap alive.
 * Every observer is O(1), runs on the main thread and does not allocate.
 */
internal object ThumbnailReuseSignals {
    private class State(
        val viewToken: Long,
        var documentGeneration: Long = 1L,
        var displayRevision: Long = 1L,
        var scaleBits: Int = 0
    )

    internal data class Snapshot(
        val viewToken: Long,
        val documentGeneration: Long,
        val displayRevision: Long,
        val scaleBits: Int
    )

    private val states = WeakHashMap<WebView, State>()
    private val nextToken = AtomicLong(0L)

    private fun newViewToken(): Long {
        while (true) {
            val token = nextToken.incrementAndGet()
            if (token != 0L && token > 0L) return token
        }
    }

    private fun initialScaleBits(view: WebView): Int =
        runCatching { Float.floatToRawIntBits(view.scale) }.getOrDefault(0)

    /** Registers a brand-new WebView session. A new view always gets a new token. */
    fun register(view: WebView): Snapshot {
        val state = State(newViewToken(), scaleBits = initialScaleBits(view))
        states[view] = state
        return Snapshot(state.viewToken, state.documentGeneration, state.displayRevision, state.scaleBits)
    }

    fun snapshot(view: WebView): Snapshot? {
        val state = states[view] ?: return null
        return Snapshot(state.viewToken, state.documentGeneration, state.displayRevision, state.scaleBits)
    }

    fun invalidateDocument(view: WebView) {
        val state = states[view] ?: return
        state.documentGeneration++
    }

    fun invalidateDisplay(view: WebView) {
        val state = states[view] ?: return
        state.displayRevision++
    }

    fun onScaleChanged(view: WebView, newScale: Float) {
        val state = states[view] ?: return
        state.scaleBits = Float.floatToRawIntBits(newScale)
        state.displayRevision++
    }

    fun forget(view: WebView) {
        states.remove(view)
    }
}
