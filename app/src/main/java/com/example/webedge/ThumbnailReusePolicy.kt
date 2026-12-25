package com.example.webedge

/**
 * Pure-JVM decision logic for the R3.2 debug-only thumbnail reuse trial.
 *
 * No Android types are used here. The runtime adapter in TabManager only reads
 * the current WebView/tab facts and passes them in as [Evidence].
 */
internal object ThumbnailReusePolicy {
    const val STATIC_FIXTURE_URL = "http://127.0.0.1:8765/summit-glass-grid.html"

    data class Size(val width: Int, val height: Int)

    fun isAllowedUrl(url: String?): Boolean = url == STATIC_FIXTURE_URL

    fun targetSize(viewWidth: Int, viewHeight: Int, density: Float): Size? {
        if (viewWidth <= 0 || viewHeight <= 0 || !density.isFinite() || density <= 0f) return null
        val targetWidth = (180f * density).toInt().coerceAtLeast(1)
        val targetHeight = (targetWidth.toFloat() * viewHeight / viewWidth).toInt().coerceAtLeast(1)
        if (targetWidth <= 0 || targetHeight <= 0) return null
        return Size(targetWidth, targetHeight)
    }

    enum class MissReason {
        TRIAL_OFF,
        PRIVATE_TAB,
        URL_NOT_ALLOWED,
        VIEW_HIDDEN,
        VIEW_NOT_REGISTERED,
        FOREGROUND_LOST,
        PAGE_NOT_READY,
        VIEWPORT_NOT_READY,
        NO_KEY,
        WRONG_TAB,
        VIEW_CHANGED,
        DOCUMENT_CHANGED,
        SCROLL_CHANGED,
        DENSITY_CHANGED,
        ZOOM_CHANGED,
        VIEWPORT_CHANGED,
        STATE_CHANGED,
        DISPLAY_CHANGED,
        THUMBNAIL_MISSING,
        THUMBNAIL_RECYCLED,
        THUMBNAIL_CHANGED,
        BITMAP_SIZE_CHANGED,
        CAPTURE_FAILED
    }

    data class Key(
        val tabId: Long,
        val viewToken: Long,
        val documentGeneration: Long,
        val displayRevision: Long,
        val publishToken: Long,
        val thumbnailVersion: Long,
        val thumbnailUrl: String,
        val url: String,
        val scrollX: Int,
        val scrollY: Int,
        val viewportWidth: Int,
        val viewportHeight: Int,
        val expectedWidth: Int,
        val expectedHeight: Int,
        val scaleBits: Int,
        val textZoom: Int,
        val densityDpi: Int,
        val desktop: Boolean,
        val darkTheme: Boolean,
        val foreground: Boolean,
        val pageReady: Boolean,
        val viewAttached: Boolean,
        val viewShown: Boolean
    )

    data class Evidence(
        val enabled: Boolean,
        val isPrivate: Boolean,
        val tabId: Long,
        val currentUrl: String?,
        val tabUrl: String,
        val viewToken: Long?,
        val documentGeneration: Long,
        val displayRevision: Long,
        val publishToken: Long,
        val thumbnailPresent: Boolean,
        val thumbnailRecycled: Boolean,
        val thumbnailSamePublish: Boolean,
        val thumbnailWidth: Int,
        val thumbnailHeight: Int,
        val thumbnailVersion: Long,
        val thumbnailUrl: String?,
        val scrollX: Int,
        val scrollY: Int,
        val viewportWidth: Int,
        val viewportHeight: Int,
        val expectedWidth: Int,
        val expectedHeight: Int,
        val scaleBits: Int,
        val textZoom: Int,
        val densityDpi: Int,
        val desktop: Boolean,
        val darkTheme: Boolean,
        val foreground: Boolean,
        val pageReady: Boolean,
        val viewAttached: Boolean,
        val viewShown: Boolean,
        val clearedReason: MissReason? = null
    )

    sealed interface Decision {
        data object Hit : Decision
        data class Miss(val reason: MissReason) : Decision
    }

