package com.example.webedge

import com.sun.management.ThreadMXBean
import java.io.File
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType
import java.lang.ref.Reference
import kotlin.system.measureNanoTime

private fun show(label: String, times: List<Long>, alloc: List<Long>) {
    val ms = times.sorted()
    val p = listOf(50, 95, 99).joinToString(" ") { n ->
        "p${n}_us=${ms[(n * ms.size + 99) / 100 - 1] / 1000.0}"
    }
    println("$label n=${times.size} $p median_thread_bytes=${alloc.sorted()[alloc.size / 2]}")
}

fun main(args: Array<String>) {
    val input = File(args[0])
    val index = File(args[1])
    val platform = File(args[2])
    val beans = ManagementFactory.getThreadMXBean() as ThreadMXBean
    fun load(version: String): DomainSuffixLookup = if (version == "v1") {
        input.bufferedReader().useLines(PublicSuffixRules::read)
    } else {
        val extra = platform.bufferedReader().useLines(PublicSuffixRules::read)
        index.inputStream().use { IndexedPublicSuffixRules.read(it, extra) }
    }

    val mode = args.getOrNull(3)
    if (mode == "heap-v1" || mode == "heap-v2") {
        // Run this mode in a separate SerialGC JVM. GC is used only in this host benchmark to
        // distinguish the retained index from temporary parsing allocations.
        val version = mode.removePrefix("heap-")
        repeat(5) { check(load(version).registrableDomain("www.example.co.uk") == "example.co.uk") }
        val memory = Runtime.getRuntime()
        fun used() = memory.totalMemory() - memory.freeMemory()
        fun collect() {
            repeat(3) { System.gc() }
        }
        val pools = ManagementFactory.getMemoryPoolMXBeans().filter { it.type == MemoryType.HEAP }
        collect()
        pools.forEach { it.resetPeakUsage() }
        val before = used()
        check(load(version).registrableDomain("www.example.co.uk") == "example.co.uk")
        val peakAboveBaseline = maxOf(used(), pools.sumOf { it.peakUsage.used }) - before
        val held = arrayOfNulls<DomainSuffixLookup>(10)
        collect()
        val empty = used()
        for (i in held.indices) held[i] = load(version)
        collect()
        val retained = (used() - empty) / held.size
        Reference.reachabilityFence(held)
        println("$version retained_heap_delta_per_index=$retained peak_heap_delta_approx=$peakAboveBaseline")
        return
    }
    if (mode != null) {
        val before = beans.currentThreadAllocatedBytes
        val elapsed = measureNanoTime { check(load(mode).registrableDomain("www.example.co.uk") == "example.co.uk") }
        println("$mode first_parse_us=${elapsed / 1000.0} thread_bytes=${beans.currentThreadAllocatedBytes - before}")
        return
    }

    val hosts = input.readLines().asSequence().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("//") }
        .mapNotNull { UrlIdentity.canonicalHost(it.removePrefix("!").removePrefix("*.")) }
        .map { "test.something.$it" }.toList()
    for (version in listOf("v1", "v2")) {
        repeat(10) { load(version) }
        val loads = ArrayList<Long>()
        val allocations = ArrayList<Long>()
        repeat(35) {
            val bytes = beans.currentThreadAllocatedBytes
            loads.add(measureNanoTime { check(load(version).registrableDomain("www.example.co.uk") == "example.co.uk") })
            allocations.add(beans.currentThreadAllocatedBytes - bytes)
        }
        show("$version warm_load", loads, allocations)

        val rules = load(version)
        fun lookups(): Int = hosts.sumOf { rules.registrableDomain(it)?.length ?: 0 }
        val expected = lookups()
        repeat(15) { check(lookups() == expected) }
        val time = ArrayList<Long>()
        val mem = ArrayList<Long>()
        repeat(35) {
            val bytes = beans.currentThreadAllocatedBytes
            time.add(measureNanoTime { check(lookups() == expected) })
            mem.add(beans.currentThreadAllocatedBytes - bytes)
        }
        show("$version lookup_batch_${hosts.size}", time, mem)
    }
}
