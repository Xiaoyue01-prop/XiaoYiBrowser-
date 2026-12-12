package com.example.webedge

/** Explicit note markers only: no guesses about arbitrary prose, no storage or network. */
internal object SmartNotes {
    private const val LIMIT = 500
    private val marker = Regex("(?iu)^(?:ghi[ \\t]+chú|lưu[ \\t]+ý|note|memo|備註|备注|筆記|笔记|メモ)[ \\t\\u00a0\\u202f]*[:：]")
    private val bidiControls = Regex("[\\u061c\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]")

    fun parse(raw: String): String? {
        if (raw.length !in 1..LIMIT) return null
        if (raw.any { it.isISOControl() && it !in "\n\r\t" } || bidiControls.containsMatchIn(raw)) return null
        val text = raw.trim()
        val match = marker.find(text) ?: return null
        val content = text.substring(match.range.last + 1).trim()
        if (content.isEmpty() || content.none { it.isLetterOrDigit() }) return null
        // Multiple explicit notes are not one selection target.
        if (content.lineSequence().any { marker.containsMatchIn(it.trimStart()) }) return null
        return content
    }
}
