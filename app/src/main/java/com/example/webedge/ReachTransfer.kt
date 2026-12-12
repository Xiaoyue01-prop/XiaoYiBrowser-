package com.example.webedge

/** Each transition consumes the completion of the preceding phase exactly once. */
internal class ReachTransfer(private val reopen: Boolean) {
    enum class Stage { FOLD, SLIDE, ARRIVED, LAYOUT, OPEN, DONE }
    var stage = Stage.FOLD
        private set

    fun startSlide() = advance(Stage.FOLD, Stage.SLIDE)
    fun land() = advance(Stage.SLIDE, Stage.ARRIVED)
    fun commit(pointerUp: Boolean) = pointerUp && advance(Stage.ARRIVED, Stage.LAYOUT)
    fun layoutReady(aligned: Boolean) = aligned && advance(Stage.LAYOUT, if (reopen) Stage.OPEN else Stage.DONE)
    fun opened() = advance(Stage.OPEN, Stage.DONE)

    private fun advance(from: Stage, to: Stage): Boolean {
        if (stage != from) return false
        stage = to
        return true
    }

    companion object {
        fun boundedOffset(value: Float, distance: Int) =
            value.coerceIn(minOf(0, distance).toFloat(), maxOf(0, distance).toFloat())
    }
}
