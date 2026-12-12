package android.view
open class View {
    val isLayoutRequested = false
    fun post(action: () -> Unit) { action() }
    fun addOnLayoutChangeListener(listener: OnLayoutChangeListener) {}
    fun removeOnLayoutChangeListener(listener: OnLayoutChangeListener) {}
    interface OnLayoutChangeListener {
        fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, oldL: Int, oldT: Int, oldR: Int, oldB: Int)
    }
}
