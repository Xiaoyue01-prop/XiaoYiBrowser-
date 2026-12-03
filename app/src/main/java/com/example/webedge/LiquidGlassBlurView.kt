package com.example.webedge

import android.content.Context
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.util.Log
import kotlin.math.roundToInt
import eightbitlab.com.blurview.BlurView

/**
 * V2.1: let BlurView own backdrop recording and composition. The optional optical
 * pass affects only this glass view, never the source BlurTarget or WebView.
 * Glass foreground controls must remain siblings, as in GlassSystem's factories.
 */
internal class LiquidGlassBlurView(
    context: Context,
    private val density: Float,
    private val presetRadius: Float
) : BlurView(context) {
    private var tint = Color.TRANSPARENT
    private var opticalActive = false
    private var opticalFailed = false
    private var effectWidth = 0
    private var effectHeight = 0

    fun setMaterialTint(color: Int) {
        tint = color
        applyMaterialTint()
    }

    private fun applyMaterialTint() {
        // Retain the adaptive RGB palette on both paths.
        val alpha = if (opticalActive) (Color.alpha(tint) * (0.85f / 3f)).roundToInt() else Color.alpha(tint)
        setOverlayColor((tint and 0x00ffffff) or (alpha shl 24))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateOpticalEffect()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (isAttachedToWindow) updateOpticalEffect()
    }

    override fun onDetachedFromWindow() {
        clearOpticalEffect()
        super.onDetachedFromWindow()
    }

    private fun clearOpticalEffect() {
        if (opticalActive) {
            setRenderEffect(null)
            setBlurRadius(GlassSystem.GLASS_BLUR_RADIUS_DP * density)
            opticalActive = false
            applyMaterialTint()
        }
        effectWidth = 0
        effectHeight = 0
    }

    private fun updateOpticalEffect() {
        if (!OpticalRenderConfig.ENABLED || opticalFailed || !isHardwareAccelerated ||
            width <= 0 || height <= 0) {
            clearOpticalEffect()
            return
        }
        if (opticalActive && effectWidth == width && effectHeight == height) return
        try {
            val program = RuntimeShader(REFRACTION_AGSL)
            program.setFloatUniform("density", density)
            program.setFloatUniform("viewSize", width.toFloat(), height.toFloat())
            program.setFloatUniform("corner", presetRadius.coerceIn(0f, minOf(width, height) * 0.5f))
            // Apply the effect to BlurView's already-composited local pixels.
            // No custom draw(), nested RenderNode, source display-list access or frame listener.
            setRenderEffect(RenderEffect.createRuntimeShaderEffect(program, "backdrop"))
            val newlyInstalled = !opticalActive
            opticalActive = true
            if (newlyInstalled) setBlurRadius(OPTICAL_BLUR_RADIUS_DP * density)
            effectWidth = width
            effectHeight = height
            applyMaterialTint()
        } catch (error: RuntimeException) {
            opticalFailed = true
            clearOpticalEffect()
            Log.w("LiquidGlass", "Local optical effect unavailable; using managed blur", error)
        }
    }

    private companion object {
        const val OPTICAL_BLUR_RADIUS_DP = 1.1f
        const val REFRACTION_AGSL = """
uniform shader backdrop;
uniform float2 viewSize;
uniform float density;
uniform float corner;

half4 main(float2 p) {
    float2 h = viewSize * 0.5;
    float2 v = p - h;
    float2 q = abs(v) - (h - corner);
    float2 arc = max(q, 0.0);
    float arcLength = length(arc);
    float depth = corner - arcLength - min(max(q.x, q.y), 0.0);
    float band = min(16.0 * density, 0.68 * min(min(h.x,h.y), max(corner, density)));
    if (depth < 0.0 || depth >= band) return backdrop.eval(p);

    float2 n = arcLength > 0.001 ? arc / arcLength :
        (q.x > q.y ? float2(1,0) : float2(0,1));
    n *= sign(v);
    float t = 1.0 - smoothstep(0.0, band, depth);
    float3 normal = normalize(float3(n * (1.45 * t), 1.0));
    float bend = min(10.0 * density, band * 0.62);
    float curvature = 1.0 + 0.18 * abs(2.0 * n.x * n.y);
    half4 c = backdrop.eval(p - normal.xy * bend * curvature);
    float grazing = 1.0 - normal.z;
    float light = dot(n, float2(-0.48,-0.877));
    float rim = exp(-depth / max(0.85 * density, 0.01));
    float glint = grazing * (0.14 + 0.34 * max(light,0.0))
                + rim * (0.12 + 0.18 * abs(light));
    float shade = 0.10 * t * (1.0-rim) * max(-light,0.0);
    c.rgb = mix(c.rgb * half(1.0-shade), half3(c.a), half(glint));
    return c;
}
"""
    }
}
