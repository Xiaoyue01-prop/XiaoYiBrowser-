package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class OrganizerPolicyTest {
    @Test fun fallbackOnlyGroupsExactHosts() {
        val items = listOf(1L to "github.com", 2L to "github.com", 3L to "dash.cloudflare.com", 4L to "news.example.com", 5L to "news.example.com", 6L to "other.example.com")
        assertEquals(listOf("github.com" to listOf(1L, 2L), "news.example.com" to listOf(4L, 5L)), OrganizerPolicy.sameHostGroups(items))
        assertTrue(OrganizerPolicy.sameHostGroups(listOf(1L to "a.com", 2L to "b.com")).isEmpty())
    }
    @Test fun fallbackRecognizesCrossDomainTopics() {
        fun t(id: Long, host: String, title: String = host) = OrganizerPolicy.TopicTab(id, host, title)
        val groups = OrganizerPolicy.topicGroups(listOf(t(1,"vnexpress.net"), t(2,"tuoitre.vn"),
            t(3,"dantri.com.vn"), t(4,"google.com","Search"), t(5,"github.com"),
            t(6,"www.github.com"), t(7,"dash.cloudflare.com")))
        assertEquals(listOf("Tin tức" to listOf(1L,2L,3L), "Lập trình" to listOf(5L,6L,7L)), groups)
        assertTrue(OrganizerPolicy.topicGroups(listOf(t(1,"github.com.evil.example"),t(2,"cloudflare.com"))).isEmpty())
        assertEquals(listOf("example.com" to listOf(1L,2L)), OrganizerPolicy.topicGroups(listOf(t(1,"example.com"),t(2,"example.com"),t(3,"other.net"))))
        assertTrue(OrganizerPolicy.topicGroups(listOf(t(1,"github.com"),t(2,"vnexpress.net"))).isEmpty())
    }
    @Test fun semanticFallbackReadsPurposeAcrossHostsAndLanguages() {
        fun t(id: Long, title: String, host: String) = OrganizerPolicy.TopicTab(id, host, title)
        val groups = OrganizerPolicy.topicGroups(listOf(
            t(1,"Real Madrid giành chiến thắng", "vnexpress.net"),
            t(2,"歐冠 賽程", "google.com.tw"),
            t(3,"FC Online đội hình Real Madrid", "youtube.com"),
            t(4,"Valorant rank", "google.com"),
            t(5,"Cách nấu thịt kho", "google.com.vn"),
            t(6,"Braised pork recipe", "youtube.com"),
            t(7,"Brother HL 2321D máy in hai mặt", "shopee.vn"),
            t(8,"雷射印表機 Canon LBP", "amazon.com"),
            t(9,"Ryzen 5700X build PC", "reddit.com"),
            t(10,"Radeon RX 6600 benchmark", "youtube.com"),
            t(11,"Google Search", "google.com"),
            t(12,"Trang chủ", "youtube.com"),
            t(13,"Tin trong ngày", "tuoitre.vn"),
            t(14,"Thời sự mới nhất", "dantri.com.vn"),
            t(15,"Rust Book", "doc.rust-lang.org"),
            t(16,"Gradle build APK", "github.com"),
            t(17,"API Football dashboard", "dashboard.api-football.com"),
            t(18,"Official music video", "youtube.com"),
            t(19,"歌詞", "google.com.tw"),
            t(20,"Manga Chapter 132", "example.net"),
            t(21,"Truyện tranh chương mới", "google.com.vn"),
            t(22,"Movie trailer", "youtube.com"),
            t(23,"Xem phim tập mới", "google.com.vn")
        )).toMap()
        assertEquals(mapOf("Bóng đá" to listOf(1L,2L), "Game" to listOf(3L,4L),
            "Nấu ăn" to listOf(5L,6L), "Máy in" to listOf(7L,8L),
            "Phần cứng" to listOf(9L,10L), "Tin tức" to listOf(13L,14L),
            "Lập trình" to listOf(15L,16L,17L), "Âm nhạc" to listOf(18L,19L),
            "Truyện" to listOf(20L,21L), "Phim" to listOf(22L,23L)), groups)
    }
    @Test fun ambiguousOrGenericPlatformsDoNotBecomeFalseGroups() {
        fun t(id: Long, title: String, host: String) = OrganizerPolicy.TopicTab(id, host, title)
        assertTrue(OrganizerPolicy.topicGroups(listOf(
            t(1,"Google Search","google.com"), t(2,"Search","www.google.com"),
            t(3,"Video","youtube.com"), t(4,"Home","www.youtube.com"),
            t(5,"Valorant","example.com"), t(6,"Máy in laser","example.com"),
            t(7,"So sánh máy in với Ryzen","example.com"), t(8,"Home","example.com")
        )).isEmpty())
        assertEquals(listOf("example.com" to listOf(1L,2L)),
            OrganizerPolicy.sameHostGroups(listOf(1L to "www.example.com",2L to "EXAMPLE.COM")))
    }
    @Test fun semanticGuardCorrectsClearConflictsButPreservesSpecificProjects() {
        fun t(id: Long, title: String, host: String) = OrganizerPolicy.TopicTab(id, host, title)
        val items = listOf(
            t(0,"Real Madrid", "vnexpress.net"), t(1,"UEFA Champions League", "uefa.com"),
            t(2,"FC Online đội hình Real Madrid", "youtube.com"),
            t(3,"Valorant rank", "google.com"), t(4,"League of Legends", "reddit.com"),
            t(5,"Build APK", "github.com"), t(6,"Football fixtures", "example.com"))
        val corrected = OrganizerPolicy.refineAiGroups(items, listOf(
            "Bóng đá" to listOf(0L,1L,2L), "Game" to listOf(3L,4L), "Summit" to listOf(5L,6L)))
        assertEquals(listOf("Bóng đá" to listOf(0L,1L), "Game" to listOf(3L,4L,2L),
            "Summit" to listOf(5L,6L)), corrected)
        assertEquals(listOf("Bóng đá" to listOf(0L,1L), "Game" to listOf(2L,3L)),
            OrganizerPolicy.refineAiGroups(items, listOf("Tin tức" to listOf(0L,1L,2L,3L))))
        assertEquals(listOf("Bóng đá" to listOf(0L,1L)),
            OrganizerPolicy.refineAiGroups(items, listOf("Bóng đá" to listOf(0L,1L,2L))))
    }
    @Test fun titleNormalizationPreservesMeaningAndRedactsBeforeLimiting() {
        val sanitized = OrganizerPolicy.sanitizedTitle("  ＦＣ　Online   đội hình Real Madrid  ")
        assertEquals("FC Online đội hình Real Madrid", sanitized)
        val masked = OrganizerPolicy.sanitizedTitle("讀書  user@example.com  https://example.com/private  0901234567")
        assertTrue(masked.contains("讀書"))
        assertFalse(masked.contains("user@example.com"))
        assertFalse(masked.contains("example.com"))
        assertFalse(masked.contains("0901234567"))
        val longTitle = "a ".repeat(59) + "x" + "😀" + " title"
        val limited = OrganizerPolicy.sanitizedTitle(longTitle)
        assertTrue(limited.length <= 120)
        assertFalse(limited.lastOrNull()?.let { Character.isHighSurrogate(it) } == true)
    }
    @Test fun intervalAnchorsToSuccessfulAnalysis() {
        val start = 1000L
        val h = OrganizerPolicy.INTERVAL
        assertFalse(OrganizerPolicy.due(start+h-1, start, 0, 0, true))
        assertTrue(OrganizerPolicy.due(start+h, start, 0, 0, true))
        assertFalse(OrganizerPolicy.due(start+h, start, 0, 0, false))
        assertFalse(OrganizerPolicy.due(start+2*h-1, start, start+h, 0, true))
        assertTrue(OrganizerPolicy.due(start+2*h, start, start+h, 0, true))
    }
    @Test fun retriesAndClockRollback() {
        val start = 1000L; val due = start + OrganizerPolicy.INTERVAL
        assertFalse(OrganizerPolicy.due(due+1, start, 0, due, true))
        assertTrue(OrganizerPolicy.due(due+OrganizerPolicy.RETRY, start, 0, due, true))
        assertFalse(OrganizerPolicy.due(start-1, start, 0, 0, true))
    }
    @Test fun learnsExactAndOnlyGeneralizesConsistentCorrections() {
        val groups = setOf(1L, 2L, 3L)
        var rules = OrganizerPolicy.remember(emptyList(), OrganizerPolicy.Rule("host", "a", 2L))
        assertEquals(2L, OrganizerPolicy.target(rules, "host", "a", groups))
        assertNull(OrganizerPolicy.target(rules, "host", "b", groups))
        rules = OrganizerPolicy.remember(rules, OrganizerPolicy.Rule("host", "b", 2L))
        assertEquals(2L, OrganizerPolicy.target(rules, "host", "c", groups))
        rules = OrganizerPolicy.remember(rules, OrganizerPolicy.Rule("host", "b", 3L))
        assertEquals(3L, OrganizerPolicy.target(rules, "host", "b", groups))
        assertNull(OrganizerPolicy.target(rules, "host", "c", groups))
        assertNull(OrganizerPolicy.target(rules, "host", "a", setOf(1L, 3L)))
        assertNull(OrganizerPolicy.target(rules, "other", "d", groups))
    }
    @Test fun observesOnlyExplicitManualMoves() {
        val manager = TabManager(); val a = manager.getActive()!!; val b = manager.addNew()
        val group = manager.addGroup("Work")!!
        val events = mutableListOf<Pair<List<Long>, Long>>()
        manager.onManualGroupMove = { tabs, id -> events.add(tabs.map { it.id } to id) }
        val undo = manager.applyOrganizer(listOf(TabManager.OrganizerMove("Work", setOf(a.id, b.id))))!!
        assertTrue(events.isEmpty()); assertTrue(manager.undoOrganizer(undo)); assertTrue(events.isEmpty())
        manager.moveTabsToGroup(setOf(a.id), group.id)
        assertEquals(listOf(listOf(a.id) to group.id), events)
        manager.moveTabsToGroup(setOf(a.id), group.id)
        assertEquals(1, events.size)
        manager.switchMode(true)
        manager.moveTabsToGroup(setOf(b.id), group.id)
        assertEquals(1, events.size)
    }
}
