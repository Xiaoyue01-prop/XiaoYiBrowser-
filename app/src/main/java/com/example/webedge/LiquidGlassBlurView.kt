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
    private val seabedGlass: Boolean = true
) : BlurView(context) {
    // Keep virtual dispatch for views with a target-aligned child sampler.
    override fun setupWith(rootView: BlurTarget): BlurViewFacade = setupWith(rootView, 4f, false)

    private var program: RuntimeShader? = null
    private var orbAccent: Int? = null
    private var orbTone: Int? = null
    private var lagX = 0f
    private var lagY = 0f

    // Only OrbMenu opts in, before attachment. Other round buttons keep their lens.
    internal fun enableOrbWater(accent: Int) {
        if (!seabedGlass || railFusion) return
        orbAccent = accent
        orbTone = GlassSystem.currentPageBackground()
    }

    internal fun updateOrbWater(tone: Int?, x: Float, y: Float) {
        if (orbAccent == null || (orbTone == tone && lagX == x && lagY == y)) return
        orbTone = tone
        lagX = x
        lagY = y
        if (opticalActive) updateOpticalEffect(force = true)
    }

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
            shader.setFloatUniform("search2Shape", frame.search2X, frame.search2Y, frame.search2RadiusX,
                frame.search2RadiusY)
            shader.setFloatUniform("railShape", frame.railX, frame.railY, frame.railHalfWidth,
                frame.railHalfHeight)
            shader.setFloatUniform("railScale", frame.railScaleX, frame.railScaleY)
            shader.setFloatUniform("railWarp", frame.railWarpX, frame.railWarpY)
            shader.setFloatUniform("railCorner", frame.railCorner)
            shader.setFloatUniform("smoothing", frame.smoothing)
            shader.setFloatUniform("opticalGain", frame.opticalGain)
            val railRadius = minOf(frame.railCorner, frame.railHalfWidth, frame.railHalfHeight)
            setWaterGeometry(shader, 2f * frame.railHalfWidth, 2f * frame.railHalfHeight, railRadius)
            // The stretched search button is a circle in its own sampling space.
            val radius = frame.searchRadiusX
            setWaterGeometry(shader, 2f * radius, 2f * radius, radius, search = true)
            shader.setFloatUniform("samplerSize", width.toFloat(), height.toFloat())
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
        lagX = 0f
        lagY = 0f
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
                when {
                    orbAccent != null -> ORB_REFRACTION_AGSL
                    seabedGlass -> SEABED_REFRACTION_AGSL
                    else -> REFRACTION_AGSL
                }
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
            val radius = (contour?.radius ?: presetRadius).coerceIn(0f, minOf(w, h) * .5f)
            program.setFloatUniform("corner", radius)
            if (seabedGlass) {
                val accent = orbAccent
                val round = if (accent == null) 0f else {
                    val t = ((2f * radius / maxOf(w, h, 1f) - .8f) * 5f).coerceIn(0f, 1f)
                    t * t * (3f - 2f * t)
                }
                setWaterGeometry(program, w, h, radius, round = round)
                if (accent != null) {
                    program.setFloatUniform("orbMotion", lagX, lagY, round)
                    program.setColorUniform("accentLight", accent)
                    program.setColorUniform("pageLight", orbTone ?: Color.TRANSPARENT)
                }
            }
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

    // Interpolate the square and dock fits in contour space, including during a morph.
    // Scale the thickness and shoulder together so a large menu keeps a flat center.
    private fun setWaterGeometry(
        shader: RuntimeShader, w: Float, h: Float, radius: Float, search: Boolean = false, round: Float = 0f
    ) {
        val short = minOf(w, h).coerceAtLeast(1f)
        val aspect = ((1f - short / maxOf(w, h, short)) / .76547f).coerceIn(0f, 1f)
        val curve = ((radius / short - .137097f) / .228654f).coerceIn(0f, 1f)
        val z = .7f * aspect + .3f * curve
        fun blend(a: Float, b: Float) = a + (b - a) * z

        // Smooth fourth-order saturation. 42 dp is a visual calibration (~2.45
        // nominal water capillary lengths), not a hard displacement limit.
        val ratio = blend(.191995f, .234037f)
        val t = short * ratio / (42f * density)
        val scale = short / kotlin.math.sqrt(kotlin.math.sqrt(1f + t * t * t * t))
        val band = scale * ratio
        val amplitude = scale * blend(.263060f, .582589f)
        val guide = minOf(short * .5f, maxOf(.85f * amplitude, 1.18f * band,
            radius + band * blend(.475001f, .572445f)))
        // Angular means of sin²(2θ) and sin²(2θ)cos²(2θ) are 1/2 and 1/8.
        // Interpolate the entire amplitude polynomial as the disc becomes a card.
        val a = blend(.063912f, .059881f)
        val beta = blend(.000846f, .366042f)
        val mean = 1f + round * (.5f * a + .125f * beta)
        val angular = (1f - round) / mean
        shader.setFloatUniform(if (search) "searchProfile" else "waterProfile",
            amplitude * mean, band, blend(8.108933f, 7.126489f),
            blend(-7.745603f, -7.780378f))
        shader.setFloatUniform(if (search) "searchGuide" else "waterGuide", blend(5.599765f, 7.701014f), guide,
            scale * blend(.009685f, .008396f), a * angular)
        shader.setFloatUniform(if (search) "searchShapeFit" else "waterShape", beta * angular, z)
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

        private const val CONTOUR_START_AGSL = """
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

"""

        private const val REFRACTION_CONTOUR_AGSL = CONTOUR_START_AGSL + """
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

        // F-Water Fast. Single interface, air to water (1.333), relative to
        // glass (1.500). Edge incidence 85 degrees. Opaque or premultiplied input.
        const val WATER_LENS_AGSL = """
uniform float4 waterProfile;
uniform float4 waterGuide;
uniform float2 waterShape;

float2 smoothPositive(float2 x, float width) {
    float2 e = max(float2(width) - abs(x), 0.0);
    return max(x, 0.0) + e * e * (0.25 / width);
}

// Return the local displacement and the incidence parameter for the glint.
float3 waterRay(float2 v, float2 h, float depth, float4 profile, float4 params, float angular) {
    float band = profile.y;
    // Rotate the inward sampling direction before the visible corner starts.
    float2 b = h - params.y;
    float2 guide = smoothPositive(v - b, params.z) - smoothPositive(-v - b, params.z);
    float m = max(length(guide), 0.00001);
    float2 n = guide / m;
    float f = 2.0 * n.x * n.y;
    f *= f;
    float amplitude = profile.x * (1.0 + f * (params.w + angular * (1.0 - f)));
    float u = depth / band;
    float s = (1.0-u)*(1.0-u) / (1.0+u*(profile.z+u*(profile.w+u*params.x)));

    // Snell ratio before the smooth travel limit avoids a second fold at the lip.
    float kD = 0.74943736 + s*s*(0.10564468-0.03651614*s)/(1.0+s*(-0.27998661+1.12373652*s));
    float travel = amplitude * s * kD * opticalGain;
    if (u < 0.5) {
        float cap = max(0.0, 0.995*m - 0.16*depth);
        float width = 0.025 * band;
        float e = max(0.0, width - abs(travel - cap));
        travel = min(travel, cap) - 0.25 * e * e / width;
    }

    return float3(-n * travel, s);
}

// Both single and fused surfaces blend coverage only once, at the outer rim.
half4 waterSample(float2 p, float2 source, float depth, float band, float s, float z, float ny2) {
    half4 color = backdrop.eval(source);
    // Rim fit measured in capture pixels at nominal 3x. Keep small contours clear.
    float unitPx = min(density / 3.0, band / 4.23);
    float d = depth / unitPx;
    float edge = mix(1.69, 1.71, z);
    if (d < edge) {
        color = mix(backdrop.eval(p), color, half(smoothstep(mix(-0.22,-0.76,z), edge, d)));
    }
    float endLight = mix(4.23, 3.27, z);
    if (d < endLight) {
        float light = (mix(2.24,8.79,z) + mix(65.25,50.17,z)*ny2) / 255.0;
        light *= smoothstep(mix(-0.54,-1.43,z), mix(1.63,1.07,z), d)
               * (1.0 - smoothstep(0.0, endLight, d));
        // Angle-dependent Fresnel ratio applies only to reflected light.
        float kR = 0.50932970 + s*s*s*s*(3.4657465-1.3474232*s)
                 / (1.0+s*(-2.27729431+s*(3.28332514+2.77713884*s)));
        float3 base = float3(color.rgb);
        float alpha = float(color.a);
        float3 lit = base + min(alpha * light, alpha - max(base.r, max(base.g, base.b)));
        color.rgb = half3(sqrt(mix(base * base, lit * lit, kR)));
    }
    return color;
}
"""

        private const val WATER_START_AGSL = REFRACTION_UNIFORMS_AGSL + WATER_LENS_AGSL + """
float glassBand(float2 h) {
    return waterProfile.y;
}
""" + CONTOUR_START_AGSL + """
    float3 ray = waterRay(v, h, depth, waterProfile, waterGuide, waterShape.x);
"""

        private const val WATER_SOURCE_AGSL = """
    // Transport the full sampling point through the same bounded contour warp.
    float2 source = v + ray.xy;
    if (warped) {
        float2 local = source / max(h, float2(0.5));
        source += h * contourWarp * (1.0 - local * local);
    }
    float ny2 = arc.y * arc.y / max(0.00001, dot(arc, arc));
    half4 result = waterSample(p, (source + surfaceCenter) / contentScale, depth, band, ray.z, waterShape.y, ny2);
"""

        private const val SEABED_REFRACTION_AGSL = WATER_START_AGSL + WATER_SOURCE_AGSL + """
    return result;
}
"""

        private const val ORB_REFRACTION_AGSL = """
uniform float3 orbMotion;
layout(color) uniform half4 accentLight;
layout(color) uniform half4 pageLight;
""" + WATER_START_AGSL + """
    float2 normal = v / max(length(v), 0.001);
    float u = depth / band;
    float fall = 1.0 - u;
    // Zero at both shoulders, with a peak at one quarter of the band.
    float inertia = dot(orbMotion.xy, normal) * orbMotion.z * 9.48148148 * u * fall*fall*fall;
    ray.xy -= normal * inertia;
""" + WATER_SOURCE_AGSL + """
    if (u < 0.35 && result.a > 0.0 && orbMotion.z > 0.0) {
        // Recover incidence from the unguarded profile, then reflect the view
        // vector into a two-lobe studio environment driven by the UI palette.
        float k = 0.945137354 * ray.z;
        float l = 1.5 - sqrt(1.0 + k*k);
        float c = l / length(float2(l, 1.5*k));
        float3 reflected = float3(normal * (2.0*c*sqrt(max(0.0, 1.0-c*c))), 2.0*c*c-1.0);
        float key = pow(max(0.0, dot(reflected, float3(-0.48,-0.48,-0.7343))), 9.0);
        float fill = pow(max(0.0, dot(reflected, float3(0.48,-0.36,-0.8))), 13.0);
        float3 accent = toLinearSrgb(float3(accentLight.rgb));
        float3 page = toLinearSrgb(float3(pageLight.rgb));
        float3 env = key * accent * float(accentLight.a) + fill * page * float(pageLight.a);
        float n2 = 1.333 * 1.333;
        float w = sqrt(n2 - 1.0 + c*c);
        float rs = (c-w)/(c+w);
        float rp = (n2*c-w)/(n2*c+w);
        float mixLight = 0.10 * (rs*rs + rp*rp) * orbMotion.z * (1.0-smoothstep(0.0,0.35,u));
        float alpha = float(result.a);
        float3 base = toLinearSrgb(float3(result.rgb) / alpha);
        float3 lit = base + mixLight * max(env-base, 0.0);
        result.rgb = half3(fromLinearSrgb(lit) * alpha);
    }
    return result;
}
"""
    }
}
