package com.example.webedge

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeIdlePolicyTest {
    @Test fun firstLaunchHasNoDeparture() = assertFalse(HomeIdlePolicy.shouldOpen(0L, 9_000_000L))
    @Test fun beforeOneHourRestoresSession() = assertFalse(HomeIdlePolicy.shouldOpen(100L, 3_600_099L))
    @Test fun atOneHourOpensHome() = assertTrue(HomeIdlePolicy.shouldOpen(100L, 3_600_100L))
    @Test fun afterOneHourOpensHome() = assertTrue(HomeIdlePolicy.shouldOpen(100L, 3_600_101L))
    @Test fun backwardsClockDoesNotOpenHome() = assertFalse(HomeIdlePolicy.shouldOpen(100L, 99L))
}
