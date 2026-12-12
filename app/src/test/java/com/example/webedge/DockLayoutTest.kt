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
        assertEquals(LandscapeDockPreference.RIGHT, LandscapeDockPreference.fromStored("LEFT"))
        assertEquals(LandscapeDockPreference.RIGHT, LandscapeDockPreference.fromStored("RIGHT"))
    }

    @Test fun keepsTheSameEdgeSpacingWithANonIntersectingCutout() {
        val bars = DockLayout.Insets(0, 24, 0, 16)
        val highRight = DockLayout.Box(768, 24, 800, 52)
        val highLeft = DockLayout.Box(0, 24, 32, 52)
        for (camera in listOf(highRight, highLeft)) {
            assertEquals(side(DockEdge.RIGHT, bars), side(DockEdge.RIGHT, bars, cutouts = listOf(camera)))
            assertEquals(side(DockEdge.LEFT, bars), side(DockEdge.LEFT, bars, cutouts = listOf(camera)))
        }
    }

    @Test fun keepsTheEdgeGapAfterAnActualRailOrSearchCollision() {
        val bars = DockLayout.Insets(0, 24, 0, 16)
        val rightCamera = DockLayout.Box(768, 150, 800, 170)
        val leftCamera = DockLayout.Box(0, 300, 32, 320)
        assertEquals(DockLayout.Side(710, 26, 192, 90), side(DockEdge.RIGHT, bars, cutouts = listOf(rightCamera)))
        assertEquals(DockLayout.Side(42, 26, 192, -90), side(DockEdge.LEFT, bars, cutouts = listOf(leftCamera)))
        assertEquals(side(DockEdge.LEFT, bars), side(DockEdge.LEFT, bars, cutouts = listOf(rightCamera)))
        assertEquals(side(DockEdge.RIGHT, bars), side(DockEdge.RIGHT, bars, cutouts = listOf(leftCamera)))
    }

    @Test fun clearSpaceBetweenControlsDoesNotPushTheDockInward() {
        val bars = DockLayout.Insets(0, 24, 0, 16)
        val cameraInGap = DockLayout.Box(768, 278, 800, 286)
        assertEquals(side(DockEdge.RIGHT, bars), side(DockEdge.RIGHT, bars, cutouts = listOf(cameraInGap)))
    }

    @Test fun cameraCanIntersectSearchAfterImeMovesIt() {
        val bars = DockLayout.Insets(0, 24, 0, 16)
        val camera = DockLayout.Box(768, 260, 800, 280)
        val withIme = side(DockEdge.RIGHT, bars, ime = 80, cutouts = listOf(camera))
        assertEquals(DockLayout.Side(710, 90, 180, 90), withIme)
    }

    @Test fun reservesPhysicalSideBarsAndOnlyTheActiveDockForPageContent() {
        val barClearance = DockLayout.Insets(24, 24, 24, 16)
        assertEquals(DockLayout.Side(718, 26, 192, 82), side(DockEdge.RIGHT, barClearance))
        assertEquals(DockLayout.Insets(24, 24, 92, 16),
            DockLayout.sideReserve(DockEdge.RIGHT, barClearance,
                side(DockEdge.RIGHT, barClearance), 800, 48, 10))
        assertEquals(DockLayout.Insets(92, 24, 24, 16),
            DockLayout.sideReserve(DockEdge.LEFT, barClearance,
                side(DockEdge.LEFT, barClearance), 800, 48, 10))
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

    private val empty = DockLayout.Insets(0, 0, 0, 0)
    private val cameraLeft = DockLayout.Box(0, 140, 32, 160)
    private val cameraRight = DockLayout.Box(768, 140, 800, 160)

    private fun frame(gesture: Int, camera: DockLayout.Box?, bars: DockLayout.Insets = empty) =
        DockLayout.ControlFrame(bars, bars, empty.copy(left = gesture, right = gesture), listOfNotNull(camera))

    @Test fun gestureWidthIsIndependentOfTouchableDockPlacement() {
        for (gesture in listOf(24, 100)) for (camera in listOf(null, cameraLeft, cameraRight)) {
            val current = frame(gesture, camera)
            for (edge in listOf(DockEdge.LEFT, DockEdge.RIGHT)) {
                val distance = if (camera == cameraLeft && edge == DockEdge.LEFT ||
                    camera == cameraRight && edge == DockEdge.RIGHT) 42 else 10
                val result = side(edge, current.controls, cutouts = current.cutouts)
                assertEquals(distance, if (edge == DockEdge.LEFT) result.x else 800 - 48 - result.x)
            }
        }
    }

    @Test fun consecutiveHalfTurnsDockSwitchFullscreenAndImeUseTheCurrentFrame() {
        var delivered = frame(100, cameraLeft, empty.copy(left = 82))
        fun check(edge: DockEdge, root: DockLayout.ControlFrame, actual: DockLayout.Box?, ime: Int, expected: Int) {
            val current = DockLayout.controlFrame(delivered, root.copy(cutouts = listOfNotNull(actual)))
            assertEquals(expected, side(edge, current.controls, ime = ime, cutouts = current.cutouts).x)
            delivered = root
        }
        val at90 = frame(24, cameraLeft)
        val at270 = frame(100, cameraRight)
        check(DockEdge.LEFT, at90, cameraLeft, 0, 42)
        check(DockEdge.LEFT, at90, cameraRight, 0, 10) // Root insets flip before listener dispatch.
        check(DockEdge.RIGHT, at270, cameraRight, 0, 710)
        check(DockEdge.RIGHT, at270, cameraLeft, 0, 742) // Same dimensions on the return flip.
        check(DockEdge.LEFT, at90, cameraLeft, 240, 10) // Keyboard lifts controls clear of the hole.
        check(DockEdge.LEFT, at90, cameraLeft, 0, 42)
        val navRight = frame(24, null, empty.copy(right = 48))
        check(DockEdge.RIGHT, navRight, null, 0, 694)
        check(DockEdge.RIGHT, frame(100, null), null, 0, 742) // Bars hidden in fullscreen.
        check(DockEdge.RIGHT, navRight, null, 0, 694)
    }

    @Test fun windowCutoutControlsBothEdgesAfterEqualSizeHalfTurns() {
        val leftHole = DockLayout.Box(0, 590, 82, 690)
        val rightHole = DockLayout.Box(2718, 590, 2800, 690)
        var saved = frame(0, leftHole)
        // Same-size 90/270 windows. Exercise each camera installation and an empty window in both.
        for (installation in listOf(rightHole, leftHole, null)) for (rotation in listOf(90, 270)) {
            val windowHole = when {
                installation == null || rotation == 90 -> installation
                installation == rightHole -> leftHole
                else -> rightHole
            }
            val live = frame(0, windowHole)
            val current = DockLayout.controlFrame(saved, live)
            for (edge in listOf(DockEdge.LEFT, DockEdge.RIGHT)) {
                val position = DockLayout.side(edge, 2800, 1280, current.controls, 0, 168, 35, 28, 4, current.cutouts)
                val distance = if (edge == DockEdge.LEFT) position.x else 2800 - 168 - position.x
                val collision = (edge == DockEdge.LEFT && windowHole == leftHole) ||
                    (edge == DockEdge.RIGHT && windowHole == rightHole)
                assertEquals("rotation=$rotation hole=$windowHole edge=$edge", if (collision) 117 else 35, distance)
            }
            saved = live
        }
        assertEquals(saved, DockLayout.controlFrame(saved, null))
    }

    private fun side(edge: DockEdge, insets: DockLayout.Insets, height: Int = 360, ime: Int = 0,
                     cutouts: List<DockLayout.Box> = emptyList()) =
        DockLayout.side(edge, 800, height, insets, ime, touch = 48, gap = 10, railGap = 8, rows = 4, cutouts)
}
