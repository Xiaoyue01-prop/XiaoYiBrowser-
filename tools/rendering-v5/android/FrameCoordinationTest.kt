package com.example.webedge

import android.app.Activity
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.dynamicanimation.animation.DynamicAnimation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class FrameCoordinationTest {
    private lateinit var activity: ActivityController<Activity>
    private lateinit var root: FrameLayout

    private class RateView(context: Activity) : View(context) {
        val requests = ArrayList<Float>()

        override fun setRequestedFrameRate(frameRate: Float) {
            requests.add(frameRate)
            super.setRequestedFrameRate(frameRate)
        }
    }

    @Before
    fun setUp() {
        ShadowChoreographer.setPaused(true)
        activity = Robolectric.buildActivity(Activity::class.java).setup()
        root = FrameLayout(activity.get())
        activity.get().setContentView(root)
        advance(32)
    }

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
        advance(400)
    }

    private fun view() = RateView(activity.get()).also { root.addView(it, 30, 30) }

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun readCounters(): Bundle = Bundle().also { RenderingCounters.finish(it) }

    @Test
    fun independentLeasesAndDuplicateRelease() {
        val view = view()
        val first = Any()
        val second = Any()
        AnimationSystem.boostFrameRate(view, first)
        AnimationSystem.boostFrameRate(view, first)
        AnimationSystem.boostFrameRate(view, second)
        AnimationSystem.releaseFrameRate(view, first)
        AnimationSystem.releaseFrameRate(view, first)
        assertEquals(listOf(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH), view.requests)
        root.removeView(view)
        AnimationSystem.releaseFrameRate(view, second)
        assertEquals(listOf(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH, View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT), view.requests)
    }

    @Test
    fun overlappingBlurHoldsDispatchOncePerFrameAndDetachOnlyStopsItsOwner() {
        val shared = view()
        val firstSampler = view()
        val secondSampler = view()
        val first = GlassSystem.BlurSync(shared, firstSampler)
        val second = GlassSystem.BlurSync(shared, secondSampler)
        first.hold(200)
        first.hold(240)
        second.hold(240)
        RenderingCounters.start()
        advance(64)
        val sample = readCounters()
        val frames = sample.getLong("summit_v4_BLUR_CALLBACK")
        assertTrue(frames > 0)
        assertEquals(frames * 2, sample.getLong("summit_v4_BLUR_OWNER_FRAME"))
        assertEquals(frames * 3, sample.getLong("summit_v4_BLUR_INVALIDATE"))

        root.removeView(firstSampler)
        assertEquals(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH, shared.requests.last(), 0f)
        assertEquals(View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT, firstSampler.requests.last(), 0f)
        RenderingCounters.start()
        advance(32)
        val remaining = readCounters()
        val remainingFrames = remaining.getLong("summit_v4_BLUR_CALLBACK")
        assertTrue(remainingFrames > 0)
        assertEquals(remainingFrames, remaining.getLong("summit_v4_BLUR_OWNER_FRAME"))
        assertEquals(remainingFrames * 2, remaining.getLong("summit_v4_BLUR_INVALIDATE"))

        second.cancel()
        second.cancel()
        assertEquals(View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT, shared.requests.last(), 0f)
        RenderingCounters.start()
        advance(400)
        assertEquals(0L, readCounters().getLong("summit_v4_BLUR_CALLBACK"))
    }

    @Test
    fun latestDeadlineWinsAndAnExpiredOwnerCanStartAgain() {
        val target = view()
        val blur = GlassSystem.BlurSync(target, target)
        blur.hold(80)
        blur.hold(16)
        advance(48)
        assertEquals(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH, target.requests.last(), 0f)
        advance(80)
        assertEquals(View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT, target.requests.last(), 0f)
        blur.hold(64)
        assertEquals(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH, target.requests.last(), 0f)
        root.removeView(target)
        assertEquals(View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT, target.requests.last(), 0f)
    }

    @Test
    fun springReplacementAndCancellationLeaveOtherVotesIntact() {
        val target = view()
        val external = Any()
        AnimationSystem.boostFrameRate(target, external)
        AnimationSystem.spring(target, DynamicAnimation.TRANSLATION_X, 24f)
        AnimationSystem.spring(target, DynamicAnimation.TRANSLATION_X, -17f)
        AnimationSystem.cancel(target)
        assertEquals(listOf(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH), target.requests)
        AnimationSystem.releaseFrameRate(target, external)
        assertEquals(View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT, target.requests.last(), 0f)
    }

    @Test
    fun nativeSpinKeepsPhaseLoopAndCancellation() {
        val target = view()
        val before = android.animation.ObjectAnimator.ofFloat(target, View.ROTATION, -15f, 345f).apply {
            duration = 800
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
        }
        val after = AnimationSystem.rotationLoop(target, -15f, 800)
        assertFalse(after.isStarted)
        assertEquals(before.repeatMode, after.repeatMode)
        assertEquals(before.repeatCount, after.repeatCount)
        for (time in longArrayOf(0, 137, 799, 800, 920, 1580)) {
            before.currentPlayTime = time
            val rotation = target.rotation.toRawBits()
            after.currentPlayTime = time
            assertEquals(rotation, target.rotation.toRawBits())
        }
        after.start()
        after.cancel()
        assertFalse(after.isStarted)
    }
}
