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
internal open class LiquidGlassBlurView(
    context: Context,
    private val density: Float,
    private val presetRadius: Float,
    private val railFusion: Boolean = false
) : BlurView(context) {
    private var program: RuntimeShader? = null
    private var sourceColor: Int? = null
    private var sourceWeight = 0f
    fun setSourceTint(color: Int?, weight: Float) {
        if (sourceColor == color && sourceWeight == weight) return
        if (color == null && sourceColor == null) return
        sourceColor = color
        sourceWeight = weight
        applyMaterialTint()
    }

    private var tint = Color.TRANSPARENT
    private var opticalActive = false
    private var opticalFailed = false
    private var effectWidth = 0
    private var effectHeight = 0
    private var transientBlurDp: Float? = null
    private var localBackdropBlurDp: Float? = null
    private var localBackdropTintScale = 1f
    private var localBackdropOpticalGain = 1f

    /** Per-instance layered-glass tuning; the underlying target remains untouched. */
    fun configureLocalBackdropBlur(
        blurDp: Float,
        tintScale: Float = 1f,
        opticalGain: Float = 1f
    ) {
        localBackdropBlurDp = blurDp
        localBackdropTintScale = tintScale.coerceIn(0f, 1f)
        localBackdropOpticalGain = opticalGain.coerceIn(1f, 1.15f)
        setBlurRadius(blurDp * density)
        applyMaterialTint()
        if (opticalActive) updateOpticalEffect(force = true)
    }
    private var movingContour: LiquidGeometry.Contour? = null
    private var movingGain = 1f
    protected val hasMovingContour get() = movingContour != null
    protected val hasOpticalEffect get() = opticalActive

    /** Readable local material for transient cards, never changes toolbar or menu glass. */
    fun configureTransientMaterial(blurDp: Float) {
        transientBlurDp = blurDp
        setBlurRadius((localBackdropBlurDp ?: if (opticalActive) blurDp else TRANSIENT_FALLBACK_BLUR_DP) * density)
        applyMaterialTint()
    }

    open fun setMovingContour(contour: LiquidGeometry.Contour?, gain: Float = 1f) {
        if (movingContour == contour && movingGain == gain) return
        movingContour = contour
        movingGain = if (contour != null) gain else 1f
        if (opticalActive) updateOpticalEffect(force = true)
    }

    fun setMaterialTint(color: Int) {
        tint = color
        applyMaterialTint()
    }

    fun setFusionFrame(frame: RailFusionRenderer.Frame, rim: Int): Boolean {
        if (!railFusion || opticalFailed || !isHardwareAccelerated || width <= 0 || height <= 0) return false
        return try {
            val shader = program ?: RuntimeShader(RAIL_FUSION_AGSL).also {
                program = it
                it.setFloatUniform("density", density)
            }
            shader.setFloatUniform("searchShape", frame.searchX, frame.searchY, frame.searchRadiusX,
                frame.searchRadiusY)
            shader.setFloatUniform("railShape", frame.railX, frame.railY, frame.railHalfWidth,
                frame.railHalfHeight)
            shader.setFloatUniform("railScale", frame.railScaleX, frame.railScaleY)
            shader.setFloatUniform("railWarp", frame.railWarpX, frame.railWarpY)
            shader.setFloatUniform("railCorner", frame.railCorner)
            shader.setFloatUniform("smoothing", frame.smoothing)
            shader.setFloatUniform("opticalGain", frame.opticalGain)
            shader.setColorUniform("rimTint", rim)
            installOpticalEffect(shader)
            true
        } catch (error: RuntimeException) {
            opticalFailed = true
            clearOpticalEffect()
            Log.w("LiquidGlass", "Rail fusion shader unavailable", error)
            false
        }
    }

    fun clearFusionFrame() {
        if (railFusion && opticalActive) setRenderEffect(null)
    }

    private fun applyMaterialTint() {
        // Retain the adaptive RGB palette on both paths.
        val alpha = when {
            transientBlurDp != null && opticalActive -> (Color.alpha(tint) * .78f).roundToInt()
            opticalActive -> (Color.alpha(tint) * (1.15f / 3f)).roundToInt()
            else -> Color.alpha(tint)
        }
        // A layered backdrop must not silently become a high-alpha solid-looking
        // panel when the optional AGSL pass is unavailable. The managed blur still
        // samples the composite; keep its tint translucent on this path as well.
        // Other glass surfaces and the source tint during morph remain unchanged.
        val materialAlpha = when {
            opticalActive -> (alpha * localBackdropTintScale).roundToInt()
            localBackdropBlurDp != null -> (Color.alpha(tint) * .35f * localBackdropTintScale).roundToInt()
            else -> alpha
        }
        val material = (tint and 0x00ffffff) or (materialAlpha shl 24)
        setOverlayColor(sourceColor?.let { GlassTonePalette.blend(material, it, sourceWeight) } ?: material)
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
        movingContour = null
        movingGain = 1f
        super.onDetachedFromWindow()
    }

    private fun clearOpticalEffect() {
        if (opticalActive) {
            setRenderEffect(null)
            setBlurRadius((localBackdropBlurDp ?: if (transientBlurDp != null) TRANSIENT_FALLBACK_BLUR_DP else GlassSystem.GLASS_BLUR_RADIUS_DP) * density)
            opticalActive = false
            applyMaterialTint()
        }
        effectWidth = 0
        effectHeight = 0
    }

    private fun updateOpticalEffect(force: Boolean = false) {
        if (railFusion) return // The fusion sampler has no surface until it receives both shapes.
        if (opticalFailed || !isHardwareAccelerated ||
            width <= 0 || height <= 0) {
            clearOpticalEffect()
            return
        }
        if (!force && opticalActive && effectWidth == width && effectHeight == height) return
        try {
            val program = program ?: RuntimeShader(REFRACTION_AGSL).also { this.program = it }
            program.setFloatUniform("density", density)
            program.setFloatUniform("contentPass", 0f)
            program.setFloatUniform("contentScale", 1f, 1f)
            program.setFloatUniform("clipContour", if (movingContour != null) 1f else 0f)
            val contour = movingContour
            program.setFloatUniform("contourWarp", contour?.warpX ?: 0f, contour?.warpY ?: 0f)
            program.setFloatUniform("opticalGain", movingGain * localBackdropOpticalGain)
            val w = contour?.let { it.right - it.left } ?: width.toFloat()
            val h = contour?.let { it.bottom - it.top } ?: height.toFloat()
            program.setFloatUniform("viewSize", w, h)
            program.setFloatUniform("surfaceCenter", (contour?.left ?: 0f) + w / 2f,
                (contour?.top ?: 0f) + h / 2f)
            program.setFloatUniform("corner", (contour?.radius ?: presetRadius).coerceIn(0f, minOf(w, h) * .5f))
            // Apply the effect to BlurView's already-composited local pixels.
            // No custom draw(), nested RenderNode, source display-list access or frame listener.
            installOpticalEffect(program)
        } catch (error: RuntimeException) {
            opticalFailed = true
            clearOpticalEffect()
            if (localBackdropBlurDp != null) {
                Log.w("SummitLayeredGlass", "optical=failed; using translucent managed backdrop", error)
            } else {
                Log.w("LiquidGlass", "Local optical effect unavailable; using managed blur", error)
            }
        }
    }

    private fun installOpticalEffect(shader: RuntimeShader) {
        setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "backdrop"))
        if (!opticalActive) {
            opticalActive = true
            setBlurRadius((localBackdropBlurDp ?: transientBlurDp ?: OPTICAL_BLUR_RADIUS_DP) * density)
            applyMaterialTint()
            if (localBackdropBlurDp != null) {
                Log.d("SummitLayeredGlass", "optical=active radiusDp=$localBackdropBlurDp")
            }
        }
        effectWidth = width
        effectHeight = height
    }

    internal companion object {
        const val OPTICAL_BLUR_RADIUS_DP = 2.4f
        const val TRANSIENT_FALLBACK_BLUR_DP = 8f
        const val UNWARP_AGSL = """
// Inverse of x -> x + k*(1-x*x); stable also at k=0.
float2 unwarp(float2 x, float2 k) {
    float2 z = x - k;
    return 2.0 * z / (1.0 + sqrt(max(float2(0.0), 1.0 - 4.0 * k * z)));
}
"""

        // Both shells share the original lens and reflected light. Only the shape field differs.
        const val GLASS_LENS_AGSL = """
half4 shadeGlass(float2 p, float2 n, float depth, float band, float contentPass, float2 contentScale) {
    if (depth >= band) return backdrop.eval(p);
    float t = 1.0 - smoothstep(0.0, band, depth);
    float3 normal = normalize(float3(n * (1.45 * t), 1.0));
    // Physical displacement, in local pixels. The surface transform scales this
    // band with the visible pill, preserving the same flat-core fraction.
    float u = depth / band;
    float rise = smoothstep(0.0, 0.20, u);
    float vfall = clamp((u - 0.20) / 0.80, 0.0, 1.0);
    // Integral of a trapezoidal velocity: zero slope at both ends, with a
    // bounded slope through the middle to avoid folding the sampled image.
    float shoulder = 0.13;
    float lead = min(vfall, shoulder);
    float tail = max(vfall - (1.0 - shoulder), 0.0);
    float fall = (lead * lead / (2.0 * shoulder) + max(vfall - shoulder, 0.0)
                 - tail * tail / (2.0 * shoulder)) / (1.0 - shoulder);
    float peakSlope = 1.45 / sqrt(1.0 + 1.45 * 1.45);
    float bend = min(16.0 * density, band * 0.78) * peakSlope * rise * (1.0 - fall);
    float curvature = 1.0 + 0.18 * abs(2.0 * n.x * n.y);
    bend *= opticalGain;
    if (contentPass > 0.0) return backdrop.eval(p - n * bend * contentPass / contentScale);
    half4 c = backdrop.eval(p - n * bend * curvature);
    float light = dot(n, float2(-0.48,-0.877));
    float rim = exp(-depth / max(1.35 * density, 0.01));
    // Rim highlight: wider and brighter, strongest on the lit top-left / bottom-right edges.
    float glint = rim * (0.20 + 0.30 * abs(light));
    float shade = 0.10 * t * (1.0-rim) * max(-light,0.0);
    c.rgb = mix(c.rgb * half(1.0-shade), half3(c.a), half(glint));
    return c;
}
"""

        const val REFRACTION_AGSL = """
uniform shader backdrop;
uniform float2 viewSize;
uniform float2 surfaceCenter;
uniform float density;
uniform float corner;
uniform float contentPass;
uniform float2 contentScale;
uniform float clipContour;
uniform float2 contourWarp;
uniform float opticalGain;
""" + UNWARP_AGSL + GLASS_LENS_AGSL + """

half4 main(float2 p) {
    float2 h = viewSize * 0.5;
    float2 v = p * contentScale - surfaceCenter;
    float2 normalized = v / max(h, float2(0.5));
    // The warp preserves the rectangular bounds; reject outside before inversion.
    if (abs(normalized.x) > 1.0 || abs(normalized.y) > 1.0) {
        if (clipContour > 0.5) return half4(0.0);
        return backdrop.eval(p);
    }
    // Uniform fast path: no inverse warp or normal correction for round-rect motion.
    bool warped = contourWarp.x != 0.0 || contourWarp.y != 0.0;
    float2 original = normalized;
    if (warped) {
        original = unwarp(normalized, contourWarp);
        v = original * h;
    }
    float2 q = abs(v) - (h - corner);
    float2 arc = max(q, 0.0);
    float arcLength = length(arc);
    float depth = corner - arcLength - min(max(q.x, q.y), 0.0);
    float band = min(16.0 * density, 0.68 * min(min(h.x,h.y), max(corner, density)));
    if (depth < 0.0) {
        if (clipContour > 0.5) return half4(0.0);
        return backdrop.eval(p);
    }
    if (depth >= band) return backdrop.eval(p);

    float2 n = arcLength > 0.001 ? arc / arcLength :
        (q.x > q.y ? float2(1,0) : float2(0,1));
    n *= sign(v);
    // Transform the surface normal by the inverse transpose of the warp Jacobian.
    if (warped) n = normalize(n / max(float2(0.6), 1.0 - 2.0 * contourWarp * original));
    return shadeGlass(p, n, depth, band, contentPass, contentScale);
}
"""
    }
}
