package com.example.webedge

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.system.measureNanoTime

/** Controlled queue comparison with a 15 ms writer. This measures the publisher, not JPEG IO. */
fun main() {
    val sleeps = Executors.newSingleThreadScheduledExecutor()
    val disk = Executors.newSingleThreadExecutor()
    try {
        for (version in listOf("v1-monitor-model", "v2-mailbox")) {
            val samples = List(70) {
                val entered = CountDownLatch(1)
                val finished = CountDownLatch(1)
                val release = CountDownLatch(1)
                val lock = Any()
                val snapshot = Any()
                val writer = TabSnapshotWriter<Any>(disk, { item, _ ->
                    if (item === snapshot) {
                        entered.countDown()
                        check(release.await(5, SECONDS))
                    }
                }, { throw it })
                if (version == "v1-monitor-model") {
                    disk.execute {
                        synchronized(lock) {
                            entered.countDown()
                            check(release.await(5, SECONDS))
                        }
                    }
                } else {
                    writer.submit(snapshot)
                }
                check(entered.await(5, SECONDS))
                sleeps.schedule({ release.countDown() }, 15, MILLISECONDS)
                val elapsed = measureNanoTime {
                    if (version == "v1-monitor-model") synchronized(lock) { Any() }
                    else writer.submit(Any())
                }
                disk.execute { finished.countDown() }
                check(finished.await(5, SECONDS))
                elapsed
            }.drop(10).sorted()
            val p = listOf(50, 95, 99).joinToString(" ") { percentile ->
                "p${percentile}_us=${samples[((samples.size * percentile + 99) / 100 - 1)].toDouble() / 1000}"
            }
            println("$version n=${samples.size} $p")
        }
    } finally {
        disk.shutdownNow()
        sleeps.shutdownNow()
    }
}
