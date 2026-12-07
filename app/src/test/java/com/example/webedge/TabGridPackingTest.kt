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

    @Test fun emptySingleAndTieAreDeterministic() {
        assertEquals(emptyList<Int>(), TabGridPacking.columns(emptyList()))
        assertEquals(listOf(0), TabGridPacking.columns(listOf(242)))
        assertEquals(listOf(0, 1, 0, 1), TabGridPacking.columns(List(4) { 242 }))
    }
}
