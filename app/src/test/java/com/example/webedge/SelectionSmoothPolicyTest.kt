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

    @Test fun portraitKeepsLabMinimumAndClearsTallGestureArea() {
        assertEquals(216, SelectionSmoothPolicy.reservePx(3f, 2200, 140, false))
        assertEquals(156, SelectionSmoothPolicy.reservePx(2f, 1600, 140, false))
    }

    @Test fun landscapeUsesThinMinimumAndFloorsHeightCap() {
        assertEquals(48, SelectionSmoothPolicy.reservePx(2f, 1000, 0, true))
        assertEquals(82, SelectionSmoothPolicy.reservePx(2f, 1000, 50, true))
        assertEquals(96, SelectionSmoothPolicy.reservePx(2f, 806, 140, true))
        assertEquals(0, SelectionSmoothPolicy.reservePx(2f, 0, 140, true))
    }
}
