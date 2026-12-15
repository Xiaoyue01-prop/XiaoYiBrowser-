package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuTabSelectionTest {
    @Test
    fun togglesSingleSelectionAndClearsWhenReopened() {
        val selection = MenuTabSelection()
        assertFalse(selection.active)
        selection.enter()
        selection.toggle(2)
        assertTrue(2L in selection)
        selection.toggle(2)
        assertEquals(0, selection.count)
        selection.toggle(3)
        val pendingClose = selection.snapshot()
        selection.exit()
        selection.enter()
        assertTrue(selection.active)
        assertEquals(0, selection.count)
        assertEquals(setOf(3L), pendingClose)
    }

    @Test
    fun togglesAllTabsInTheCurrentGroup() {
        val selection = MenuTabSelection()
        val visible = listOf(10L, 20L, 30L)
        selection.enter()
        selection.toggle(20)
        selection.toggleAll(visible)
        assertEquals(visible.toSet(), selection.snapshot())
        selection.toggleAll(visible)
        assertTrue(selection.snapshot().isEmpty())
        selection.toggleAll(emptyList())
        assertEquals(0, selection.count)
    }
}
