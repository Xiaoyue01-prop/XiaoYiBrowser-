package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class PerformanceRegressionTest {
    private val entries = (1..320).map { Entry("Trang $it", "https://example.org/$it", it.toLong()) }

    @Test fun batchRetainsLogicalOrderAndTombstonesAfterOfflineMerge() {
        val base = SyncData.seed(entries, entries)
        val urls = entries.filterIndexed { index, _ -> index % 3 != 0 }.mapTo(linkedSetOf()) { it.url }
        urls.add("file:///local")
        urls.add("http://elsewhere.example.org")
        for (time in listOf(1L, 1000L)) {
            val history = base.removeHistoryBatch(urls, time)
            val saved = base.removeBookmarkBatch(urls, time)
            assertEquals(urls.fold(base) { data, url -> data.removeHistory(url, time) }, history)
            assertEquals(urls.fold(base) { data, url -> data.bookmark(null, url, time) }, saved)
            assertEquals(history, history.merge(base))
            assertEquals(saved, base.merge(saved))
            assertTrue(history.historyEntries().none { it.url in urls })
            assertTrue(saved.bookmarkEntries().none { it.url in urls })
            val again = entries.last().copy(time = 1500)
            assertEquals(again, history.visit(again, 1500).merge(base).historyEntries().first())
        }
        assertSame(base, base.removeHistoryBatch(emptySet(), 1000))
        assertSame(base, base.removeBookmarkBatch(setOf("about:blank"), 1000))
    }

    @Test fun echoKeepsRankBeforeRecencyAndDeduplicatesAfterSorting() {
        val title = Entry("Công nghệ", "https://www.example.org/a", 1)
        val newer = title.copy(title = "Khác", time = 50)
        val url = Entry("Công", "https://example.org/nghe", 20)
        val body = Entry("Khác", "https://example.org/b", 60)
        val data = listOf(newer, url, body, title, body.copy(url = "https://user:pw@example.org/"))
        val bodies = listOf(newer, body).associate { EchoHistorySearch.visit(it) to "cong nghe" }
        val words = EchoHistorySearch.tokens("CÔNG nghệ cong")
        assertEquals(listOf("cong", "nghe"), words)
        val matches = EchoHistorySearch.ranked(data, bodies, words)
        assertEquals(listOf(title, url, body), matches.map { it.entry })
        assertEquals(listOf(false, false, true), matches.map { it.requiresBody })
        assertEquals(listOf(body, newer, url), EchoHistorySearch.find(data, bodies, "!!!"))
        assertSame(title, matches.first().entry)
    }

    @Test fun tabRestoreKeepsFirstValidGroupAndClosePicksSameGroup() {
        val manager = TabManager()
        val groups = listOf(TabManager.Group(3, " "), TabManager.Group(3, "A"), TabManager.Group(3, "B"))
        val tabs = listOf(3L, 3L, 99L, 3L).mapIndexed { i, group ->
            PersistedTab(i + 10L, "https://example.org/$i", "Tab", i == 1, groupId = group)
        }
        manager.restoreTabs(tabs, groups)
        assertEquals("A", manager.currentGroup().name)
        assertEquals(3, manager.count())
        val snapshot = manager.getAll()
        manager.close(11)
        assertEquals(13L, manager.getActive()?.id)
        manager.close(13)
        assertEquals(10L, manager.getActive()?.id)
        manager.switchMode(true)
        manager.addNew()
        assertEquals(2, manager.count())
        assertEquals(4, snapshot.size)
        manager.switchMode(false)
        assertEquals(1, manager.count())
        assertTrue(manager.staleLiveTabs(1).isEmpty())
    }

    @Test fun resumeFingerprintKeepsExistingLowercaseHexFormat() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ReaderSpeechTimeline.fingerprint("abc"))
    }
}
