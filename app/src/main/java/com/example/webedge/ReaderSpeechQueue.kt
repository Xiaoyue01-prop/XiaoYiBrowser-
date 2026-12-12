package com.example.webedge

import java.text.BreakIterator
import java.util.Locale

/** A bounded, in-memory queue. Resume at the last reported spoken range, or at the sentence start. */
internal class ReaderSpeechQueue(text: String, locale: Locale, limit: Int = 1000) {
    val parts: List<String> = buildList {
        val iterator = BreakIterator.getSentenceInstance(locale)
        iterator.setText(text)
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            val sentence = text.substring(start, end).trim()
            var offset = 0
            while (offset < sentence.length) {
                var cut = minOf(offset + limit.coerceAtLeast(2), sentence.length)
                if (cut < sentence.length && Character.isHighSurrogate(sentence[cut - 1])) cut--
                if (cut < sentence.length) {
                    val space = sentence.lastIndexOf(' ', cut - 1)
                    if (space > offset + (cut - offset) / 2) cut = space + 1
                }
                val chunk = sentence.substring(offset, cut).trim()
                if (chunk.isNotEmpty()) add(chunk)
                offset = cut
            }
            start = end
            end = iterator.next()
        }
    }
    var index = 0
        private set
    var offset = 0
        private set
    val finished get() = index >= parts.size
    val remaining get() = if (finished) "" else parts[index].substring(offset)
    val percent get() = if (parts.isEmpty()) 0 else (index * 100 / parts.size).coerceIn(0, 100)
    fun range(base: Int, start: Int) {
        if (finished) return
        var at = (base + start).coerceIn(0, parts[index].length - 1)
        if (at > 0 && Character.isLowSurrogate(parts[index][at])) at--
        offset = maxOf(offset, at)
    }
    fun next() { index = (index + 1).coerceAtMost(parts.size); offset = 0 }
    fun previous() { index = (index - 1).coerceAtLeast(0); offset = 0 }
}
