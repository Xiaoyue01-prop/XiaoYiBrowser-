package com.example.webedge

/** UI-thread only. A nested navigation during dispatch cannot publish its predecessor. */
internal class ProducerSession {
    var generation = 0L
        private set
    private var recorded = -1L
    private var width = 0
    private var height = 0

    fun reset() {
        generation++
        recorded = -1L
    }

    fun publish(start: Long, tab: Long, w: Int, h: Int) {
        recorded = if (start == generation) tab else -1L
        width = w
        height = h
    }

    fun matches(active: Long, w: Int, h: Int) =
        active >= 0 && active == recorded && w > 0 && h > 0 && width == w && height == h
}
