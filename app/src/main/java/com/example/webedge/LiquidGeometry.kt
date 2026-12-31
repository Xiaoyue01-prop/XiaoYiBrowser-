package com.example.webedge

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal object LiquidGeometry {
    data class Offset(val x: Float, val y: Float)

    data class Contour(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val radius: Float,
        // Normalized displacement of each half-axis, not a scale of the sampler.
        val warpX: Float = 0f,
        val warpY: Float = 0f,
    ) {
        val isWarped: Boolean get() = warpX != 0f || warpY != 0f
        fun translated(dx: Float, dy: Float) = copy(
            left = left + dx, top = top + dy, right = right + dx, bottom = bottom + dy,
        )
    }

    data class Frame(val contour: Contour, val x: Float, val y: Float)

    fun inwardOffset(
        x: Float,
        y: Float,
        centerX: Float,
        centerY: Float,
        limit: Float,
        fraction: Float,
        deadZone: Float,
    ): Offset {
        val dx = centerX - x
        val dy = centerY - y
        val distance = hypot(dx, dy)
        if (distance <= deadZone.coerceAtLeast(0f)) return Offset(0f, 0f)
        val length = minOf(distance * fraction.coerceIn(0f, 1f), abs(limit))
        return Offset(dx / distance * length, dy / distance * length)
    }

    /** A glyph-only source has a rectangular default outline, not a glass contour. */
    fun sourceRadius(width: Float, height: Float, outlineRadius: Float): Float {
        val half = (minOf(width, height) * .5f).coerceAtLeast(0f)
        return if (outlineRadius.isFinite() && outlineRadius > 0f)
            outlineRadius.coerceAtMost(half) else half
    }

    /** Uniform fit for glyphs; full-surface layers can fill both dimensions. */
    fun contentScale(width: Float, height: Float, contour: Contour, fill: Boolean): Offset {
        val sx = ((contour.right - contour.left) / width.coerceAtLeast(1f)).coerceIn(.001f, 1f)
        val sy = ((contour.bottom - contour.top) / height.coerceAtLeast(1f)).coerceIn(.001f, 1f)
        val uniform = minOf(sx, sy)
        return if (fill) Offset(sx, sy) else Offset(uniform, uniform)
    }

    /** Apply a scale about the surface centre without changing the child's saved pivot. */
    fun contentTranslation(base: Float, pivotInParent: Float, center: Float, scale: Float): Float =
        base * scale + (center - pivotInParent) * (1f - scale)

    // Seven concept stages, redistributed for a gentler expansion and corner transition.
    // Progress is still supplied by the existing two springs; this is not a second clock.
    private data class Key(val p: Float, val travel: Float, val w: Float, val h: Float, val rounding: Float)
    private val keys = arrayOf(
        Key(0f, 0f, 0f, 0f, 0f),
        Key(.16f, .025f, .065f, .070f, 0f),
        Key(.32f, .24f, .20f, .24f, .025f),
        Key(.52f, .59f, .50f, .55f, .012f),
        Key(.72f, .85f, .85f, .91f, .30f),
        Key(.88f, .98f, 1.015f, 1.025f, .85f),
        Key(1f, 1f, 1f, 1f, 1f),
    )

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun smooth(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    /** Virtual transient anchors are geometry only: hide the dot, then reveal the growing card. */
    fun virtualTransientAlpha(progress: Float): Float = smooth((progress - .16f) / .24f)

    /** Fade a closing menu into its real source before the content becomes a miniature. */
    fun sourceHandoffStart(progress: Float): Float = progress.coerceIn(0f, .48f)

    fun sourceCloseIconAlpha(progress: Float, start: Float = .48f): Float {
        if (start <= 0f) return if (progress <= .001f) 1f else 0f
        val end = start * .625f
        return 1f - smooth((progress - end) / (start - end))
    }

    // Shape-preserving cubic interpolation across the full profile. Unlike a separate
    // smoothstep on each interval, the tangent at an interior key is shared by both
    // neighbours, so motion does not repeatedly brake and re-accelerate.
    private class Curve(val values: FloatArray) {
        private val slopes = FloatArray(keys.size).also { m ->
            for (i in 1 until keys.lastIndex) {
                val h0 = keys[i].p - keys[i - 1].p
                val h1 = keys[i + 1].p - keys[i].p
                val d0 = (values[i] - values[i - 1]) / h0
                val d1 = (values[i + 1] - values[i]) / h1
                if (d0 * d1 > 0f) {
                    val a = 2f * h1 + h0
                    val b = h1 + 2f * h0
                    m[i] = (a + b) / (a / d0 + b / d1)
                }
            }
        }

        fun at(i: Int, t: Float, h: Float): Float {
            val t2 = t * t
            val t3 = t2 * t
            val a = values[i - 1]
            val b = values[i]
            val v = (2f * t3 - 3f * t2 + 1f) * a +
                (t3 - 2f * t2 + t) * h * slopes[i - 1] +
                (-2f * t3 + 3f * t2) * b + (t3 - t2) * h * slopes[i]
            return v.coerceIn(minOf(a, b), maxOf(a, b))
        }
    }

    private val travelCurve = Curve(FloatArray(keys.size) { keys[it].travel })
    private val widthCurve = Curve(FloatArray(keys.size) { keys[it].w })
    private val heightCurve = Curve(FloatArray(keys.size) { keys[it].h })
    private val roundingCurve = Curve(FloatArray(keys.size) { keys[it].rounding })

    private inline fun <T> withProfile(p: Float, use: (Float, Float, Float, Float) -> T): T {
        val i = keys.indexOfFirst { it.p >= p }.coerceAtLeast(1)
        val a = keys[i - 1]; val b = keys[i]
        val h = b.p - a.p
        val t = ((p - a.p) / h).coerceIn(0f, 1f)
        return use(travelCurve.at(i, t, h), widthCurve.at(i, t, h),
            heightCurve.at(i, t, h), roundingCurve.at(i, t, h))
    }

    const val MAX_DEFORMATION = .20f

    /** A reversible bounded warp, zero at the outline extrema and at settle. */
    fun warpAxis(x: Float, k: Float): Float = x + k * (1f - x * x)
    fun unwarpAxis(x: Float, k: Float): Float =
        2f * (x - k) / (1f + sqrt((1f - 4f * k * (x - k)).coerceAtLeast(0f)))

    fun deformation(offset: Offset, sourceWidth: Float, sourceHeight: Float, progress: Float): Offset {
        val length = hypot(offset.x, offset.y)
        if (length <= .001f || progress <= 0f || progress >= 1f) return Offset(0f, 0f)
        val wave = sin(Math.PI * progress).toFloat()
        val strength = MAX_DEFORMATION * wave * wave *
            (length / (minOf(sourceWidth, sourceHeight) * .5f).coerceAtLeast(1f)).coerceIn(0f, 1f)
        return Offset(offset.x / length * strength, offset.y / length * strength)
    }

    /** Optics peak during expansion, remain local to the rim, and restore exactly at settle. */
    fun opticalGain(progress: Float): Float {
        if (progress <= 0f || progress >= 1f) return 1f
        val wave = sin(Math.PI * progress).toFloat()
        return 1f + .25f * wave * wave
    }

    fun contentRefraction(progress: Float): Float {
        if (progress <= 0f || progress >= 1f) return 0f
        val wave = sin(Math.PI * progress).toFloat()
        return .42f * wave * wave
    }

    /**
     * The concept profile retains the rounded intermediate shape and a late corner transition.
     * Local dimensions stay inside the actual sampler; the whole surface can travel outside it.
     */
    fun frame(
        width: Float,
        height: Float,
        sourceWidth: Float,
        sourceHeight: Float,
        sourceX: Float,
        sourceY: Float,
        offset: Offset,
        pop: Float,
        progress: Float,
        growth: Float,
        radius: Float,
        capsule: Boolean,
        originRadius: Float = minOf(sourceWidth, sourceHeight) / 2,
        softDeformation: Boolean = true,
        delayedExpand: Boolean = false,
    ): Frame {
        val p = progress.coerceIn(0f, 1f)
        if (p == 1f) {
            val half = minOf(width, height) * .5f
            return Frame(Contour(0f, 0f, width, height, if (capsule) half else radius.coerceIn(0f, half)), 0f, 0f)
        }
        val q = pop.coerceIn(0f, 1.12f)
        return withProfile(p) { travel, profileWidth, profileHeight, profileRounding ->
            val expand = if (delayedExpand) smooth((p - .30f) / .70f) else 1f
            val wT = if (delayedExpand) expand else profileWidth
            val hT = if (delayedExpand) expand else profileHeight
            val rT = if (delayedExpand) expand else profileRounding
            val size = 1f + (growth - 1f) * q
            val w = mix(sourceWidth * size, width, wT).coerceIn(1f, width)
            val h = mix(sourceHeight * size, height, hT).coerceIn(1f, height)
            val half = minOf(w, h) * .5f
            val fraction = if (minOf(sourceWidth, sourceHeight) > 0f)
                (2f * originRadius / minOf(sourceWidth, sourceHeight)).coerceIn(0f, 1f) else 1f
            val round = half * mix(fraction, 1f, smooth(p / .32f))
            val r = if (capsule) round else mix(round, radius.coerceIn(0f, half), rT)
            val left = (width - w) * .5f
            val top = (height - h) * .5f
            val d = if (softDeformation) deformation(offset, sourceWidth, sourceHeight, p) else Offset(0f, 0f)
            val carry = 1f - smooth(p / .72f)
            Frame(
                Contour(left, top, left + w, top + h, r, d.x, d.y),
                sourceX * (1f - travel) + offset.x * q * carry,
                sourceY * (1f - travel) + offset.y * q * carry,
            )
        }
    }
}
