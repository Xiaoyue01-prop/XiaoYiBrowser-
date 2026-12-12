package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionSmoothPolicyTest {
    @Test fun syntheticInsetOnlyOnSupportedProviderWithNoOtherResize() {
        for (provider in listOf(0, 138, 139, 150)) {
            for (adaptive in listOf(false, true)) {
                for (address in listOf(false, true)) {
                    for (ime in listOf(false, true)) {
                        val expected = provider >= 139 && !adaptive && !address && !ime
                        assertEquals("$provider/$adaptive/$address/$ime", expected,
                            SelectionSmoothPolicy.virtualBottomAllowed(provider, adaptive, address, ime))
                    }
                }
            }
        }
    }

    @Test fun usesFixed72DpFromLab() {
        assertEquals(72, SelectionSmoothPolicy.RESERVE_DP)
    }
}
