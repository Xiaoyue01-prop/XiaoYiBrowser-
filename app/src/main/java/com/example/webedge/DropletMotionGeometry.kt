package com.example.webedge

import kotlin.math.abs
import kotlin.math.hypot

/** Pop and morph are independent, overlapping springs, just like PageMenu. */
internal object DropletMotionGeometry {
    data class Offset(val x: Float, val y: Float)
    data class Frame(val scaleX: Float, val scaleY: Float, val travel: Float, val shellAlpha: Float, val contentAlpha: Float)

    /** Start at the resting card center and pop INWARD, not from an external seed.
     *  The caller's old signed offset is now only a distance limit, in px. */
    fun inwardOffset(cardX: Float, cardY: Float, windowX: Float, windowY: Float,
                     maxDistance: Float, toward: Float, deadZone: Float): Offset {
        val dx = windowX - cardX
        val dy = windowY - cardY
        val distance = hypot(dx, dy)
        if (distance <= deadZone.coerceAtLeast(0f)) return Offset(0f, 0f)
        val length = minOf(distance * toward.coerceIn(0f, 1f), abs(maxDistance))
        return Offset(dx / distance * length, dy / distance * length)
    }

    fun frame(popProgress: Float, morphProgress: Float, width: Float, height: Float,
              seedSize: Float, popScale: Float): Frame {
        val q = popProgress.coerceIn(0f, 1.10f)
        val p = morphProgress.coerceIn(0f, 1f)
        val seed = seedSize.coerceIn(1f, minOf(width, height).coerceAtLeast(1f))
        val pop = seed * (1f + (popScale - 1f) * q)
        // Interpolate directly: the springs already provide the easing, do not ease twice.
        val w = mix(pop, width, p)
        val h = mix(pop, height, p)
        val bounce = (morphProgress - 1f).coerceIn(0f, .07f)
        return Frame(
            (w / width + bounce * .5f).coerceAtLeast(.02f),
            (h / height - bounce * .3f).coerceAtLeast(.02f),
            q * (1f - p),
            maxOf(smooth(q / .22f), smooth(p / .12f)),
            smooth((p - .38f) / .46f)
        )
    }

    /** Physical contour for every transient glass card, inside an unscaled card. */
    data class Contour(val left: Float, val top: Float, val right: Float, val bottom: Float, val radius: Float)

    fun contour(frame: Frame, width: Float, height: Float, progress: Float,
                      offset: Offset, endRadius: Float): Contour {
        val w = (width * frame.scaleX).coerceIn(1f, width)
        val h = (height * frame.scaleY).coerceIn(1f, height)
        val roomX = (width - w) / 2f
        val roomY = (height - h) / 2f
        val dx = (offset.x * frame.travel).coerceIn(-roomX, roomX)
        val dy = (offset.y * frame.travel).coerceIn(-roomY, roomY)
        val maxRadius = minOf(w, h) / 2f
        val t = ((progress - .35f) / .65f).coerceIn(0f, 1f)
        val radius = mix(maxRadius, endRadius.coerceIn(0f, maxRadius), t)
        return Contour(roomX + dx, roomY + dy, roomX + dx + w, roomY + dy + h, radius)
    }

    private fun smooth(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    private fun mix(a: Float, b: Float, p: Float) = a + (b - a) * p
}
