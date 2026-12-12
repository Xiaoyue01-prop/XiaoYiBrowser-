package com.example.webedge

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout

/** A dock-sized sampler behind both buttons. The original views still own icons and input. */
internal class RailFusionRenderer(
    private val sampler: LiquidGlassBlurView,
    private val search: View,
    private val searchGlass: LiquidGlassBlurView,
    private val rail: View,
    private val railGlass: LiquidGlassBlurView,
    private val padding: Int,
) : GlassMorphRenderer.SurfaceEffect {
    class Frame {
        var searchX = 0f
        var searchY = 0f
        var searchRadiusX = 0f
        var searchRadiusY = 0f
        var railX = 0f
        var railY = 0f
        var railHalfWidth = 0f
        var railHalfHeight = 0f
        var railScaleX = 1f
        var railScaleY = 1f
        var railWarpX = 0f
        var railWarpY = 0f
        var railCorner = 0f
        var smoothing = 0f
        var opticalGain = 1f
    }

    private val geometry = RailFusionGeometry()
    private val frame = Frame()
    private var active = false

    var morphProgress = 1f
        private set

    fun placeSampler(offset: Int) {
        val base = (sampler.layoutParams as FrameLayout.LayoutParams).leftMargin
        sampler.offsetLeftAndRight(base + offset - sampler.left)
    }

    fun layout(position: DockLayout.Side, touch: Int, railGap: Int) {
        val lp = sampler.layoutParams as FrameLayout.LayoutParams
        val left = position.x - padding
        val bottom = position.bottom - padding
        val width = touch + 2 * padding
        val height = position.railHeight + railGap + touch + 2 * padding
        if (lp.width == width && lp.height == height && lp.leftMargin == left &&
            lp.bottomMargin == bottom) return
        lp.width = width
        lp.height = height
        lp.gravity = Gravity.LEFT or Gravity.BOTTOM
        lp.leftMargin = left
        lp.bottomMargin = bottom
        sampler.layoutParams = lp
    }

    override fun draw(contour: LiquidGeometry.Contour, progress: Float, velocity: Float): Boolean {
        morphProgress = progress
        if (search.visibility != View.VISIBLE || search.alpha < 1f || search.height == 0 ||
            !sampler.isAttachedToWindow || sampler.isLayoutRequested) {
            clear()
            return false
        }
        val searchHalfWidth = search.width * search.scaleX * .5f
        val searchHalfHeight = search.height * search.scaleY * .5f
        val searchY = originY(search) + searchHalfHeight
        val railBottom = originY(rail) + contour.bottom * rail.scaleY
        val gap = (searchY - searchHalfHeight - railBottom) / searchHalfHeight
        if (!geometry.update(progress, velocity, gap)) {
            clear()
            return false
        }

        val stretch = searchHalfHeight * geometry.upperStretch * .5f
        frame.searchX = originX(search) + searchHalfWidth
        frame.searchY = searchY - stretch
        frame.searchRadiusX = searchHalfWidth * geometry.radiusXScale
        frame.searchRadiusY = searchHalfHeight + stretch
        frame.railX = originX(rail) + (contour.left + contour.right) * .5f * rail.scaleX
        frame.railY = originY(rail) + (contour.top + contour.bottom) * .5f * rail.scaleY
        frame.railHalfWidth = (contour.right - contour.left) * .5f
        frame.railHalfHeight = (contour.bottom - contour.top) * .5f
        frame.railScaleX = rail.scaleX
        frame.railScaleY = rail.scaleY
        frame.railWarpX = contour.warpX
        frame.railWarpY = contour.warpY
        frame.railCorner = contour.radius
        frame.smoothing = searchHalfHeight * geometry.smoothing
        frame.opticalGain = LiquidGeometry.opticalGain(progress)
        if (!sampler.setFusionFrame(frame, GlassSystem.glassRimColor())) {
            clear()
            return false
        }
        if (!active) {
            active = true
            // One optical layer owns the full contour, so there is no overlap or internal rim.
            searchGlass.setBlurAutoUpdate(false)
            railGlass.setBlurAutoUpdate(false)
            searchGlass.visibility = View.INVISIBLE
            railGlass.visibility = View.INVISIBLE
            sampler.visibility = View.VISIBLE
            RotationDiagnostics.fusionLayer(true)
        }
        return true
    }

    private fun originX(view: View): Float = view.x + view.pivotX * (1f - view.scaleX) - sampler.left
    private fun originY(view: View): Float = view.y + view.pivotY * (1f - view.scaleY) - sampler.top

    override fun clear() {
        if (!active) return
        active = false
        sampler.visibility = View.INVISIBLE
        sampler.clearFusionFrame()
        searchGlass.setBlurAutoUpdate(true)
        railGlass.setBlurAutoUpdate(true)
        searchGlass.visibility = View.VISIBLE
        railGlass.visibility = View.VISIBLE
        RotationDiagnostics.fusionLayer(false)
    }
}
