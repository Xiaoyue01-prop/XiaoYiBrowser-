package com.example.webedge

// Signed distance + outward gradient. The polynomial smooth minimum has a continuous
// gradient where it meets either primitive, and its zero set supplies the only rim.
internal const val RAIL_FUSION_AGSL = """
uniform shader backdrop;
uniform float density;
uniform float opticalGain;
uniform float4 searchShape;
uniform float4 railShape;
uniform float2 railScale;
uniform float2 railWarp;
uniform float railCorner;
uniform float smoothing;
layout(color) uniform half4 rimTint;
""" + LiquidGlassBlurView.UNWARP_AGSL + LiquidGlassBlurView.GLASS_LENS_AGSL + """

float3 searchField(float2 p) {
    float2 uv = (p - searchShape.xy) / searchShape.zw;
    float r = length(uv);
    return float3((r - 1.0) * searchShape.z,
        (uv / max(r, 0.001)) * searchShape.z / searchShape.zw);
}

float3 railField(float2 p) {
    float2 h = railShape.zw;
    float2 uv = (p - railShape.xy) / (railScale * h);
    // The warp maps [-1,1] onto itself. Extend linearly outside the shape
    // with the same tangent so distances remain valid across the bridge.
    float2 edge = clamp(uv, float2(-1.0), float2(1.0));
    float2 original = unwarp(edge, railWarp);
    float2 jacobian = 1.0 - 2.0 * railWarp * original;
    float2 local = (original + (uv - edge) / jacobian) * h;
    float2 q = abs(local) - (h - railCorner);
    float2 arc = max(q, 0.0);
    float r = length(arc);
    float2 n = r > 0.001 ? arc / r : (q.x > q.y ? float2(1, 0) : float2(0, 1));
    return float3(r + min(max(q.x, q.y), 0.0) - railCorner, n * sign(local) / (railScale * jacobian));
}

half4 main(float2 p) {
    float3 a = searchField(p);
    float3 b = railField(p);
    float weight = clamp(0.5 + (b.x - a.x) / (2.0 * max(smoothing, 0.001)), 0.0, 1.0);
    float3 shell = mix(b, a, weight);
    shell.x -= smoothing * weight * (1.0 - weight);
    float slope = length(shell.yz);
    float depth = -shell.x / max(slope, 0.001);
    if (slope < 0.65) {
        // The opposing gradients cancel in the neck. A second-order distance there
        // keeps the flat interior from looking like an edge across the join.
        float radius = min(searchShape.z, railShape.z);
        float quadratic = -2.0 * shell.x /
            max(slope + sqrt(slope * slope + 2.0 * abs(shell.x) / radius), 0.001);
        depth = mix(quadratic, depth, smoothstep(0.25, 0.65, slope));
    }
    if (depth <= -0.5) return half4(0.0);

    float2 normal = shell.yz / max(slope, 0.22);
    float railRadius = min(min(railShape.z, railShape.w), max(railCorner, density));
    // 32% of the local radius, capped proportionally for larger surfaces.
    float band = min(7.53 * density, 0.32 * mix(railRadius, min(searchShape.z, searchShape.w), weight));
    half4 glass = shadeGlass(p, normal, max(depth, 0.0), band, 0.0, float2(1.0));
    half rim = rimTint.a * half(1.0 - smoothstep(0.5 * density, 1.25 * density, depth));
    glass = mix(glass, half4(rimTint.rgb, 1.0), rim);
    return glass * half(smoothstep(-0.5, 0.5, depth));
}
"""
