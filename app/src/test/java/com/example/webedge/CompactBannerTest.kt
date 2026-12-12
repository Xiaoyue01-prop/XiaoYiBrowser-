package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Test

class CompactBannerTest {
    @Test fun keepsPortraitWidthAcrossEdgesAndCutoutRotations() {
        for ((left, right) in listOf(0 to 32, 32 to 0, 0 to 0)) {
            val width = 360 - 28
            assertEquals(CompactBanner.Position(800 - right - 14 - 58 - width, width),
                CompactBanner.position(DockEdge.RIGHT, 800, 360, left, right, 14, 58))
            assertEquals(CompactBanner.Position(left + 14 + 58, width),
                CompactBanner.position(DockEdge.LEFT, 800, 360, left, right, 14, 58))
        }
    }

    @Test fun narrowWindowRetainsSpaceForDockAndMargins() {
        assertEquals(CompactBanner.Position(14, 314),
            CompactBanner.position(DockEdge.RIGHT, 400, 390, 0, 0, 14, 58))
        assertEquals(CompactBanner.Position(72, 314),
            CompactBanner.position(DockEdge.LEFT, 400, 390, 0, 0, 14, 58))
    }

    @Test fun wideTabletFollowsDockWithoutGrowingAcrossViewport() {
        val left = CompactBanner.position(DockEdge.LEFT, 1600, 900, 0, 0, 14, 58)
        val right = CompactBanner.position(DockEdge.RIGHT, 1600, 900, 0, 0, 14, 58)
        assertEquals(CompactBanner.Position(72, 872), left)
        assertEquals(CompactBanner.Position(656, 872), right)
    }
}
