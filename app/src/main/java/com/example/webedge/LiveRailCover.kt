package com.example.webedge

import android.graphics.Canvas
import android.graphics.Path
import android.view.View

/** Clip only the glass and controls under the Orb card. Both views are children of the browser root. */
internal class LiveRailCover(private val invalidateRail: () -> Unit) : GlassMorphRenderer.SurfaceEffect {
    private val path = Path()
    private var card: LiveActivityCard? = null
    private var morphing = false

    fun bind(next: LiveActivityCard?) {
        card?.removeOnLayoutChangeListener(layout)
        card = next
        next?.addOnLayoutChangeListener(layout)
        clear()
    }

    private val layout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> invalidateRail() }

    override fun draw(contour: LiquidGeometry.Contour, progress: Float, velocity: Float): Boolean {
        LiquidContourPath.build(path, contour)
        morphing = true
        invalidateRail()
        return false // Live Activity keeps its normal glass renderer.
    }

    override fun clear() {
        morphing = false
        invalidateRail()
    }

    fun clip(canvas: Canvas, rail: View) {
        val view = card ?: return
        if (view.alpha <= .001f || view.width == 0 || view.height == 0) return
        if (!morphing) {
            val radius = GlassSystem.Preset.TOOLBAR_BUTTON.radiusDp * view.resources.displayMetrics.density
            path.rewind()
            path.addRoundRect(0f, 0f, view.width.toFloat(), view.height.toFloat(), radius, radius, Path.Direction.CW)
        }
        val x = view.x - rail.x
        val y = view.y - rail.y
        canvas.translate(x, y)
        canvas.clipOutPath(path)
        canvas.translate(-x, -y)
    }
}
