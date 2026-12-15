package com.example.webedge

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TabSnapshotWriterTest {
    @Test
    fun blockedWriterDoesNotBlockPublisherAndNewestSnapshotWins() {
        val io = Executors.newSingleThreadExecutor()
        val ui = Executors.newSingleThreadExecutor()
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val newestWritten = CountDownLatch(1)
        val written = mutableListOf<String>()
        val writer = TabSnapshotWriter<String>(io, { snapshot, isLatest ->
            if (snapshot == "old") {
                entered.countDown()
                check(resume.await(5, SECONDS))
                assertTrue(!isLatest())
            }
            written.add(snapshot)
            if (snapshot == "new") newestWritten.countDown()
        }, { throw AssertionError(it) })
        try {
            writer.submit("old")
            assertTrue(entered.await(5, SECONDS))
            // If the producer shares the IO monitor this future times out before the release latch.
            ui.submit {
                writer.submit("intermediate")
                writer.submit("new")
                assertEquals("new", writer.latest)
            }.get(2, SECONDS)
            resume.countDown()
            assertTrue(newestWritten.await(5, SECONDS))
            assertEquals(listOf("old", "new"), written)
        } finally {
            resume.countDown()
            io.shutdownNow()
            ui.shutdownNow()
        }
    }

    @Test
    fun aFailedWriteStillDeliversTheNextSnapshot() {
        val tasks = mutableListOf<Runnable>()
        val results = mutableListOf<String>()
        lateinit var writer: TabSnapshotWriter<String>
        writer = TabSnapshotWriter(tasks::add, { value, _ ->
            if (value == "failed") {
                writer.submit("retry")
                error("simulated storage failure")
            }
            results.add(value)
        }, { results.add("reported") })
        writer.submit("failed")
        tasks.single().run()
        assertEquals(listOf("reported", "retry"), results)
        assertEquals(null, writer.latest)
    }
    @Test
    fun failedLatestRemainsAvailableAndNextPublishRestartsWithoutSpin() {
        val tasks = mutableListOf<Runnable>()
        var fail = true
        var writes = 0
        val writer = TabSnapshotWriter<String>(tasks::add, { _, _ ->
            writes++
            if (fail) error("unconfirmed metadata")
        }, {})
        writer.submit("unsaved")
        tasks.removeAt(0).run()
        assertEquals("unsaved", writer.latest)
        assertEquals(1, writes)
        assertTrue(tasks.isEmpty())
        fail = false
        writer.submit("newest")
        tasks.removeAt(0).run()
        assertEquals(null, writer.latest)
        assertEquals(2, writes)
    }
}
