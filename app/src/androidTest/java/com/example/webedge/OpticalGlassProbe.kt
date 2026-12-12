package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Matrix
import android.graphics.BitmapShader
import android.graphics.Shader
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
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
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebViewClient
import android.view.ViewTreeObserver
import androidx.dynamicanimation.animation.DynamicAnimation
import android.widget.FrameLayout
import eightbitlab.com.blurview.BlurView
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

    fun run(nativeOnly: Boolean = false) {
        val result = Bundle()
        val status = try {
            activity = test.startActivitySync(Intent().setClassName(test.targetContext, "android.app.Activity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val loaded = CountDownLatch(1)
            val rendererGone = CountDownLatch(1)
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
                glass = GlassSystem.createBlurView(activity, target, GlassSystem.Preset.ADDRESS_BAR,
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
            verifyRenderedEffect()
            verifyClarity()
            verifyFallback()
            verifyEdgeTravel()
            test.sendStatus(0, Bundle().apply { putString("stream", "PASS Android local shader pixels, foreground, V2.1/V3 core comparison and managed fallback\n") })
            val tile = coordinateGrid()
            test.runOnMainSync {
                val target = root.getChildAt(0) as BlurTarget
                target.removeAllViews()
                target.addView(object : View(activity) {
                    val ink = Paint().apply {
                        shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                    }
                    override fun onDraw(canvas: Canvas) = canvas.drawPaint(ink)
                })
            }
            verifyTransforms(false)
            verifyLiveSpring()
            test.sendStatus(0, Bundle().apply { putString("stream", "PASS native coordinate grid, both optical states\n") })
            if (!nativeOnly) {
                val png = ByteArrayOutputStream()
                tile.compress(Bitmap.CompressFormat.PNG, 100, png)
                val page = """<meta name="viewport" content="width=device-width"><style>
                    body{margin:0;height:500vh;background:url(data:image/png;base64,${Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP)}) repeat}</style>"""
                test.runOnMainSync {
                    val target = root.getChildAt(0) as BlurTarget
                    target.removeAllViews()
                    web = WebView(activity).apply {
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String) = loaded.countDown()
                            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                target.removeView(view)
                                view.destroy()
                                rendererGone.countDown()
                                loaded.countDown()
                                return true
                            }
                        }
                    }
                    target.addView(web)
                    web.loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
                }
                check(loaded.await(60, TimeUnit.SECONDS)) { "WebView load timeout" }
                check(rendererGone.count > 0) { "WebView renderer exited before sampling" }
                verifyTransforms(true)
            }
            result.putString("stream", "PASS transform alignment; WebView tested=${!nativeOnly}")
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
            val cx = pointInWindow(shell.width / 2f, shell.height / 2f)[0].roundToInt()
            val top = origin[1]
            val cy = pointInWindow(shell.width / 2f, shell.height / 2f)[1].roundToInt()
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

    /** Observe actual spring traversals in addition to the deterministic PixelCopy states. */
    private fun verifyLiveSpring() {
        val target = root.getChildAt(0)
        val sampler = glass.getChildAt(0)
        var intermediate = 0
        var worst = 0f
        val listener = ViewTreeObserver.OnPreDrawListener {
            if (shell.scaleX > .59f && shell.scaleX < .99f) intermediate++
            val actual = Matrix().also { glass.transformMatrixToGlobal(it) }
            sampler.animationMatrix?.let { actual.preConcat(it) }
            val expected = Matrix().also { target.transformMatrixToGlobal(it) }
            val a = floatArrayOf(0f, 0f, 100f, 30f, 17f, 117f)
            val b = a.copyOf()
            actual.mapPoints(a)
            expected.mapPoints(b)
            for (i in a.indices) worst = maxOf(worst, abs(a[i]-b[i]))
            true
        }
        test.runOnMainSync { root.viewTreeObserver.addOnPreDrawListener(listener) }
        try {
            for ((sx,sy) in listOf(.58f to .62f, 1f to 1f)) {
                val ended = CountDownLatch(2)
                test.runOnMainSync {
                    AnimationSystem.spring(shell, DynamicAnimation.SCALE_X, sx, onEnd = { ended.countDown() })
                    AnimationSystem.spring(shell, DynamicAnimation.SCALE_Y, sy, onEnd = { ended.countDown() })
                }
                check(ended.await(40, TimeUnit.SECONDS)) { "Spring timeout" }
                capture { }.recycle()
            }
        } finally {
            test.runOnMainSync { root.viewTreeObserver.removeOnPreDrawListener(listener) }
        }
        check(worst < .05f && intermediate > 0) { "Spring alignment: error=$worst intermediate=$intermediate" }
        test.sendStatus(0, Bundle().apply { putString("stream", "Spring intermediate frames=$intermediate max matrix error=$worst px\n") })
    }

    private fun pointInWindow(x: Float, y: Float): FloatArray {
        val matrix = Matrix()
        glass.transformMatrixToGlobal(matrix)
        activity.window.decorView.transformMatrixToLocal(matrix)
        return floatArrayOf(x, y).also { matrix.mapPoints(it) }
    }

    /** (R-G)/(B-G) is invariant to the shader's white glint, shade and neutral tint.
     * Match this chromatic coordinate against the unwarped profile in the same image.
     */
    private fun verifyEdgeTravel() {
        val target = root.getChildAt(0) as BlurTarget
        test.runOnMainSync {
            shell.scaleX = 1f
            shell.scaleY = 1f
            shell.translationX = 40f
            shell.translationY = 46f
            val field = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(field.width * field.height) { index ->
                val x = index % field.width + .5f - 160f
                val y = index / field.width + .5f - 106f
                val depth = 60f - kotlin.math.hypot((abs(x)-60f).coerceAtLeast(0f), y)
                Color.rgb((65f + 4f * depth).roundToInt().coerceIn(0,255), 32, 210)
            }
            field.setPixels(pixels, 0, field.width, 0, 0, field.width, field.height)
            target.removeAllViews()
            target.addView(object : View(activity) {
                override fun onDraw(canvas: Canvas) = canvas.drawBitmap(field, null,
                    android.graphics.Rect(0, 0, field.width, field.height), null)
            })
        }
        val on = capture { }
        val off = capture { glass.setRenderEffect(null) }
        try {
            fun coordinate(b: Bitmap, x: Float, y: Float): Float {
                val pixel = b.getPixel(x.roundToInt(), y.roundToInt())
                return (Color.red(pixel) - Color.green(pixel)).toFloat() /
                    (Color.blue(pixel) - Color.green(pixel)).coerceAtLeast(1)
            }
            val density = activity.resources.displayMetrics.density
            // Measure both long edges and both rounded ends at their midpoints.
            val rays = listOf(floatArrayOf(120f,0f,0f,1f), floatArrayOf(120f,119f,0f,-1f),
                floatArrayOf(0f,60f,1f,0f), floatArrayOf(239f,60f,-1f,0f))
            for (ray in rays) {
                val profile = listOf(1f, 4f, 9f, 20f).map { dp ->
                    val d = (dp*density).roundToInt()
                    val p = pointInWindow(ray[0]+ray[2]*d, ray[1]+ray[3]*d)
                    val observed = coordinate(on,p[0],p[1])
                    (0..(15*density).roundToInt()).minBy { step ->
                        abs(observed-coordinate(off,p[0]+step*ray[2],p[1]+step*ray[3]))
                    } / density
                }
                test.sendStatus(0, Bundle().apply { putString("stream","edge travel dp=$profile\n") })
                check(profile[0] < profile[1] && profile[1] >= 6f && profile[2] < profile[1] && profile[3] < 2f) {
                    "Chromatic displacement profile $profile"
                }
            }
        } finally {
            on.recycle()
            off.recycle()
            test.runOnMainSync {
                val params = glass.layoutParams
                shell.removeView(glass)
                shell.addView(glass, 0, params)
            }
        }
    }

    private fun coordinateGrid(): Bitmap {
        val size = 384
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        fun ramp(i: Int) = 24 + abs((i % 384) - 192)
        val colors = IntArray(size * size) { i ->
            val x = i % size
            val y = i / size
            Color.rgb(ramp(3*x+y), ramp(x+3*y), ramp(2*x+2*y+95))
        }
        bitmap.setPixels(colors, 0, size, 0, 0, size, size)
        val canvas = Canvas(bitmap)
        val ink = Paint().apply { color = Color.DKGRAY; textSize = 9f }
        for (n in 0 until size step 96) {
            canvas.drawLine(n.toFloat(), 0f, n.toFloat(), size.toFloat(), ink)
            canvas.drawLine(0f, n.toFloat(), size.toFloat(), n.toFloat(), ink)
            canvas.drawText(n.toString(), n+2f, 12f, ink)
        }
        return bitmap
    }

    private fun verifyTransforms(useWeb: Boolean) {
        val sx = floatArrayOf(1f, .81f, .58f, .58f, .76f, 1.02f, 1f)
        val sy = floatArrayOf(1f, .92f, .62f, .62f, .87f, 1.01f, 1f)
        val target = root.getChildAt(0) as BlurTarget
        lateinit var control: BlurView
        test.runOnMainSync {
            control = BlurView(activity).apply {
                visibility = View.INVISIBLE
                setupWith(target).setBlurRadius(1.1f * resources.displayMetrics.density)
                setOverlayColor(0x30F2F2F2)
            }
            root.addView(control, 1)
        }
        try {
            for (i in sx.indices) {
                val ready = CountDownLatch(1)
                test.runOnMainSync {
                    shell.scaleX = sx[i]
                    shell.scaleY = sy[i]
                    shell.pivotX = if (i % 2 == 0) 120f else 33f
                    shell.pivotY = if (i % 2 == 0) 60f else 85f
                    shell.translationX = 20f + i * 4.25f
                    shell.translationY = 48f + i * 1.75f
                    val scroll = if (i <= 2) 0 else 17*i
                    if (useWeb) {
                        web.scrollTo(0, scroll)
                        web.postVisualStateCallback(i.toLong(), object : WebView.VisualStateCallback() {
                            override fun onComplete(requestId: Long) = ready.countDown()
                        })
                    } else {
                        (root.getChildAt(0) as BlurTarget).getChildAt(0).scrollTo(0, scroll)
                        ready.countDown()
                    }
                }
                check(ready.await(45, TimeUnit.SECONDS))
                val raw = capture { shell.visibility = View.INVISIBLE }
                val calibrated = capture { control.visibility = View.VISIBLE }
                val optical = capture { control.visibility = View.INVISIBLE; shell.visibility = View.VISIBLE }
                val plain = capture { glass.setRenderEffect(null) }
                try {
                    val points = mutableListOf<Pair<Int,Int>>()
                    val errors = List(3) { mutableListOf<Int>() }
                    for (y in 38..82 step 11) for (x in 48..192 step 8) {
                        if (abs(x-120) < 10 && abs(y-60) < 10) continue
                        val p = pointInWindow(x.toFloat(), y.toFloat())
                        val px = p[0].roundToInt()
                        val py = p[1].roundToInt()
                        val center = raw.getPixel(px, py)
                        // Avoid thin grid strokes where blur changes brightness even at exact alignment.
                        if (listOf(-4 to 0, 4 to 0, 0 to -4, 0 to 4).any { (dx,dy) ->
                            channelError(center, raw.getPixel(px+dx, py+dy)) > 22 }) continue
                        points.add(px to py)
                        val expected = calibrated.getPixel(px, py)
                        errors[2].add(channelError(referenceColor(raw, px, py), expected))
                        errors[0].add(channelError(expected, plain.getPixel(px, py)))
                        errors[1].add(channelError(expected, optical.getPixel(px, py)))
                    }
                    val p90 = errors.map { values ->
                        check(values.size >= 24)
                        values.sorted()[values.size * 9 / 10]
                    }
                    test.sendStatus(0, Bundle().apply {
                        putString("stream", "state=$i core p90 off/on vs control, control vs page=$p90\n")
                    })
                    val shift = listOf(plain,optical).map { image ->
                        val candidates = (-4..4).flatMap { dy -> (-4..4).map { dx -> dx to dy } }
                        candidates.minBy { (dx,dy) -> points.sumOf { (x,y) ->
                            channelError(image.getPixel(x,y), calibrated.getPixel(x+dx,y+dy)).coerceAtMost(24)
                        } }
                    }
                    test.sendStatus(0, Bundle().apply { putString("stream", "registered offset off/on=$shift\n") })
                    check(shift.all { (dx,dy) -> abs(dx)<=1 && abs(dy)<=1 } &&
                        p90[0] <= 7 && p90[1] <= 18 && p90[2] <= 26) { "state=$i core mismatch $p90" }
                    if (i == 2 && !useWeb) verifyUnalignedControl(calibrated, points)
                    val c = pointInWindow(120f, 60f)
                    check(optical.getPixel(c[0].roundToInt(), c[1].roundToInt()) == Color.MAGENTA)
                    val page = mutableSetOf<Int>()
                    for (y in 5..8) for (x in 2..8) {
                        val px = raw.width*x/10
                        val py = raw.height*y/10
                        val color = raw.getPixel(px, py)
                        page.add(color)
                        check(channelError(color, optical.getPixel(px, py)) <= 3)
                    }
                    check(page.size >= 5) { "Blank page at state $i" }
                } finally {
                    raw.recycle(); calibrated.recycle(); plain.recycle(); optical.recycle()
                    test.runOnMainSync {
                        val params = glass.layoutParams
                        shell.removeView(glass)
                        shell.addView(glass, 0, params)
                    }
                }
            }
        } finally {
            test.runOnMainSync { root.removeView(control) }
        }
    }

    /** Reproduce the original controller geometry with the same local shader and material. */
    private fun verifyUnalignedControl(reference: Bitmap, points: List<Pair<Int,Int>>) {
        val target = root.getChildAt(0) as BlurTarget
        lateinit var original: LiquidGlassBlurView
        val on = capture {
            val density = activity.resources.displayMetrics.density
            original = LiquidGlassBlurView(activity, density, 60f).apply {
                setupWith(target).setBlurRadius(2f * density)
                setMaterialTint(0xAAF2F2F2.toInt())
            }
            shell.removeView(glass)
            shell.addView(original, 0, FrameLayout.LayoutParams(-1,-1))
        }
        val off = capture { original.setRenderEffect(null) }
        try {
            val errors = listOf(off,on).map { image ->
                val samples = points.map { (x,y) -> channelError(image.getPixel(x,y), reference.getPixel(x,y)) }
                samples.sorted()[samples.size * 9/10]
            }
            test.sendStatus(0, Bundle().apply { putString("stream", "Stock controller compact error off/on=$errors\n") })
            check(errors.all { it > 25 }) { "Grid did not distinguish the uncorrected sampling path" }
        } finally {
            off.recycle()
            on.recycle()
            test.runOnMainSync {
                shell.removeView(original)
                shell.addView(glass, 0, FrameLayout.LayoutParams(-1,-1))
            }
        }
    }

    // Average a small neighbourhood on the uncovered page to account for managed blur.
    private fun referenceColor(raw: Bitmap, x: Int, y: Int): Int {
        val radius = (3 * activity.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
        return (16 downTo 0 step 8).fold(0) { rgb, shift ->
            var sum = 0
            var count = 0
            for (dy in -2..2) for (dx in -2..2) {
                val weight = (3-abs(dx)) * (3-abs(dy))
                sum += (raw.getPixel(x+dx*radius, y+dy*radius) ushr shift and 255) * weight
                count += weight
            }
            (rgb shl 8) or ((sum/count * 207 + 242*48) / 255)
        }
    }

    private fun channelError(a: Int, b: Int) = (0..16 step 8).maxOf {
        abs((a ushr it and 255) - (b ushr it and 255))
    }
}
