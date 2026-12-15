package com.example.webedge

/** Compiles only the fixed placeholders, leaving dynamic metrics to the owning WebView call. */
internal class EdgeScriptTemplate(private val source: String) {
    private val slots = Regex("%(?:INSET|MODE|BOTTOM|SCROLL_BOTTOM|COMPACT|PILL_METRICS)%")
        .findAll(source).map { it.range to it.value }.toList()

    fun render(inset: Int, mode: String, bottom: Int, scrollBottom: Int, compact: Boolean, metrics: String): String =
        buildString(source.length + metrics.length) {
            var start = 0
            for ((range, name) in slots) {
                append(source, start, range.first)
                when (name) {
                    "%INSET%" -> append(inset)
                    "%MODE%" -> append(mode)
                    "%BOTTOM%" -> append(bottom)
                    "%SCROLL_BOTTOM%" -> append(scrollBottom)
                    "%COMPACT%" -> append(compact)
                    "%PILL_METRICS%" -> append(metrics)
                }
                start = range.last + 1
            }
            append(source, start, source.length)
        }
}
