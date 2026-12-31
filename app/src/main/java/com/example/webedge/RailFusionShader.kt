package com.example.webedge

// Signed distance + outward gradient. The polynomial smooth minimum has a continuous
// gradient where it meets either primitive, and its zero set supplies the only rim.
internal const val RAIL_FUSION_AGSL = """
uniform shader backdrop;
uniform float density;
uniform float opticalGain;
uniform float4 searchShape;
uniform float4 search2Shape;
uniform float4 railShape;
uniform float2 railScale;
uniform float2 railWarp;
uniform float railCorner;
uniform float smoothing;
uniform float2 samplerSize;
uniform float4 searchProfile;
uniform float4 searchGuide;
uniform float2 searchShapeFit;
layout(color) uniform half4 rimTint;
""" + LiquidGlassBlurView.UNWARP_AGSL + LiquidGlassBlurView.WATER_LENS_AGSL + """

float3 circleField(float2 p, float4 shape) {
    float2 uv = (p - shape.xy) / shape.zw;
    float r = length(uv);
    return float3((r - 1.0) * shape.z,
        (uv / max(r, 0.001)) * shape.z / shape.zw);
}

float3 railField(float2 p, out float2 local, out float2 jacobian) {
    float2 h = railShape.zw;
    float2 uv = (p - railShape.xy) / (railScale * h);
    // The warp maps [-1,1] onto itself. Extend linearly outside the shape
    // with the same tangent so distances remain valid across the bridge.
    float2 edge = clamp(uv, float2(-1.0), float2(1.0));
    float2 original = unwarp(edge, railWarp);
    jacobian = 1.0 - 2.0 * railWarp * original;
    local = (original + (uv - edge) / jacobian) * h;
    float2 q = abs(local) - (h - railCorner);
    float2 arc = max(q, 0.0);
    float r = length(arc);
    float2 n = r > 0.001 ? arc / r : (q.x > q.y ? float2(1, 0) : float2(0, 1));
    return float3(r + min(max(q.x, q.y), 0.0) - railCorner, n * sign(local) / (railScale * jacobian));
}

half4 main(float2 p) {
    float4 activeSearch = searchShape;
    float3 a = circleField(p, searchShape);
    if (search2Shape.z > 0.5 && search2Shape.w > 0.5) {
        float3 c = circleField(p, search2Shape);
        if (c.x < a.x) {
            a = c;
            activeSearch = search2Shape;
        }
    }
    float2 local, jacobian;
    float3 b = railField(p, local, jacobian);
    float weight = clamp(0.5 + (b.x - a.x) / (2.0 * max(smoothing, 0.001)), 0.0, 1.0);
    float3 shell = mix(b, a, weight);
    shell.x -= smoothing * weight * (1.0 - weight);
    float slope = length(shell.yz);
    float depth = -shell.x / max(slope, 0.001);
    if (slope < 0.65) {
        // The opposing gradients cancel in the neck. A second-order distance there
        // keeps the flat interior from looking like an edge across the join.
        float radius = min(activeSearch.z, railShape.z);
        float quadratic = -2.0 * shell.x /
            max(slope + sqrt(slope * slope + 2.0 * abs(shell.x) / radius), 0.001);
        depth = mix(quadratic, depth, smoothstep(0.25, 0.65, slope));
    }
    if (depth <= -0.5) return half4(0.0);

    // Work in each primitive's own metric. Outside the bridge this matches
    // its standalone lens, even when the rail is scaled or warped.
    float railMetric = length(b.yz);
    float searchMetric = length(a.yz);
    float metric = max(0.25, mix(railMetric, searchMetric, weight));
    float d = max(depth, 0.0) * metric;
    float band = mix(waterProfile.y, searchProfile.y, weight);
    half4 glass;
    if (d >= band) {
        glass = backdrop.eval(p);
    } else {
        float u = d / band;
        float3 ray = float3(0.0);
        if (weight < 1.0) {
            float3 rail = waterRay(local, railShape.zw, u * waterProfile.y,
                                   waterProfile, waterGuide, waterShape.x);
            // Exact forward difference of the quadratic warp inside the rail.
            rail.xy *= railScale * (jacobian - railWarp * rail.xy / railShape.zw);
            ray = rail;
        }
        if (weight > 0.0) {
            float2 scale = activeSearch.zw / activeSearch.z;
            float3 search = waterRay((p - activeSearch.xy) / scale, float2(activeSearch.z),
                                     u * searchProfile.y, searchProfile, searchGuide, searchShapeFit.x);
            search.xy *= scale;
            ray = mix(ray, search, weight);
        }
        // Blend coordinates before sampling. Opposing gradients at the saddle
        // must not create a second bright rim or flip between distant texels.
        float coherence = smoothstep(0.0, 0.75, slope / metric);
        // Start damping before the gradients cancel. Restrict it to points
        // close to both shapes and restore the standalone ray on separation.
        float radius = max(0.001, min(activeSearch.z, railShape.z));
        float nearJoin = 1.0 - smoothstep(0.02, 0.60, max(a.x, b.x) / radius);
        float approaching = smoothstep(0.0, 0.23, smoothing / radius);
        coherence *= 1.0 - 0.84 * nearJoin * approaching;
        float2 source = clamp(p + coherence * ray.xy, float2(0.5), samplerSize - 0.5);
        float ny = shell.z / max(slope, 0.001);
        glass = waterSample(p, source, d, band, ray.z, mix(waterShape.y, searchShapeFit.y, weight),
                            ny * ny * coherence);
    }
    half rim = rimTint.a * half(1.0 - smoothstep(0.5 * density, 1.25 * density, depth));
    glass = mix(glass, half4(rimTint.rgb, 1.0), rim);
    return glass * half(smoothstep(-0.5, 0.5, depth));
}
"""
