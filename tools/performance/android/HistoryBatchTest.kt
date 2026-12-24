package com.example.webedge

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.widget.LinearLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class HistoryBatchTest : IsolatedStoreTest() {
    @Test fun batchWritesEachChangedRecordOnceAndPreservesUnselectedItems() {
        val context = RuntimeEnvironment.getApplication()
        val store = Store.get(context)
        val prefs = context.getSharedPreferences("edge", Context.MODE_PRIVATE)
        val a = "https://a.example.org"
        val b = "https://b.example.org"
        val c = "https://c.example.org"
        for (url in listOf(a, b, a, c)) store.addHistory("News", url)
        for (url in listOf(a, b, c)) {
            store.toggleBookmark("News", url)
            ReaderSpeechResume.save(context, ReaderSpeechResume.key(url + "#section", "part"), 1, .5f)
        }
        store.enableSync("test@example.org")
        val before = store.echoHistoryEntries().value
        val changes = mutableListOf<String>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> key?.let(changes::add) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        try {
            store.removeEntries("history", linkedSetOf(a, c))
            store.flush()
            assertEquals(listOf("history", "sync_state_v1"), changes.sorted())
            assertFalse(store.isCurrentEchoHistory(before))
            assertEquals(listOf(b), store.echoHistoryEntries().value.map { it.url })
            assertEquals(listOf(b), store.syncSnapshot()!!.historyEntries().map { it.url })
            assertNull(ReaderSpeechResume.load(context, ReaderSpeechResume.key(a, "part")))
            assertNotNull(ReaderSpeechResume.load(context, ReaderSpeechResume.key(b, "part")))
            assertNull(ReaderSpeechResume.load(context, ReaderSpeechResume.key(c, "part")))
            changes.clear()
            store.removeEntries("bookmarks", linkedSetOf(a, c))
            assertEquals(listOf("bookmarks", "sync_state_v1"), changes.sorted())
            assertEquals(listOf(b), store.list("bookmarks").map { it.url })
            val persisted = SyncJson.decode(checkNotNull(prefs.getString("sync_state_v1", null)))
            assertEquals(listOf(b), persisted.bookmarkEntries().map { it.url })
            assertEquals(store.syncSnapshot(), persisted)
        } finally {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    @Test fun dismissAndRefusedShowReleaseSheetReferences() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val store = Store.get(activity)
        store.addHistory("News", "https://a.example.org")
        val sheet = EntryListSheet(activity, store, 1f, { false }, 0, 0, {}, {}, {})
        fun field(name: String) = sheet.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(sheet)
        fun released() {
            for (name in listOf("bodyView", "listHolder", "moreButton", "sheetChrome", "pill", "blurSync")) {
                assertNull(name, field(name))
            }
            assertTrue((field("visible") as List<*>).isEmpty())
            assertTrue((field("checks") as Map<*, *>).isEmpty())
        }
        repeat(3) {
            sheet.show("Lịch sử", "history")
            assertTrue((field("listHolder") as LinearLayout).childCount > 0)
            sheet.dismiss()
            released()
        }
        activity.finish()
        sheet.show("Lịch sử", "history")
        released()
        controller.pause().stop().destroy()
    }
}
