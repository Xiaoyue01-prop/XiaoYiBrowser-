package com.example.webedge

/** Local, bounded eligibility policy. Language classification is delegated to ML Kit. */
internal object SmartActionDetector {
    const val MAX_SELECTION = 500

    enum class Kind { CURRENCY, UNIT, CALCULATE, CALENDAR, MAPS, NOTES, TRANSLATE }

    // Explicit codes/symbols only; bare $/¥/kr are ambiguous across currencies.
    private const val CURRENCY = "(?:TWD|NT\\$|USD|US\\$|EUR|GBP|JPY|CNY|RMB|HKD|HK\\$|SGD|SG\\$|AUD|AU\\$|CAD|CA\\$|KRW|THB|VND|₫|€|£|₩|฿|INR|₹|CHF|NZD|MYR|IDR|PHP|₱|RUB|₽)"
    // A single amount, optional sign, decimal or conventional thousands separators.
    // The same explicit amount syntax is used to reject multiple monetary targets.
    private const val AMOUNT = "[+\\-−]?(?:[0-9]{1,3}(?:,[0-9]{3})+(?:\\.[0-9]{1,2})?|[0-9]{1,3}(?:\\.[0-9]{3})+(?:,[0-9]{1,2})?|[0-9]{1,12}(?:[.,][0-9]{1,2})?)"
    private const val SPACE = "[ \\u00A0\\u202F]*"

    private val link = Regex("(?i)(?:https?://|www\\.|[^\\s@]+@[^\\s@]+\\.[^\\s@]+)")
    private val multipleMoney = Regex("(?:$CURRENCY$SPACE$AMOUNT|$AMOUNT$SPACE$CURRENCY)", RegexOption.IGNORE_CASE)

    fun isCurrency(text: String): Boolean = SmartCurrency.parse(text) != null

    fun canIdentify(raw: String): Boolean {
        if (raw.length > MAX_SELECTION) return false
        val text = raw.trim()
        if (text.isEmpty() || text.none { it.isLetter() } || link.containsMatchIn(text)) return false
        if (isCurrency(text) || SmartUnits.parse(text) != null || SmartCalendar.parse(text) != null || SmartCalculation.evaluate(text) != null || SmartMaps.parse(text) != null || SmartNotes.parse(text) != null) return false
        if (multipleMoney.findAll(text).take(2).count() > 1) return false
        return true
    }

    data class Candidate(val tag: String, val score: Float)

    // Context can resolve an ambiguous short selection, never override a strong direct result.
    fun choose(candidates: List<Candidate>, contextTag: String? = null): String? {
        val sorted = candidates.filter { it.tag != "und" }.sortedByDescending { it.score }
        val top = sorted.firstOrNull() ?: return null
        val second = sorted.getOrNull(1)?.score ?: 0f
        if (top.score >= .60f && top.score - second >= .15f) return top.tag
        if (contextTag != null && top.score >= .20f && top.tag == contextTag) return top.tag
        return null
    }
}
