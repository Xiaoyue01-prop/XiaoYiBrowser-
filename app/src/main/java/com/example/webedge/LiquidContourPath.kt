package com.example.webedge

import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.sin

/** Shared physical contour for the outline and rim. Matches the inverse warp in AGSL. */
internal object LiquidContourPath {
    private const val STEPS = 24
    private val cosines = FloatArray(4 * (STEPS + 1)) { i ->
        cos((i / (STEPS + 1) - 1 + (i % (STEPS + 1)).toDouble() / STEPS) * Math.PI / 2).toFloat()
    }
    private val sines = FloatArray(cosines.size) { i ->
        sin((i / (STEPS + 1) - 1 + (i % (STEPS + 1)).toDouble() / STEPS) * Math.PI / 2).toFloat()
    }

    fun build(path: Path, c: LiquidGeometry.Contour, inset: Float = 0f) {
        path.rewind()
        val hw = (c.right - c.left) / 2f
        val hh = (c.bottom - c.top) / 2f
        val cx = (c.left + c.right) / 2f
        val cy = (c.top + c.bottom) / 2f
        if (hw <= inset || hh <= inset) return
        val w = hw - inset; val h = hh - inset
        val r = (c.radius - inset).coerceIn(0f, minOf(w, h))
        if (!c.isWarped) {
            path.addRoundRect(RectF(cx - w, cy - h, cx + w, cy + h), r, r, Path.Direction.CW)
            return
        }
        for (corner in 0..3) {
            val ox = if (corner < 2) w - r else r - w
            val oy = if (corner == 0 || corner == 3) r - h else h - r
            for (step in 0..STEPS) {
                val i = corner * (STEPS + 1) + step
                val x = cx + hw * LiquidGeometry.warpAxis((ox + r * cosines[i]) / hw, c.warpX)
                val y = cy + hh * LiquidGeometry.warpAxis((oy + r * sines[i]) / hh, c.warpY)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
        }
        path.close()
    }
}
