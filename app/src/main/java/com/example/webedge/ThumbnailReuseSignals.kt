package com.example.webedge

import android.webkit.WebView
import com.example.webedge.ThumbnailReusePolicy.MissReason
import com.example.webedge.ThumbnailReusePolicy.RealWebStability
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Per-WebView lifecycle and real-web stability signals for the thumbnail reuse trials.
 *
 * Only primitives are stored; values never keep a WebView, Activity or Bitmap alive.
 * Every observer is O(1), runs on the main thread and does not allocate per frame.
 *
 * Real-web certification is a challenge-response handshake: a document's first
 * authenticated HELLO receives a single-use random nonce, and only a matching
 * five-field answer may bind the document token as SUPPORTED. Supporting this
 * transition in one place keeps stale/retired callbacks and navigation resets
 * out of the capture path.
 */
internal object ThumbnailReuseSignals {
    private const val MAX_RETIRED_REAL_WEB_TOKENS = 8

    private class State(
        val viewToken: Long,
        var documentGeneration: Long = 1L,
        var displayRevision: Long = 1L,
        var scaleBits: Int = 0
    ) {
        var realWebToken: String? = null
        var realWebState: RealWebStability = RealWebStability.UNKNOWN
        var pendingRealWebToken: String? = null
        var pendingRealWebNonce: String? = null
        var realWebCommitPending: Boolean = false
        // Bounded so a delayed callback from an older same-origin document cannot
        // authenticate as the current document after navigation.
        val retiredRealWebTokens = java.util.ArrayDeque<String>()
    }

    internal data class Snapshot(
        val viewToken: Long,
        val documentGeneration: Long,
        val displayRevision: Long,
        val scaleBits: Int,
        val realWebState: RealWebStability = RealWebStability.UNKNOWN
    )

