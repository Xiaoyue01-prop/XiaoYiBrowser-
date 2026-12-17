package com.example.webedge

import android.graphics.Bitmap

/** Published on main. The writer only reads these values and the finished preview pixels. */
internal data class TabSnapshot(
    val tabs: List<PersistedTab>,
    val groups: List<TabManager.Group>
) {
    companion object {
        const val LIMIT = 100
    }
}

data class TabReadingPosition(val url: String, val x: Int, val y: Int)

data class PersistedTab(
    val id: Long,
    val url: String,
    val title: String,
    val isActive: Boolean,
    val thumbnail: Bitmap? = null,
    val thumbnailUrl: String = "",
    val thumbnailVersion: Long = 0L,
    val desktop: Boolean = false,
    val groupId: Long = TabManager.MAIN_GROUP_ID,
    val readingPosition: TabReadingPosition? = null
)
