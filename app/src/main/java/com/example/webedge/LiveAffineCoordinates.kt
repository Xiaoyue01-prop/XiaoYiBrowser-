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

    /** Same HWUI ordering as MenuGlassBackdropView: layout, pull, view properties. */
    fun toGlobal(view: View, out: Matrix) {
        out.reset()
        if (active.isEmpty()) view.transformMatrixToGlobal(out) else append(view, out)
    }

    private fun append(view: View, out: Matrix) {
        // Only reconstruct the part of the chain affected by ElasticPull. Unaffected
        // ancestors retain Android's own window/inset and ordinary transform mapping.
        if (!hasPull(view)) {
            view.transformMatrixToGlobal(out)
            return
        }
        val parent = view.parent as? View
        if (parent == null) {
            view.transformMatrixToGlobal(out)
            return
        }
        append(parent, out)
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
        if (!destinationGlobal.invert(inverseDestination)) return false
        sourceToDestination.setConcat(inverseDestination, sourceGlobal)
        return true
    }

    private fun hasPull(view: View): Boolean {
        var node: View? = view
        while (node != null) {
            if (active.containsKey(node)) return true
            node = node.parent as? View
        }
        return false
    }
}