    /**
     * Context that prevents any reuse regardless of a stored key. Kept in one place so
     * the decision and post-capture recording rules cannot drift apart.
     */
    fun currentBlockReason(evidence: Evidence): MissReason? {
        if (!evidence.enabled) return MissReason.TRIAL_OFF
        if (evidence.isPrivate) return MissReason.PRIVATE_TAB
        val currentUrl = evidence.currentUrl
        if (!isAllowedUrl(currentUrl) || evidence.tabUrl != currentUrl) {
            return MissReason.URL_NOT_ALLOWED
        }
        if (!evidence.viewAttached || !evidence.viewShown) return MissReason.VIEW_HIDDEN
        if (!evidence.foreground) return MissReason.FOREGROUND_LOST
        if (!evidence.pageReady) return MissReason.PAGE_NOT_READY
        if (evidence.viewToken == null) return MissReason.VIEW_NOT_REGISTERED
        if (evidence.viewportWidth <= 0 || evidence.viewportHeight <= 0 ||
            evidence.expectedWidth <= 0 || evidence.expectedHeight <= 0) {
            return MissReason.VIEWPORT_NOT_READY
        }
        return null
    }

    private val contextualReasons = setOf(
        MissReason.TRIAL_OFF,
        MissReason.PRIVATE_TAB,
        MissReason.URL_NOT_ALLOWED,
        MissReason.VIEW_HIDDEN,
        MissReason.VIEW_NOT_REGISTERED,
        MissReason.FOREGROUND_LOST,
        MissReason.PAGE_NOT_READY,
        MissReason.VIEWPORT_NOT_READY
    )

    fun decide(stored: Key?, evidence: Evidence): Decision {
        currentBlockReason(evidence)?.let { return Decision.Miss(it) }
        if (stored == null) {
            val cleared = evidence.clearedReason
            // Contextual blocks are already checked above; a reason that no longer
            // applies must not mask the fact that no key exists for this attempt.
            return Decision.Miss(if (cleared == null || cleared in contextualReasons) MissReason.NO_KEY else cleared)
        }
        val currentUrl = evidence.currentUrl!!
        val viewToken = evidence.viewToken!!
        if (stored.tabId != evidence.tabId) return Decision.Miss(MissReason.WRONG_TAB)
        if (stored.viewToken != viewToken) return Decision.Miss(MissReason.VIEW_CHANGED)
        if (stored.url != currentUrl) return Decision.Miss(MissReason.STATE_CHANGED)
        if (stored.documentGeneration != evidence.documentGeneration) {
            return Decision.Miss(MissReason.DOCUMENT_CHANGED)
        }
        if (stored.scrollX != evidence.scrollX || stored.scrollY != evidence.scrollY) {
            return Decision.Miss(MissReason.SCROLL_CHANGED)
        }
        if (stored.densityDpi != evidence.densityDpi) return Decision.Miss(MissReason.DENSITY_CHANGED)
        if (stored.scaleBits != evidence.scaleBits || stored.textZoom != evidence.textZoom) {
            return Decision.Miss(MissReason.ZOOM_CHANGED)
        }
        if (stored.viewportWidth != evidence.viewportWidth || stored.viewportHeight != evidence.viewportHeight) {
            return Decision.Miss(MissReason.VIEWPORT_CHANGED)
        }
        if (stored.desktop != evidence.desktop || stored.darkTheme != evidence.darkTheme ||
            !stored.foreground || !stored.pageReady || !stored.viewAttached || !stored.viewShown) {
            return Decision.Miss(MissReason.STATE_CHANGED)
        }
        if (stored.displayRevision != evidence.displayRevision) {
            return Decision.Miss(MissReason.DISPLAY_CHANGED)
        }
        if (!evidence.thumbnailPresent) return Decision.Miss(MissReason.THUMBNAIL_MISSING)
        if (evidence.thumbnailRecycled) return Decision.Miss(MissReason.THUMBNAIL_RECYCLED)
        if (!evidence.thumbnailSamePublish || stored.publishToken != evidence.publishToken ||
            stored.publishToken <= 0L || stored.thumbnailVersion != evidence.thumbnailVersion ||
            stored.thumbnailVersion <= 0L || stored.thumbnailUrl != evidence.thumbnailUrl ||
            evidence.thumbnailUrl != currentUrl) {
            return Decision.Miss(MissReason.THUMBNAIL_CHANGED)
        }
        if (stored.expectedWidth != evidence.expectedWidth || stored.expectedHeight != evidence.expectedHeight ||
            evidence.thumbnailWidth != evidence.expectedWidth || evidence.thumbnailHeight != evidence.expectedHeight) {
            return Decision.Miss(MissReason.BITMAP_SIZE_CHANGED)
        }
        return Decision.Hit
    }

