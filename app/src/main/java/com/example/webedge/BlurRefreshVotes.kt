package com.example.webedge

import java.util.IdentityHashMap

/** Votes for one window. Keys are owner tokens, never the actual View or Activity. */
internal class BlurRefreshVotes {
    private val votes = IdentityHashMap<Any, Float>()
    val isEmpty: Boolean get() = votes.isEmpty()

    fun acquire(owner: Any, rate: Float): Float {
        votes[owner] = rate
        return votes.values.maxOrNull() ?: 0f
    }

    fun release(owner: Any): Float? {
        if (votes.remove(owner) == null) return null
        return votes.values.maxOrNull() ?: 0f
    }
}
