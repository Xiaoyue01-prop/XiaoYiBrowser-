package com.example.webedge

import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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
    fun supersedeAndFreezeReleaseOneShotWithoutDiscardingFrozenImage() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val root = FrameLayout(activity.get())
        activity.get().setContentView(root)
        val web = WebView(activity.get())
        val image = ImageView(activity.get())
        root.addView(web, 64, 64)
        root.addView(image, 64, 64)
        shadowOf(Looper.getMainLooper()).idle()
        val tabs = TabManager()
        tabs.addNew("https://example.test/").webView = web
        val backdrop = TabBackdrop(tabs, image)

        RenderingCounters.start()
        val thumb = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        backdrop.refresh(thumb)
        val frozen = image.drawable
        backdrop.refresh()
        backdrop.refresh()
        backdrop.freeze()
        web.viewTreeObserver.dispatchOnPreDraw()
        val sample = Bundle().also(RenderingCounters::finish)
        assertEquals(2L, sample.getLong("summit_v4_TAB_BACKDROP_PREDRAW_CANCEL"))
        assertEquals(1L, sample.getLong("summit_v4_TAB_BACKDROP_PUBLISHED"))
        assertSame(frozen, image.drawable)
        activity.pause().stop().destroy()
    }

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
