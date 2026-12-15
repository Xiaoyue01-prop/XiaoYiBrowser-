package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File
import java.util.UUID

/** Real AtomicFile and AndroidKeyStore; only a disposable directory is touched. */
internal class PreviewDurabilityProbe(private val instrumentation: Instrumentation) {
    fun run() {
        val dir = File(instrumentation.targetContext.cacheDir, "preview-probe-${UUID.randomUUID()}")
        val result = Bundle()
        val status = try {
            check(dir.mkdirs())
            val id = 71L
            val old = byteArrayOf(-1, -40, -1, 1, -1, -39)
            val new = byteArrayOf(-1, -40, -1, 2, -1, -39)
            val storage = ThumbnailStorage(dir)
            // Existing V2 encrypted filename, then convert it while retaining version 10.
            storage.save(id, old)
            check(storage.load(id, 10L)!!.contentEquals(old))
            storage.prepareVersioned(id, 10L)
            check(!File(dir, PreviewFileKey(id).name).exists())
            storage.save(id, 11L, new)
            // Simulate termination before metadata commit by reopening with version 10.
            val reopened = ThumbnailStorage(dir)
            check(reopened.load(id, 10L)!!.contentEquals(old))
            check(reopened.load(id, 11L)!!.contentEquals(new))
            check(reopened.load(id, 12L) == null)
            // Acknowledged commit selects 11; only now prune version 10.
            reopened.prune(mapOf(id to 11L))
            check(reopened.load(id, 10L) == null)
            check(reopened.load(id, 11L)!!.contentEquals(new))
            // Renaming bytes to a different version must not pass authentication.
            File(dir, PreviewFileKey(id, 11L).name).copyTo(File(dir, PreviewFileKey(id, 12L).name))
            check(runCatching { reopened.load(id, 12L) }.isFailure)
            reopened.prune(emptyMap())
            check(dir.listFiles()!!.isEmpty())
            result.putString("stream", "PASS versioned preview durability, legacy conversion, authenticated version and prune")
            Activity.RESULT_OK
        } catch (error: Throwable) {
            result.putString("stream", "FAIL preview durability (${error.javaClass.simpleName})")
            Activity.RESULT_CANCELED
        } finally {
            dir.deleteRecursively()
        }
        instrumentation.finish(status, result)
    }
}
