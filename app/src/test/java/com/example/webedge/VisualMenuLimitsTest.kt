package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Test

class VisualMenuLimitsTest {
    @Test fun sixRowsIncludingInsetsAndDividers() {
        assertEquals(267, VisualMenuLimits.viewportHeight(List(6) { 40 }, 12, 3))
    }
    @Test fun seventhAndEighthRowsDoNotIncreaseHeight() {
        assertEquals(267, VisualMenuLimits.viewportHeight(List(8) { 40 }, 12, 3))
    }
    @Test fun shortMenuShrinks() {
        assertEquals(98, VisualMenuLimits.viewportHeight(List(2) { 40 }, 15, 3))
    }
    @Test fun wrappedLabelUsesMeasuredHeight() {
        assertEquals(287, VisualMenuLimits.viewportHeight(listOf(60, 40, 40, 40, 40, 40, 90), 12, 3))
    }
}
