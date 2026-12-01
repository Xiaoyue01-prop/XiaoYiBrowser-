package com.example.webedge

/** Separates delivered (end-state) insets from the current animated keyboard position.
 * Address editing owns the IME until it has closed, or focus moves into another editor.
 * No Android dependencies: the transitions can be checked on the host JVM.
 */
internal class AddressImeMotion {
    var addressSession = false
        private set
    private var addressFocused = false
    private var animating = false
    var targetBottom = 0
        private set
    var currentBottom = 0
        private set

    val pageBottom: Int get() = if (addressSession) 0 else targetBottom

    fun focusChanged(focused: Boolean) {
        addressFocused = focused
        if (focused) addressSession = true else releaseIfIdle()
    }

    fun transferToOtherEditor() {
        addressFocused = false
        addressSession = false
    }

    fun prepare() { animating = true }

    fun dispatch(bottom: Int) {
        targetBottom = bottom.coerceAtLeast(0)
        if (!animating) currentBottom = targetBottom
        releaseIfIdle()
    }

    fun progress(bottom: Int) { currentBottom = bottom.coerceAtLeast(0) }

    fun end(bottom: Int = targetBottom) {
        animating = false
        dispatch(bottom)
    }

    private fun releaseIfIdle() {
        if (!addressFocused && !animating && currentBottom == 0 && targetBottom == 0) {
            addressSession = false
        }
    }
}
