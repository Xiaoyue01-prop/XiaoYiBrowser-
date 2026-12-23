package com.example.webedge

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import androidx.core.graphics.PathParser
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Animation chào mừng ở màn hình đầu tiên: cành anh đào vẽ từng nét, 4 bông bay theo gió, camera chuyển
 * xuống góc nhìn từ trên cao theo bông còn lại rơi xuống đất, rồi chữ "Xin chào" viết tay và đứng yên.
 * Chạy bước ~12fps (kiểu stop-motion). Vẽ trực tiếp bằng Path, không dùng thư viện ngoài.
 * Toạ độ ảo 360x420, tự co giãn vừa khung.
 */
internal class SakuraWelcomeView(context: Context) : View(context) {
    private class Pen(val path: Path, val width: Float, val from: Float, val to: Float) {
        val length: Float = PathMeasure(path, false).length
    }

    private class Blossom(val x: Float, val y: Float, val size: Float, val flies: Boolean, val bloomAt: Float, val windAt: Float, val order: Int)

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = INK
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val measure = PathMeasure()
    private val segment = Path()
    private var startedAt = SystemClock.uptimeMillis()
    private val nextFrame = Runnable { invalidate() }

    private val petal = parse("M0,9 C-4,7 -9,1 -8,-5 C-7.5,-9 -3.5,-10 -1,-8.6 L0,-7.8 L1,-8.6 C3.5,-10 7.5,-9 8,-5 C9,1 4,7 0,9Z")

    private val branch = listOf(
        pen("M40 330 C90 300 130 262 170 236 S250 190 310 120", 3.2f, 0f, 3800f),
        pen("M170 236 C192 252 218 256 246 250", 3.2f, 2800f, 5000f),
        pen("M232 194 C234 170 250 146 272 128", 3.2f, 3400f, 5400f),
        pen("M120 272 C112 292 96 304 84 306", 3.2f, 2400f, 4000f),
        pen("M300 130 C314 134 322 128 326 118", 2.4f, 4600f, 5600f),
        pen("M58 386 C130 379 230 389 322 381", 2.4f, 0f, 2800f)
    )

    // Bông thứ 2 (index 1) ở lại và rơi; 4 bông còn lại bay theo gió.
    private val blossoms: List<Blossom> = run {
        val data = listOf(
            floatArrayOf(310f, 120f, 1f, 1f), floatArrayOf(246f, 250f, .95f, 0f), floatArrayOf(272f, 128f, .8f, 1f),
            floatArrayOf(170f, 236f, .85f, 1f), floatArrayOf(84f, 306f, .6f, 1f)
        )
        var flown = 0
        data.mapIndexed { i, d ->
            val flies = d[3] > 0f
            Blossom(d[0], d[1], d[2], flies, 5400f + i * 450f, 8000f + flown * 450f, if (flies) flown++ else 0)
        }
    }

    private val ring = Path().apply { addCircle(0f, 0f, 95f, Path.Direction.CW) }.let { Pen(it, 2.6f, 12800f, 14200f) }
    private val ticks = List(12) { k ->
        val a = k * PI.toFloat() / 6f + (k % 3) * .07f
        val r2 = 112f + (k % 3) * 7f
        val p = Path().apply {
            moveTo(cos(a) * 100f, sin(a) * 100f)
            lineTo(cos(a + .05f) * r2, sin(a + .05f) * r2)
        }
        Pen(p, 2.6f, 13000f + k * 140f, 13500f + k * 140f)
    }

    // "Xin chào": từng nét một, nét sau bắt đầu sau nét trước 150ms.
    private val greeting: List<Pen> = run {
        val strokes = listOf(
            "M8 6 C22 20 34 36 48 52" to 700f, "M50 6 C38 22 22 38 6 52" to 700f,
            "M66 26 L66 48 Q66 52 70 50" to 450f, "M66.5 13 L67 14" to 150f,
            "M84 26 L84 50" to 350f, "M84 34 C88 26 104 24 104 34 L104 50" to 450f,
            "M150 30 C140 22 126 26 124 38 C122 50 138 54 150 46" to 650f,
            "M164 4 L164 50" to 400f, "M164 34 C168 26 184 24 184 34 L184 50" to 450f,
            "M220 38 C220 28 202 26 200 38 C198 50 218 52 220 40 L220 50 C220 52 222 52 224 50" to 800f,
            "M206 6 L214 15" to 250f, "M244 26 C234 26 232 50 244 50 C256 50 256 26 244 26" to 650f
        )
        var at = GREETING_START
        strokes.map { (d, ms) -> pen(d, 3f, at, at + ms).also { at += ms + 150f } }
    }
    private val end: Long = greeting.last().to.toLong() + 400L

    init {
        isSaveEnabled = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Người dùng tắt animation hệ thống: nhảy thẳng tới frame cuối.
        val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        if (scale == 0f) skipToEnd() else restart()
    }

    fun restart() { startedAt = SystemClock.uptimeMillis(); invalidate() }
    fun skipToEnd() {
        removeCallbacks(nextFrame)
        startedAt = SystemClock.uptimeMillis() - end
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(nextFrame)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val elapsed = SystemClock.uptimeMillis() - startedAt
        val t = (min(elapsed, end) / STEP * STEP).toFloat() // bước ~12fps
        val s = min(width / VW, height / VH)
        canvas.save()
        canvas.translate((width - VW * s) / 2f, (height - VH * s) / 2f)
        canvas.scale(s, s)
        drawSide(canvas, t)
        drawTop(canvas, t)
        canvas.restore()
        // External redraws must not create additional animation loops.
        removeCallbacks(nextFrame)
        if (elapsed < end) {
            val nextStep = startedAt + min(end, (elapsed / STEP + 1) * STEP)
            postDelayed(nextFrame, (nextStep - SystemClock.uptimeMillis()).coerceAtLeast(0L))
        }
    }

