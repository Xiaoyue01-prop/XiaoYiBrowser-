package com.example.webedge

import android.app.Activity
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class BackdropLifetimeTest {
    @Test
    fun cancelAndReacquireBeforeAnOwnersTurnWaitsForTheNextFrame() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val root = FrameLayout(activity.get())
        activity.get().setContentView(root)
        val trigger = object : View(activity.get()) {
            var restart: (() -> Unit)? = null
            override fun invalidate() {
                super.invalidate()
                val once = restart
                restart = null
                once?.invoke()
            }
        }
        val other = View(activity.get())
        root.addView(trigger, 30, 30)
        root.addView(other, 30, 30)
        val main = shadowOf(Looper.getMainLooper())
        main.idleFor(Duration.ofMillis(32))
        val first = GlassSystem.BlurSync(trigger)
        val second = GlassSystem.BlurSync(other)
        first.hold(400)
        second.hold(400)
        trigger.restart = {
            second.cancel()
            second.hold(400)
        }
        fun owners(): Long {
            RenderingCounters.start()
            main.idleFor(Duration.ofMillis(16))
            return Bundle().also(RenderingCounters::finish).getLong("summit_v4_BLUR_OWNER_FRAME")
        }
        assertEquals(1L, owners())
        assertEquals(2L, owners())
        first.cancel()
        second.cancel()
        activity.pause().stop().destroy()
    }
}
