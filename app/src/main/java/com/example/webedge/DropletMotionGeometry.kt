package com.example.webedge

/** One progress value controls launch, in-flight expansion and settling. */
internal object DropletMotionGeometry {
    data class Frame(val scaleX: Float, val scaleY: Float, val travel: Float, val shellAlpha: Float, val contentAlpha: Float)

    fun frame(progress: Float, width: Float, height: Float, seedSize: Float, popScale: Float, popToward: Float): Frame {
        val p = progress.coerceIn(0f, 1f)
        val seed = seedSize.coerceIn(1f, minOf(width, height).coerceAtLeast(1f))
        val launch = smooth(p / .30f)
        val spread = smooth((p - .27f) / .73f)
        val pop = seed * (1f + (popScale - 1f) * launch)
        val w = mix(pop, width, spread)
        val h = mix(pop, height, spread)
        val travel = mix(1f - popToward * launch, 0f, spread)
        // Allow a small spring overshoot without squeezing the contents or bouncing repeatedly.
        val bounce = (progress - 1f).coerceIn(0f, .07f)
        return Frame(
            (w / width + bounce * .5f).coerceAtLeast(.02f),
            (h / height - bounce * .3f).coerceAtLeast(.02f),
            travel - bounce * .5f,
            smooth(p / .13f),
            smooth((p - .60f) / .32f)
        )
    }

    private fun smooth(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    private fun mix(a: Float, b: Float, p: Float) = a + (b - a) * p
}
