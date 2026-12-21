package com.example.webedge

import com.example.webedge.RenderingCounters.Event

import android.content.Context
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.util.Log
import kotlin.math.roundToInt
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import eightbitlab.com.blurview.BlurViewFacade

/**
 * V2.1: let BlurView own backdrop recording and composition. The optional optical
 * pass affects only this glass view, never the source BlurTarget or WebView.
 * Glass foreground controls must remain siblings, as in GlassSystem's factories.
 */
internal open class LiquidGlassBlurView(
    context: Context,
    private val density: Float,
    private val presetRadius: Float,
    private val railFusion: Boolean = false,
    private val seabedGlass: Boolean = false
) : BlurView(context) {
    // Keep virtual dispatch for views with a target-aligned child sampler.
    override fun setupWith(rootView: BlurTarget): BlurViewFacade = setupWith(rootView, 4f, false)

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
    // Fusion temporarily removes its effect while retaining its calibrated material.
    private var effectInstalled = false
    private var opticalActive = false
    private var opticalFailed = false
    private var effectWidth = 0
    private var effectHeight = 0
    private var fallbackBlurDp = GlassSystem.GLASS_BLUR_RADIUS_DP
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
    internal val menuTabsUsesOptics get() = opticalActive
    internal var menuTabsOverlayColor = Color.TRANSPARENT
        private set

    // Match menu optics. Only the non-optical fallback needs extra text contrast.
    fun useTransientFallback() {
        fallbackBlurDp = TRANSIENT_FALLBACK_BLUR_DP
        if (!opticalActive) setBlurRadius((localBackdropBlurDp ?: fallbackBlurDp) * density)
    }

    open fun setMovingContour(contour: LiquidGeometry.Contour?, gain: Float = 1f) {
        if (movingContour == contour && movingGain == gain) return
        movingContour = contour
        movingGain = if (contour != null) gain else 1f
        if (opticalActive) updateOpticalEffect(force = true)
    }

    private var opticalRgb = 0

    fun setMaterialTint(color: Int, opticalRgb: Int = 0) {
        this.opticalRgb = opticalRgb
        tint = color
        applyMaterialTint()
    }

    fun setFusionFrame(frame: RailFusionRenderer.Frame, rim: Int): Boolean {
        if (!railFusion || opticalFailed || !isHardwareAccelerated || width <= 0 || height <= 0) return false
        if (DeveloperTools.ENABLED && program == null) RenderingCounters.add(Event.OPTICAL_SHADER_ATTEMPT)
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
        if (railFusion) removeOpticalEffect()
    }

    private fun applyMaterialTint() {
        val alpha = Color.alpha(tint)
        // A layered backdrop must not silently become a high-alpha solid-looking
        // panel when the optional AGSL pass is unavailable. The managed blur still
        // samples the composite; keep its tint translucent on this path as well.
        // Other glass surfaces and the source tint during morph remain unchanged.
        val materialAlpha = when {
            opticalActive -> ((alpha * OPTICAL_TINT_SCALE).roundToInt() * localBackdropTintScale).roundToInt()
            localBackdropBlurDp != null -> (alpha * .35f * localBackdropTintScale).roundToInt()
            else -> alpha
        }
        val rgb = if (opticalActive) opticalRgb else tint and 0x00ffffff
        val material = rgb or (materialAlpha shl 24)
        val overlay = sourceColor?.let { GlassTonePalette.blend(material, it, sourceWeight) } ?: material
        if (MenuTabsTrace.ENABLED) menuTabsOverlayColor = overlay
        setOverlayColor(overlay)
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

    private fun removeOpticalEffect() {
        if (!effectInstalled) return
        setRenderEffect(null)
        effectInstalled = false
        if (DeveloperTools.ENABLED) RenderingCounters.add(Event.OPTICAL_EFFECT_CLEAR)
    }

    private fun clearOpticalEffect() {
        removeOpticalEffect()
        if (opticalActive) {
            setBlurRadius((localBackdropBlurDp ?: fallbackBlurDp) * density)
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
        if (DeveloperTools.ENABLED && program == null) RenderingCounters.add(Event.OPTICAL_SHADER_ATTEMPT)
        try {
            val program = program ?: RuntimeShader(
                if (seabedGlass) SEABED_REFRACTION_AGSL else REFRACTION_AGSL
            ).also { shader ->
                this.program = shader
                shader.setFloatUniform("density", density)
                if (!seabedGlass) shader.setFloatUniform("contentPass", 0f)
                shader.setFloatUniform("contentScale", 1f, 1f)
            }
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
        effectInstalled = true
        if (DeveloperTools.ENABLED) RenderingCounters.add(Event.OPTICAL_EFFECT_INSTALL)
        if (!opticalActive) {
            opticalActive = true
            setBlurRadius((localBackdropBlurDp ?: OPTICAL_BLUR_RADIUS_DP) * density)
            applyMaterialTint()
            if (localBackdropBlurDp != null) {
                Log.d("SummitLayeredGlass", "optical=active radiusDp=$localBackdropBlurDp")
            }
        }
        effectWidth = width
        effectHeight = height
    }

    internal companion object {
        const val OPTICAL_BLUR_RADIUS_DP = 0.60f
        private const val OPTICAL_TINT_SCALE = 0.20f
        const val TRANSIENT_FALLBACK_BLUR_DP = 8f
        const val UNWARP_AGSL = """
// Inverse of x -> x + k*(1-x*x); stable also at k=0.
float2 unwarp(float2 x, float2 k) {
    float2 z = x - k;
    return 2.0 * z / (1.0 + sqrt(max(float2(0.0), 1.0 - 4.0 * k * z)));
}
"""

        private const val GLASS_PROFILE_AGSL = """
float bendProfile(float u, float peakDepth) {
    float rise = smoothstep(0.0, peakDepth, u);
    float vfall = clamp((u - peakDepth) / (1.0 - peakDepth), 0.0, 1.0);
    // Integral of a trapezoidal velocity: zero slope at both ends, with a
    // bounded slope through the middle to avoid folding the sampled image.
    float shoulder = 0.13;
    float lead = min(vfall, shoulder);
    float tail = max(vfall - (1.0 - shoulder), 0.0);
    float fall = (lead * lead / (2.0 * shoulder) + max(vfall - shoulder, 0.0)
                 - tail * tail / (2.0 * shoulder)) / (1.0 - shoulder);
    return rise * (1.0 - fall);
}
"""

        const val GLASS_LENS_AGSL = GLASS_PROFILE_AGSL + """
half4 shadeGlass(float2 p, float2 n, float depth, float band, float contentPass, float2 contentScale) {
    if (depth >= band) return backdrop.eval(p);
    float t = 1.0 - smoothstep(0.0, band, depth);
    // Keep displacement below the inner shoulder length (0.80 * 0.87)
    // even during fusion. A uniform radial offset keeps circular edges smooth.
    const float bendRatio = 0.52;
    float bend = band * min(bendRatio * opticalGain, 0.66) * bendProfile(depth / band, 0.20);
    if (contentPass > 0.0) return backdrop.eval(p - n * bend * contentPass / contentScale);
    half4 c = backdrop.eval(p - n * bend);
    float light = dot(n, float2(-0.707107, -0.707107));
    float rim = exp(-depth / max(0.65 * density, 0.01));
    float glint = rim * (0.025 + 0.105 * light * light);
    float shade = 0.055 * t * (1.0-rim) * max(-light,0.0);
    c.rgb = mix(c.rgb * half(1.0-shade), half3(c.a), half(glint));
    return c;
}
"""

        private const val REFRACTION_UNIFORMS_AGSL = """
uniform shader backdrop;
uniform float2 viewSize;
uniform float2 surfaceCenter;
uniform float density;
uniform float corner;
uniform float2 contentScale;
uniform float clipContour;
uniform float2 contourWarp;
uniform float opticalGain;
""" + UNWARP_AGSL

        private const val REFRACTION_CONTOUR_AGSL = """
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
    float band = glassBand(h);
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
    return shadeSurface(p, n, depth, band);
}
"""

        const val REFRACTION_AGSL = REFRACTION_UNIFORMS_AGSL + """
uniform float contentPass;
""" + GLASS_LENS_AGSL + """
float glassBand(float2 h) {
    // 32% of the local radius, capped proportionally for larger surfaces.
    return min(7.53 * density, 0.32 * min(min(h.x, h.y), max(corner, density)));
}

half4 shadeSurface(float2 p, float2 n, float depth, float band) {
    return shadeGlass(p, n, depth, band, contentPass, contentScale);
}
""" + REFRACTION_CONTOUR_AGSL

        private const val SEABED_REFRACTION_AGSL = REFRACTION_UNIFORMS_AGSL + GLASS_PROFILE_AGSL + """
float glassBand(float2 h) {
    // Use the current contour's short side, so lengthening the pill has no effect.
    float band = 0.32 * min(h.x, h.y);
    float cap = 22.0 * density;
    // Ease into the cap so the band's rate of growth is continuous during a morph.
    float shoulder = 4.0 * density;
    float blend = max(shoulder - abs(band - cap), 0.0);
    return min(band, cap) - blend * blend / (4.0 * shoulder);
}

half4 shadeSurface(float2 p, float2 n, float depth, float band) {
    // Cap travel independently of band width. The ratio keeps the inward sample
    // mapping monotonic even on small contours during the morph (0.70 * 0.87
    // of the band is available for the return).
    float peak = min(3.8 * density, band * min(0.52 * opticalGain, 0.59));
    half4 c = backdrop.eval(p - n * peak * bendProfile(depth / band, 0.30));
    // Bring out the sampled hue around the whole perimeter, fading into the core.
    // This operates on premultiplied color from the same single backdrop sample.
    half luma = dot(c.rgb, half3(0.2126, 0.7152, 0.0722));
    half chroma = half(0.16 * (1.0 - smoothstep(0.0, band, depth)));
    c.rgb = clamp(c.rgb + chroma * (c.rgb - half3(luma)), half3(0.0), half3(c.a));
    return c;
}
""" + REFRACTION_CONTOUR_AGSL
    }
}