    private fun drawSide(c: Canvas, t: Float) {
        val alpha = 1f - seg(t, 12200f, 12800f)
        if (alpha <= 0f) return
        val layer = if (alpha >= 1f) c.save() else c.saveLayerAlpha(-400f, -400f, 800f, 900f, (alpha * 255).toInt())
        val k = eio(seg(t, 10800f, 12000f))
        val z = 1f + .9f * k
        c.translate(180f, 210f); c.scale(z, z); c.translate(-(180f + 66f * k), -(210f + 40f * k))
        branch.forEach { drawPen(c, it, eio(seg(t, it.from, it.to))) }
        blossoms.forEachIndexed { i, b ->
            val bloom = seg(t, b.bloomAt, b.bloomAt + 700f)
            var x = b.x; var y = b.y
            var scale = (if (bloom > 0f) back(bloom) else 0f) * b.size * 1.15f
            var rot = i * 23f - (1f - bloom) * 40f
            var a = 1f
            if (b.flies) {
                val p = seg(t, b.windAt, b.windAt + 3200f)
                if (p > 0f) {
                    x += eo(p) * (170f + b.order * 25f) + sin(p * 8f + i) * 8f
                    y += -30f * p + sin(p * 6f + i) * 16f + p * p * 50f
                    rot += p * 400f; scale *= 1f - .35f * p; a = 1f - p * p
                }
            } else {
                val q = seg(t, 11400f, 12800f)
                if (q > 0f) { x += 14f * sin(q * 5f); y += 60f * eio(q); rot += q * 120f }
            }
            flower(c, x, y, scale, rot, a)
        }
        c.restoreToCount(layer)
    }

    private fun drawTop(c: Canvas, t: Float) {
        val alpha = seg(t, 12400f, 13000f)
        if (alpha <= 0f) return
        val layer = if (alpha >= 1f) c.save() else c.saveLayerAlpha(-400f, -400f, 800f, 900f, (alpha * 255).toInt())
        c.translate(180f, 215f)
        drawPen(c, ring, eio(seg(t, ring.from, ring.to)))
        ticks.forEach { drawPen(c, it, eio(seg(t, it.from, it.to))) }
        for (j in 0..1) {
            val rp = seg(t, 17200f + j * 350f, 18400f + j * 350f)
            if (rp <= 0f) continue
            line.color = PINK; line.alpha = (.55f * (1f - rp) * 255).toInt(); line.strokeWidth = 2f
            c.drawCircle(0f, 0f, 24f + 60f * eo(rp), line)
        }
        val p = seg(t, 13200f, 17200f)
        val e = eio(p)
        flower(c, 26f * sin(p * 7.5f) * (1f - p), -6f + 16f * cos(p * 7.5f) * (1f - p), 3.4f - 1.9f * e, p * 260f, 1f)
        c.save(); c.translate(-128f, 140f)
        greeting.forEach { drawPen(c, it, seg(t, it.from, it.to)) }
        c.restore()
        c.restoreToCount(layer)
    }

    private fun drawPen(c: Canvas, pen: Pen, p: Float) {
        if (p <= 0f) return
        line.color = INK; line.strokeWidth = pen.width
        if (p >= 1f) { c.drawPath(pen.path, line); return }
        segment.rewind()
        measure.setPath(pen.path, false)
        if (measure.getSegment(0f, pen.length * p, segment, true)) c.drawPath(segment, line)
    }

    private fun flower(c: Canvas, x: Float, y: Float, scale: Float, rot: Float, alpha: Float) {
        if (scale <= 0f || alpha <= 0f) return
        c.save(); c.translate(x, y); c.scale(scale, scale); c.rotate(rot)
        for (k in 0 until 5) {
            c.save(); c.rotate(k * 72f); c.translate(0f, -10f)
            fill.color = PINK; fill.alpha = (alpha * 255).toInt(); c.drawPath(petal, fill)
            line.color = WHITE; line.alpha = (alpha * 127).toInt(); line.strokeWidth = .8f; c.drawPath(petal, line)
            c.restore()
        }
        fill.color = PINK_DEEP; fill.alpha = (alpha * 115).toInt(); c.drawCircle(0f, 0f, 5f, fill)
        fill.color = YELLOW; fill.alpha = (alpha * 255).toInt(); c.drawCircle(0f, 0f, 2.6f, fill)
        c.restore()
    }

    private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
    private fun eo(x: Float) = 1f - (1f - x).pow(3)
    private fun eio(x: Float) = if (x < .5f) 2f * x * x else 1f - (-2f * x + 2f).pow(2) / 2f
    private fun back(x: Float): Float { val c = 2.2f; return 1f + (c + 1f) * (x - 1f).pow(3) + c * (x - 1f).pow(2) }

    private fun pen(data: String, width: Float, from: Float, to: Float) = Pen(parse(data), width, from, to)
    private fun parse(data: String): Path = requireNotNull(PathParser.createPathFromPathData(data)) { "Path không hợp lệ: $data" }

    private companion object {
        const val VW = 360f
        const val VH = 420f
        const val STEP = 83L
        const val GREETING_START = 18200f
        const val INK = 0xFFF4F1EE.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
        const val PINK = 0xFFF7B6CB.toInt()
        const val PINK_DEEP = 0xFFEE86A8.toInt()
        const val YELLOW = 0xFFF6D36B.toInt()
    }
}
