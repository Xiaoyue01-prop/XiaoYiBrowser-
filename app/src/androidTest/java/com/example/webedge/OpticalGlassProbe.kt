package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import eightbitlab.com.blurview.BlurTarget
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** adb shell am instrument -w -e optical_glass 1 <test-package>/.SecurityInstrumentation */
internal class OpticalGlassProbe(private val test: Instrumentation) {
    private lateinit var activity: Activity
    private lateinit var root: FrameLayout
    private lateinit var shell: FrameLayout
    private lateinit var web: WebView
    private lateinit var glass: LiquidGlassBlurView
    private val origin = IntArray(2)

    fun run() {
        val result = Bundle()
        val status = try {
            activity = test.startActivitySync(Intent(test.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val loaded = CountDownLatch(1)
            test.runOnMainSync {
                root = FrameLayout(activity)
                val target = BlurTarget(activity)
                web = WebView(activity).apply {
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) = loaded.countDown()
                    }
                }
                target.addView(web)
                root.addView(target)
                shell = FrameLayout(activity).apply { pivotX = 0f; pivotY = 0f }
                glass = GlassSystem.createBlurView(activity, target, GlassSystem.Preset.MENU_CARD,
                    activity.resources.displayMetrics.density, false) as LiquidGlassBlurView
                glass.setMaterialTint(0xAAF2F2F2.toInt())
                shell.addView(glass)
                shell.addView(View(activity).apply { setBackgroundColor(Color.MAGENTA) },
                    FrameLayout.LayoutParams(8, 8, android.view.Gravity.CENTER))
                root.addView(shell, FrameLayout.LayoutParams(240, 120))
                activity.setContentView(root)
                web.loadDataWithBaseURL(null, """<meta name="viewport" content="width=device-width">
                  <style>*{margin:0}body{height:400vh;background:repeating-linear-gradient(28deg,
                  #f2e6af 0 15px,#182343 16px 24px,#62bed4 25px 39px,#ca6289 40px 49px)}
                  p{margin:32px;font:18px sans-serif}</style><p>Summit 0123456789</p>
                  <svg width="160" height="80"><circle cx="80" cy="40" r="38" fill="coral"/></svg>""",
                    "text/html", "utf-8", null)
            }
            check(loaded.await(60, TimeUnit.SECONDS)) { "WebView load timeout" }
            // Sample both stationary and moving states; verify content outside the glass.
            // PixelCopy samples committed frames, not every physical display refresh.
            val samples = (0..7).map { frame -> sampleState(frame, false) }
            for (frame in 0..7) {
                val rendered = sampleState(frame, true)
                check(rendered[11] == Color.MAGENTA) { "Foreground warped at state $frame" }
                if (OpticalRenderConfig.ENABLED) verifyPosition(frame, samples[frame], rendered)
            }
            repeat(24) { frame -> sampleState((frame / 4) % 8, true) }
            result.putString("stream", "PASS sampled WebView visibility and foreground; optical=${OpticalRenderConfig.ENABLED}")
            Activity.RESULT_OK
        } catch (error: Throwable) {
            result.putString("stream", "FAIL optical glass: " + error.message)
            Activity.RESULT_CANCELED
        } finally {
            if (::activity.isInitialized) test.runOnMainSync { activity.finish() }
        }
        test.finish(status, result)
    }

    private fun capture(change: () -> Unit): Bitmap {
        val drawn = CountDownLatch(1)
        test.runOnMainSync {
            change()
            root.viewTreeObserver.registerFrameCommitCallback { drawn.countDown() }
            root.invalidate()
        }
        check(drawn.await(30, TimeUnit.SECONDS)) { "Frame commit timeout" }
        val decor = activity.window.decorView
        val pixels = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        val copied = CountDownLatch(1)
        var outcome = PixelCopy.ERROR_UNKNOWN
        PixelCopy.request(activity.window, pixels, { outcome = it; copied.countDown() },
            Handler(Looper.getMainLooper()))
        check(copied.await(30, TimeUnit.SECONDS) && outcome == PixelCopy.SUCCESS) { "PixelCopy $outcome" }
        return pixels
    }

    private fun sampleState(frame: Int, visible: Boolean): IntArray {
        val webFrame = CountDownLatch(1)
        test.runOnMainSync {
            shell.visibility = if (visible) View.VISIBLE else View.INVISIBLE
            shell.translationX = 12f + frame * 9f
            shell.translationY = 60f + frame * 5f
            shell.scaleX = 0.75f + frame * 0.05f
            shell.scaleY = 1.1f - frame * 0.04f
            shell.layoutParams = FrameLayout.LayoutParams(240 + frame * 4, 120)
            web.scrollTo(0, frame * 19)
            web.postVisualStateCallback(frame.toLong(), object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) = webFrame.countDown()
            })
        }
        check(webFrame.await(40, TimeUnit.SECONDS)) { "WebView compositor timeout" }
        val bitmap = capture { shell.getLocationInWindow(origin) }
        try {
            // The shell occupies the upper portion of the test window. Probe the striped
            // web page below it, where no glass or foreground should cover the content.
            val webOrigin = IntArray(2)
            var webWidth = 0
            var webHeight = 0
            test.runOnMainSync {
                web.getLocationInWindow(webOrigin)
                webWidth = web.width
                webHeight = web.height
            }
            check(webWidth > 0 && webHeight > 0) { "WebView not laid out" }
            val pageColors = HashSet<Int>()
            for (row in 5..8) for (col in 1..9) {
                val x = (webOrigin[0] + webWidth * col / 10).coerceIn(0, bitmap.width - 1)
                val y = (webOrigin[1] + webHeight * row / 10).coerceIn(0, bitmap.height - 1)
                pageColors.add(bitmap.getPixel(x, y) and 0x00f0f0f0)
            }
            check(pageColors.size >= 3) { "WebView content missing/flat outside glass at state $frame" }
            val cx = origin[0] + (shell.width * shell.scaleX / 2).toInt()
            val cy = origin[1] + (shell.height * shell.scaleY / 2).toInt()
            return IntArray(23) { i -> bitmap.getPixel(cx + (i - 11) * 4, cy) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun verifyPosition(frame: Int, reference: IntArray, rendered: IntArray) {
        check(rendered[11] == Color.MAGENTA) { "Foreground warped at state $frame" }
        var matched = 0
        for (i in rendered.indices) {
            if (abs(i - 11) < 2) continue
            val error = listOf(0, 8, 16).maxOf { shift ->
                val channel = (reference[i] ushr shift) and 255
                val expected = (channel * 199 + 242 * 56) / 255
                abs(expected - ((rendered[i] ushr shift) and 255))
            }
            if (error <= 12) matched++
        }
        check(reference.toSet().size >= 2 && matched >= 15) {
            "Backdrop misaligned at state $frame ($matched samples)"
        }
    }
}
