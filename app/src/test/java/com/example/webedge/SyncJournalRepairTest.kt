package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class SyncJournalRepairTest {
    private val a = Entry("a", "https://a.example", 10)
    private val b = Entry("b", "https://b.example", 20, true)
    private val c = Entry("c", "https://c.example", 30)
    private val base = SyncData.seed(listOf(a), listOf(b))
    private fun reconcile(j: SyncData, history: List<Entry>, bookmarks: List<Entry>) =
        SyncJournalRepair.reconcile(j, history, bookmarks)

    @Test fun exactMatchRetainsAllMetadataAndTombstones() {
        val j = base.removeHistory(c.url, 40).bookmark(null, c.url, 41)
        assertSame(j, reconcile(j, listOf(a), listOf(b)))
        val cleared = j.clearHistory(50)
        assertSame(cleared, reconcile(cleared, emptyList(), listOf(b)))
    }

    @Test fun duplicateVisitsCollapseWithoutDroppingJournalEntries() {
        val recent = a.copy(time = 21)
        val j = base.visit(recent, 21)
        assertSame(j, reconcile(j, listOf(recent), listOf(b)))
    }

    @Test fun additionsUseOriginalTimeAndKeepPrivateSchemesLocal() {
        val file = Entry("offline", "file:///local", 100)
        val fixed = requireNotNull(reconcile(base, listOf(file, c, a), listOf(b, c, file)))
        assertEquals(listOf(c, a), fixed.historyEntries())
        assertEquals(listOf(c, b), fixed.bookmarkEntries())
        assertEquals(30L, fixed.clock)
        assertEquals(fixed, SyncJson.decode(SyncJson.encode(fixed)))
    }

    @Test fun missingOrConflictingRowsKeepSyncBlocked() {
        assertNull(reconcile(base, emptyList(), listOf(b)))
        assertNull(reconcile(base, listOf(a), emptyList()))
        assertNull(reconcile(base, listOf(a.copy(title = "edited")), listOf(b)))
        assertNull(reconcile(base, listOf(a), listOf(b.copy(desktop = false))))
        assertNull(reconcile(base, listOf(a), listOf(b, b)))
        assertNull(reconcile(base, listOf(c.copy(time = 18), a), listOf(b)))
    }

    @Test fun neverReviveTombstones() {
        assertNull(reconcile(base.removeHistory(c.url, 25), listOf(c, a), listOf(b)))
        assertNull(reconcile(base.bookmark(null, c.url, 25), listOf(a), listOf(c, b)))
        assertNull(reconcile(base.clearHistory(40), listOf(c), listOf(b)))
    }

    @Test fun doNotCompactJournalDuringRepair() {
        val history = (1..300).map { Entry("x", "https://example.org/$it", it.toLong()) }
        val full = SyncData.seed(history, emptyList())
        assertNull(reconcile(full, listOf(c.copy(time = 301)) + history.reversed().take(299), emptyList()))
    }

    @Test fun parseLocalDesktopAndDefaultFlag() {
        val rows = """[{"t":"a","u":"https://a.example","d":10},{"t":"b","u":"https://b.example","d":20,"m":true}]"""
        assertEquals(listOf(a,b), SyncJournalRepair.entries(rows))
        assertTrue(runCatching { SyncJournalRepair.entries("[{}]") }.isFailure)
    }
}
