package com.example.webedge

import java.security.MessageDigest

/** Character offsets are UTF-16, as used by TextView spans. Times come from PCM frame counts. */
internal object ReaderSpeechTimeline {
    data class Range(val start: Int, val end: Int)
    fun parts(text: String, locale: java.util.Locale): List<String> =
        text.split(Regex("\\n[ \t\\r]*\\n")).flatMap { ReaderSpeechQueue(it, locale).parts }
    fun ranges(text: String, parts: List<String>): List<Range> {
        var cursor = 0
        return parts.map { part ->
            val start = text.indexOf(part, cursor)
            require(start >= cursor && part.isNotEmpty())
            Range(start, start + part.length).also { cursor = it.end }
        }
    }
    fun indexAt(ends: List<Long>, position: Long): Int {
        if (ends.isEmpty()) return -1
        var lo = 0; var hi = ends.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (ends[mid] <= position) lo = mid + 1 else hi = mid
        }
        return lo.coerceAtMost(ends.lastIndex)
    }
    fun fingerprint(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun restore(ends: List<Long>, index: Int, fraction: Float): Long {
        if (index !in ends.indices || !fraction.isFinite()) return 0L
        val start = if (index == 0) 0L else ends[index - 1]
        return start + ((ends[index] - start) * fraction.coerceIn(0f, 1f)).toLong()
    }
}
