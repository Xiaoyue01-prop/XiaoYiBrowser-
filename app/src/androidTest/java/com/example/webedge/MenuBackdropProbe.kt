package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.widget.FrameLayout
import eightbitlab.com.blurview.BlurTarget
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Hardware pixel regression for the MenuCardLayout animation matrix. */
internal class MenuBackdropProbe(private val test: Instrumentation) {
    private lateinit var activity: Activity
    private lateinit var root: FrameLayout
    private lateinit var card: FrameLayout

    fun run(controls: Boolean = false, layered: Boolean = false, compareLive: Boolean = false) {
        var synthetic: LabTarget? = null
        var alternate = false
        val report = Bundle()
        val result = try {
            activity = test.startActivitySync(Intent().setClassName(test.targetContext, "android.app.Activity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            test.runOnMainSync {
                root = FrameLayout(activity)
                val target = if (compareLive) LabTarget(activity) { 1L }.also { synthetic = it }
                    else BlurTarget(activity)
                val pattern = makePattern()
                target.addView(object : View(activity) {
                    private val paint = Paint().apply {
                        shader = android.graphics.BitmapShader(pattern,
                            android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
                    }
                    override fun onDraw(canvas: Canvas) {
                        canvas.drawPaint(paint)
                        if (alternate) canvas.drawColor(0x9900ffff.toInt())
                    }
                }, FrameLayout.LayoutParams(-1, -1))
                root.addView(target, FrameLayout.LayoutParams(-1, -1))
                val layer = FrameLayout(activity)
                root.addView(layer, FrameLayout.LayoutParams(-1, -1))
                val density = activity.resources.displayMetrics.density
                card = (if (controls) FrameLayout(activity) else MenuCardLayout(activity)).apply {
                    background = GlassSystem.create(GlassSystem.Preset.MENU_CARD, density, false)
                    clipToOutline = true
                }
                if (controls) {
                    val host = FrameLayout(activity)
                    val glass = GlassSystem.createBlurView(activity, target, GlassSystem.Preset.MENU_CARD,
                        density, false, rim = false, layeredBackdrop = layered, liveAffine = true)
                    check(glass is AddressGlassView)
                    if (layered) glass.configureLocalBackdropBlur(8f, .85f, 1f)
                    host.addView(glass, FrameLayout.LayoutParams(-1, -1))
                    // Exercise a transformed ancestor, not just the glass's direct parent.
                    card.addView(host, FrameLayout.LayoutParams(-1, -1))
                } else {
                    val glass = GlassSystem.createMenuBackdrop(activity, target, density) { null }
                    val menu = card as MenuCardLayout
                    menu.anchoredBackdrop = glass as? MenuGlassBackdropView
                    check(menu.anchoredBackdrop != null) { "Select Live Affine before running this probe" }
                    menu.addView(glass, FrameLayout.LayoutParams(-1, -1))
                }
                card.addView(View(activity), FrameLayout.LayoutParams(WIDTH, HEIGHT))
                layer.addView(card, FrameLayout.LayoutParams(WIDTH, HEIGHT).apply {
                    leftMargin = 34
                    topMargin = 72
                })
                activity.setContentView(root)
            }
            val location = IntArray(2)
            val raw = capture {
                card.getLocationInWindow(location)
                card.visibility = View.INVISIBLE
            }
            val base = capture { card.visibility = View.VISIBLE }
            try {
                val reference = stripeContrast(raw, location)
                check(reference > 140) { "Missing reference stripes, contrast=$reference" }
                verifyBlur(base, location, reference)
                var states = 0
                for (direction in 0 until 8) {
                    val angle = Math.PI * direction / 4
                    val limit = ElasticPull.MENU_LIMIT_DP * activity.resources.displayMetrics.density
                    for (fraction in floatArrayOf(.5f, 1f, -.1068f, 0f)) {
                        val x = cos(angle).toFloat() * limit * fraction
                        val y = sin(angle).toFloat() * limit * fraction
                        val frame = capture {
                            val matrix = if (fraction == 0f) null else Matrix().apply {
                                setSkew(x / HEIGHT, y / WIDTH, WIDTH / 2f, HEIGHT / 2f)
                                postScale(1 + abs(x) * .35f / WIDTH, 1 + abs(y) * .35f / HEIGHT,
                                    WIDTH / 2f, HEIGHT / 2f)
                                postTranslate(.75f * x, .75f * y)
                            }
                            if (controls) LiveAffineCoordinates.publish(card, matrix)
                            card.animationMatrix = matrix
                        }
                        try {
                            verifyBlur(frame, location, reference)
                            verifyRegisteredPixels(base, frame, location)
                            states++
                        } finally {
                            frame.recycle()
                        }
                    }
                }
                synthetic?.let { target ->
                    compareCommands(target, location, report) { alternate = it }
                }
                report.putString("stream", "PASS ${if (controls) "Control" else "Menu"} affine registration, $states rendered states")
            } finally {
                raw.recycle()
                base.recycle()
            }
            Activity.RESULT_OK
        } catch (error: Throwable) {
            report.putString("stream", "FAIL Menu affine registration: ${error.message}")
            Activity.RESULT_CANCELED
        } finally {
            if (::activity.isInitialized) test.runOnMainSync {
                if (controls && ::card.isInitialized) LiveAffineCoordinates.publish(card, null)
                activity.finish()
            }
        }
        test.finish(result, report)
    }

    // Only the private, synthetic Activity created above is sampled. No image is exported.
    private fun compareCommands(target: LabTarget, at: IntArray, report: Bundle, switch: (Boolean) -> Unit) {
        val rect = android.graphics.Rect(at[0], at[1], at[0] + WIDTH, at[1] + HEIGHT)
        fun pixels(mode: Int, changed: Boolean): IntArray {
            val image = capture {
                if (mode != target.mode) target.select(mode)
                switch(changed)
                target.getChildAt(0).invalidate()
                target.invalidate()
                target.consumers.forEach { it.invalidate() }
            }
            return try {
                IntArray(WIDTH * HEIGHT).also {
                    image.getPixels(it, 0, WIDTH, rect.left, rect.top, WIDTH, HEIGHT)
                }
            } finally { image.recycle() }
        }
        val before = pixels(0, false)
        val after = pixels(0, true)
        check(before.indices.count { before[it] != after[it] } > before.size / 2) { "Static source fixture" }
        fun compare(mode: Int, actual: IntArray, expected: IntArray) {
            var worst = 0
            for (i in expected.indices) {
                val a = actual[i]
                val b = expected[i]
                worst = maxOf(worst, abs(Color.red(a) - Color.red(b)),
                    abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)))
            }
            check(worst <= 2) { "mode=$mode max RGB delta=$worst" }
        }
        for (mode in 1..3) {
            val counts = Bundle()
            test.runOnMainSync { RenderingCounters.start() }
            try {
                compare(mode, pixels(mode, false), before)
                compare(mode, pixels(mode, true), after)
                compare(mode, pixels(mode, false), before)
            } finally {
                test.runOnMainSync { RenderingCounters.finish(counts) }
            }
            val recordHits = counts.getLong("summit_v4_RECORD_HIT")
            val effectHits = counts.getLong("summit_v4_EFFECT_HIT")
            report.putLong("mode_${mode}_record_hits", recordHits)
            report.putLong("mode_${mode}_effect_hits", effectHits)
            check((recordHits > 0) == (mode and 1 != 0) && (effectHits > 0) == (mode and 2 != 0)) {
                "mode=$mode unexpected hits record=$recordHits effect=$effectHits"
            }
            check(counts.getLong("summit_v4_V6_ALIGNED_BLUR") == 0L) { "mode=$mode fallback" }
        }
        compare(0, pixels(0, true), after)
        report.putString("v7_pixels", "PASS")
    }

