package com.example.webedge

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LandscapePolishTest {
    @Test fun sidePageMenuOverlapsRailAndStopsAboveTheMagnifier() {
        val safe = DockLayout.Insets(10, 24, 10, 16)
        val left = DockLayout.Box(26, 86, 74, 278)
        val right = DockLayout.Box(726, 86, 774, 278)
        val cameraAbove = DockLayout.Box(772, 44, 800, 62)
        assertEquals(DockLayout.SideMenuCard(26, 82, 254),
            DockLayout.sideMenuCard(DockEdge.LEFT, 800, 360, 280, left, safe, listOf(cameraAbove)))
        assertEquals(DockLayout.SideMenuCard(494, 82, 216),
            DockLayout.sideMenuCard(DockEdge.RIGHT, 800, 360, 280, right, safe, listOf(cameraAbove)))
    }

    @Test fun sideMainMenuCanKeepItsHeightUnlessItsLowerEdgeMeetsTheCutout() {
        val safe = DockLayout.Insets(10, 36, 10, 16)
        val rail = DockLayout.Box(726, 86, 774, 278)
        val cameraBelow = DockLayout.Box(770, 338, 800, 358)
        val bottom = 336
        assertEquals(DockLayout.SideMenuCard(494, 24, 300),
            DockLayout.sideMenuCard(DockEdge.RIGHT, 800, 360, 280, rail, safe, listOf(cameraBelow), bottom))
        assertEquals(DockLayout.SideMenuCard(494, 36, 288),
            DockLayout.sideMenuCard(DockEdge.RIGHT, 800, 360, 280, rail, safe,
                listOf(cameraBelow.copy(top = 324)), bottom))
    }

    @Test fun tabGroupMenuWidthIsStableAcrossWideWindowsAndShrinksInNarrowOnes() {
        val anchor = DockLayout.Box(420, 30, 550, 70)
        for (width in listOf(600, 900, 1300)) {
            val menu = TabGroupMenuLayout.landscape(236, anchor, DockLayout.Box(12, 24, width, 340), 99, 260)
            assertEquals(TabGroupMenuLayout.Placement(314, 236, 30, false, 260), menu)
        }
        val narrow = DockLayout.Box(16, 24, 226, 164)
        val bottomAnchor = DockLayout.Box(80, 124, 210, 160)
        assertEquals(TabGroupMenuLayout.Placement(16, 210, 160, true, 136),
            TabGroupMenuLayout.landscape(236, bottomAnchor, narrow, 99, 260))
    }

    @Test fun orbFansPreservePortraitRadiusAndSpacingOnBothSides() {
        val viewport = DockLayout.Box(16, 20, 784, 344)
        val bottom = OrbFanLayout.offsets(DockEdge.BOTTOM, 66f, 46f, 286f, viewport, 22f)
        val left = OrbFanLayout.offsets(DockEdge.LEFT, 66f, 46f, 252f, viewport, 22f)
        val right = OrbFanLayout.offsets(DockEdge.RIGHT, 66f, 754f, 252f, viewport, 22f)
        for (i in bottom.indices) {
            assertEquals(66f, hypot(left[i].x, left[i].y), .01f)
            assertEquals(-left[i].x, right[i].x, .01f)
            assertEquals(left[i].y, right[i].y, .01f)
            assertTrue(left[i].x > 42f)
            for (j in bottom.indices) {
                val portrait = hypot(bottom[i].x - bottom[j].x, bottom[i].y - bottom[j].y)
                assertEquals(portrait, hypot(left[i].x - left[j].x, left[i].y - left[j].y), .01f)
            }
        }
    }

    @Test fun orbFanFitsShortWindowAsAUnit() {
        val safe = DockLayout.Box(32, 20, 376, 163)
        val fan = OrbFanLayout.offsets(DockEdge.RIGHT, 66f, 376f, 145f, safe, 22f)
        assertTrue(fan.all { 376f + it.x in 54f..354f && 145f + it.y in 42f..141f })
        assertEquals(66f * 1.41421356f, fan[2].y - fan[0].y, .01f)
    }

    @Test fun keyboardHideIsDeliveredDuringTheTransitionOnlyOnce() {
        val ime = AddressImeMotion()
        ime.dispatch(240)
        assertFalse(ime.takeHideSignal())
        ime.prepare()
        ime.dispatch(0)
        assertEquals(240, ime.currentBottom)
        assertTrue(ime.takeHideSignal())
        ime.progress(112)
        assertFalse(ime.takeHideSignal())
        ime.end()
        assertFalse(ime.takeHideSignal())
        ime.dispatch(240)
        assertFalse(ime.takeHideSignal())
        ime.dispatch(0)
        assertTrue(ime.takeHideSignal())
    }

    @Test fun railReturnsOnlyAfterHandoffAndRemembersItsStateAcrossReopening() {
        for (visible in listOf(true, false)) {
            val rail = SideAddressRailReturn()
            rail.remember(visible)
            assertNull(rail.takeWhenReady(ready = false))
            rail.remember(!visible)
            assertEquals(visible, rail.takeWhenReady(ready = true))
            assertNull(rail.takeWhenReady(ready = true))
            rail.remember(visible)
            rail.clear()
            assertNull(rail.takeWhenReady(ready = true))
        }
    }
}
