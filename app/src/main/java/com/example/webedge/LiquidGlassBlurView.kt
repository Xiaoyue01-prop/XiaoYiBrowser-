package com.example.webedge

import android.content.Context
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.util.Log
import eightbitlab.com.blurview.BlurView

/** Refracts BlurView's live backdrop within the bevel of a round or pill-shaped control. */
internal class LiquidGlassBlurView(context: Context, private val density: Float) : BlurView(context) {
    private var shader: RuntimeShader? = null
    private var refractionFailed = false
    private var refractionActive = false
    private var frostedTint = Color.TRANSPARENT

    fun setMaterialTint(tint: Int) {
        frostedTint = tint
        updateTint()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateRefraction(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateRefraction(w, h)
    }

    override fun onDetachedFromWindow() {
        restoreFrostedGlass()
        super.onDetachedFromWindow()
    }

    private fun updateRefraction(width: Int, height: Int) {
        if (refractionFailed || !isHardwareAccelerated || width <= 0 || height <= 0) return
        try {
            val lens = shader ?: RuntimeShader(REFRACTION_AGSL).also {
                it.setFloatUniform("density", density)
                shader = it
            }
            lens.setFloatUniform("viewSize", width.toFloat(), height.toFloat())
            setRenderEffect(RenderEffect.createRuntimeShaderEffect(lens, "backdrop"))
            if (!refractionActive) {
                refractionActive = true
                setBlurRadius(LIQUID_BLUR_RADIUS_DP * density)
                updateTint()
            }
        } catch (error: RuntimeException) {
            refractionFailed = true
            restoreFrostedGlass()
            Log.w("LiquidGlass", "Backdrop refraction unavailable", error)
        }
    }

    private fun restoreFrostedGlass() {
        if (!refractionActive) return
        refractionActive = false
        setRenderEffect(null)
        setBlurRadius(GlassSystem.GLASS_BLUR_RADIUS_DP * density)
        updateTint()
    }

    private fun updateTint() {
        val alpha = (Color.alpha(frostedTint) - LIQUID_TINT_ALPHA_REDUCTION).coerceAtLeast(0)
        val liquidTint = (frostedTint and 0x00FFFFFF) or (alpha shl 24)
        setOverlayColor(if (refractionActive) liquidTint else frostedTint)
    }

    private companion object {
        const val LIQUID_BLUR_RADIUS_DP = 0.65f
        const val LIQUID_TINT_ALPHA_REDUCTION = 22

        const val REFRACTION_AGSL = """
uniform shader backdrop;
uniform float2 viewSize;
uniform float density;

half4 main(float2 coord) {
    float2 halfSize = viewSize * 0.5;
    float radius = min(halfSize.x, halfSize.y);
    float2 axis = halfSize - float2(radius);
    float2 position = coord - halfSize;
    float2 fromAxis = position - clamp(position, -axis, axis);
    float distanceToAxis = length(fromAxis);
    float depth = (radius - distanceToAxis) / density;

    // Leave the outer hairline and the flat center of the glass intact.
    if (depth <= 1.2 || depth >= 9.0 || distanceToAxis < 0.001) {
        return backdrop.eval(coord);
    }

    float2 normal = fromAxis / distanceToAxis;
    float bevel = smoothstep(1.2, 3.0, depth) * (1.0 - smoothstep(3.0, 9.0, depth));
    float displacement = min(5.5 * density * bevel, distanceToAxis);
    half4 color = backdrop.eval(coord - normal * displacement);

    // Reflect light along the upper-left edge, with a softer reflection at the lower-right.
    float light = dot(normal, float2(-0.45, -0.893));
    float highlight = bevel * bevel * mix(0.06, 0.33, smoothstep(-0.25, 1.0, light));
    float shadow = bevel * 0.13 * smoothstep(0.0, 1.0, -light);
    color.rgb = mix(color.rgb * half(1.0 - shadow), half3(color.a), half(highlight));
    return color;
}
"""
    }
}
