package com.example.webedge

import android.app.Activity
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import eightbitlab.com.blurview.LabSampler
import org.robolectric.Robolectric
import android.graphics.RenderNode
import android.os.Bundle
import eightbitlab.com.blurview.LiveBlurCommands
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** V7 exercises the actual HWUI command builder in the existing native graphics fixture set. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveBlurCommandsTest {
    private fun source(w: Int = 64) = RenderNode("fixture").apply {
        setPosition(0, 0, w, 80)
        beginRecording().drawColor(Color.BLUE)
        endRecording()
    }

    private fun counts(block: () -> Unit): Bundle {
        val output = Bundle()
        RenderingCounters.start()
        try { block() } finally { RenderingCounters.finish(output) }
        return output
    }

    @Test fun attachedSamplerFallsBackAcrossTabAndPrivateBoundariesAndDropsItsNode() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val host = FrameLayout(activity.get())
        var producer = 1L
        val target = LabTarget(activity.get()) { producer }
        val sampler = LabSampler(activity.get())
        sampler.setupWith(target, 4f, false).setBlurRadius(2f)
        activity.get().setContentView(host)
        host.addView(target, 64, 80)
        host.addView(sampler, 64, 80)
        host.measure(View.MeasureSpec.makeMeasureSpec(64, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(80, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, 64, 80)
        val out = RenderNode("detached after test").apply { setPosition(0, 0, 64, 80) }
        fun draw(view: View) {
            val canvas = out.beginRecording()
            try { view.draw(canvas) } finally { out.endRecording() }
        }
        try {
            assertTrue(sampler in target.consumers)
            val result = counts {
                target.select(3)
                draw(target)
                draw(sampler)
                draw(sampler)
                producer = 2L
                draw(sampler)
                producer = -1L
                draw(target)
                draw(sampler)
                producer = 1L
                target.resetSession()
                draw(sampler)
                draw(target)
                draw(sampler)
                host.removeView(sampler)
            }
            assertTrue(target.consumers.isEmpty())
            assertEquals(1L, result.getLong("summit_v4_RECORD_HIT"))
            assertEquals(1L, result.getLong("summit_v4_EFFECT_HIT"))
            assertEquals(3L, result.getLong("summit_v4_FALLBACK_SOURCE"))
            assertEquals(3L, result.getLong("summit_v4_V6_ALIGNED_BLUR"))
            assertEquals(2L, result.getLong("summit_v4_NODE_NEW"))
            assertEquals(2L, result.getLong("summit_v4_NODE_RELEASE"))
        } finally {
            out.discardDisplayList()
            activity.pause().stop().destroy()
        }
    }

    @Test fun independentSwitchesAndRelease() {
        val input = source()
        for (mode in 1..3) {
            val result = counts {
                val owner = LiveBlurCommands()
                val first = owner.prepare(input, 64, 80, 5f, mode)
                assertTrue(first.hasDisplayList())
                input.beginRecording().drawColor(Color.GREEN)
                input.endRecording()
                assertSame(first, owner.prepare(input, 64, 80, 5f, mode))
                owner.release()
                assertFalse(first.hasDisplayList())
            }
            assertEquals((mode and 1).toLong(), result.getLong("summit_v4_RECORD_HIT"))
            assertEquals((mode shr 1).toLong(), result.getLong("summit_v4_EFFECT_HIT"))
            assertEquals(1L, result.getLong("summit_v4_NODE_RELEASE"))
        }
    }

    @Test fun sameFrameRadiusGeometryAndSourceChanges() {
        val input = source()
        val result = counts {
            val a = LiveBlurCommands()
            val b = LiveBlurCommands()
            val first = a.prepare(input, 64, 80, 5f, 3)
            assertNotSame(first, b.prepare(input, 64, 80, 5f, 3))
            a.prepare(input, 64, 80, Math.nextUp(5f), 3)
            a.prepare(source(), 64, 80, 5f, 3)
            val resized = source(65)
            a.prepare(resized, 65, 80, 5f, 3)
            first.discardDisplayList()
            a.prepare(resized, 65, 80, 5f, 3)
            a.release()
            b.release()
        }
        assertEquals(1L, result.getLong("summit_v4_RECORD_HIT"))
        assertEquals(5L, result.getLong("summit_v4_RECORD_MISS"))
        assertEquals(6L, result.getLong("summit_v4_EFFECT_MISS"))
        assertEquals(2L, result.getLong("summit_v4_NODE_RELEASE"))
    }
}
