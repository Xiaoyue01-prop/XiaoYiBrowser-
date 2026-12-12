package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Test

class NotifyOpenTimingTest {
    @Test fun warmCacheStillGetsThreeSeconds() {
        assertEquals(3000L, NotifyOpenTiming.remainingMillis(100L, 100L))
    }

    @Test fun preparationTimeCountsTowardTransition() {
        assertEquals(1000L, NotifyOpenTiming.remainingMillis(100L, 2100L))
    }

    @Test fun slowPreparationDoesNotAddDelay() {
        assertEquals(0L, NotifyOpenTiming.remainingMillis(100L, 3100L))
        assertEquals(0L, NotifyOpenTiming.remainingMillis(100L, 5100L))
    }

    @Test fun negativeElapsedDoesNotExtendDelay() {
        assertEquals(3000L, NotifyOpenTiming.remainingMillis(100L, 99L))
    }
    @Test fun fiveSecondBudgetCountsTimeSinceTap() {
        assertEquals(5000L, NotifyOpenTiming.remainingBudgetMillis(100L, 100L))
        assertEquals(2000L, NotifyOpenTiming.remainingBudgetMillis(100L, 3100L))
        assertEquals(1000L, NotifyOpenTiming.remainingBudgetMillis(100L, 4100L))
        assertEquals(1L, NotifyOpenTiming.remainingBudgetMillis(100L, 5099L))
    }

    @Test fun budgetExpiresAtFiveSeconds() {
        assertEquals(0L, NotifyOpenTiming.remainingBudgetMillis(100L, 5100L))
        assertEquals(0L, NotifyOpenTiming.remainingBudgetMillis(100L, 9000L))
        assertEquals(5000L, NotifyOpenTiming.remainingBudgetMillis(100L, 99L))
    }
}
