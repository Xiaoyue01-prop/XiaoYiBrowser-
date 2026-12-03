package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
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
            activity = test.startActivitySync(Intent().setClassName(test.targetContext, "android.app.Activity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val loaded = CountDownLatch(1)
            test.runOnMainSync {
                root = FrameLayout(activity)
                val target = BlurTarget(activity)
                target.addView(object : View(activity) {
                    private val paint = Paint()
                    override fun onDraw(canvas: Canvas) {
                        canvas.drawColor(Color.WHITE)
                        paint.color = Color.BLACK
                        paint.strokeWidth = 8f
                        for (x in -height..width step 20) {
                            canvas.drawLine(x.toFloat(), 0f, (x + height).toFloat(), height.toFloat(), paint)
                        }
                    }
                })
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
            }
            capture { }.recycle()
            capture { shell.getLocationInWindow(origin) }.recycle()
            if (OpticalRenderConfig.ENABLED) {
                verifyRenderedEffect()
                verifyClarity()
                verifyFallback()
                test.sendStatus(0, Bundle().apply { putString("stream", "PASS Android local shader pixels, foreground, V2.1/V3 core comparison and managed fallback\n") })
            }
            test.runOnMainSync {
                val target = root.getChildAt(0) as BlurTarget
                target.removeAllViews()
                web = WebView(activity).apply {
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) = loaded.countDown()
                    }
                }
                target.addView(web)
                web.loadDataWithBaseURL(null, """<meta name="viewport" content="width=device-width">
                  <style>*{margin:0}body{height:400vh;background:repeating-linear-gradient(28deg,
                  #f2e6af 0 15px,#182343 16px 24px,#62bed4 25px 39px,#ca6289 40px 49px)}
                  p{margin:32px;font:18px sans-serif}</style><p>Summit 0123456789</p><div style="height:48px;background:repeating-conic-gradient(#222 0 25%,white 0 50%) 0 0/16px 16px"></div>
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

    /** Remove only the local effect. Managed blur, tint, geometry and page stay identical. */
    private fun verifyRenderedEffect() {
        val optical = capture { }
        val plain = capture { glass.setRenderEffect(null) }
        try {
            val cx = origin[0] + (shell.width * shell.scaleX / 2).toInt()
            val top = origin[1]
            val cy = top + (shell.height * shell.scaleY / 2).toInt()
            fun delta(x: Int, y: Int): Int {
                val a = optical.getPixel(x, y)
                val b = plain.getPixel(x, y)
                return listOf(0, 8, 16).maxOf { abs(((a ushr it) and 255) - ((b ushr it) and 255)) }
            }
            var changed = 0
            var darker = 0
            for (y in top + 3..top + 15) for (x in cx - 36..cx + 36) {
                if (delta(x, y) > 8) changed++
                if (Color.red(plain.getPixel(x, y)) - Color.red(optical.getPixel(x, y)) > 15) darker++
            }
            check(changed >= 30 && darker >= 3) { "No rendered edge displacement: $changed / $darker" }
            check((-12..12).count { delta(cx + it, cy) <= 3 } >= 22) { "Core or foreground changed" }
        } finally {
            optical.recycle()
            plain.recycle()
            test.runOnMainSync {
                // Exercise the normal detach/attach fallback and reinstall path.
                val params = glass.layoutParams
                shell.removeView(glass)
                shell.addView(glass, 0, params)
            }
        }
    }

    /** Same view, shader and input pixels. Only blur and tint vary between captures. */
    private fun verifyClarity() {
        val density = activity.resources.displayMetrics.density
        val current = capture { }
        val baseline = capture {
            glass.setBlurRadius(2f * density)
            glass.setOverlayColor(0x38F2F2F2)
            glass.invalidate()
        }
        try {
            fun contrast(bitmap: Bitmap): Int {
                val values = (25..85).map { dx ->
                    Color.red(bitmap.getPixel(origin[0] + dx, origin[1] + shell.height / 2))
                }
                return values.max() - values.min()
            }
            val before = contrast(baseline)
            val after = contrast(current)
            check(after > before + 5) { "Core contrast V2.1=$before V3=$after" }
        } finally {
            current.recycle()
            baseline.recycle()
            test.runOnMainSync {
                val params = glass.layoutParams
                shell.removeView(glass)
                shell.addView(glass, 0, params)
            }
        }
    }

    /** Inject the shader-failure latch, then exercise the normal resize/demotion path. */
    private fun verifyFallback() {
        val failed = LiquidGlassBlurView::class.java.getDeclaredField("opticalFailed").apply {
            isAccessible = true
        }
        val fallback = capture {
            failed.setBoolean(glass, true)
            shell.layoutParams = FrameLayout.LayoutParams(242, 120)
        }
        val reference = capture {
            glass.setRenderEffect(null)
            glass.setBlurRadius(2f * activity.resources.displayMetrics.density)
            glass.setOverlayColor(0xAAF2F2F2.toInt())
            glass.invalidate()
        }
        try {
            for (y in 3..70 step 4) for (x in 70..169 step 3) {
                val a = fallback.getPixel(origin[0] + x, origin[1] + y)
                val b = reference.getPixel(origin[0] + x, origin[1] + y)
                check(abs(Color.red(a) - Color.red(b)) <= 2) { "Fallback differs from managed reference" }
            }
        } finally {
            fallback.recycle()
            reference.recycle()
            test.runOnMainSync {
                failed.setBoolean(glass, false)
                shell.layoutParams = FrameLayout.LayoutParams(240, 120)
            }
        }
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
                val expected = (channel * 207 + 242 * 48) / 255
                abs(expected - ((rendered[i] ushr shift) and 255))
            }
            if (error <= 12) matched++
        }
        check(reference.toSet().size >= 2 && matched >= 15) {
            "Backdrop misaligned at state $frame ($matched samples)"
        }
    }
}
