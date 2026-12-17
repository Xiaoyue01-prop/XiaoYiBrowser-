package com.example.webedge

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE, shadows = [DelayedPillPixelCopy::class])
class MenuTabsPillSamplingTest {
    @Test fun dropsAnOldWindowSampleAndConfirmsTwoExposedDestinationSamples() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val main = shadowOf(Looper.getMainLooper())
        main.idleFor(Duration.ofMillis(32))
        // Drive the draw notifications explicitly while using the real window and sampler.
        fun visibleView() = object : View(activity) {
            override fun isShown() = true
            override fun hasWindowFocus() = true
            override fun getWindowVisibility() = VISIBLE
        }
        val first = visibleView().apply { layout(0, 0, 180, 240) }
        val second = visibleView().apply { layout(0, 0, 180, 240) }
        val pill = visibleView().apply { layout(12, 130, 160, 170) }
        var active: View = first
        var covered = false
        val confirmed = mutableListOf<Boolean>()
        val states = mutableListOf<String>()
        val requests = DelayedPillPixelCopy.requests
        val sampler = PillBackdropSampler(
            activity.window, pill, pill, { active.takeUnless { covered } },
            pillIsAbsorbed = { false }, menuCard = { null },
            onBackdropTrace = { states.add(it) }, onToneChanged = { confirmed.add(it) }
        )
        try {
            sampler.onDraw()
            main.idle()
            assertEquals(states.toString(), 1, requests.size)
            covered = true
            active = second
            sampler.reset()
            requests.removeFirst()(Color.WHITE)
            assertEquals("sample_old_generation", states.last())
            sampler.onDraw()
            main.idle()
            assertTrue(requests.isEmpty())
            assertEquals("page_ineligible", states.last())

            covered = false
            sampler.onDraw()
            main.idleFor(Duration.ofMillis(140))
            requests.removeFirst()(Color.BLACK)
            assertTrue(confirmed.isEmpty())
            main.idleFor(Duration.ofMillis(140))
            requests.removeFirst()(Color.BLACK)
            assertEquals(listOf(true), confirmed)

            sampler.onDraw()
            main.idleFor(Duration.ofMillis(140))
            requests.removeFirst()(Color.WHITE)
            main.idleFor(Duration.ofMillis(140))
            requests.removeFirst()(Color.WHITE)
            assertEquals(listOf(true, false), confirmed)
        } finally {
            sampler.destroy()
            while (requests.isNotEmpty()) requests.removeFirst()(Color.WHITE)
            controller.pause().stop().destroy()
        }
    }
}

@Implements(PixelCopy::class)
class DelayedPillPixelCopy {
    companion object {
        class Request(val rect: Rect, private val complete: (Int, Int) -> Unit) {
            operator fun invoke(color: Int, status: Int = PixelCopy.SUCCESS) = complete(color, status)
        }
        val requests = ArrayDeque<Request>()

        @Implementation
        @JvmStatic
        @Suppress("UNUSED_PARAMETER")
        fun request(window: Window, rect: Rect?, bitmap: Bitmap, listener: PixelCopy.OnPixelCopyFinishedListener, handler: Handler) {
            requests.addLast(Request(Rect(requireNotNull(rect))) { color, status ->
                bitmap.eraseColor(color)
                listener.onPixelCopyFinished(status)
            })
        }
    }
}
