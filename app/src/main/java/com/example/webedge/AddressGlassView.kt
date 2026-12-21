package com.example.webedge

import android.content.Context
import android.graphics.Matrix
import android.view.ViewTreeObserver
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurViewFacade

/** The pill clips a single managed sampler whose axes and origin coincide with the target. */
internal class AddressGlassView(
    context: Context, density: Float, radius: Float, private val target: BlurTarget,
    private val samplerScale: Float = 4f,
    seabedGlass: Boolean = false
) : LiquidGlassBlurView(context, density, radius, seabedGlass = seabedGlass) {
    private val sampler = object : AlignedBlurView(context) {
        // The draw-time animation matrix pins this child's visual origin to the target.
        // View's layout location can omit that matrix. BlurView 3.2 uses this method
        // to subtract origins; both origins must agree or it translates a second time.
        override fun getLocationOnScreen(outLocation: IntArray) = target.getLocationOnScreen(outLocation)
    }
    private val glassGlobal = Matrix()
    private val targetGlobal = Matrix()
    private val inverse = Matrix()
    private val targetToGlass = Matrix()
    private val applied = Matrix()
    private var observer: ViewTreeObserver? = null
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        alignSampler()
        true
    }

    init {
        sampler.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(sampler)
    }

    // Only the child calls setupWith. The enclosing view owns the pill outline, rim and AGSL.
    override fun setupWith(rootView: BlurTarget): BlurViewFacade = sampler.setupWith(rootView, samplerScale, false)
    override fun setBlurRadius(radius: Float): BlurViewFacade = sampler.setBlurRadius(radius)
    override fun setOverlayColor(color: Int): BlurViewFacade = sampler.setOverlayColor(color)
    override fun setBlurEnabled(enabled: Boolean): BlurViewFacade = sampler.setBlurEnabled(enabled)
    override fun setBlurAutoUpdate(enabled: Boolean): BlurViewFacade = sampler.setBlurAutoUpdate(enabled)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        observer = viewTreeObserver.also { it.addOnPreDrawListener(preDraw) }
    }

    override fun onDetachedFromWindow() {
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(preDraw)
        observer = null
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        alignSampler()
    }

    private fun alignSampler() {
        if (!target.isAttachedToWindow || target.width <= 0 || target.height <= 0 ||
            windowToken != target.windowToken) return
        LiveAffineCoordinates.toGlobal(this, glassGlobal)
        LiveAffineCoordinates.toGlobal(target, targetGlobal)
        if (!LiveAffineCoordinates.mapBetweenGlobals(targetGlobal, glassGlobal, inverse, targetToGlass)) return
        if (sampler.width != target.width || sampler.height != target.height) {
            sampler.layout(0, 0, target.width, target.height)
        }
        if (targetToGlass != applied) {
            sampler.animationMatrix = targetToGlass
            applied.set(targetToGlass)
            invalidate()
        }
    }
}
