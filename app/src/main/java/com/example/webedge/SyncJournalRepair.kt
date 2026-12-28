package com.example.webedge

import org.json.JSONArray

internal enum class JournalIssue(val label: String) {
    SESSION("Phiên thay đổi"), WRITE("Chưa lưu được dữ liệu"), MISSING("Thiếu bản ghi"),
    CACHE("Dữ liệu vừa thay đổi"), READ("Không đọc được dữ liệu"),
    DUPLICATE("Trùng mục"), HISTORY_TIME("Lệch thời gian lịch sử"),
    BOOKMARK_TIME("Lệch thời gian dấu trang"), REMOVED("Xung đột với mục đã xóa"),
    LIMIT("Vượt giới hạn lịch sử"), HISTORY("Lệch lịch sử"), BOOKMARK("Lệch dấu trang")
}

/** Only replay provable additions. Absence is not evidence of a deletion or a clear. */
internal object SyncJournalRepair {
    fun entries(text: String?): List<Entry> {
        val array = JSONArray(text ?: "[]")
        return List(array.length()) { index ->
            val row = array.getJSONObject(index)
            Entry(row.getString("t"), row.getString("u"), row.getLong("d"), row.optBoolean("m"))
        }
    }

    // The UI collapses consecutive page loads before applying its 300-row cap.
    // The journal caps raw visits first. Older local rows beyond its watermark
    // stay local only. Never recreate them in the journal or send them to Drive.
    private fun olderRows(journal: SyncData, visits: List<Entry>): List<Entry> {
        if (journal.historyFloor <= 0) return emptyList()
        return visits.takeLastWhile { entry ->
            entry.time > journal.clearedAt && entry.time <= journal.historyFloor &&
                SyncData.visitKey(entry) !in journal.visits &&
                SyncData.hash(entry.url) !in journal.removedUrls
        }
    }

    fun localHistory(previous: SyncData, merged: SyncData, history: List<Entry>): List<Entry> {
        val older = olderRows(previous, history.filter { SyncData.allowed(it.url) })
        val retained = older.filter { it.time > merged.clearedAt &&
            SyncData.hash(it.url) !in merged.removedUrls && SyncData.visitKey(it) !in merged.visits }
        return (merged.historyEntries() + retained + history.filterNot { SyncData.allowed(it.url) })
            .sortedByDescending { it.time }.take(300)
    }

    fun reconcile(journal: SyncData, history: List<Entry>, bookmarks: List<Entry>,
                  blocked: (JournalIssue) -> Unit = {}): SyncData? {
        fun stop(issue: JournalIssue): SyncData? { blocked(issue); return null }
        val visits = history.filter { SyncData.allowed(it.url) }
        val stars = bookmarks.filter { SyncData.allowed(it.url) }
        if (visits.size > 300) return stop(JournalIssue.LIMIT)
        if (visits.distinctBy(SyncData::visitKey).size != visits.size ||
            stars.distinctBy { it.url }.size != stars.size) return stop(JournalIssue.DUPLICATE)

        val recent = visits.dropLast(olderRows(journal, visits).size)
        val additions = recent.filter { SyncData.visitKey(it) !in journal.visits }
        val newStars = stars.filter { SyncData.hash(it.url) !in journal.bookmarks }
        if (additions.any { SyncData.hash(it.url) in journal.removedUrls || it.time <= journal.clearedAt } ||
            stars.any { journal.bookmarks[SyncData.hash(it.url)]?.let { b -> b.entry == null } == true })
            return stop(JournalIssue.REMOVED)
        fun invalid(entry: Entry) = entry.time <= journal.clock || entry.time > 9_000_000_000_000_000L
        if (additions.any(::invalid)) return stop(JournalIssue.HISTORY_TIME)
        if (newStars.any(::invalid)) return stop(JournalIssue.BOOKMARK_TIME)
        val candidate = if (additions.isEmpty() && newStars.isEmpty()) journal
            else journal.merge(SyncData.seed(additions, newStars))
        if (candidate.historyFloor != journal.historyFloor || candidate.removedUrls != journal.removedUrls)
            return stop(JournalIssue.LIMIT)
        if (candidate.historyEntries() != recent) return stop(JournalIssue.HISTORY)
        if (candidate.bookmarkEntries().toSet() != stars.toSet()) return stop(JournalIssue.BOOKMARK)
        return candidate
    }
}
