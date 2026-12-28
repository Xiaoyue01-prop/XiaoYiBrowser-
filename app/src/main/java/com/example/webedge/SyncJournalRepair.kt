package com.example.webedge

import org.json.JSONArray

/** Only replay provable additions. Absence is not evidence of a deletion or a clear. */
internal object SyncJournalRepair {
    fun entries(text: String?): List<Entry> {
        val array = JSONArray(text ?: "[]")
        return List(array.length()) { index ->
            val row = array.getJSONObject(index)
            Entry(row.getString("t"), row.getString("u"), row.getLong("d"), row.optBoolean("m"))
        }
    }

    fun reconcile(journal: SyncData, history: List<Entry>, bookmarks: List<Entry>): SyncData? {
        val visits = history.filter { SyncData.allowed(it.url) }
        val stars = bookmarks.filter { SyncData.allowed(it.url) }
        if (visits.size > 300 || visits.distinctBy(SyncData::visitKey).size != visits.size ||
            stars.distinctBy { it.url }.size != stars.size) return null

        // Never re-stamp an existing value or infer a deletion from a missing row.
        val additions = visits.filter { SyncData.visitKey(it) !in journal.visits }
        val newStars = stars.filter { SyncData.hash(it.url) !in journal.bookmarks }
        if ((additions + newStars).any { it.time <= journal.clock || it.time > 9_000_000_000_000_000L }) return null
        if (additions.any { SyncData.hash(it.url) in journal.removedUrls }) return null

        val candidate = if (additions.isEmpty() && newStars.isEmpty()) journal
            else journal.merge(SyncData.seed(additions, newStars))
        // Refuse to advance retention, drop hidden visits, change tombstones or lose local rows.
        if (candidate.historyFloor != journal.historyFloor || candidate.removedUrls != journal.removedUrls ||
            candidate.historyEntries() != visits || candidate.bookmarkEntries().toSet() != stars.toSet()) return null
        return candidate
    }
}
