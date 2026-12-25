package com.example.webedge

import com.example.webedge.ThumbnailReusePolicy.MissReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ThumbnailReuseMarkersTest {
    @Test fun recordFailedAndInvalidationMarkersAreFixedAndPrivacySafe() {
        assertEquals(
            "Summit thumbnail reuse record failed no key",
            ThumbnailReuseMarkers.recordFailedMarker(MissReason.NO_KEY)
        )
        assertEquals(
            "Summit thumbnail reuse record failed real web unverified",
            ThumbnailReuseMarkers.recordFailedMarker(MissReason.REAL_WEB_UNVERIFIED)
        )
        assertEquals(
            "Summit thumbnail reuse record failed real web unsupported",
            ThumbnailReuseMarkers.recordFailedMarker(MissReason.REAL_WEB_UNSUPPORTED)
        )
        assertEquals(
            "Summit thumbnail reuse record failed real web changed",
            ThumbnailReuseMarkers.recordFailedMarker(MissReason.REAL_WEB_CHANGED)
        )
        assertEquals(
            "Summit thumbnail reuse record failed private",
            ThumbnailReuseMarkers.recordFailedMarker(MissReason.PRIVATE_TAB)
        )
        assertEquals(
            "Summit thumbnail reuse invalidated real web changed",
            ThumbnailReuseMarkers.invalidatedMarker(MissReason.REAL_WEB_CHANGED)
        )
        assertEquals(
            "Summit thumbnail reuse invalidated document changed",
            ThumbnailReuseMarkers.invalidatedMarker(MissReason.DOCUMENT_CHANGED)
        )
        val all = MissReason.values().flatMap {
            listOf(ThumbnailReuseMarkers.recordFailedMarker(it), ThumbnailReuseMarkers.invalidatedMarker(it))
        }
        for (marker in all) {
            assertFalse(marker.contains("http"))
            assertFalse(marker.contains("example"))
            assertFalse(marker.contains("@"))
            assertFalse(marker.contains(":"))
        }
    }
}
