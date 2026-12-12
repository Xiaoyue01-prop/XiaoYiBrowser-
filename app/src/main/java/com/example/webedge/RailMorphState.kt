package com.example.webedge

/** Tracks the latest request so a canceled animation cannot settle a newer transition. */
internal class RailMorphState {
    class Transition(val show: Boolean)

    private var shown = false
    private var pending: Transition? = null

    val running get() = pending != null

    fun animateTo(show: Boolean): Transition? {
        if (show == (pending?.show ?: shown)) return null
        return Transition(show).also { pending = it }
    }

    fun settle(transition: Transition): Boolean {
        if (pending !== transition) return false
        snapTo(transition.show)
        return true
    }

    fun snapTo(show: Boolean) {
        pending = null
        shown = show
    }
}
