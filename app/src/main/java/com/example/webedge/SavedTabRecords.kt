package com.example.webedge

import org.json.JSONArray
import org.json.JSONObject

/** Metadata-only saved-tab records and preview snapshot planning. Never reads image bytes. */
internal object SavedTabRecords {
    data class SavedPreview(val version: Long, val url: String)

    data class PreviewPlan(
        val preview: SavedPreview,
        val saveThumbnail: Boolean
    )

    /** Parse the old snapshot's preview metadata; thumbnails remain on disk until requested. */
    fun parsePreviews(raw: String?): Map<Long, SavedPreview> {
        val old = JSONArray(raw ?: "[]")
        val previews = HashMap<Long, SavedPreview>()
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            previews[item.optLong("id")] =
                SavedPreview(item.optLong("thumbnailVersion", 0L), item.optString("thumbnailUrl", ""))
        }
        return previews
    }

    /** Restore full tab metadata only; image decoding happens later on the background loader. */
    fun decodeTabs(arr: JSONArray): List<PersistedTab> {
        val result = ArrayList<PersistedTab>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            result.add(
                PersistedTab(
                    id = obj.optLong("id", 0L),
                    url = obj.optString("url", ""),
                    title = obj.optString("title", ""),
                    isActive = obj.optBoolean("active", false),
                    thumbnail = null,
                    thumbnailUrl = obj.optString("thumbnailUrl", ""),
                    thumbnailVersion = obj.optLong("thumbnailVersion", 0L),
                    desktop = obj.optBoolean("desktop", false),
                    groupId = obj.optLong("group", TabManager.MAIN_GROUP_ID),
                    readingPosition = obj.optString("readingUrl").takeIf { it.isNotBlank() }?.let {
                        TabReadingPosition(it, obj.optInt("scrollX"), obj.optInt("scrollY"))
                    }
                )
            )
        }
        return result
    }

    /**
     * Keep the previously committed preview while a tab has no in-memory bitmap. A capture is
     * written only when its version changes or the old file is missing; null never resets metadata.
     */
    fun planPreview(
        old: SavedPreview,
        hasUsableThumbnail: Boolean,
        thumbnailVersion: Long,
        thumbnailUrl: String,
        oldPreviewExists: () -> Boolean
    ): PreviewPlan {
        if (!hasUsableThumbnail) return PreviewPlan(old, saveThumbnail = false)
        if (thumbnailVersion == old.version && oldPreviewExists()) {
            return PreviewPlan(old, saveThumbnail = false)
        }
        return PreviewPlan(SavedPreview(thumbnailVersion, thumbnailUrl), saveThumbnail = true)
    }

    fun encodeTab(tab: PersistedTab, preview: SavedPreview): JSONObject =
        JSONObject()
            .put("id", tab.id)
            .put("url", tab.url)
            .put("title", tab.title)
            .put("active", tab.isActive)
            .put("thumbnailUrl", preview.url)
            .put("thumbnailVersion", preview.version)
            .put("desktop", tab.desktop)
            .put("group", tab.groupId)
            .apply {
                tab.readingPosition?.let {
                    put("readingUrl", it.url)
                    put("scrollX", it.x)
                    put("scrollY", it.y)
                }
            }

    fun encodeGroups(groups: List<TabManager.Group>): JSONArray {
        val arr = JSONArray()
        for (group in groups) arr.put(JSONObject().put("id", group.id).put("name", group.name))
        return arr
    }
}

/** Same retention rule used by ThumbnailStorage.prune and its unit tests. */
internal fun previewRetainedOnDisk(active: Map<Long, Long>, ref: PreviewFileKey): Boolean {
    val version = active[ref.id] ?: return false
    return ref.version == null || ref.version == version
}
