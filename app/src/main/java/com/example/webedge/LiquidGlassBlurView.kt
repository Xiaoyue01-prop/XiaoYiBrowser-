package com.example.webedge

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import eightbitlab.com.blurview.SummitBackdrop

/** A local optical layer referencing the target's existing, live GPU display list. */
internal class LiquidGlassBlurView(
    context: Context,
    private val target: BlurTarget,
    private val density: Float,
    private val presetRadius: Float
) : BlurView(context) {
    private val lens = RenderNode("Summit optical glass")
    private val localToWindow = Matrix()
    private val targetToWindow = Matrix()
    private val windowToLocal = Matrix()
    private val mapping = Matrix()
    private val recordedMapping = Matrix()
    private val screenLocation = IntArray(2)
    private val otherLocation = IntArray(2)
    private val rootMatrix = Matrix()
    private val origin = FloatArray(2)
    private val hostOutline = Outline()
    private var shader: RuntimeShader? = null
    private var failed = false
    private var ready = false
    private var tint = Color.TRANSPARENT
    private var recordedTint = 0
    private var radius = -1f
    private var targetTree: ViewTreeObserver? = null
    private val targetDraw = ViewTreeObserver.OnDrawListener { postInvalidateOnAnimation() }
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        if (isShown && syncLayer()) invalidate()
        true
    }

    fun setMaterialTint(color: Int) {
        tint = color
        setOverlayColor(color) // Also keep the BlurView fallback current.
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // The optical draw path supplies its own background pass. Keep the Android clip in sync.
        background?.setBounds(0, 0, w, h)
        invalidateOutline()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(preDraw)
        if (rootView !== target.rootView) {
            targetTree = target.viewTreeObserver.also { it.addOnDrawListener(targetDraw) }
        }
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(preDraw)
        targetTree?.takeIf { it.isAlive }?.removeOnDrawListener(targetDraw)
        targetTree = null
        lens.discardDisplayList()
        ready = false
        super.onDetachedFromWindow()
    }

    private fun windowOrigin(root: View, out: IntArray) {
        root.getLocationOnScreen(out)
        rootMatrix.reset()
        root.transformMatrixToGlobal(rootMatrix)
        origin.fill(0f)
        rootMatrix.mapPoints(origin)
        out[0] -= Math.round(origin[0])
        out[1] -= Math.round(origin[1])
    }

    private fun syncLayer(): Boolean {
        val source = SummitBackdrop.displayList(target)
        if (failed || !isHardwareAccelerated || width <= 0 || height <= 0 ||
            !target.isAttachedToWindow || !source.hasDisplayList()) return deactivate()

        localToWindow.reset()
        transformMatrixToGlobal(localToWindow)
        if (!localToWindow.invert(windowToLocal)) return deactivate()
        targetToWindow.reset()
        target.transformMatrixToGlobal(targetToWindow)
        if (rootView !== target.rootView) {
            windowOrigin(rootView, screenLocation)
            windowOrigin(target.rootView, otherLocation)
            targetToWindow.postTranslate((otherLocation[0] - screenLocation[0]).toFloat(),
                (otherLocation[1] - screenLocation[1]).toFloat())
        }
        mapping.setConcat(windowToLocal, targetToWindow)
        var corner = presetRadius.coerceAtMost(minOf(width, height) * 0.5f)
        val host = parent as? View
        if (host != null && host.clipToOutline && host.width == width && host.height == height) {
            hostOutline.setEmpty()
            host.outlineProvider?.getOutline(host, hostOutline)
            if (hostOutline.radius >= 0f && !hostOutline.isEmpty) {
                corner = hostOutline.radius.coerceIn(0f, minOf(width, height) * 0.5f)
            }
        }
        val geometryChanged = lens.width != width || lens.height != height || corner != radius
        if (ready && !geometryChanged && mapping == recordedMapping && tint == recordedTint) return false
        try {
            if (geometryChanged || shader == null) {
                val program = shader ?: RuntimeShader(REFRACTION_AGSL).also {
                    it.setFloatUniform("density", density)
                    shader = it
                }
                program.setFloatUniform("viewSize", width.toFloat(), height.toFloat())
                program.setFloatUniform("corner", corner)
                lens.setPosition(0, 0, width, height)
                lens.setRenderEffect(RenderEffect.createRuntimeShaderEffect(program, "backdrop"))
                if (radius != corner) {
                    (background as? GradientDrawable)?.cornerRadius = corner
                    (foreground as? GlassSystem.MorphCornerRadiusTarget)?.setMorphCornerRadiusPx(corner)
                    invalidateOutline()
                }
                radius = corner
            }
            val recording = lens.beginRecording()
            try {
                recording.save()
                recording.concat(mapping)
                recording.drawRenderNode(source)
                recording.restore()
                val alpha = Color.alpha(tint) / 3
                recording.drawColor((tint and 0x00ffffff) or (alpha shl 24))
            } finally {
                lens.endRecording()
            }
            recordedTint = tint
            recordedMapping.set(mapping)
            ready = true
            return true
        } catch (error: RuntimeException) {
            failed = true
            Log.w("LiquidGlass", "GPU backdrop unavailable", error)
            return deactivate()
        }
    }

    private fun deactivate(): Boolean {
        val wasReady = ready
        ready = false
        return wasReady
    }

    override fun draw(canvas: Canvas) {
        if (canvas.isHardwareAccelerated) {
            if (!ready) syncLayer()
            if (!ready) {
                super.draw(canvas)
                return
            }
            canvas.drawRenderNode(lens)
        } else {
            // Software snapshots use the adaptive tint without re-drawing the WebView into a bitmap.
            canvas.drawColor(tint)
        }
        background?.draw(canvas)
        dispatchDraw(canvas)
        onDrawForeground(canvas)
    }

    private companion object {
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
