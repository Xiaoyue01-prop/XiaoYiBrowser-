package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Test

class DockLayoutTest {
    @Test fun respectsTheCutoutInBothLandscapeRotations() {
        val cameraLeft = DockLayout.Insets(left = 34, top = 24, right = 0, bottom = 16)
        val cameraRight = DockLayout.Insets(left = 0, top = 24, right = 34, bottom = 16)
        assertEquals(DockLayout.Margins(48, 14, 26), DockLayout.bottom(360, cameraLeft, 0, 46, 14, 10))
        assertEquals(DockLayout.Margins(14, 48, 26), DockLayout.bottom(360, cameraRight, 0, 46, 14, 10))
    }

    @Test fun liftsTheAddressBarAboveTheKeyboard() {
        val insets = DockLayout.Insets(left = 0, top = 24, right = 34, bottom = 16)
        assertEquals(DockLayout.Margins(14, 48, 262), DockLayout.bottom(360, insets, 252, 46, 14, 10))
    }

    @Test fun preservesTheTopOfTheBarInAShortWindow() {
        val insets = DockLayout.Insets(left = 0, top = 24, right = 34, bottom = 16)
        assertEquals(DockLayout.Margins(14, 48, 290), DockLayout.bottom(360, insets, 286, 46, 14, 10))
    }

    @Test fun resolvesLandscapePreferenceAndDefaultsToRight() {
        assertEquals(DockEdge.BOTTOM, DockLayout.edge(false, LandscapeDockPreference.LEFT))
        assertEquals(DockEdge.LEFT, DockLayout.edge(true, LandscapeDockPreference.LEFT))
        assertEquals(DockEdge.RIGHT, DockLayout.edge(true, LandscapeDockPreference.RIGHT))
        assertEquals(DockEdge.RIGHT, DockLayout.edge(true, LandscapeDockPreference.AUTO))
        assertEquals(LandscapeDockPreference.RIGHT, LandscapeDockPreference.fromStored(null))
        assertEquals(LandscapeDockPreference.RIGHT, LandscapeDockPreference.fromStored("unknown"))
        assertEquals(LandscapeDockPreference.AUTO, LandscapeDockPreference.fromStored("AUTO"))
    }

    @Test fun positionsBothRailsOutsideTheCutoutInEitherRotation() {
        val leftCamera = DockLayout.Insets(34, 24, 0, 16)
        val rightCamera = DockLayout.Insets(0, 24, 34, 16)
        assertEquals(DockLayout.Side(742, 26, 192, 58), side(DockEdge.RIGHT, leftCamera))
        assertEquals(DockLayout.Side(708, 26, 192, 92), side(DockEdge.RIGHT, rightCamera))
        assertEquals(DockLayout.Side(44, 26, 192, -92), side(DockEdge.LEFT, leftCamera))
        assertEquals(DockLayout.Side(10, 26, 192, -58), side(DockEdge.LEFT, rightCamera))
    }

    @Test fun reservesBackGestureClearanceAndOnlyTheActiveSideForPageContent() {
        val gestureClearance = DockLayout.Insets(24, 24, 24, 16)
        assertEquals(DockLayout.Side(718, 26, 192, 82), side(DockEdge.RIGHT, gestureClearance))
        assertEquals(DockLayout.Insets(24, 24, 92, 16),
            DockLayout.sideReserve(DockEdge.RIGHT, gestureClearance, 48, 10))
        assertEquals(DockLayout.Insets(92, 24, 24, 16),
            DockLayout.sideReserve(DockEdge.LEFT, gestureClearance, 48, 10))
    }

    @Test fun shortWindowsReduceTheRailViewportAndKeepTheSearchButtonAboveTheIme() {
        val insets = DockLayout.Insets(0, 24, 34, 16)
        assertEquals(DockLayout.Side(708, 26, 64, 92), side(DockEdge.RIGHT, insets, height = 180))
        assertEquals(DockLayout.Side(708, 270, 0, 92), side(DockEdge.RIGHT, insets, ime = 260))
    }

    @Test fun scrollOnlyChangesRailVisibilityWhenChromeIsAvailable() {
        assertEquals(true, DockLayout.railHidden(false, requested = true, autoHide = true, blocked = false))
        assertEquals(false, DockLayout.railHidden(true, requested = false, autoHide = true, blocked = false))
        assertEquals(true, DockLayout.railHidden(true, requested = false, autoHide = true, blocked = true))
        assertEquals(false, DockLayout.railHidden(false, requested = true, autoHide = true, blocked = true))
        assertEquals(false, DockLayout.railHidden(false, requested = true, autoHide = false, blocked = false))
    }

    private fun side(edge: DockEdge, insets: DockLayout.Insets, height: Int = 360, ime: Int = 0) =
        DockLayout.side(edge, 800, height, insets, ime, touch = 48, gap = 10, railGap = 8, rows = 4)
}
