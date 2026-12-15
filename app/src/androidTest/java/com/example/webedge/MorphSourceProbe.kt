package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Regression for the source visibility lease used by submenu retargeting. */
internal class MorphSourceProbe(private val instrumentation: Instrumentation) {
    fun run() {
        val report = Bundle()
        var activity: Activity? = null
        val result = try {
            val screen = instrumentation.startActivitySync(
                Intent().setClassName(instrumentation.targetContext, "android.app.Activity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            activity = screen
            val laidOut = CountDownLatch(1)
            lateinit var root: FrameLayout
            lateinit var origin: View
            lateinit var submenuOrigin: View
            lateinit var destination: View
            instrumentation.runOnMainSync {
                root = FrameLayout(screen)
                origin = View(screen).apply { alpha = .83f }
                submenuOrigin = View(screen).apply { alpha = .67f }
                destination = FrameLayout(screen)
                root.addView(origin, FrameLayout.LayoutParams(64, 64))
                root.addView(submenuOrigin, FrameLayout.LayoutParams(64, 64).apply { topMargin = 84 })
                root.addView(destination, FrameLayout.LayoutParams(220, 180).apply { leftMargin = 90 })
                destination.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> laidOut.countDown() }
                screen.setContentView(root)
            }
            check(laidOut.await(10, TimeUnit.SECONDS))
            var checkResult: Result<Unit>? = null
            instrumentation.runOnMainSync {
                checkResult = runCatching {
                    check(LiquidMotionEngine.open(destination, origin))
                    check(LiquidMotionEngine.retargetSource(destination, submenuOrigin, hideNewSource = true))
                    check(origin.alpha == .83f)
                    check(LiquidMotionEngine.isSourceHiddenBy(destination, submenuOrigin))
                    check(submenuOrigin.alpha == 0f)
                    LiquidMotionEngine.cancel(destination)
                    check(!LiquidMotionEngine.isSourceHiddenBy(destination, submenuOrigin))
                    check(submenuOrigin.alpha == .67f)

                    check(LiquidMotionEngine.open(destination, origin))
                    check(LiquidMotionEngine.retargetSource(destination, submenuOrigin, hideNewSource = true))
                    root.removeView(submenuOrigin)
                    LiquidMotionEngine.cancel(destination)
                    check(submenuOrigin.alpha == .67f)
                    check(origin.alpha == .83f && destination.alpha == 1f)
                }
            }
            checkNotNull(checkResult).getOrThrow()
            report.putString("stream", "PASS morph source retarget, cancellation, reopen and detach")
            Activity.RESULT_OK
        } catch (error: Throwable) {
            report.putString("stream", "FAIL morph source visibility (${error.javaClass.simpleName}: ${error.message})")
            Activity.RESULT_CANCELED
        } finally {
            activity?.let { screen -> instrumentation.runOnMainSync { screen.finish() } }
        }
        instrumentation.finish(result, report)
    }
}
