package com.example.webedge

import android.graphics.Path
import kotlin.math.min
import kotlin.math.sqrt

/** Solid-material analogue of rail fusion: one union contour with a shrinking liquid neck.
 * All paths are reused and geometry is driven by the existing swipe spring.
 */
internal class HistorySwipeFusionShape {
    private val shell = Path()
    private val part = Path()
    private val bridge = Path()

    fun update(left: Float, top: Float, right: Float, bottom: Float,
               x1: Float, y1: Float, r1: Float, x2: Float, y2: Float, r2: Float,
               reach: Float): Path {
        shell.rewind()
        val cap = min((right - left) * .5f, (bottom - top) * .5f).coerceAtLeast(0f)
        shell.addRoundRect(left, top, right, bottom, cap, cap, Path.Direction.CW)
        if (r1 <= 0f || r2 <= 0f) return shell
        part.rewind()
        part.addCircle(x1, y1, r1, Path.Direction.CW)
        shell.op(part, Path.Op.UNION)
        part.rewind()
        part.addCircle(x2, y2, r2, Path.Direction.CW)
        shell.op(part, Path.Op.UNION)
        connect(right - cap, (top + bottom) * .5f, cap, x1, y1, r1, reach)
        connect(x1, y1, r1, x2, y2, r2, reach)
        return shell
    }

    private fun connect(ax: Float, ay: Float, ar: Float, bx: Float, by: Float, br: Float, reach: Float) {
        val gap = bx - br - (ax + ar)
        if (ar <= 0f || br <= 0f || reach <= 0f || gap >= reach || bx <= ax) return
        val left = ax + ar * .60f
        val right = bx - br * .60f
        if (right <= left) return
        val ah = ar * sqrt(1f - .60f * .60f)
        val bh = br * sqrt(1f - .60f * .60f)
        val middle = (left + right) * .5f
        val centerY = (ay + by) * .5f
        val k = (1f - gap.coerceAtLeast(0f) / reach).coerceIn(0f, 1f)
        val neck = min(ah, bh) * k * k * .78f
        val handle = (right - left) * .22f
        bridge.rewind()
        bridge.moveTo(left, ay - ah)
        bridge.cubicTo(left + handle, ay - ah, middle - handle, centerY - neck, middle, centerY - neck)
        bridge.cubicTo(middle + handle, centerY - neck, right - handle, by - bh, right, by - bh)
        bridge.lineTo(right, by + bh)
        bridge.cubicTo(right - handle, by + bh, middle + handle, centerY + neck, middle, centerY + neck)
        bridge.cubicTo(middle - handle, centerY + neck, left + handle, ay + ah, left, ay + ah)
        bridge.close()
        shell.op(bridge, Path.Op.UNION)
    }
}
