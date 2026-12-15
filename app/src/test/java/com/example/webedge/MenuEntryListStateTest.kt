package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuEntryListStateTest {
    private val first = Entry("Summit article", "https://a.example", 1)
    private val second = Entry("Other", "https://news.example", 2)
    private val items = listOf(first, second)

    @Test
    fun filtersTrimmedTextCaseInsensitivelyByTitleOrAddress() {
        val state = MenuEntryListState()
        state.query = "  SUMMIT "
        assertEquals(listOf(first), state.visible { items })
        state.query = "news.EXAMPLE"
        assertEquals(listOf(second), state.visible { items })
        state.query = " "
        assertEquals(items, state.visible { items })
        state.query = "summit"
        assertEquals(listOf(first), state.visible {
            state.query = "news"
            items
        })
    }

    @Test
    fun toggleAllUsesOnlyVisibleUrlsAndKeepsSelectionsFromAnotherSearch() {
        val state = MenuEntryListState()
        state.enterSelection()
        state.toggle(first.url)
        state.query = "news"
        val visible = state.visible { items }
        assertFalse(state.allSelected(visible))
        state.toggleAll(visible)
        assertTrue(state.allSelected(visible))
        assertEquals(listOf(first.url, second.url), state.selectedUrls())
        state.toggleAll(visible)
        state.toggleAll(emptyList())
        assertFalse(state.allSelected(emptyList()))
        assertEquals(listOf(first.url), state.selectedUrls())
    }

    @Test
    fun selectionUsesUrlIdentityAndExitingKeepsTheSearchState() {
        val state = MenuEntryListState()
        state.searchOpen = true
        state.query = "summit"
        state.enterSelection()
        state.toggleAll(listOf(first, first.copy(title = "Duplicate")))
        assertTrue(state.selecting)
        assertEquals(1, state.selectionCount)
        state.exitSelection()
        assertEquals(0, state.selectionCount)
        assertFalse(state.selecting)
        assertTrue(state.searchOpen)
        assertEquals("summit", state.query)
    }
}
