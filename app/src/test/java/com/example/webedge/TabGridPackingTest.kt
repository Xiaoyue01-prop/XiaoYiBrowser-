package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Test

class TabGridPackingTest {
    private val original = listOf(242, 282, 256, 224, 294, 248)

    @Test fun fifthCardFillsRightColumnAfterFourthCloses() {
        val five = original.take(5)
        assertEquals(listOf(0, 1, 0, 1, 0), TabGridPacking.columns(five))
        assertEquals(listOf(0, 1, 0, 1), TabGridPacking.columns(five.filterIndexed { i, _ -> i != 3 }))
    }

    @Test fun firstAndMultipleClosuresRepackBothColumns() {
        assertEquals(listOf(0, 1, 1, 0, 1), TabGridPacking.columns(original.drop(1)))
        assertEquals(listOf(0, 1, 1), TabGridPacking.columns(listOf(original[0], original[3], original[5])))
    }

    @Test fun landscapeUsesTheWidthRemainingAfterInsets() {
        assertEquals(2, TabGridPacking.columnCount(700, landscape = false))
        assertEquals(2, TabGridPacking.columnCount(479, landscape = true))
        assertEquals(3, TabGridPacking.columnCount(639, landscape = true))
        assertEquals(4, TabGridPacking.columnCount(640, landscape = true))
    }

    @Test fun packsAcrossAllLandscapeColumns() {
        assertEquals(listOf(0, 1, 2, 3, 3, 0), TabGridPacking.columns(original, columnCount = 4))
        assertEquals(listOf(0, 1, 2, 0, 1, 2), TabGridPacking.columns(List(6) { 100 }, columnCount = 3))
    }

    @Test fun emptySingleAndTieAreDeterministic() {
        assertEquals(emptyList<Int>(), TabGridPacking.columns(emptyList()))
        assertEquals(listOf(0), TabGridPacking.columns(listOf(242)))
        assertEquals(listOf(0, 1, 0, 1), TabGridPacking.columns(List(4) { 242 }))
    }
}
