package com.example.webedge

import java.util.Locale

fun main() {
    val q = ReaderSpeechQueue("Hello world. Next sentence. Last sentence.", Locale.ENGLISH)
    check(q.parts.size == 3)
    check(q.remaining == "Hello world.")
    q.range(0, 6); check(q.remaining == "world.")
    q.range(6, 2); check(q.remaining == "rld.")
    q.range(0, 1); check(q.offset == 8)
    q.next(); check(q.index == 1 && q.offset == 0 && q.remaining == "Next sentence.")
    q.previous(); check(q.index == 0 && q.offset == 0)
    q.previous(); check(q.index == 0)
    repeat(4) { q.next() }; check(q.finished && q.percent == 100 && q.remaining == "")
    val long = ReaderSpeechQueue("a".repeat(999) + "😀" + "b".repeat(1200), Locale.ENGLISH)
    check(long.parts.all { it.length <= 1000 && !Character.isHighSurrogate(it.last()) && !Character.isLowSurrogate(it.first()) })
    check(long.parts.joinToString("") == "a".repeat(999) + "😀" + "b".repeat(1200))
    check(ReaderSpeechQueue("  ", Locale.ENGLISH).finished)
    println("12 queue assertions passed")
}
