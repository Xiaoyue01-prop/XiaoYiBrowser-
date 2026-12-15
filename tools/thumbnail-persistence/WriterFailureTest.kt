package com.example.webedge

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

fun main() {
    val tasks = mutableListOf<Runnable>()
    var fail = true
    val written = mutableListOf<String>()
    val failures = mutableListOf<Exception>()
    val writer = TabSnapshotWriter<String>(tasks::add, { value, _ ->
        if (fail) error("unconfirmed write")
        written.add(value)
    }, failures::add)
    writer.submit("old")
    tasks.removeAt(0).run()
    check(writer.latest == "old" && tasks.isEmpty() && failures.size == 1)
    println("PASS failed snapshot retained; no busy retry")
    fail = false
    writer.submit("new")
    tasks.removeAt(0).run()
    check(writer.latest == null && written == listOf("new"))
    println("PASS subsequent publish replaces failed snapshot")

    val io = Executors.newSingleThreadExecutor()
    val ui = Executors.newSingleThreadExecutor()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val finished = CountDownLatch(1)
    val results = mutableListOf<String>()
    val async = TabSnapshotWriter<String>(io, { value, isLatest ->
        if (value == "old") {
            entered.countDown()
            check(release.await(5, SECONDS))
            check(!isLatest())
            error("old write failed")
        }
        results.add(value)
        finished.countDown()
    }, {})
    try {
        async.submit("old")
        check(entered.await(5, SECONDS))
        ui.submit {
            async.submit("intermediate")
            async.submit("latest")
            check(async.latest == "latest")
        }.get(2, SECONDS)
        release.countDown()
        check(finished.await(5, SECONDS))
        io.submit {}.get(5, SECONDS)
        check(results == listOf("latest") && async.latest == null)
        println("PASS blocked writer does not block publisher; failed old write never discards newest")
    } finally {
        release.countDown()
        io.shutdownNow()
        ui.shutdownNow()
    }
}
