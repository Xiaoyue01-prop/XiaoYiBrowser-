package com.example.webedge

/** Presentation only: keep original accents and use the same folding rules as search. */
internal object EchoResultText {
    private val words = Regex("[\\p{L}\\p{M}\\p{N}]+")
    private val spaces = Regex("\\s+")
    private val queryWords = Regex("[\\p{L}\\p{N}]+")

    data class Snippet(val text: String, val matches: List<IntRange>)

    private fun tokens(query: String) = queryWords.findAll(EchoHistorySearch.fold(query))
        .map { it.value }.distinct().toList()

    fun highlights(text: String, query: String): List<IntRange> = highlightsFor(text, tokens(query))

    private fun highlightsFor(text: String, tokens: List<String>): List<IntRange> {
        if (tokens.isEmpty()) return emptyList()
        return words.findAll(text).filter { word ->
            val folded = EchoHistorySearch.fold(word.value)
            tokens.any { it in folded }
        }.map { it.range }.toList()
    }

    fun snippet(body: String, query: String): Snippet? {
        val tokens = tokens(query)
        if (tokens.isEmpty() || body.isBlank()) return null
        val clean = spaces.replace(body, " ").trim()
        val first = words.findAll(clean).firstOrNull { word ->
            val folded = EchoHistorySearch.fold(word.value)
            tokens.any { it in folded }
        } ?: return null
        // Place the first match near the start; never cut a UTF-16 surrogate pair.
        var start = (first.range.first - 36).coerceAtLeast(0)
        if (start > 0) {
            val space = clean.indexOf(' ', start)
            if (space in start until first.range.first) start = space + 1
            if (Character.isLowSurrogate(clean[start])) start--
        }
        var end = (start + 180).coerceAtMost(clean.length)
        if (end < clean.length) {
            val space = clean.lastIndexOf(' ', end - 1)
            if (space > first.range.first && space > start + 100) end = space
            if (Character.isHighSurrogate(clean[end - 1])) end--
        }
        val excerpt = (if (start > 0) "…" else "") + clean.substring(start, end) +
            (if (end < clean.length) "…" else "")
        return Snippet(excerpt, highlightsFor(excerpt, tokens))
    }
}
