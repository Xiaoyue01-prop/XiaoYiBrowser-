package com.example.webedge

/** Selection for one MenuTabs presentation. The controller owns its visual transitions. */
internal class MenuTabSelection {
    private val selectedIds = LinkedHashSet<Long>()
    var active = false
        private set
    val count: Int get() = selectedIds.size

    fun enter() {
        active = true
        selectedIds.clear()
    }

    fun exit() {
        active = false
        selectedIds.clear()
    }

    fun toggle(id: Long) {
        if (!selectedIds.add(id)) selectedIds.remove(id)
    }

    fun toggleAll(ids: List<Long>) {
        val clear = count >= ids.size
        selectedIds.clear()
        if (!clear) selectedIds.addAll(ids)
    }

    operator fun contains(id: Long): Boolean = id in selectedIds
    fun snapshot(): Set<Long> = selectedIds.toSet()
}
