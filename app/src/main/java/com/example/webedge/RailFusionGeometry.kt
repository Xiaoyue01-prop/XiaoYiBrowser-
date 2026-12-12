package com.example.webedge

/** Shape parameters in search-radius units. All motion comes from the rail's existing spring. */
internal class RailFusionGeometry {
    var radiusXScale = 1f
        private set
    var upperStretch = 0f
        private set
    var smoothing = 0f
        private set

    /** [gap] is the signed vertical clearance above the undeformed search button, in radii. */
    fun update(progress: Float, velocity: Float, gap: Float): Boolean {
        if (progress <= 0f || progress >= 1f || gap >= .32f) {
            radiusXScale = 1f
            upperStretch = 0f
            smoothing = 0f
            return false
        }
        val speed = (velocity * .18f).coerceIn(-1f, 1f)
        val tension = smooth((progress - .04f) / .22f) * (1f - smooth((gap - .075f) / .225f))
        val contact = smooth(progress / .18f) * (1f - smooth((progress - .18f) / .24f))
        val release = smooth((gap - .209f) / .051f) * (1f - smooth((gap - .26f) / .06f))
        radiusXScale = 1f + (.094f - .015f * speed) * contact - .025f * tension + .035f * release * speed
        upperStretch = (.20f + .035f * speed) * tension - .11f * release * speed
        smoothing = .80f * smooth(progress / .35f) * (1f - smooth((gap + .04f) / .32f))
        return true
    }

    private fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