    private fun makePattern(): Bitmap =
        Bitmap.createBitmap(103, 127, Bitmap.Config.ARGB_8888).apply {
            val pixels = IntArray(width * height) { index ->
                val x = index % width
                val y = index / width
                Color.rgb(30 + 2 * x, 15 + y * 17 / 10, if (x % 8 < 4) 10 else 245)
            }
            setPixels(pixels, 0, width, 0, 0, width, height)
        }

    private fun capture(change: () -> Unit): Bitmap {
        val committed = CountDownLatch(1)
        test.runOnMainSync {
            change()
            root.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }
            root.invalidate()
        }
        check(committed.await(10, TimeUnit.SECONDS)) { "Window frame did not commit" }
        val decor = activity.window.decorView
        val pixels = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        val copied = CountDownLatch(1)
        var outcome = PixelCopy.ERROR_UNKNOWN
        PixelCopy.request(activity.window, pixels, {
            outcome = it
            copied.countDown()
        }, Handler(Looper.getMainLooper()))
        if (!copied.await(10, TimeUnit.SECONDS) || outcome != PixelCopy.SUCCESS) {
            pixels.recycle()
            error("PixelCopy result=$outcome")
        }
        return pixels
    }

    // A transparent shell also passes registration. Check high-frequency blue
    // stripes independently of the low-frequency red/green coordinate ramps.
    private fun stripeContrast(image: Bitmap, origin: IntArray): Int {
        val y = origin[1] + HEIGHT / 2
        val samples = (-24..24).map { dx ->
            Color.blue(image.getPixel(origin[0] + WIDTH / 2 + dx, y))
        }.sorted()
        return samples[44] - samples[4]
    }

    private fun verifyBlur(image: Bitmap, origin: IntArray, reference: Int) {
        val contrast = stripeContrast(image, origin)
        check(contrast < reference * .55) { "Missing menu blur, contrast=$contrast raw=$reference" }
        val red = (-32..32).map { dx ->
            Color.red(image.getPixel(origin[0] + WIDTH / 2 + dx, origin[1] + HEIGHT / 2))
        }
        check(red.max() - red.min() > 30) { "Missing backdrop detail" }
    }

    private fun verifyRegisteredPixels(base: Bitmap, frame: Bitmap, origin: IntArray) {
        val errors = mutableListOf<Int>()
        for (x in -25..25 step 5) for (y in -25..25 step 5) {
            val gx = origin[0] + WIDTH / 2 + x
            val gy = origin[1] + HEIGHT / 2 + y
            val a = base.getPixel(gx, gy)
            val b = frame.getPixel(gx, gy)
            errors.add(maxOf(abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b))))
        }
        errors.sort()
        val p90 = errors[errors.size * 9 / 10]
        check(p90 <= 15) { "Menu core differs at fixed screen coordinates, p90=$p90" }
    }

    companion object {
        private const val WIDTH = 260
        private const val HEIGHT = 232
    }
}
