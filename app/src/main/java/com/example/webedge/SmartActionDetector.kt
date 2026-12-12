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

    // One decision per selection. The dispatcher never needs to run the parsers again
    // merely to decide whether language identification is necessary.
    data class Decision(val kind: Kind? = null, val identifyLanguage: Boolean = false)

    private val dateSyntax = Regex("(?iu)^(?:ngày +)?[0-9]{1,4}(?:[ /.-]+[0-9]{1,4}){1,2}(?:[ T]+[0-9]{1,2}:[0-9]{2})?$")
    private val writtenDate = Regex("(?iu)^(?:(?:ngày +)?[0-9]{1,2} +(?:thg\\.?|tháng) +[0-9]{1,2}|[0-9]{1,2} +(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)(?:\\.|\\b)).*$")
    private val codeLike = Regex("(?i)(?=[a-z0-9._/-]*[0-9])(?=[a-z0-9._/-]*[a-z])[a-z0-9]+(?:[._/-][a-z0-9]+)*")
    private val numericSyntax = Regex("[0-9.,+−*/×÷^%() xX\\t-]+")
    private val numericQuantity = Regex("(?iu)^[+−-]?[0-9][0-9., ]* *(?:$CURRENCY|mm|cm|km|m|kg|mg|g|lb|lbs|oz|ml|l|°[cf]|[kmgt]ib|[kmgt]b|b|m[²2]|cm[²2]|km[²2]|inches|inch|ft|mi|miles|ha) *$")
    private val followingCompound = Regex("^\\s*(?:/\\s*[\\p{L}0-9]|[×xX*]\\s*[0-9]|[²³^])")
    private val precedingCompound = Regex("[0-9]\\s*[×xX*/]\\s*$")
    private val inchAsPreposition = Regex("(?i)^\\s+(?:total|all|the|a|an|this|that|these|those|one|each)\\b")
    private val bareCode = Regex("(?i)^(?:$CURRENCY|mm|cm|km|kg|mg|lb|lbs|oz|ml|ft|[kmgt]ib|[kmgt]b)$")
    private val adjacentNumber = Regex("[0-9][0-9.,]*\\s*$")
    private fun asciiToken(c: Char?) = c != null && (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_')

    fun decide(raw: String, before: String = "", after: String = ""): Decision {
        if (raw.length > MAX_SELECTION) return Decision()
        val text = raw.trim()
        if (text.isEmpty()) return Decision()
        // Only use immediate neighbours, never extend the selected text or act on it.
        val left = if (raw.first().isWhitespace()) "" else before.takeLast(96)
        val right = if (raw.last().isWhitespace()) "" else after.take(96)
        if ((asciiToken(left.lastOrNull()) && asciiToken(text.firstOrNull())) ||
            (asciiToken(text.lastOrNull()) && asciiToken(right.firstOrNull()))) return Decision()
        if (isCurrency(text)) return Decision(Kind.CURRENCY)
        SmartUnits.parse(text)?.let { quantity ->
            if (followingCompound.containsMatchIn(right) || precedingCompound.containsMatchIn(left) ||
                (quantity.unit == SmartUnits.Unit.IN && inchAsPreposition.containsMatchIn(right))) return Decision()
            return Decision(Kind.UNIT)
        }
        if (SmartCalendar.parse(text) != null) return Decision(Kind.CALENDAR)
        if (SmartCalculation.evaluate(text) != null) return Decision(Kind.CALCULATE)
        if (SmartMaps.parse(text) != null) return Decision(Kind.MAPS)
        if (SmartNotes.parse(text) != null) return Decision(Kind.NOTES)
        if (text.none { it.isLetter() } || link.containsMatchIn(text)) return Decision()
        if (multipleMoney.findAll(text).take(2).count() > 1) return Decision()
        // Failed structured inputs are not automatically foreign-language text.
        if (dateSyntax.matches(text) || writtenDate.matches(text) || codeLike.matches(text) ||
            numericSyntax.matches(text) || numericQuantity.matches(text)) return Decision()
        if (bareCode.matches(text) && adjacentNumber.containsMatchIn(left)) return Decision()
        return Decision(identifyLanguage = true)
    }

    fun canIdentify(raw: String): Boolean = decide(raw).identifyLanguage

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

    /** Strong direct evidence wins; context only breaks a close tie for a short token. */
    fun chooseWithContext(candidates: List<Candidate>, around: List<Candidate>): String? {
        choose(candidates)?.let { return it }
        val contextTag = choose(around) ?: return null
        val sorted = candidates.filter { it.tag != "und" }.sortedByDescending { it.score }
        val top = sorted.firstOrNull() ?: return null
        val match = sorted.firstOrNull { it.tag == contextTag } ?: return null
        return match.tag.takeIf { match.score >= .20f && top.score - match.score <= .12f }
    }

}
