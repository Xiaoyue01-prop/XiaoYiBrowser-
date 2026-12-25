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
        }
    }
}
