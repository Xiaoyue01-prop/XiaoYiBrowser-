package com.example.webedge

import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailAsyncLoadingTest {
    private class ManualExecutor : Executor {
        val tasks = ArrayDeque<Runnable>()
        var executions = 0
        override fun execute(command: Runnable) {
            executions++
            tasks.add(command)
        }
        fun runNext(): Boolean {
            val task = tasks.poll() ?: return false
            task.run()
            return true
        }
        fun runAll() { while (runNext()) Unit }
    }

    private class ManualMain {
        private val tasks = ArrayDeque<Runnable>()
        val pending: Int get() = tasks.size
        fun post(task: Runnable) { tasks.add(task) }
        fun drain() {
            while (true) {
                val task = tasks.poll() ?: return
                task.run()
            }
        }
    }

    @Test
    fun previewsLoadSequentiallyByPriorityAndDeduplicateTheSameFileKey() {
        val io = ManualExecutor()
        val main = ManualMain()
        val loaded = mutableListOf<Pair<Long, Long>>()
        val loader = RestoredThumbnailLoader<String>(
            executor = io,
            dispatchMain = main::post,
            load = { id, version ->
                loaded.add(id to version)
                "p:$id:$version"
            }
        )
        val shown = mutableListOf<String>()
        loader.request(2L, 1L, ThumbnailLoadPriority.BUFFER) { shown.add("low:$it"); true }
        loader.request(1L, 1L, ThumbnailLoadPriority.VISIBLE) { shown.add("visible:$it"); true }
        loader.request(3L, 4L, ThumbnailLoadPriority.VISIBLE) { shown.add("shared1:$it"); true }
        loader.request(3L, 4L, ThumbnailLoadPriority.ACTIVE) { shown.add("shared2:$it"); true }

        // Only one background job may run at once, even with several queued requests.
        assertEquals(1, io.executions)
        assertTrue(loaded.isEmpty())

        assertTrue(io.runNext())
        main.drain()
        assertTrue(io.runNext())
        main.drain()
        assertTrue(io.runNext())
        main.drain()

        assertTrue(io.tasks.isEmpty())
        assertEquals(0, main.pending)
        assertEquals(3, io.executions)
        assertEquals(listOf(2L to 1L, 3L to 4L, 1L to 1L), loaded)
        assertEquals(
            listOf("low:p:2:1", "shared1:p:3:4", "shared2:p:3:4", "visible:p:1:1"),
            shown
        )
    }

    @Test
    fun queuedPreviewCanBePromotedWithoutStartingSecondBackgroundJob() {
        val io = ManualExecutor()
        val main = ManualMain()
        val loaded = mutableListOf<Long>()
        val loader = RestoredThumbnailLoader<String>(
            io, main::post, { id, _ -> loaded.add(id); "p$id" }
        )
        val shown = mutableListOf<Long>()
        loader.request(1L, 1L, ThumbnailLoadPriority.VISIBLE) { shown.add(1L); true }
        val low = loader.request(2L, 1L, ThumbnailLoadPriority.BUFFER) { shown.add(2L); true }
        loader.request(3L, 1L, ThumbnailLoadPriority.VISIBLE) { shown.add(3L); true }
        assertEquals(1, io.executions)

        low.promote(ThumbnailLoadPriority.ACTIVE)
        assertEquals(1, io.executions)

        while (io.runNext()) main.drain()
        assertEquals(listOf(1L, 2L, 3L), loaded)
        assertEquals(listOf(1L, 2L, 3L), shown)
    }

    @Test
    fun cancelledAndUnconsumedPreviewsAreDiscardedAndMissingFilesAreNotRetried() {
        val io = ManualExecutor()
        val main = ManualMain()
        val discarded = mutableListOf<String>()
        val shown = mutableListOf<String>()
        val loaded = mutableListOf<Long>()
        val loader = RestoredThumbnailLoader<String>(
            executor = io,
            dispatchMain = main::post,
            load = { id, _ ->
                loaded.add(id)
                if (id == 9L) null else "p$id"
            },
            discard = { discarded.add(it) }
        )

        // Cancel while the background decode is still in flight.
        loader.request(8L, 1L, ThumbnailLoadPriority.VISIBLE) { shown.add(it); true }.cancel()
        io.runAll()
        main.drain()
        assertTrue(shown.isEmpty())
        assertEquals(listOf("p8"), discarded)
        assertEquals(listOf(8L), loaded)

        // Cancel after decode finished but before the main-thread publish.
        val late = loader.request(7L, 1L, ThumbnailLoadPriority.VISIBLE) { shown.add(it); true }
        assertTrue(io.runNext())
        assertEquals(1, main.pending)
        late.cancel()
        main.drain()
        assertTrue(shown.isEmpty())
        assertEquals(listOf("p8", "p7"), discarded)

        // A result no subscriber can use is discarded instead of staying in RAM.
        loader.request(6L, 1L, ThumbnailLoadPriority.VISIBLE) { false }
        io.runAll()
        main.drain()
        assertEquals(listOf("p8", "p7", "p6"), discarded)

        // A missing file is remembered, so repeated requests do not touch disk again.
        loader.request(9L, 1L, ThumbnailLoadPriority.VISIBLE) { shown.add(it); true }
        io.runAll()
        main.drain()
        assertEquals(listOf(8L, 7L, 6L, 9L), loaded)
        assertEquals(4, io.executions)
        loader.request(9L, 1L, ThumbnailLoadPriority.VISIBLE) { shown.add(it); true }
        io.runAll()
        main.drain()
        assertEquals(4, io.executions)
        assertTrue(io.tasks.isEmpty())
    }

    @Test
    fun cancelledRunCannotSatisfyANewRequestForTheSameFile() {
        val io = ManualExecutor()
        val main = ManualMain()
        val loaded = mutableListOf<String>()
        val discarded = mutableListOf<String>()
        val oldShown = mutableListOf<String>()
        val newShown = mutableListOf<String>()
        val loader = RestoredThumbnailLoader<String>(
            io, main::post, { id, version ->
                val value = "load:${loaded.size + 1}:$id:$version"
                loaded.add(value)
                value
            },
            discard = { discarded.add(it) }
        )
        val cancelled = loader.request(31L, 2L, ThumbnailLoadPriority.VISIBLE) {
            oldShown.add(it); true
        }
        assertEquals(1, io.executions)
        cancelled.cancel()
        loader.request(31L, 2L, ThumbnailLoadPriority.ACTIVE) {
            oldShown.add("unexpected"); newShown.add(it); true
        }
        assertEquals(1, io.executions)
        assertTrue(io.runNext())
        main.drain()
        assertEquals(listOf("load:1:31:2"), discarded)
        assertTrue(oldShown.isEmpty())
        assertTrue(newShown.isEmpty())
        assertEquals(2, io.executions)
        assertTrue(io.runNext())
        main.drain()
        assertEquals(listOf("load:2:31:2"), newShown)
        assertTrue(oldShown.isEmpty())
        assertEquals(listOf("load:1:31:2"), discarded)
        assertTrue(io.tasks.isEmpty())
    }

    @Test
    fun destroyingTheUiScopeCancelsTrackedRequestsAndRejectsNewOnes() {
        val scope = ThumbnailRequestScope()
        val io = ManualExecutor()
        val main = ManualMain()
        val shown = mutableListOf<Long>()
        val discarded = mutableListOf<String>()
        val loader = RestoredThumbnailLoader<String>(
            io, main::post, { id, _ -> "p$id" }, discard = { discarded.add(it) }
        )
        val active = scope.track(
            loader.request(11L, 2L, ThumbnailLoadPriority.ACTIVE) { shown.add(11L); true }
        )
        assertNotNull(active)
        assertEquals(1, io.tasks.size)

        scope.close()
        assertTrue(scope.isClosed)
        assertNull(scope.track(
            loader.request(12L, 2L, ThumbnailLoadPriority.ACTIVE) { shown.add(12L); true }
        ))
        io.runAll()
        main.drain()
        assertTrue(shown.isEmpty())
        assertEquals(listOf("p11"), discarded)
        assertTrue(io.tasks.isEmpty())
    }

    @Test
    fun restoredPreviewPolicyRejectsEveryStaleOrUnsafePublish() {
        val url = "https://example.org/a"
        fun allowed(
            ownedNormal: Boolean = true,
            isPrivate: Boolean = false,
            id: Long = 5L,
            tabUrl: String = url,
            thumbnailUrl: String? = url,
            thumbnailVersion: Long = 9L,
            hasThumbnail: Boolean = false,
            expectedId: Long = 5L,
            expectedUrl: String = url,
            expectedVersion: Long = 9L
        ): Boolean = RestoredThumbnailPolicy.canApply(
            ownedNormal, isPrivate, id, tabUrl, thumbnailUrl, thumbnailVersion,
            hasThumbnail, expectedId, expectedUrl, expectedVersion
        )

        assertTrue(allowed())
        assertFalse(allowed(ownedNormal = false)) // closed or replaced tab object
        assertFalse(allowed(isPrivate = true))
        assertFalse(allowed(id = 0L))
        assertFalse(allowed(expectedId = 6L))
        assertFalse(allowed(tabUrl = "https://example.org/changed")) // URL changed
        assertFalse(allowed(thumbnailUrl = "https://example.org/old"))
        assertFalse(allowed(thumbnailUrl = null))
        assertFalse(allowed(expectedUrl = ""))
        assertFalse(allowed(thumbnailVersion = 10L)) // newer capture incremented version
        assertFalse(allowed(expectedVersion = 8L))
        assertFalse(allowed(expectedVersion = 0L))
        assertFalse(allowed(hasThumbnail = true)) // never overwrite an existing/newer bitmap
    }

    @Test
    fun tabManagerGuardsRejectClosedUrlChangedVersionIncrementedReplacedAndPrivateTabs() {
        val url = "https://example.org/page"
        val manager = TabManager()
        manager.restoreTabs(
            listOf(
                PersistedTab(101L, url, "A", true, thumbnailUrl = url, thumbnailVersion = 7L),
                PersistedTab(
                    102L, "https://example.org/other", "B", false,
                    thumbnailUrl = "https://example.org/other", thumbnailVersion = 3L
                )
            )
        )
        var changes = 0
        manager.setOnChangeListener { changes++ }
        val tab = requireNotNull(manager.getActive())
        val request = requireNotNull(manager.restoredThumbnailRequest(tab))
        assertEquals(TabManager.RestoredThumbnailRequest(101L, url, 7L), request)
        assertTrue(manager.canApplyRestoredThumbnail(tab, 101L, url, 7L))

        tab.url = "$url?next"
        assertFalse(manager.canApplyRestoredThumbnail(tab, 101L, url, 7L))
        assertNull(manager.restoredThumbnailRequest(tab))
        tab.url = url
        assertTrue(manager.canApplyRestoredThumbnail(tab, 101L, url, 7L))

        tab.thumbnailVersion = 8L
        assertFalse(manager.canApplyRestoredThumbnail(tab, 101L, url, 7L))
        assertEquals(8L, manager.restoredThumbnailRequest(tab)?.version)
        tab.thumbnailVersion = 7L

        val sameIdDifferentObject =
            TabManager.Tab(id = 101L, url = url, thumbnailUrl = url, thumbnailVersion = 7L)
        assertFalse(manager.canApplyRestoredThumbnail(sameIdDifferentObject, 101L, url, 7L))
        assertNull(manager.restoredThumbnailRequest(sameIdDifferentObject))
        assertEquals(0, changes)

        val privateTab = requireNotNull(manager.switchMode(true))
        privateTab.url = url
        privateTab.thumbnailUrl = url
        privateTab.thumbnailVersion = 7L
        assertTrue(privateTab.isPrivate)
        assertNull(manager.restoredThumbnailRequest(privateTab))
        assertFalse(manager.canApplyRestoredThumbnail(privateTab, privateTab.id, url, 7L))
        manager.switchMode(false)

        val removed = requireNotNull(manager.close(101L))
        assertFalse(manager.canApplyRestoredThumbnail(removed, 101L, url, 7L))
        assertNull(manager.restoredThumbnailRequest(removed))

        manager.restoreTabs(
            listOf(PersistedTab(101L, url, "Replacement", true, thumbnailUrl = url, thumbnailVersion = 7L))
        )
        val replacement = requireNotNull(manager.getActive())
        assertTrue(replacement !== removed)
        assertFalse(manager.canApplyRestoredThumbnail(removed, 101L, url, 7L))
        assertNull(manager.restoredThumbnailRequest(removed))
        assertTrue(manager.canApplyRestoredThumbnail(replacement, 101L, url, 7L))
    }

    @Test
    fun lateResultAfterTabCloseIsRejectedAndDiscarded() {
        val io = ManualExecutor()
        val main = ManualMain()
        val events = mutableListOf<String>()
        val manager = TabManager()
        manager.restoreTabs(
            listOf(
                PersistedTab(
                    211L, "https://close.example/", "A", true,
                    thumbnailUrl = "https://close.example/", thumbnailVersion = 6L
                ),
                PersistedTab(
                    212L, "https://open.example/", "B", false,
                    thumbnailUrl = "https://open.example/", thumbnailVersion = 7L
                )
            )
        )
        val tab = requireNotNull(manager.getActive())
        val request = requireNotNull(manager.restoredThumbnailRequest(tab))
        val loader = RestoredThumbnailLoader<String>(
            io, main::post, { id, version -> "p:$id:$version" },
            discard = { events.add("discard:$it") }
        )
        val handle = loader.request(request.id, request.version, ThumbnailLoadPriority.VISIBLE) { payload ->
            if (!manager.canApplyRestoredThumbnail(tab, request.id, request.url, request.version)) {
                false
            } else {
                events.add("publish:$payload")
                true
            }
        }
        assertNotNull(handle)
        assertNotNull(manager.close(tab.id))
        io.runAll()
        main.drain()
        assertTrue(events.none { it.startsWith("publish:") })
        assertEquals(listOf("discard:p:211:6"), events)
    }

    @Test
    fun closingTabOrCancellingItsScopeDropsPendingPreviewWithoutPublishing() {
        val io = ManualExecutor()
        val main = ManualMain()
        val events = mutableListOf<String>()
        val manager = TabManager()
        manager.restoreTabs(
            listOf(
                PersistedTab(
                    201L, "https://a.example/", "A", true,
                    thumbnailUrl = "https://a.example/", thumbnailVersion = 4L
                ),
                PersistedTab(
                    202L, "https://b.example/", "B", false,
                    thumbnailUrl = "https://b.example/", thumbnailVersion = 5L
                )
            )
        )
        val tab = requireNotNull(manager.getActive())
        val request = requireNotNull(manager.restoredThumbnailRequest(tab))
        val scope = ThumbnailRequestScope()
        val loader = RestoredThumbnailLoader<String>(
            io, main::post, { id, version -> "p:$id:$version" },
            discard = { events.add("discard:$it") }
        )
        val handle = scope.track(
            loader.request(request.id, request.version, ThumbnailLoadPriority.VISIBLE) { payload ->
                if (!manager.canApplyRestoredThumbnail(tab, request.id, request.url, request.version)) {
                    false
                } else {
                    events.add("publish:$payload")
                    true
                }
            }
        )
        assertNotNull(handle)
        scope.cancel(handle)
        assertNotNull(manager.close(tab.id))
        io.runAll()
        main.drain()
        assertTrue(events.none { it.startsWith("publish:") })
        assertEquals(listOf("discard:p:201:4"), events)

        // Private tabs are refused before any loader request can be created.
        val privateTab = requireNotNull(manager.switchMode(true))
        privateTab.url = "https://private.example/"
        privateTab.thumbnailUrl = privateTab.url
        privateTab.thumbnailVersion = 9L
        assertNull(manager.restoredThumbnailRequest(privateTab))
        assertFalse(manager.canApplyRestoredThumbnail(privateTab, privateTab.id, privateTab.url, 9L))
        assertTrue(io.tasks.isEmpty())
    }

    @Test
    fun metadataDecodeRestoresAllFieldsWithoutThumbnailOrAnyImageDecode() {
        val saved = JSONArray()
            .put(
                JSONObject()
                    .put("id", 301L)
                    .put("url", "https://example.com/article")
                    .put("title", "Article")
                    .put("active", true)
                    .put("thumbnailUrl", "https://example.com/article")
                    .put("thumbnailVersion", 42L)
                    .put("desktop", true)
                    .put("group", 7L)
                    .put("readingUrl", "https://example.com/article")
                    .put("scrollX", 12)
                    .put("scrollY", 345)
            )
            .put(
                JSONObject()
                    .put("id", 302L)
                    .put("url", "https://example.com/plain")
                    .put("title", "Plain")
                    .put("active", false)
                    .put("thumbnailUrl", "")
                    .put("thumbnailVersion", 0L)
            )
        val tabs = SavedTabRecords.decodeTabs(saved)
        assertEquals(2, tabs.size)
        val first = tabs[0]
        assertNull(first.thumbnail)
        assertEquals(301L, first.id)
        assertEquals("https://example.com/article", first.url)
        assertEquals("Article", first.title)
        assertTrue(first.isActive)
        assertEquals("https://example.com/article", first.thumbnailUrl)
        assertEquals(42L, first.thumbnailVersion)
        assertTrue(first.desktop)
        assertEquals(7L, first.groupId)
        assertEquals(TabReadingPosition("https://example.com/article", 12, 345), first.readingPosition)
        val second = tabs[1]
        assertNull(second.thumbnail)
        assertEquals(302L, second.id)
        assertEquals("https://example.com/plain", second.url)
        assertEquals("Plain", second.title)
        assertFalse(second.isActive)
        assertEquals("", second.thumbnailUrl)
        assertEquals(0L, second.thumbnailVersion)
        assertFalse(second.desktop)
        assertEquals(TabManager.MAIN_GROUP_ID, second.groupId)
        assertNull(second.readingPosition)
        assertTrue(tabs.all { it.thumbnail == null })

        val source = PersistedTab(
            401L, "https://example.com/meta", "Meta", false,
            thumbnailUrl = "https://example.com/meta", thumbnailVersion = 21L,
            desktop = true, groupId = 9L,
            readingPosition = TabReadingPosition("https://example.com/meta", 3, 4)
        )
        val roundTrip = SavedTabRecords.decodeTabs(
            JSONArray().put(
                SavedTabRecords.encodeTab(source, SavedTabRecords.SavedPreview(21L, source.thumbnailUrl))
            )
        )
        assertEquals(source, roundTrip.single())
        assertNull(roundTrip.single().thumbnail)
    }

    @Test
    fun storeLoadTabsPathReturnsMetadataOnlyAndLeavesDecodeToBackgroundIo() {
        val storeFile = sequenceOf(
            File("src/main/java/com/example/webedge/Store.kt"),
            File("app/src/main/java/com/example/webedge/Store.kt")
        ).first { it.isFile }
        val source = storeFile.readText()
        val loadTabs = source
            .substringAfter("internal fun loadTabs(): List<PersistedTab>")
            .substringBefore("internal fun loadTabGroups")
        assertTrue(loadTabs.contains("ProtectedRecords.readArray(sp, \"saved_tabs\", strictSchema = true)"))
        assertTrue(loadTabs.contains("SavedTabRecords.decodeTabs(arr)"))
        for (forbidden in listOf(
            "thumbnails.load", "thumbnails.exists", "BitmapFactory", "requestThumbnailLoad",
            "Summit thumbnail", "Summit load saved thumbnail"
        )) {
            assertFalse("Store.loadTabs startup path must not reference $forbidden", loadTabs.contains(forbidden))
        }
        // The same disk/decode markers remain on the background loader path.
        assertTrue(source.contains("browserStartupTrace(\"Summit load saved thumbnail\")"))
    }

    @Test
    fun snapshotBeforeRestoredPreviewFinishesKeepsVersionUrlAndDiskRetention() {
        val url = "https://example.com/page"
        val old = SavedTabRecords.SavedPreview(17L, url)
        val manager = TabManager()
        manager.restoreTabs(
            listOf(
                PersistedTab(
                    401L, url, "Saved", true, thumbnailUrl = url, thumbnailVersion = 17L,
                    desktop = true, groupId = 7L,
                    readingPosition = TabReadingPosition(url, 10, 20)
                )
            ),
            listOf(TabManager.Group(7L, "Research"))
        )
        val exported = manager.snapshotForPersistence().tabs.single()
        assertNull(exported.thumbnail)
        assertEquals(17L, exported.thumbnailVersion)
        assertEquals(url, exported.thumbnailUrl)
        assertEquals(TabReadingPosition(url, 10, 20), exported.readingPosition)

        val plan = SavedTabRecords.planPreview(
            old = old,
            hasUsableThumbnail = false,
            thumbnailVersion = exported.thumbnailVersion,
            thumbnailUrl = exported.thumbnailUrl,
            oldPreviewExists = { error("A null thumbnail must not probe or write the image file") }
        )
        assertFalse(plan.saveThumbnail)
        assertEquals(old, plan.preview)
        val encoded = SavedTabRecords.encodeTab(exported, plan.preview)
        assertEquals(old.version, encoded.getLong("thumbnailVersion"))
        assertEquals(old.url, encoded.getString("thumbnailUrl"))
        assertEquals(old, SavedTabRecords.parsePreviews(JSONArray().put(encoded).toString())[401L])
        val retained = mapOf(401L to plan.preview.version)
        assertTrue(previewRetainedOnDisk(retained, PreviewFileKey(401L, 17L)))
        assertFalse(previewRetainedOnDisk(retained, PreviewFileKey(401L, 16L)))
        assertTrue(previewRetainedOnDisk(retained, PreviewFileKey(401L)))
        assertFalse(previewRetainedOnDisk(emptyMap(), PreviewFileKey(401L, 17L)))

        // A newer capture still plans a save, while an equal existing preview is reused.
        val newer = SavedTabRecords.planPreview(
            old = old, hasUsableThumbnail = true, thumbnailVersion = 18L,
            thumbnailUrl = "https://example.com/next", oldPreviewExists = { false }
        )
        assertTrue(newer.saveThumbnail)
        assertEquals(SavedTabRecords.SavedPreview(18L, "https://example.com/next"), newer.preview)
        val same = SavedTabRecords.planPreview(
            old = old, hasUsableThumbnail = true, thumbnailVersion = 17L,
            thumbnailUrl = url, oldPreviewExists = { true }
        )
        assertFalse(same.saveThumbnail)
        assertEquals(old, same.preview)
    }
}
