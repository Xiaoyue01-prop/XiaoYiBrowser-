package com.example.webedge

import com.example.webedge.AnchoredChoiceMenuPlacement.Bounds
import com.example.webedge.AnchoredChoiceMenuPlacement.place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnchoredChoiceMenuPlacementTest {
    private val viewport = Bounds(12, 36, 388, 764)

    @Test fun opensOverButtonAndClampsRightEdge() {
        val anchor = Bounds(280, 100, 328, 148)
        assertEquals(Bounds(164, 70, 388, 178), place(1f, viewport, anchor, viewport.top, 90, 2))
    }

    @Test fun coversBottomToolbarAndCapsLongList() {
        val anchor = Bounds(300, 700, 348, 748)
        assertEquals(Bounds(164, 546, 388, 764), place(1f, viewport, anchor, viewport.top, 90, 20))
    }

    @Test fun clampsWidthAndXToSafeEdges() {
        val narrow = Bounds(38, 36, 288, 764)
        assertEquals(Bounds(38, 94, 288, 154),
            place(1f, narrow, Bounds(48, 100, 96, 148), narrow.top, 400, 1))
        assertEquals(Bounds(108, 94, 388, 154),
            place(1f, viewport, Bounds(365, 100, 400, 148), viewport.top, 400, 1))
    }

    @Test fun clampsToSheetTopAtLowerDetent() {
        val anchor = Bounds(260, 630, 308, 678)
        assertEquals(Bounds(164, 600, 388, 764), place(1f, viewport, anchor, 600, 90, 20))
        assertNull(place(1f, viewport, anchor, 710, 90, 20))
    }

    @Test fun keyboardReducesUsableHeightAndMayRequireFallback() {
        val aboveKeyboard = Bounds(12, 36, 388, 480)
        val anchor = Bounds(300, 400, 348, 448)
        assertEquals(Bounds(164, 347, 388, 480), place(1f, aboveKeyboard, anchor, aboveKeyboard.top, 90, 20))
        val compact = Bounds(12, 36, 388, 130)
        assertNull(place(1f, compact, Bounds(300, 80, 348, 128), compact.top, 90, 20))
    }

    @Test fun shortLandscapeCoversDockAndRespectsSheetTop() {
        val landscape = Bounds(46, 36, 788, 358)
        val anchor = Bounds(680, 300, 728, 348)
        assertEquals(Bounds(564, 165, 788, 358), place(1f, landscape, anchor, landscape.top, 90, 20))
        assertEquals(Bounds(564, 200, 788, 358), place(1f, landscape, anchor, 200, 90, 20))
    }

    @Test fun dpDimensionsScaleWithDensity() {
        val larger = Bounds(24, 72, 776, 1528)
        val anchor = Bounds(560, 200, 656, 296)
        assertEquals(Bounds(328, 140, 776, 356), place(2f, larger, anchor, larger.top, 180, 2))
    }

    @Test fun landscapeMenuIncludesEitherRail() {
        val landscape = Bounds(40, 28, 770, 340)
        val right = Bounds(704, 256, 752, 304)
        val left = Bounds(48, 256, 96, 304)
        assertEquals(Bounds(546, 184, 770, 340), place(1f, landscape, right, landscape.top, 90, 3))
        assertEquals(Bounds(40, 184, 264, 340), place(1f, landscape, left, landscape.top, 90, 3))
        val middle = Bounds(350, 136, 430, 184)
        assertEquals(Bounds(278, 82, 502, 238), place(1f, landscape, middle, landscape.top, 90, 3))
    }
}
