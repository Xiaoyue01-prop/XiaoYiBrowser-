package com.example.webedge

/**
 * Fixed, privacy-safe trace markers for the R3.2 thumbnail reuse trial.
 * Markers are emitted only when the compile-time trial flag is enabled.
 * No page URL, title, tab id or bitmap content is ever passed to a marker.
 */
internal object ThumbnailReuseMarkers {
    inline fun hit(tracer: BrowserStartupTracer, crossinline block: () -> Unit) {
        if (!ThumbnailReuseTrial.ENABLED) {
            block()
            return
        }
        browserStartupTrace(tracer, "Summit thumbnail reuse hit") { block() }
    }

    inline fun miss(
        tracer: BrowserStartupTracer,
        reason: ThumbnailReusePolicy.MissReason,
        crossinline block: () -> Unit
    ) {
        if (!ThumbnailReuseTrial.ENABLED) {
            block()
            return
        }
        when (reason) {
            ThumbnailReusePolicy.MissReason.TRIAL_OFF -> browserStartupTrace(tracer, "Summit thumbnail reuse miss trial off") { block() }
            ThumbnailReusePolicy.MissReason.PRIVATE_TAB -> browserStartupTrace(tracer, "Summit thumbnail reuse miss private") { block() }
            ThumbnailReusePolicy.MissReason.URL_NOT_ALLOWED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss url not allowed") { block() }
            ThumbnailReusePolicy.MissReason.VIEW_HIDDEN -> browserStartupTrace(tracer, "Summit thumbnail reuse miss view hidden") { block() }
            ThumbnailReusePolicy.MissReason.VIEW_NOT_REGISTERED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss view not registered") { block() }
            ThumbnailReusePolicy.MissReason.FOREGROUND_LOST -> browserStartupTrace(tracer, "Summit thumbnail reuse miss foreground lost") { block() }
            ThumbnailReusePolicy.MissReason.PAGE_NOT_READY -> browserStartupTrace(tracer, "Summit thumbnail reuse miss page not ready") { block() }
            ThumbnailReusePolicy.MissReason.VIEWPORT_NOT_READY -> browserStartupTrace(tracer, "Summit thumbnail reuse miss viewport not ready") { block() }
            ThumbnailReusePolicy.MissReason.NO_KEY -> browserStartupTrace(tracer, "Summit thumbnail reuse miss no key") { block() }
            ThumbnailReusePolicy.MissReason.WRONG_TAB -> browserStartupTrace(tracer, "Summit thumbnail reuse miss wrong tab") { block() }
            ThumbnailReusePolicy.MissReason.VIEW_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss view changed") { block() }
            ThumbnailReusePolicy.MissReason.DOCUMENT_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss document changed") { block() }
            ThumbnailReusePolicy.MissReason.SCROLL_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss scroll changed") { block() }
            ThumbnailReusePolicy.MissReason.DENSITY_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss density changed") { block() }
            ThumbnailReusePolicy.MissReason.ZOOM_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss zoom changed") { block() }
            ThumbnailReusePolicy.MissReason.VIEWPORT_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss viewport changed") { block() }
            ThumbnailReusePolicy.MissReason.STATE_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss state changed") { block() }
            ThumbnailReusePolicy.MissReason.DISPLAY_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss display changed") { block() }
            ThumbnailReusePolicy.MissReason.THUMBNAIL_MISSING -> browserStartupTrace(tracer, "Summit thumbnail reuse miss thumbnail missing") { block() }
            ThumbnailReusePolicy.MissReason.THUMBNAIL_RECYCLED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss thumbnail recycled") { block() }
            ThumbnailReusePolicy.MissReason.THUMBNAIL_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss thumbnail changed") { block() }
            ThumbnailReusePolicy.MissReason.BITMAP_SIZE_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss bitmap size changed") { block() }
            ThumbnailReusePolicy.MissReason.CAPTURE_FAILED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss capture failed") { block() }
            ThumbnailReusePolicy.MissReason.REAL_WEB_UNVERIFIED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss real web unverified") { block() }
            ThumbnailReusePolicy.MissReason.REAL_WEB_UNSUPPORTED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss real web unsupported") { block() }
            ThumbnailReusePolicy.MissReason.REAL_WEB_CHANGED -> browserStartupTrace(tracer, "Summit thumbnail reuse miss real web changed") { block() }
        }
    }

