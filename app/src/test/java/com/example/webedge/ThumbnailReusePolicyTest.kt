package com.example.webedge

import com.example.webedge.ThumbnailReusePolicy.Decision
import com.example.webedge.ThumbnailReusePolicy.MissReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailReusePolicyTest {
    private val fixture = ThumbnailReusePolicy.STATIC_FIXTURE_URL

    private fun evidence(
        enabled: Boolean = true,
        isPrivate: Boolean = false,
        tabId: Long = 11L,
        currentUrl: String? = fixture,
        tabUrl: String = currentUrl ?: "",
        viewToken: Long? = 21L,
        documentGeneration: Long = 3L,
        displayRevision: Long = 7L,
        publishToken: Long = 5L,
        thumbnailPresent: Boolean = true,
        thumbnailRecycled: Boolean = false,
        thumbnailSamePublish: Boolean = true,
        thumbnailWidth: Int = 180,
        thumbnailHeight: Int = 270,
        thumbnailVersion: Long = 100L,
        thumbnailUrl: String? = fixture,
        scrollX: Int = 0,
        scrollY: Int = 120,
        viewportWidth: Int = 360,
        viewportHeight: Int = 540,
        expectedWidth: Int = 180,
        expectedHeight: Int = 270,
        scaleBits: Int = 1f.toRawBits(),
        textZoom: Int = 100,
        densityDpi: Int = 420,
        desktop: Boolean = false,
        darkTheme: Boolean = false,
        foreground: Boolean = true,
        pageReady: Boolean = true,
        viewAttached: Boolean = true,
        viewShown: Boolean = true,
        clearedReason: MissReason? = null
    ) = ThumbnailReusePolicy.Evidence(
        enabled = enabled,
        isPrivate = isPrivate,
        tabId = tabId,
        currentUrl = currentUrl,
        tabUrl = tabUrl,
        viewToken = viewToken,
        documentGeneration = documentGeneration,
        displayRevision = displayRevision,
        publishToken = publishToken,
        thumbnailPresent = thumbnailPresent,
        thumbnailRecycled = thumbnailRecycled,
        thumbnailSamePublish = thumbnailSamePublish,
        thumbnailWidth = thumbnailWidth,
        thumbnailHeight = thumbnailHeight,
        thumbnailVersion = thumbnailVersion,
        thumbnailUrl = thumbnailUrl,
        scrollX = scrollX,
        scrollY = scrollY,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        expectedWidth = expectedWidth,
        expectedHeight = expectedHeight,
        scaleBits = scaleBits,
        textZoom = textZoom,
        densityDpi = densityDpi,
        desktop = desktop,
        darkTheme = darkTheme,
        foreground = foreground,
        pageReady = pageReady,
        viewAttached = viewAttached,
        viewShown = viewShown,
        clearedReason = clearedReason
    )

    private fun key(e: ThumbnailReusePolicy.Evidence = evidence()): ThumbnailReusePolicy.Key =
        requireNotNull(ThumbnailReusePolicy.keyFor(e))

    @Test fun trialOffAlwaysMissesAndNeverRecordsKey() {
        val e = evidence(enabled = false)
        assertEquals(Decision.Miss(MissReason.TRIAL_OFF), ThumbnailReusePolicy.decide(null, e))
        assertEquals(Decision.Miss(MissReason.TRIAL_OFF), ThumbnailReusePolicy.decide(key(evidence()), e))
        assertNull(ThumbnailReusePolicy.keyFor(e))
        assertEquals(MissReason.TRIAL_OFF, ThumbnailReusePolicy.recordBlockReason(e))
    }

    @Test fun firstGridCaptureMissesWithoutKeyAndSecondSameStateHits() {
        val e = evidence()
        assertEquals(Decision.Miss(MissReason.NO_KEY), ThumbnailReusePolicy.decide(null, e))
        val slot = ThumbnailReuseSlot()
        assertTrue(slot.finishGridCapture(published = true) { ThumbnailReusePolicy.keyFor(e) })
        assertNotNull(slot.key)
        assertEquals(Decision.Hit, ThumbnailReusePolicy.decide(slot.key, e))
    }

    @Test fun onlyExactStaticFixtureUrlIsAllowed() {
        assertTrue(ThumbnailReusePolicy.isAllowedUrl(fixture))
        assertFalse(ThumbnailReusePolicy.isAllowedUrl("$fixture?x=1"))
        assertFalse(ThumbnailReusePolicy.isAllowedUrl("$fixture#frag"))
        assertFalse(ThumbnailReusePolicy.isAllowedUrl("https://127.0.0.1:8765/summit-glass-grid.html"))
        assertFalse(ThumbnailReusePolicy.isAllowedUrl("${fixture}x"))
        assertFalse(ThumbnailReusePolicy.isAllowedUrl(null))
        assertFalse(ThumbnailReusePolicy.isAllowedUrl(""))
        assertEquals(
            Decision.Miss(MissReason.URL_NOT_ALLOWED),
            ThumbnailReusePolicy.decide(key(), evidence(currentUrl = "https://example.org/"))
        )
    }

    @Test fun tabUrlMustMatchCurrentUrlAndMissingUrlIsRejected() {
        assertEquals(
            Decision.Miss(MissReason.URL_NOT_ALLOWED),
            ThumbnailReusePolicy.decide(key(), evidence(tabUrl = "https://stale.example/"))
        )
        assertEquals(
            Decision.Miss(MissReason.URL_NOT_ALLOWED),
            ThumbnailReusePolicy.decide(key(), evidence(currentUrl = null, tabUrl = fixture))
        )
        assertNull(ThumbnailReusePolicy.keyFor(evidence(tabUrl = "https://stale.example/")))
    }

    @Test fun privateTabNeverReusesOrRecordsKey() {
        val e = evidence(isPrivate = true)
        assertEquals(Decision.Miss(MissReason.PRIVATE_TAB), ThumbnailReusePolicy.decide(key(), e))
        assertNull(ThumbnailReusePolicy.keyFor(e))
        assertEquals(MissReason.PRIVATE_TAB, ThumbnailReusePolicy.recordBlockReason(e))
    }

    @Test fun hiddenDetachedOrNotShownViewMisses() {
        assertEquals(
            Decision.Miss(MissReason.VIEW_HIDDEN),
            ThumbnailReusePolicy.decide(key(), evidence(viewAttached = false))
        )
        assertEquals(
            Decision.Miss(MissReason.VIEW_HIDDEN),
            ThumbnailReusePolicy.decide(key(), evidence(viewShown = false))
        )
        assertNull(ThumbnailReusePolicy.keyFor(evidence(viewAttached = false)))
        assertNull(ThumbnailReusePolicy.keyFor(evidence(viewShown = false)))
    }

    @Test fun unregisteredViewAndUnreadyViewportMiss() {
        assertEquals(
            Decision.Miss(MissReason.VIEW_NOT_REGISTERED),
            ThumbnailReusePolicy.decide(key(), evidence(viewToken = null))
        )
        assertEquals(
            Decision.Miss(MissReason.VIEWPORT_NOT_READY),
            ThumbnailReusePolicy.decide(key(), evidence(expectedWidth = 0))
        )
        assertEquals(
            Decision.Miss(MissReason.VIEWPORT_NOT_READY),
            ThumbnailReusePolicy.decide(key(), evidence(viewportHeight = 0))
        )
    }

    @Test fun foregroundLossAndPageNotReadyAreReportedAndInvalidateRecording() {
        val lost = evidence(foreground = false)
        assertEquals(Decision.Miss(MissReason.FOREGROUND_LOST), ThumbnailReusePolicy.decide(key(), lost))
        assertNull(ThumbnailReusePolicy.keyFor(lost))
        val loading = evidence(pageReady = false)
        assertEquals(Decision.Miss(MissReason.PAGE_NOT_READY), ThumbnailReusePolicy.decide(key(), loading))
        assertNull(ThumbnailReusePolicy.keyFor(loading))
    }

    @Test fun storedFalseStateFlagsAreRejectedEvenWhenCurrentEvidenceIsTrue() {
        val baseKey = key()
        for (broken in listOf(
            baseKey.copy(foreground = false),
            baseKey.copy(pageReady = false),
            baseKey.copy(viewAttached = false),
            baseKey.copy(viewShown = false),
            baseKey.copy(desktop = true),
            baseKey.copy(darkTheme = true)
        )) {
            assertEquals(Decision.Miss(MissReason.STATE_CHANGED), ThumbnailReusePolicy.decide(broken, evidence()))
        }
    }

    @Test fun wrongTabOrChangedViewOrDocumentMisses() {
        assertEquals(
            Decision.Miss(MissReason.WRONG_TAB),
            ThumbnailReusePolicy.decide(key(), evidence(tabId = 12L))
        )
        assertEquals(
            Decision.Miss(MissReason.VIEW_CHANGED),
            ThumbnailReusePolicy.decide(key(), evidence(viewToken = 22L))
        )
        assertEquals(
            Decision.Miss(MissReason.DOCUMENT_CHANGED),
            ThumbnailReusePolicy.decide(key(), evidence(documentGeneration = 4L))
        )
    }

    @Test fun scrollChangesMissAndRoundTripToSamePositionStillMissesViaDisplayRevision() {
        assertEquals(
            Decision.Miss(MissReason.SCROLL_CHANGED),
            ThumbnailReusePolicy.decide(key(), evidence(scrollX = 1))
        )
        assertEquals(
            Decision.Miss(MissReason.SCROLL_CHANGED),
            ThumbnailReusePolicy.decide(key(), evidence(scrollY = 121))
        )
        // Returning to the same scroll coordinates is still a different display revision.
        assertEquals(
            Decision.Miss(MissReason.DISPLAY_CHANGED),
            ThumbnailReusePolicy.decide(key(), evidence(displayRevision = 8L))
        )
    }

    @Test fun densityZoomTextZoomAndViewportChangesMiss() {
        assertEquals(
            Decision.Miss(MissReason.DENSITY_CHANGED),
            ThumbnailReusePolicy.decide(key(), evidence(densityDpi = 480))
        )
        assertEquals(
            Decision.Miss(MissReason.ZOOM_CHANGED),
            ThumbnailReusePolicy.decide(key(), evidence(scaleBits = 1.25f.toRawBits()))
        )
        assertEquals(
            Decision.Miss(MissReason.ZOOM_CHANGED),
            ThumbnailReusePolicy.decide(key(), evidence(textZoom = 115))
        )
        assertEquals(
            Decision.Miss(MissReason.VIEWPORT_CHANGED),
            ThumbnailReusePolicy.decide(key(), evidence(viewportWidth = 361))
        )
        assertEquals(
            Decision.Miss(MissReason.VIEWPORT_CHANGED),
            ThumbnailReusePolicy.decide(key(), evidence(viewportHeight = 541))
        )
    }

    @Test fun missingRecycledChangedOrWrongSizedThumbnailMisses() {
        val baseKey = key()
        assertEquals(
            Decision.Miss(MissReason.THUMBNAIL_MISSING),
            ThumbnailReusePolicy.decide(baseKey, evidence(thumbnailPresent = false, thumbnailWidth = 0, thumbnailHeight = 0))
        )
        assertEquals(
            Decision.Miss(MissReason.THUMBNAIL_RECYCLED),
            ThumbnailReusePolicy.decide(baseKey, evidence(thumbnailRecycled = true))
        )
        assertEquals(
            Decision.Miss(MissReason.THUMBNAIL_CHANGED),
            ThumbnailReusePolicy.decide(baseKey, evidence(thumbnailSamePublish = false))
        )
        assertEquals(
            Decision.Miss(MissReason.THUMBNAIL_CHANGED),
            ThumbnailReusePolicy.decide(baseKey, evidence(publishToken = 6L))
        )
        assertEquals(
            Decision.Miss(MissReason.THUMBNAIL_CHANGED),
            ThumbnailReusePolicy.decide(baseKey, evidence(thumbnailVersion = 101L))
        )
        assertEquals(
            Decision.Miss(MissReason.THUMBNAIL_CHANGED),
            ThumbnailReusePolicy.decide(baseKey, evidence(thumbnailUrl = "$fixture?old"))
        )
        assertEquals(
            Decision.Miss(MissReason.BITMAP_SIZE_CHANGED),
            ThumbnailReusePolicy.decide(baseKey, evidence(thumbnailWidth = 179, thumbnailHeight = 268))
        )
        assertEquals(
            Decision.Miss(MissReason.BITMAP_SIZE_CHANGED),
            ThumbnailReusePolicy.decide(baseKey.copy(expectedWidth = 181), evidence())
        )
    }

    @Test fun swipeOrRefreshReplacementInvalidatesEvenWithPreviouslyRecordedKey() {
        val slot = ThumbnailReuseSlot()
        val before = evidence()
        slot.record(key(before))
        // Swipe/refresh publishes another bitmap and increments version/publish token.
        slot.clear(MissReason.THUMBNAIL_CHANGED)
        val after = evidence(publishToken = 6L, thumbnailVersion = 101L, thumbnailSamePublish = true,
            clearedReason = slot.clearedReason)
        assertEquals(Decision.Miss(MissReason.THUMBNAIL_CHANGED), ThumbnailReusePolicy.decide(slot.key, after))
        assertFalse(before.thumbnailVersion == after.thumbnailVersion)
    }

    @Test fun restoredThumbnailWithoutKeyOrPublishEvidenceIsNeverReused() {
        val restored = evidence(
            publishToken = 0L,
            thumbnailSamePublish = false,
            thumbnailVersion = 100L
        )
        assertEquals(Decision.Miss(MissReason.NO_KEY), ThumbnailReusePolicy.decide(null, restored))
        assertNull(ThumbnailReusePolicy.keyFor(restored))
        // Even with a stale key object, missing publish identity loses.
        assertEquals(
            Decision.Miss(MissReason.THUMBNAIL_CHANGED),
            ThumbnailReusePolicy.decide(key(), restored)
        )
    }

    @Test fun otherTabWithSameUrlMissesByTabId() {
        val tabA = evidence(tabId = 11L)
        val tabB = evidence(tabId = 12L)
        val slotA = ThumbnailReuseSlot()
        slotA.record(key(tabA))
        assertEquals(Decision.Hit, ThumbnailReusePolicy.decide(slotA.key, tabA))
        assertEquals(Decision.Miss(MissReason.WRONG_TAB), ThumbnailReusePolicy.decide(slotA.key, tabB))
        assertEquals(Decision.Miss(MissReason.NO_KEY), ThumbnailReusePolicy.decide(ThumbnailReuseSlot().key, tabB))
    }

    @Test fun captureFailureClearsKeyAndRetainsReason() {
        val slot = ThumbnailReuseSlot()
        slot.record(key())
        val recorded = slot.finishGridCapture(published = false) { key() }
        assertFalse(recorded)
        assertNull(slot.key)
        assertEquals(MissReason.CAPTURE_FAILED, slot.clearedReason)
        assertEquals(
            Decision.Miss(MissReason.CAPTURE_FAILED),
            ThumbnailReusePolicy.decide(slot.key, evidence(clearedReason = slot.clearedReason))
        )
    }

    @Test fun invalidationOnlyRecordsReasonWhenKeyExistsAndClearAlwaysDoes() {
        val slot = ThumbnailReuseSlot()
        slot.invalidate(MissReason.SCROLL_CHANGED)
        assertNull(slot.key)
        assertNull(slot.clearedReason)
        slot.record(key())
        slot.invalidate(MissReason.DOCUMENT_CHANGED)
        assertNull(slot.key)
        assertEquals(MissReason.DOCUMENT_CHANGED, slot.clearedReason)
        assertEquals(
            Decision.Miss(MissReason.DOCUMENT_CHANGED),
            ThumbnailReusePolicy.decide(slot.key, evidence(clearedReason = slot.clearedReason))
        )
        slot.clear(MissReason.THUMBNAIL_MISSING)
        assertEquals(MissReason.THUMBNAIL_MISSING, slot.clearedReason)
        slot.record(key())
        assertEquals(Decision.Hit, ThumbnailReusePolicy.decide(slot.key, evidence()))
        assertNull(slot.clearedReason)
    }

    @Test fun contextualBlockReasonsAreNotMaskedByStaleClearedReason() {
        val slot = ThumbnailReuseSlot()
        slot.clear(MissReason.URL_NOT_ALLOWED)
        // Current evidence is valid, so the old contextual reason must not be reported
        // as if the URL were still disallowed; there is simply no key.
        assertEquals(
            Decision.Miss(MissReason.NO_KEY),
            ThumbnailReusePolicy.decide(slot.key, evidence(clearedReason = slot.clearedReason))
        )
        slot.clear(MissReason.SCROLL_CHANGED)
        assertEquals(
            Decision.Miss(MissReason.SCROLL_CHANGED),
            ThumbnailReusePolicy.decide(slot.key, evidence(clearedReason = slot.clearedReason))
        )
    }

    @Test fun targetSizeMatchesLegacyThumbnailCropAndRejectsInvalidViewport() {
        assertEquals(ThumbnailReusePolicy.Size(180, 270), ThumbnailReusePolicy.targetSize(360, 540, 1f))
        assertEquals(ThumbnailReusePolicy.Size(540, 810), ThumbnailReusePolicy.targetSize(200, 300, 3f))
        assertNull(ThumbnailReusePolicy.targetSize(0, 540, 1f))
        assertNull(ThumbnailReusePolicy.targetSize(360, 0, 1f))
        assertNull(ThumbnailReusePolicy.targetSize(360, 540, 0f))
        assertNull(ThumbnailReusePolicy.targetSize(360, 540, Float.NaN))
        assertNull(ThumbnailReusePolicy.targetSize(360, 540, Float.POSITIVE_INFINITY))
    }

    @Test fun keyRoundTripPreservesEveryReuseField() {
        val e = evidence(
            scrollX = 3, scrollY = 9, textZoom = 115,
            scaleBits = 1.25f.toRawBits(), densityDpi = 480,
            desktop = true, darkTheme = true
        )
        val k = key(e)
        assertEquals(e.tabId, k.tabId)
        assertEquals(e.viewToken, k.viewToken)
        assertEquals(e.documentGeneration, k.documentGeneration)
        assertEquals(e.displayRevision, k.displayRevision)
        assertEquals(e.publishToken, k.publishToken)
        assertEquals(e.thumbnailVersion, k.thumbnailVersion)
        assertEquals(e.thumbnailUrl, k.thumbnailUrl)
        assertEquals(e.currentUrl, k.url)
        assertEquals(e.scrollX, k.scrollX)
        assertEquals(e.scrollY, k.scrollY)
        assertEquals(e.viewportWidth, k.viewportWidth)
        assertEquals(e.viewportHeight, k.viewportHeight)
        assertEquals(e.expectedWidth, k.expectedWidth)
        assertEquals(e.expectedHeight, k.expectedHeight)
        assertEquals(e.scaleBits, k.scaleBits)
        assertEquals(e.textZoom, k.textZoom)
        assertEquals(e.densityDpi, k.densityDpi)
        assertEquals(e.desktop, k.desktop)
        assertEquals(e.darkTheme, k.darkTheme)
        assertEquals(e.foreground, k.foreground)
        assertEquals(e.pageReady, k.pageReady)
        assertEquals(e.viewAttached, k.viewAttached)
        assertEquals(e.viewShown, k.viewShown)
        assertEquals(Decision.Hit, ThumbnailReusePolicy.decide(k, e))
    }
}