    internal data class RealWebTransition(
        val changed: Boolean,
        val reason: MissReason? = null,
        val challengeNonce: String? = null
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
        runCatching { view.scale.toRawBits() }.getOrDefault(0)

    private fun retireRealWebToken(state: State) {
        val token = state.realWebToken ?: return
        state.realWebToken = null
        if (token.isEmpty()) return
        if (!state.retiredRealWebTokens.contains(token)) {
            state.retiredRealWebTokens.addLast(token)
        }
        while (state.retiredRealWebTokens.size > MAX_RETIRED_REAL_WEB_TOKENS) {
            state.retiredRealWebTokens.removeFirst()
        }
    }

    private fun clearPendingRealWeb(state: State) {
        state.pendingRealWebToken = null
        state.pendingRealWebNonce = null
    }

    private fun resetRealWebState(state: State) {
        retireRealWebToken(state)
        clearPendingRealWeb(state)
        state.realWebState = RealWebStability.UNKNOWN
    }

    /** Registers a brand-new WebView session. A new view always gets a new token. */
    fun register(view: WebView): Snapshot {
        val state = State(newViewToken(), scaleBits = initialScaleBits(view))
        states[view] = state
        return Snapshot(
            state.viewToken, state.documentGeneration, state.displayRevision,
            state.scaleBits, state.realWebState
        )
    }

    fun snapshot(view: WebView): Snapshot? {
        val state = states[view] ?: return null
        return Snapshot(
            state.viewToken, state.documentGeneration, state.displayRevision,
            state.scaleBits, state.realWebState
        )
    }

    fun invalidateDocument(view: WebView, resetRealWeb: Boolean = true) {
        val state = states[view] ?: return
        state.documentGeneration++
        if (resetRealWeb) {
            resetRealWebState(state)
            state.realWebCommitPending = false
        }
    }

    /**
     * Marks the start of a main-frame document transition. The pending flag lets
     * [onRealWebCommitVisible] discard a token bound by the outgoing document while
     * keeping this method separate from the R3.2 document generation counter.
     */
    fun armRealWebCommit(view: WebView) {
        states[view]?.let { it.realWebCommitPending = true }
    }

    /**
     * Called once per navigation when the new document becomes visible. Any token or
     * challenge accepted before commit could belong to the outgoing document, so it
     * is discarded without touching the fixture-focused document generation count.
     * The new document's own post-commit HELLO handshake can then recover normally.
     */
    fun onRealWebCommitVisible(view: WebView) {
        val state = states[view] ?: return
        if (!state.realWebCommitPending) return
        state.realWebCommitPending = false
        val hadState = state.realWebToken != null || state.pendingRealWebToken != null ||
            state.realWebState != RealWebStability.UNKNOWN
        resetRealWebState(state)
        if (hadState) state.displayRevision++
    }

    fun invalidateDisplay(view: WebView) {
        val state = states[view] ?: return
        state.displayRevision++
    }

    fun onScaleChanged(view: WebView, newScale: Float) {
        val state = states[view] ?: return
        state.scaleBits = newScale.toRawBits()
        state.displayRevision++
    }

    /**
     * Consumes an authenticated observer message from the current real-web document.
     *
     * [nonce] is null for four-field messages (HELLO/CHANGED/UNSUPPORTED) and a
     * validated challenge nonce for the five-field answer to a pending HELLO.
     * Duplicate, retired, mismatched or stale messages are rejected; repeated
     * terminal transitions coalesce without allocating or touching page data.
     */
    fun onRealWebMessage(
        view: WebView,
        token: String,
        code: Int,
        nonce: String? = null,
        newNonce: () -> String = { RealWebThumbnailReuseObserver.newNonce() }
    ): RealWebTransition {
        if (!RealWebThumbnailReuseObserver.isValidToken(token)) return RealWebTransition(false)
        val state = states[view] ?: return RealWebTransition(false)
        if (state.retiredRealWebTokens.contains(token)) return RealWebTransition(false)
        if (nonce != null) {
            if (!RealWebThumbnailReuseObserver.isValidNonce(nonce)) return RealWebTransition(false)
            return onRealWebAnswer(state, token, code, nonce)
        }
        val bound = state.realWebToken
        if (bound != null && bound != token) return RealWebTransition(false)
        return when (code) {
            RealWebThumbnailReuseObserver.HELLO -> {
                if (bound != null) return RealWebTransition(false)
                val challenge = newNonce()
                if (!RealWebThumbnailReuseObserver.isValidNonce(challenge)) {
                    clearPendingRealWeb(state)
                    state.realWebState = RealWebStability.UNSUPPORTED
                    state.displayRevision++
                    return RealWebTransition(true, MissReason.REAL_WEB_UNSUPPORTED)
                }
                state.pendingRealWebToken = token
                state.pendingRealWebNonce = challenge
                state.realWebState = RealWebStability.PENDING
                state.displayRevision++
                RealWebTransition(true, MissReason.DOCUMENT_CHANGED, challenge)
            }
            RealWebThumbnailReuseObserver.SUPPORTED -> {
                // SUPPORTED is only ever accepted as a five-field challenge answer.
                RealWebTransition(false)
            }
            RealWebThumbnailReuseObserver.CHANGED -> {
                if (bound == null) {
                    val pending = state.pendingRealWebToken
                    if (pending != null && pending != token) return RealWebTransition(false)
                }
                val reason = markInvalidated(state) ?: return RealWebTransition(false)
                RealWebTransition(true, reason)
            }
            RealWebThumbnailReuseObserver.UNSUPPORTED -> {
                if (bound == null) {
                    val pending = state.pendingRealWebToken
                    if (pending != null && pending != token) return RealWebTransition(false)
                }
                val reason = markUnsupported(state) ?: return RealWebTransition(false)
                RealWebTransition(true, reason)
            }
            else -> RealWebTransition(false)
        }
    }

    private fun onRealWebAnswer(
        state: State,
        token: String,
        code: Int,
        nonce: String
    ): RealWebTransition {
        if (code !in RealWebThumbnailReuseObserver.SUPPORTED..RealWebThumbnailReuseObserver.UNSUPPORTED) {
            return RealWebTransition(false)
        }
        if (state.realWebToken != null) return RealWebTransition(false)
        if (state.pendingRealWebToken != token ||
            !RealWebThumbnailReuseObserver.isValidNonce(state.pendingRealWebNonce) ||
            state.pendingRealWebNonce != nonce) {
            return RealWebTransition(false)
        }
        // Single-use nonce: any accepted answer consumes the pending challenge.
        clearPendingRealWeb(state)
        state.realWebToken = token
        return when (code) {
            RealWebThumbnailReuseObserver.SUPPORTED -> {
                if (state.realWebState == RealWebStability.INVALIDATED ||
                    state.realWebState == RealWebStability.UNSUPPORTED) {
                    RealWebTransition(false)
                } else {
                    state.realWebState = RealWebStability.SUPPORTED
                    state.displayRevision++
                    RealWebTransition(true, MissReason.STATE_CHANGED)
                }
            }
            RealWebThumbnailReuseObserver.CHANGED -> {
                val reason = markInvalidated(state)
                if (reason != null) RealWebTransition(true, reason) else RealWebTransition(false)
            }
            RealWebThumbnailReuseObserver.UNSUPPORTED -> {
                val reason = markUnsupported(state)
                if (reason != null) RealWebTransition(true, reason) else RealWebTransition(false)
            }
            else -> RealWebTransition(false)
        }
    }

    private fun markInvalidated(state: State): MissReason? {
        if (state.realWebState == RealWebStability.INVALIDATED ||
            state.realWebState == RealWebStability.UNSUPPORTED) {
            return null
        }
        state.realWebState = RealWebStability.INVALIDATED
        state.displayRevision++
        return MissReason.REAL_WEB_CHANGED
    }

    private fun markUnsupported(state: State): MissReason? {
        if (state.realWebState == RealWebStability.UNSUPPORTED ||
            state.realWebState == RealWebStability.INVALIDATED) {
            return null
        }
        state.realWebState = RealWebStability.UNSUPPORTED
        state.displayRevision++
        return MissReason.REAL_WEB_UNSUPPORTED
    }

    fun forget(view: WebView) {
        states.remove(view)
    }
}
