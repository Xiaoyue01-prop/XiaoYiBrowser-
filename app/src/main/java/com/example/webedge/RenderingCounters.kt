package com.example.webedge

import android.os.Bundle
import android.os.SystemClock
import android.os.Trace

/** Test-only measurement patch. Main-thread scoped, aggregate counts, no surface or content references. */
internal object RenderingCounters {
    enum class Event {
        BLUR_HOLD, BLUR_CALLBACK, BLUR_OWNER_FRAME, BLUR_INVALIDATE, BLUR_BOOST_START, BLUR_BOOST_END, BLUR_FIELD_LOOKUP,
        MENU_DRAW, MENU_CAPTURE_REQUEST, MENU_VISUAL_READY, MENU_CAPTURE_CANCELED,
        MENU_CAPTURE_ATTEMPT, MENU_CAPTURE_COMPLETED, MENU_CAPTURE_BYTES, TAB_BACKDROP_PUBLISHED,
        MORPH_DRAW, OPTICAL_SHADER_ATTEMPT, OPTICAL_EFFECT_INSTALL, OPTICAL_EFFECT_CLEAR,
        BROWSER_RECORD, BROWSER_AREA, ALIGNED_DRAW, ALIGNED_AREA, V6_ALIGNED_BLUR,
        NODE_NEW, NODE_RELEASE, RECORD_HIT, RECORD_MISS, EFFECT_HIT, EFFECT_MISS,
        FALLBACK_WINDOW, FALLBACK_SOURCE, FALLBACK_GEOMETRY, FALLBACK_CONFIG, FALLBACK_HWUI,
        CONTENT_INSTALL, CONTENT_CLEAR, ALIGNED_RADIUS_INSTALL,
        AFFINE_INVERT, MENU_AFFINE_REUSE, TAB_BACKDROP_PREDRAW_CANCEL, VIEW_VOTE_HIGH, VIEW_VOTE_DEFAULT
    }

    private const val TRACE_SECTION = "SummitV4 rendering sample"
    private var counts: LongArray? = null
    private var startedNanos = 0L

    val sampling get() = counts != null

    fun start() {
        if (!DeveloperTools.ENABLED) return
        check(counts == null)
        counts = LongArray(Event.entries.size)
        startedNanos = SystemClock.elapsedRealtimeNanos()
        Trace.beginAsyncSection(TRACE_SECTION, 0)
    }

    fun add(event: Event, amount: Long = 1) {
        if (!DeveloperTools.ENABLED) return
        val active = counts ?: return
        active[event.ordinal] += amount
    }

    fun finish(result: Bundle) {
        if (!DeveloperTools.ENABLED) return
        val active = counts ?: return
        counts = null
        Trace.endAsyncSection(TRACE_SECTION, 0)
        result.putLong("summit_v4_sample_ns", SystemClock.elapsedRealtimeNanos() - startedNanos)
        for (event in Event.entries) {
            result.putLong("summit_v4_" + event.name, active[event.ordinal])
        }
    }
}
