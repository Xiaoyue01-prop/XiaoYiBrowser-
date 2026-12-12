package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class SmartOrganizerGroupingTest {
    @Test fun applyAndUndoPreserveActiveTabAndExistingGroup() {
        val manager = TabManager()
        val a = manager.getActive()!!
        val b = manager.addNew("https://example.org", "B")
        val c = manager.addNew("https://example.com", "C")
        val existing = manager.addGroup("Học Rust")!!
        val undo = manager.applyOrganizer(listOf(
            TabManager.OrganizerMove("Học Rust", setOf(a.id, b.id)),
            TabManager.OrganizerMove("Summit", setOf(c.id))))!!
        assertSame(c, manager.getActive())
        assertEquals(existing.id, a.groupId)
        assertEquals(existing.id, b.groupId)
        assertEquals(3, manager.getAll().size)
        assertTrue(manager.undoOrganizer(undo))
        assertEquals(TabManager.MAIN_GROUP_ID, c.groupId)
        assertEquals(listOf(TabManager.MAIN_GROUP_ID, existing.id), manager.getGroups().map { it.id })
    }
    @Test fun staleAndDuplicatePlansDoNotMutateGroups() {
        val manager = TabManager(); val a = manager.getActive()!!; val b = manager.addNew()
        assertNull(manager.applyOrganizer(listOf(TabManager.OrganizerMove("A", setOf(a.id)), TabManager.OrganizerMove("B", setOf(a.id)))))
        assertNull(manager.applyOrganizer(listOf(TabManager.OrganizerMove("A", setOf(a.id)), TabManager.OrganizerMove("a", setOf(b.id)))))
        assertNull(manager.applyOrganizer(listOf(TabManager.OrganizerMove("A", setOf(-1L)))))
        assertEquals(1, manager.getGroups().size)
        val group = manager.addGroup("Manually sorted")!!; manager.moveTabsToGroup(setOf(a.id), group.id)
        assertNull(manager.applyOrganizer(listOf(TabManager.OrganizerMove("A", setOf(a.id, b.id)))))
        assertEquals(TabManager.MAIN_GROUP_ID, b.groupId)
    }
    @Test fun undoRejectsManualChangesAndPrivateMode() {
        val manager = TabManager(); val a = manager.getActive()!!; val b = manager.addNew()
        val undo = manager.applyOrganizer(listOf(TabManager.OrganizerMove("A", setOf(a.id, b.id))))!!
        manager.switchMode(true)
        assertNull(manager.applyOrganizer(listOf(TabManager.OrganizerMove("B", setOf(manager.getActive()!!.id)))))
        assertFalse(manager.undoOrganizer(undo)); manager.switchMode(false)
        val group = manager.getGroups().first { it.id != TabManager.MAIN_GROUP_ID }
        manager.renameGroup(group.id, "Manual rename")
        assertFalse(manager.undoOrganizer(undo)); assertEquals(group.id, a.groupId)
    }
}
