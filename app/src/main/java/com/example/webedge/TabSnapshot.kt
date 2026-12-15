package com.example.webedge

/** Published on main. The writer only reads these values and the finished preview pixels. */
internal data class TabSnapshot(
    val tabs: List<PersistedTab>,
    val groups: List<TabManager.Group>
) {
    companion object {
        const val LIMIT = 100
    }
}