    /** Explains why a successful capture could not be recorded, including the canonical no-key case. */
    inline fun recordFailed(
        tracer: BrowserStartupTracer,
        reason: ThumbnailReusePolicy.MissReason,
        crossinline block: () -> Unit
    ) {
        if (!ThumbnailReuseTrial.ENABLED) {
            block()
            return
        }
        browserStartupTrace(tracer, recordFailedMarker(reason)) { block() }
    }

    internal fun recordFailedMarker(reason: ThumbnailReusePolicy.MissReason): String = when (reason) {
        ThumbnailReusePolicy.MissReason.NO_KEY -> "Summit thumbnail reuse record failed no key"
        ThumbnailReusePolicy.MissReason.PRIVATE_TAB -> "Summit thumbnail reuse record failed private"
        ThumbnailReusePolicy.MissReason.URL_NOT_ALLOWED -> "Summit thumbnail reuse record failed url not allowed"
        ThumbnailReusePolicy.MissReason.REAL_WEB_UNVERIFIED -> "Summit thumbnail reuse record failed real web unverified"
        ThumbnailReusePolicy.MissReason.REAL_WEB_UNSUPPORTED -> "Summit thumbnail reuse record failed real web unsupported"
        ThumbnailReusePolicy.MissReason.REAL_WEB_CHANGED -> "Summit thumbnail reuse record failed real web changed"
        ThumbnailReusePolicy.MissReason.THUMBNAIL_MISSING,
        ThumbnailReusePolicy.MissReason.THUMBNAIL_RECYCLED,
        ThumbnailReusePolicy.MissReason.THUMBNAIL_CHANGED -> "Summit thumbnail reuse record failed thumbnail changed"
        ThumbnailReusePolicy.MissReason.BITMAP_SIZE_CHANGED -> "Summit thumbnail reuse record failed bitmap size changed"
        ThumbnailReusePolicy.MissReason.CAPTURE_FAILED -> "Summit thumbnail reuse record failed capture failed"
        else -> "Summit thumbnail reuse record failed state changed"
    }

    /** Explains a key invalidation/coalesced state transition without exposing page data. */
    inline fun invalidated(
        tracer: BrowserStartupTracer,
        reason: ThumbnailReusePolicy.MissReason,
        crossinline block: () -> Unit
    ) {
        if (!ThumbnailReuseTrial.ENABLED) {
            block()
            return
        }
        browserStartupTrace(tracer, invalidatedMarker(reason)) { block() }
    }

    internal fun invalidatedMarker(reason: ThumbnailReusePolicy.MissReason): String = when (reason) {
        ThumbnailReusePolicy.MissReason.REAL_WEB_CHANGED -> "Summit thumbnail reuse invalidated real web changed"
        ThumbnailReusePolicy.MissReason.REAL_WEB_UNSUPPORTED -> "Summit thumbnail reuse invalidated real web unsupported"
        ThumbnailReusePolicy.MissReason.REAL_WEB_UNVERIFIED -> "Summit thumbnail reuse invalidated real web unverified"
        ThumbnailReusePolicy.MissReason.DOCUMENT_CHANGED -> "Summit thumbnail reuse invalidated document changed"
        ThumbnailReusePolicy.MissReason.DISPLAY_CHANGED -> "Summit thumbnail reuse invalidated display changed"
        ThumbnailReusePolicy.MissReason.FOREGROUND_LOST -> "Summit thumbnail reuse invalidated foreground lost"
        ThumbnailReusePolicy.MissReason.VIEW_CHANGED -> "Summit thumbnail reuse invalidated view changed"
        ThumbnailReusePolicy.MissReason.THUMBNAIL_CHANGED,
        ThumbnailReusePolicy.MissReason.THUMBNAIL_MISSING,
        ThumbnailReusePolicy.MissReason.THUMBNAIL_RECYCLED -> "Summit thumbnail reuse invalidated thumbnail changed"
        else -> "Summit thumbnail reuse invalidated state changed"
    }
}
