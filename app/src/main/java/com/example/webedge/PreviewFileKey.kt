package com.example.webedge

/** A published preview is addressed by the metadata version, not the most recent write. */
internal data class PreviewFileKey(val id: Long, val version: Long? = null) {
    val name: String get() = if (version == null) "tab_$id.jpg" else "tab_${id}_v$version.jpg"

    companion object {
        private val pattern = Regex("tab_([0-9]+)(?:_v(-?[0-9]+))?\\.jpg(?:\\.bak|\\.new)?")
        fun parse(name: String): PreviewFileKey? {
            val match = pattern.matchEntire(name) ?: return null
            val id = match.groupValues[1].toLongOrNull() ?: return null
            val version = match.groupValues[2].takeIf { it.isNotEmpty() }
            return PreviewFileKey(id, if (version == null) null else version.toLongOrNull() ?: return null)
        }
    }
}
