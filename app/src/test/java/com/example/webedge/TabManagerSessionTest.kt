package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TabManagerSessionTest {
    @Test
    fun unchangedPageMetadataIsIgnoredWhileNewTitlesAndUrlsAreRetained() {
        val tab = TabManager.Tab(url = "https://example.com", title = "Original")
        assertFalse(tab.updatePageMetadata(tab.url, tab.title))
        assertFalse(tab.updatePageMetadata("", "   "))
        assertTrue(tab.updatePageMetadata("", "Loaded"))
        assertEquals("https://example.com", tab.url)
        assertTrue(tab.updatePageMetadata("https://example.org", ""))
        assertEquals("Loaded", tab.title)
    }

    @Test
    fun activationChangesTheActiveTabWithinTheSelectedMode() {
        val manager = TabManager()
        val first = requireNotNull(manager.getActive())
        val second = manager.addNew("https://example.com")
        assertSame(second, manager.getActive())
        assertFalse(first.isActive)
        assertSame(first, manager.switchTo(first.id))
        assertSame(first, manager.getActive())
        assertFalse(second.isActive)
        assertNull(manager.switchTo(Long.MIN_VALUE))
        assertSame(first, manager.getActive())
    }

    @Test
    fun privateTabsAreExcludedFromSnapshotsAndKeepTheirSelectionAcrossModeChanges() {
        val manager = TabManager()
        val regular = manager.addNew("https://public.example/")
        val firstPrivate = requireNotNull(manager.switchMode(true))
        val selectedPrivate = manager.addNew("https://private.example/")
        assertTrue(firstPrivate.isPrivate)
        assertSame(regular, manager.switchMode(false))
        assertSame(selectedPrivate, manager.switchMode(true))
        assertEquals(listOf("", regular.url), manager.exportTabs().map { it.url })
        assertEquals(listOf(regular.id), manager.exportTabs().filter { it.isActive }.map { it.id })
    }

    @Test
    fun restoreUsesFirstActiveTabAndPreservesDesktopAndPreviewMetadata() {
        val manager = TabManager()
        val kept = PersistedTab(10, "https://example.com/a", "A", true,
            thumbnailUrl = "https://example.com/a", thumbnailVersion = 8, desktop = true, groupId = 4)
        val other = PersistedTab(11, "https://example.com/b", "B", true, groupId = 99)
        manager.restoreTabs(listOf(kept, other), listOf(TabManager.Group(4, "Research")))

        assertEquals(kept.id, manager.getActive()?.id)
        assertEquals(4L, manager.currentGroupId)
        assertEquals(listOf(kept, other.copy(isActive = false, groupId = TabManager.MAIN_GROUP_ID)),
            manager.exportTabs())
    }
}
