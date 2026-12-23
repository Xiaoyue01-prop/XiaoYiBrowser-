package com.example.webedge

import baseline.EchoHistorySearch as OldSearch
import baseline.EchoResultText as OldText
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.net.URI

private val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
@Volatile private var sink: Any? = null

private data class Sample(val nanos: Long, val bytes: Long)
private fun measure(action: () -> Any): Sample {
    val before = bean.currentThreadAllocatedBytes
    val start = System.nanoTime()
    sink = action()
    val elapsed = System.nanoTime() - start
    return Sample(elapsed, bean.currentThreadAllocatedBytes - before)
}

private fun compare(name: String, old: () -> Any, new: () -> Any) {
    check(old().toString() == new().toString()) { "Different results for $name" }
    repeat(8) { measure(old); measure(new) }
    val before = mutableListOf<Sample>()
    val after = mutableListOf<Sample>()
    repeat(21) {
        if (it % 2 == 0) { before += measure(old); after += measure(new) }
        else { after += measure(new); before += measure(old) }
    }
    for ((variant, samples) in listOf("before" to before, "after" to after)) {
        println("$name,$variant,${samples.map { it.nanos }.sorted()[10]},${samples.map { it.bytes }.sorted()[10]}")
    }
}

// Differential fixtures use the actual implementation from the supplied archive.
private fun verifyParity() {
    val random = kotlin.random.Random(24)
    val terms = listOf("Đà Nẵng", "CÔNG nghệ", "nhà", "alpha", "βήτα", "báo", "😄", "123", "!!!")
    repeat(30) {
        val entries = List(60) {
            val url = when (random.nextInt(8)) {
                0 -> "about:blank"
                1 -> "https://user:pass@example.org/"
                2 -> "file:///private"
                else -> "https://news.example.org/alpha/${random.nextInt(20)}"
            }
            Entry(terms.random(random), url, random.nextLong(1, 30))
        }
        val original = entries.map { baseline.Entry(it.title, it.url, it.time) }
        val raw = entries.associate { EchoHistorySearch.visit(it) to terms.random(random) }
        val words = raw.mapValues { EchoHistorySearch.fold(it.value) }
        val oldWords = words.mapKeys { baseline.EchoHistorySearch.Visit(it.key.url, it.key.time) }
        for (query in terms + listOf("", "cong nghe", "alpha bao", "da da", "123 nha")) {
            val matches = EchoHistorySearch.ranked(entries, words, EchoHistorySearch.tokens(query))
            val before = OldSearch.find(original, oldWords, query)
            check(matches.map { it.entry }.toString() == before.toString())
            for ((match, oldEntry) in matches.zip(before)) {
                check(match.requiresBody == OldSearch.find(listOf(oldEntry), emptyMap(), query).isEmpty())
                val body = raw.getValue(EchoHistorySearch.visit(match.entry))
                check(EchoResultText.snippet(body, query).toString() == OldText.snippet(body, query).toString())
            }
        }
        val urls = entries.shuffled(random).take(20).mapTo(linkedSetOf()) { it.url }
        val old = baseline.SyncData.seed(original, original)
        val new = SyncData.seed(entries, entries)
        val expected = urls.fold(old) { state, url -> state.removeHistory(url, 20) }
            .let { result -> urls.fold(result) { state, url -> state.bookmark(null, url, 21) } }
        val actual = new.removeHistoryBatch(urls, 20).removeBookmarkBatch(urls, 21)
        check(expected.toString() == actual.toString())
        check(expected.merge(old).toString() == actual.merge(new).toString())
    }
    System.err.println("PASS 420 search comparisons and 30 mixed deletion/merge fixtures")
}

fun main() {
    verifyParity()
    check(bean.isThreadAllocatedMemorySupported)
    bean.isThreadAllocatedMemoryEnabled = true
    val entries = (1..300).map { Entry("Điện thoại và công nghệ $it", "https://www.example.org/$it", it.toLong()) }
    val original = entries.map { baseline.Entry(it.title, it.url, it.time) }
    val oldSync = baseline.SyncData.seed(original, original)
    val sync = SyncData.seed(entries, entries)
    val urls = entries.mapTo(linkedSetOf()) { it.url }
    println("workload,version,median_ns,median_allocated_bytes")
    compare("history300",
        { urls.fold(oldSync) { state, url -> state.removeHistory(url, 500) } },
        { sync.removeHistoryBatch(urls, 500) })
    compare("bookmarks300",
        { urls.fold(oldSync) { state, url -> state.bookmark(null, url, 500) } },
        { sync.removeBookmarkBatch(urls, 500) })
    // Reproduce result preparation in EchoHistorySheet, excluding Android binding.
    val query = "cong nghe"
    compare("echo300", {
        OldSearch.find(original, emptyMap(), query).map { entry ->
            val host = URI(entry.url).host.removePrefix("www.")
            val snippet = OldText.snippet("", query)
            val bodyMatch = snippet == null && query.isNotBlank() && OldSearch.find(listOf(entry), emptyMap(), query).isEmpty()
            Triple(entry, host, bodyMatch)
        }
    }, {
        val words = EchoHistorySearch.tokens(query)
        EchoHistorySearch.ranked(entries, emptyMap(), words).map { match ->
            val snippet = EchoResultText.snippetFor("", words)
            Triple(match.entry, match.host.removePrefix("www."), snippet == null && match.requiresBody)
        }
    })
}
