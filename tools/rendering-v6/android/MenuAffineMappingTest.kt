package com.example.webedge

import android.graphics.Matrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuAffineMappingTest {
    @Test
    fun readsLateGeometryAndKeepsBothInversionsBitExact() {
        val map = MenuAffineMapping()
        val glass = Matrix().apply { setRotate(17f, 45f, 80f) }
        val target = Matrix().apply {
            setScale(.97f, 1.11f)
            postTranslate(5f, -9f)
        }
        for (step in 1..4) {
            glass.postSkew(step * .002f, -step * .003f)
            val oldWindowToTarget = Matrix()
            val oldForward = Matrix()
            val oldInverse = Matrix()
            assertTrue(target.invert(oldWindowToTarget))
            oldForward.setConcat(oldWindowToTarget, glass)
            assertTrue(oldForward.invert(oldInverse))
            assertTrue(map.resolve(glass, target))
            assertFalse(map.reused)
            assertBits(oldForward, map.forward)
            assertBits(oldInverse, map.inverse)
            assertTrue(map.resolve(glass, target))
            assertTrue(map.reused)
        }
        target.postTranslate(0f, 1f)
        assertTrue(map.resolve(glass, target))
        assertFalse(map.reused)
    }

    @Test
    fun singularInputsAndResetInvalidateTheLastResult() {
        val map = MenuAffineMapping()
        val glass = Matrix()
        val target = Matrix()
        assertTrue(map.resolve(glass, target))
        target.setScale(0f, 1f)
        assertFalse(map.resolve(glass, target))
        target.reset()
        glass.setScale(1f, 0f)
        assertFalse(map.resolve(glass, target))
        glass.reset()
        assertTrue(map.resolve(glass, target))
        assertFalse(map.reused)
        map.reset()
        assertTrue(map.resolve(glass, target))
        assertFalse(map.reused)
    }

    private fun assertBits(expected: Matrix, actual: Matrix) {
        val before = FloatArray(9).also(expected::getValues)
        val after = FloatArray(9).also(actual::getValues)
        for (index in before.indices) assertEquals(before[index].toRawBits(), after[index].toRawBits())
    }
}
