package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.*

class ElasticPullPhysicsTest {
    private val rubber = .18f
    private val slop = 8f
    private val stiffness = (2.0 * PI / .32).pow(2).toFloat()
    private val damping = .58

    private fun offset(distance: Float, limit: Float): Float {
        val pull = (distance - slop).coerceAtLeast(0f) * rubber
        return limit * pull / (limit + pull)
    }

    private fun velocity(vx: Float, vy: Float, limit: Float = 12f) =
        ElasticPullPhysics.releaseVelocity(40f, 0f, slop, rubber, limit,
            offset(40f, limit), 0f, vx, vy, stiffness)

    @Test fun restingAndBelowSlopHaveNoMomentum() {
        assertEquals(ElasticPullPhysics.Vector(0f, 0f), velocity(0f, 0f))
        assertEquals(ElasticPullPhysics.Vector(0f, 0f),
            ElasticPullPhysics.releaseVelocity(4f, 2f, slop, rubber, 12f,
                0f, 0f, 400f, 800f, stiffness))
        assertEquals(ElasticPullPhysics.Vector(0f, 0f), velocity(Float.NaN, 100f))
    }

    @Test fun slowFastReverseAndTangentialRelease() {
        val slow = velocity(100f, 0f)
        val fast = velocity(800f, 0f)
        assertTrue(slow.x > 0f && fast.x > slow.x)
        assertEquals(-fast.x, velocity(-800f, 0f).x, .001f)
        assertEquals(0f, velocity(0f, 800f).x, .001f)
        assertTrue(velocity(0f, 800f).y > 0f)
    }

    @Test fun rubberDerivativeMatchesFiniteDifference() {
        val expected = (offset(40.01f, 12f) - offset(39.99f, 12f)) / .02f
        assertEquals(expected, velocity(1f, 0f).x, .0002f)
        assertEquals(offset(40f, 12f) / 40f, velocity(0f, 1f).y, .00001f)
    }

    @Test fun rotationSymmetricInEightDirections() {
        val ref = velocity(420f, 180f)
        for (angle in 0 until 360 step 45) {
            val a = Math.toRadians(angle.toDouble())
            val c = cos(a).toFloat(); val s = sin(a).toFloat()
            val o = offset(40f, 12f)
            val rotated = ElasticPullPhysics.releaseVelocity(40f*c, 40f*s, slop, rubber, 12f,
                o*c, o*s, 420f*c-180f*s, 420f*s+180f*c, stiffness)
            assertEquals(ref.x*c-ref.y*s, rotated.x, .001f)
            assertEquals(ref.x*s+ref.y*c, rotated.y, .001f)
        }
    }

    // Exact underdamped spring solution for the unchanged 320 ms / .58 preset.
    private fun position(t: Double, x: Double, v: Double): Double {
        val w = sqrt(stiffness.toDouble())
        val wd = w * sqrt(1-damping*damping)
        return exp(-damping*w*t) * (x*cos(wd*t) + (v+damping*w*x)/wd*sin(wd*t))
    }

    @Test fun fastAndInterruptedGesturesNeverEscapeOldCaptureEnvelope() {
        for (density in listOf(1f, 2f, 3.5f)) for (dp in listOf(7f, 12f)) {
            val limit = dp*density
            for (fraction in listOf(0f, .25f, .75f, .99f, 1f)) {
                val ox = limit*fraction*.6f; val oy = limit*fraction*.8f
                for (angle in 0 until 360 step 15) {
                    val a = Math.toRadians(angle.toDouble())
                    val v = ElasticPullPhysics.releaseVelocity(40f*density, 30f*density, slop*density,
                        rubber, limit, ox, oy, 25000f*cos(a).toFloat(), 25000f*sin(a).toFloat(), stiffness)
                    val energy = (v.x*v.x+v.y*v.y)/stiffness + ox*ox+oy*oy
                    assertTrue(energy <= limit*limit+.001f)
                    for (ms in 0..700 step 4) {
                        val x = position(ms/1000.0, ox.toDouble(), v.x.toDouble())
                        val y = position(ms/1000.0, oy.toDouble(), v.y.toDouble())
                        assertTrue(hypot(x,y) <= limit+.0001)
                    }
                }
            }
        }
    }
}