    /**
     * Returns the reason the just-published bitmap cannot be recorded as a reusable
     * grid result, or null when all evidence is safe to key.
     */
    fun recordBlockReason(evidence: Evidence): MissReason? {
        currentBlockReason(evidence)?.let { return it }
        if (!evidence.thumbnailPresent) return MissReason.THUMBNAIL_MISSING
        if (evidence.thumbnailRecycled) return MissReason.THUMBNAIL_RECYCLED
        if (!evidence.thumbnailSamePublish || evidence.publishToken <= 0L ||
            evidence.thumbnailVersion <= 0L || evidence.thumbnailUrl != evidence.currentUrl) {
            return MissReason.THUMBNAIL_CHANGED
        }
        if (evidence.thumbnailWidth != evidence.expectedWidth || evidence.thumbnailHeight != evidence.expectedHeight) {
            return MissReason.BITMAP_SIZE_CHANGED
        }
        return null
    }

    fun isRecordable(evidence: Evidence): Boolean = recordBlockReason(evidence) == null

    fun keyFor(evidence: Evidence): Key? {
        if (recordBlockReason(evidence) != null) return null
        val currentUrl = evidence.currentUrl ?: return null
        val viewToken = evidence.viewToken ?: return null
        return Key(
            tabId = evidence.tabId,
            viewToken = viewToken,
            documentGeneration = evidence.documentGeneration,
            displayRevision = evidence.displayRevision,
            publishToken = evidence.publishToken,
            thumbnailVersion = evidence.thumbnailVersion,
            thumbnailUrl = evidence.thumbnailUrl ?: return null,
            url = currentUrl,
            scrollX = evidence.scrollX,
            scrollY = evidence.scrollY,
            viewportWidth = evidence.viewportWidth,
            viewportHeight = evidence.viewportHeight,
            expectedWidth = evidence.expectedWidth,
            expectedHeight = evidence.expectedHeight,
            scaleBits = evidence.scaleBits,
            textZoom = evidence.textZoom,
            densityDpi = evidence.densityDpi,
            desktop = evidence.desktop,
            darkTheme = evidence.darkTheme,
            foreground = evidence.foreground,
            pageReady = evidence.pageReady,
            viewAttached = evidence.viewAttached,
            viewShown = evidence.viewShown
        )
    }
}

/** Small RAM-only slot owned by a tab. It never holds a WebView, Activity or bitmap. */
internal class ThumbnailReuseSlot {
    private var storedKey: ThumbnailReusePolicy.Key? = null
    private var storedClearedReason: ThumbnailReusePolicy.MissReason? = null
    private var revisionCounter = 0L

    val key: ThumbnailReusePolicy.Key? get() = storedKey
    val clearedReason: ThumbnailReusePolicy.MissReason? get() = storedClearedReason
    /** Advances on clear/invalidate so a capture cannot overwrite a pending invalidation. */
    val revision: Long get() = revisionCounter

    fun clear(reason: ThumbnailReusePolicy.MissReason? = null) {
        storedKey = null
        storedClearedReason = reason
        revisionCounter++
    }

    /** Clears an existing key without inventing a new stale reason when the slot is already empty. */
    fun invalidate(reason: ThumbnailReusePolicy.MissReason) {
        if (storedKey != null) {
            storedKey = null
            storedClearedReason = reason
            revisionCounter++
        }
    }

    fun record(key: ThumbnailReusePolicy.Key) {
        storedKey = key
        storedClearedReason = null
    }

    /** A failed grid capture must never leave a key behind. */
    fun finishGridCapture(published: Boolean, key: () -> ThumbnailReusePolicy.Key?): Boolean {
        if (!published) {
            clear(ThumbnailReusePolicy.MissReason.CAPTURE_FAILED)
            return false
        }
        val next = key()
        if (next == null) {
            clear(ThumbnailReusePolicy.MissReason.NO_KEY)
            return false
        }
        record(next)
        return true
    }
}
