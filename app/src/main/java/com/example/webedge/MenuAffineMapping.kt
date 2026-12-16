package com.example.webedge

import android.graphics.Matrix

/** Memoizes only coordinate math. Callers still read both global transforms on every alignment. */
internal class MenuAffineMapping {
    private val current = FloatArray(18)
    private val previous = FloatArray(18)
    private val values = FloatArray(9)
    private val windowToTarget = Matrix()
    private var cached = false
    var reused = false
        private set

    val forward = Matrix()
    val inverse = Matrix()

    fun resolve(glassToWindow: Matrix, targetToWindow: Matrix): Boolean {
        glassToWindow.getValues(values)
        values.copyInto(current, 0)
        targetToWindow.getValues(values)
        values.copyInto(current, 9)
        reused = cached && unchanged()
        if (reused) {
            if (DeveloperTools.ENABLED) RenderingCounters.add(RenderingCounters.Event.MENU_AFFINE_REUSE)
            return true
        }
        cached = if (LiveAffineCoordinates.mapBetweenGlobals(glassToWindow, targetToWindow, windowToTarget, forward)) {
            if (DeveloperTools.ENABLED) RenderingCounters.add(RenderingCounters.Event.AFFINE_INVERT)
            forward.invert(inverse)
        } else false
        if (cached) current.copyInto(previous)
        return cached
    }

    private fun unchanged(): Boolean {
        for (index in current.indices) {
            if (current[index].toRawBits() != previous[index].toRawBits()) return false
        }
        return true
    }

    fun reset() {
        cached = false
        reused = false
    }
}
