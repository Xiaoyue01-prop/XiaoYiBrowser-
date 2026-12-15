package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TabOperationsOwnershipTest {
    @Test
    fun tabRemovalIsPublishedBeforeSelectionListenerAndPrivateCloseReturnsToRegular() {
        val events = mutableListOf<String>()
        val tabs = TabManager { events.add("removed:$it") }
        val regular = requireNotNull(tabs.getActive())
        val privateTab = requireNotNull(tabs.switchMode(true))
        tabs.setOnChangeListener { events.add("changed:${tabs.getActive()?.id}") }

        assertSame(privateTab, tabs.close(privateTab.id))
        assertSame(regular, tabs.getActive())
        assertFalse(tabs.isPrivateMode)
        assertEquals(listOf("removed:${privateTab.id}", "changed:${regular.id}"), events)
    }

    @Test
    fun foregroundActivationCapturesBeforeTheChangeAndPublishesDesktopBeforeMount() {
        val tabs = TabManager()
        val original = requireNotNull(tabs.getActive())
        val events = mutableListOf<String>()
        tabs.setOnChangeListener { events.add("selected") }
        val operations = operations(tabs, capture = {
            assertSame(original, tabs.getActive())
            events.add("capture")
        }, activate = { mounted ->
            assertSame(mounted, tabs.getActive())
            assertTrue(mounted.desktop)
            events.add("mount")
        })

        operations.openInForeground("https://example.org", desktop = true)
        assertEquals(listOf("capture", "selected", "mount"), events)
    }

    @Test
    fun anActiveCallbackCannotCloseOrMountAReplacementTabWithTheSameId() {
        val tabs = TabManager()
        val old = requireNotNull(tabs.getActive())
        val operations = operations(tabs, capture = { error("Stale tab captured") },
            activate = { error("Stale tab mounted") })
        tabs.restoreTabs(listOf(PersistedTab(old.id, "https://example.org", "Restored", true),
            PersistedTab(42, "https://another.example", "Other", false)))
        val replacement = requireNotNull(tabs.getActive())

        assertFalse(operations.activateExistingTab(old))
        assertFalse(operations.closeTab(old))
        assertSame(replacement, tabs.getActive())
        assertEquals(2, tabs.count())
    }

    @Test
    fun aReentrantCaptureCannotMountATabRemovedByTheCallbackOrCrossPrivateMode() {
        val tabs = TabManager()
        val old = tabs.addNew("https://example.org")
        val operations = operations(tabs, capture = { tabs.close(old.id); tabs.switchMode(true) },
            activate = { error("Stale tab mounted") })

        assertFalse(operations.activateExistingTab(old))
        assertTrue(tabs.isPrivateMode)
    }

    private fun operations(
        tabs: TabManager,
        capture: () -> Unit,
        activate: (TabManager.Tab) -> Unit
    ) = TabOperationsController(tabs, capture, activate, { error("Unexpected WebView destroy") }, { null }, {})
}
