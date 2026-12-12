package com.example.webedge

import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RailFusionGeometryTest {
    @Test fun theNeckBridgesARealGapAndThenPinchesOffAtEachRailHeight() {
        for (height in listOf(48f, 96f, 192f)) {
            val fusion = RailFusionGeometry()
            var bridged = false
            var separated = false
            for (step in 1..999) {
                val progress = step / 1000f
                val gap = railGap(progress, height)
                fusion.update(progress, velocity = 1f, gap = gap)
                val openGap = gap - fusion.upperStretch
                if (openGap <= 0f) continue
                // On the common axis the signed distances vary linearly between the two
                // opposing surfaces. A positive value anywhere cuts the neck.
                val cut = (0..24).any { index ->
                    val t = index / 24f
                    val search = openGap * t * fusion.radiusXScale / (1f + fusion.upperStretch * .5f)
                    val rail = openGap * (1f - t)
                    val k = fusion.smoothing
                    val overlap = (k - abs(search - rail)).coerceAtLeast(0f)
                    val distance = minOf(search, rail) - if (k > 0f) overlap * overlap / (4f * k) else 0f
                    distance > .001f
                }
                if (cut && bridged) separated = true
                if (!cut) {
                    assertFalse("The neck reopened after pinch-off at rail height $height", separated)
                    bridged = true
                }
            }
            assertTrue("No neck bridged a visible gap at rail height $height", bridged)
            assertTrue("The neck did not pinch off at rail height $height", separated)
        }
    }

    @Test fun velocityChangesSmoothlyThroughAReversalAndAddsAnOpeningRecoil() {
        val fusion = RailFusionGeometry()
        for (gap in listOf(-.4f, .16f, .245f, .27f)) {
            fusion.update(.85f, -.0001f, gap)
            val width = fusion.radiusXScale
            val stretch = fusion.upperStretch
            val smoothing = fusion.smoothing
            fusion.update(.85f, .0001f, gap)
            assertEquals(width, fusion.radiusXScale, .0001f)
            assertEquals(stretch, fusion.upperStretch, .0001f)
            assertEquals(smoothing, fusion.smoothing, 0f)
        }
        fusion.update(.9f, velocity = 0f, gap = .26f)
        val restingStretch = fusion.upperStretch
        fusion.update(.9f, velocity = 3f, gap = .26f)
        assertTrue(fusion.upperStretch < restingStretch)
    }

    @Test fun searchDeformationIsBoundedAcrossBothTravelDirections() {
        val fusion = RailFusionGeometry()
        for (height in listOf(48f, 192f)) {
            for (step in 0..100) {
                val progress = step / 100f
                for (velocity in listOf(-12f, 0f, 12f)) {
                    fusion.update(progress, velocity, railGap(progress, height))
                    assertTrue(fusion.radiusXScale in .85f..1.15f)
                    assertTrue(abs(fusion.upperStretch) <= .30f) // 15% of the search diameter.
                }
            }
        }
    }

    @Test fun bothEndpointsAndSeparatedSurfacesResetTheShape() {
        val fusion = RailFusionGeometry()
        for ((progress, gap) in listOf(0f to -2f, 1f to .33f, .97f to .33f)) {
            assertTrue(fusion.update(.65f, -2f, -.2f))
            assertTrue(fusion.smoothing > 0f)
            assertFalse(fusion.update(progress, 0f, gap))
            assertEquals(1f, fusion.radiusXScale, 0f)
            assertEquals(0f, fusion.upperStretch, 0f)
            assertEquals(0f, fusion.smoothing, 0f)
        }
    }

    private fun railGap(progress: Float, height: Float): Float {
        val frame = LiquidGeometry.frame(48f, height, 48f, 48f, 0f, height * .5f + 32f,
            LiquidGeometry.Offset(0f, 0f), 0f, progress, 1f, 24f, false)
        val bottom = frame.contour.bottom.roundToInt() + frame.y
        return (height + 8f - bottom) / 24f
    }
}
