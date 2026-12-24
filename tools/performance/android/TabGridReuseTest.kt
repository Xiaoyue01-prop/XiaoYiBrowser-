package com.example.webedge

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class TabGridReuseTest : IsolatedStoreTest() {
    // Robolectric replaces the Choreographer across tests. AndroidX 1.1 keeps
    // the old scheduler in a ThreadLocal, which can stall later spring callbacks.
    @org.junit.Before
    @org.junit.After
    fun resetFrameScheduler() {
        val handler = androidx.dynamicanimation.animation.AnimationHandler::class.java
            .getDeclaredField("sAnimatorHandler").apply { isAccessible = true }
        (handler.get(null) as ThreadLocal<*>).remove()
    }

    private fun tree(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(tree(view.getChildAt(i)))
    }

    private fun cards(root: View) = tree(root).filterIsInstance<TextView>()
        .filter { it !is EditText && it.text.startsWith("Tin ") }.associate { it.text.toString() to it.parent as View }

    private fun withGrid(test: (FrameLayout, TabManager, TabSwitcherController) -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val root = FrameLayout(activity)
        activity.setContentView(root)
        val manager = TabManager()
        manager.restoreTabs(List(30) { PersistedTab(it + 1L, "https://site.example/$it", "Tin $it", it == 0) })
        val grid = TabSwitcherController(activity, manager, Store.get(activity), root,
            { false }, Color.BLUE, {}, {}, { manager.close(it.id) }, {}, { it })
        try {
            grid.show(animate = false)
            test(root, manager, grid)
            grid.dismissForRotation()
            assertFalse(grid.isShowing)
            assertNull(grid.samplingTarget)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun rapidFilteringReusesMatchesAndDropsExcludedViews() = withGrid { root, manager, _ ->
        val input = tree(root).filterIsInstance<EditText>().single()
        val initial = cards(root)
        assertEquals(30, initial.size)
        val initialOrder = initial.keys.toList()
        val seen = initial.values.toMutableSet()
        for (query in listOf("T", "Ti", "Tin", "Tin 1", "Tin 12", "Tin 1", "")) {
            input.setText(query)
            val current = cards(root)
            assertEquals(initial.keys.filter { it.contains(query) }.toSet(), current.keys)
            assertSame(initial["Tin 12"], current["Tin 12"])
            seen.addAll(current.values)
        }
        assertEquals(initialOrder, cards(root).keys.toList())
        assertEquals(59, seen.size)
        manager.getCurrentTabs().single { it.title == "Tin 12" }.title = "Tin 123"
        input.setText("123")
        assertEquals(setOf("Tin 123"), cards(root).keys)
        assertNotSame(initial["Tin 12"], cards(root)["Tin 123"])
        input.setText("absent")
        assertTrue(cards(root).isEmpty())
        input.setText("")
        assertEquals(30, cards(root).size)
    }

    @Test fun selectionControlsAreLazyAndClosingDuringFilterDoesNotResurrectTab() = withGrid { root, manager, grid ->
        fun dots() = tree(root).filter { it.contentDescription == "Chọn tab" && it.visibility == View.VISIBLE }.count()
        assertTrue(tree(root).none { it.contentDescription == "Chọn tab" })
        val select = tree(root).single { it.contentDescription == "Chọn" }
        (select.parent as View).performClick()
        select.performClick()
        assertEquals(30, dots())
        cards(root).getValue("Tin 12").performClick()
        assertTrue(tree(root).any { it.contentDescription == "Đã chọn 1 tab" })
        grid.close()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            .idleFor(1, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(0, dots())
        val input = tree(root).filterIsInstance<EditText>().single()
        input.setText("Tin 1")
        tree(cards(root).getValue("Tin 12")).single { it.contentDescription == "Đóng tab" }.performClick()
        input.setText("Tin")
        assertEquals(29, manager.count())
        assertEquals(29, cards(root).size)
        assertFalse("Tin 12" in cards(root))
    }

    @Test fun filteringRebindsChangedCardsAndKeepsPrivatePreviewsIsolated() = withGrid { root, manager, grid ->
        val input = tree(root).filterIsInstance<EditText>().single()
        val before = cards(root)
        val tabs = manager.getCurrentTabs().associateBy { it.title }
        tabs.getValue("Tin 1").url = "https://changed.example"
        tabs.getValue("Tin 2").thumbnail = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        manager.switchTo(tabs.getValue("Tin 3").id)
        input.setText("Ti")
        val rebound = cards(root)
        for (i in 0..3) assertNotSame(before.getValue("Tin $i"), rebound.getValue("Tin $i"))
        assertSame(before.getValue("Tin 4"), rebound.getValue("Tin 4"))
        assertNotNull(grid.normalSheetSamplingTarget)
        manager.switchMode(true)
        manager.addNew("https://private.example", "Tin private")
        input.setText("Tin")
        assertEquals(setOf("Tin private"), cards(root).keys)
        assertNull(grid.normalSheetSamplingTarget)
        manager.switchMode(false)
        input.setText("")
        assertEquals(before.keys, cards(root).keys)
        assertNull(grid.normalSheetSamplingTarget)
    }

    @Test
    @Config(qualifiers = "w900dp-h400dp-land")
    fun restoredOwnersReplaceOldListenersAtSnapshotLimit() = withGrid { root, manager, _ ->
        val input = tree(root).filterIsInstance<EditText>().single()
        val old = cards(root)
        manager.restoreTabs(List(TabSnapshot.LIMIT) {
            PersistedTab(it + 1L, "https://site.example/$it", "Tin $it", it == 0)
        })
        input.setText("T")
        val current = cards(root)
        assertEquals(TabSnapshot.LIMIT, current.size)
        old.forEach { (title, card) -> assertNotSame(card, current.getValue(title)) }
        repeat(5) {
            for (query in listOf("Ti", "Tin", "", "T")) {
                input.setText(query)
                val next = cards(root)
                assertEquals(current.keys.toList(), next.keys.toList())
                current.forEach { (title, card) -> assertSame(card, next.getValue(title)) }
            }
        }
    }
}
