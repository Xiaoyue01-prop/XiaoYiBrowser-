package com.example.webedge

import android.graphics.Matrix
import android.view.View
import java.util.WeakHashMap

/** UI-thread only. Borrow the actual ElasticPull matrix for the lifetime of a pull. */
internal object LiveAffineCoordinates {
    private val active = WeakHashMap<View, Matrix>()

    fun publish(view: View, matrix: Matrix?) {
        if (matrix == null) active.remove(view) else active[view] = matrix
    }

    /** Map only the pull, excluding page scroll, alignment and layout transitions. */
    fun mapPull(view: View, point: FloatArray) {
        active[view]?.mapPoints(point)
    }

    /** Same HWUI ordering as MenuGlassBackdropView: layout, pull, view properties. */
    fun toGlobal(view: View, out: Matrix) {
        out.reset()
        if (active.isEmpty()) {
            view.transformMatrixToGlobal(out)
            return
        }
        // Locate the highest affected edge in one walk. The base still uses the
        // native mapping for the window, insets, and all unaffected ancestors.
        var base = view
        var node: View? = view
        while (node != null) {
            val parent = node.parent as? View
            if (active.containsKey(node)) base = parent ?: node
            node = parent
        }
        appendFromBase(view, base, out)
    }

    private fun appendFromBase(view: View, base: View, out: Matrix) {
        if (view === base) {
            view.transformMatrixToGlobal(out)
            return
        }
        val parent = view.parent as View
        appendFromBase(parent, base, out)
        appendChild(out, view, parent, active[view])
    }

    /** Compose just one parent-to-child edge. An explicit pull is applied once. */
    fun appendChild(out: Matrix, child: View, parent: View, drawTimePull: Matrix?) {
        out.preTranslate((child.left - parent.scrollX).toFloat(), (child.top - parent.scrollY).toFloat())
        if (drawTimePull != null) out.preConcat(drawTimePull)
        out.preConcat(child.matrix)
    }

    /** Maps source coordinates into destination coordinates. Scratch and output must not alias inputs. */
    fun mapBetweenGlobals(
        sourceGlobal: Matrix,
        destinationGlobal: Matrix,
        inverseDestination: Matrix,
        sourceToDestination: Matrix
    ): Boolean {
        if (DeveloperTools.ENABLED) RenderingCounters.add(RenderingCounters.Event.AFFINE_INVERT)
        if (!destinationGlobal.invert(inverseDestination)) return false
        sourceToDestination.setConcat(inverseDestination, sourceGlobal)
        return true
    }
}
