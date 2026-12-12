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
