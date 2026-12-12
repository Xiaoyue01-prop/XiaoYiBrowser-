package com.example.webedge

import java.util.Locale

fun main() {
    val text = "Heading without punctuation\n\nHello world. Hello world.\n\nA final sentence."
    val parts = ReaderSpeechTimeline.parts(text, Locale.ENGLISH)
    check(parts == listOf("Heading without punctuation", "Hello world.", "Hello world.", "A final sentence."))
    val ranges = ReaderSpeechTimeline.ranges(text, parts)
    check(ranges.map { text.substring(it.start, it.end) } == parts)
    check(ranges[1].end < ranges[2].start)
    check(ranges.zipWithNext().all { (a,b) -> a.end <= b.start })
    val ends = listOf(800L, 2100L, 3600L, 5100L)
    check(ReaderSpeechTimeline.indexAt(ends, 0) == 0)
    check(ReaderSpeechTimeline.indexAt(ends, 799) == 0)
    check(ReaderSpeechTimeline.indexAt(ends, 800) == 1)
    check(ReaderSpeechTimeline.indexAt(ends, 2100) == 2)
    check(ReaderSpeechTimeline.indexAt(ends, 5100) == 3)
    check(ReaderSpeechTimeline.indexAt(emptyList(), 0) == -1)
    check(ReaderSpeechTimeline.restore(ends, 2, .5f) == 2850L)
    check(ReaderSpeechTimeline.restore(ends, -1, .5f) == 0L)
    check(ReaderSpeechTimeline.restore(ends, 1, Float.NaN) == 0L)
    check(ReaderSpeechTimeline.fingerprint(text) == ReaderSpeechTimeline.fingerprint(text))
    check(ReaderSpeechTimeline.fingerprint(text) != ReaderSpeechTimeline.fingerprint(text + "!"))
    val unicode = "你好。你好。\n\n😀 Hello."
    val unicodeParts = ReaderSpeechTimeline.parts(unicode, Locale.CHINESE)
    check(ReaderSpeechTimeline.ranges(unicode, unicodeParts).map { unicode.substring(it.start, it.end) } == unicodeParts)
    val long = "a".repeat(999) + "😀" + "b".repeat(1100)
    val longParts = ReaderSpeechTimeline.parts(long, Locale.ENGLISH)
    check(ReaderSpeechTimeline.ranges(long, longParts).map { long.substring(it.start, it.end) } == longParts)
    check(runCatching { ReaderSpeechTimeline.ranges("hello", listOf("not found")) }.isFailure)
    println("18 timeline assertions passed")
}
