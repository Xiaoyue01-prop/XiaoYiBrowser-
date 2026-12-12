package com.example.webedge

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/** A single explicit monetary amount, never inferred from an ambiguous bare currency symbol. */
internal object SmartCurrency {
    data class Amount(val value: BigDecimal, val code: String)

    private val aliases = mapOf(
        "NT$" to "TWD", "US$" to "USD", "HK$" to "HKD", "SG$" to "SGD",
        "AU$" to "AUD", "CA$" to "CAD", "RMB" to "CNY", "₫" to "VND",
        "€" to "EUR", "£" to "GBP", "₩" to "KRW", "฿" to "THB",
        "₹" to "INR", "₱" to "PHP", "₽" to "RUB"
    )
    val codes = setOf("TWD", "USD", "EUR", "GBP", "JPY", "CNY", "HKD", "SGD", "AUD", "CAD",
        "KRW", "THB", "VND", "INR", "CHF", "NZD", "MYR", "IDR", "PHP", "RUB")
    private val currency = (codes + aliases.keys).sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
    private const val SPACE = "[ \\u00A0\\u202F]*"
    private const val NUMBER = "[+\\-−]?(?:[0-9]{1,3}(?:,[0-9]{3})+(?:\\.[0-9]{1,2})?|[0-9]{1,3}(?:\\.[0-9]{3})+(?:,[0-9]{1,2})?|[0-9]{1,12}(?:[.,][0-9]{1,2})?)"
    private val prefix = Regex("($currency)$SPACE($NUMBER)", RegexOption.IGNORE_CASE)
    private val suffix = Regex("($NUMBER)$SPACE($currency)", RegexOption.IGNORE_CASE)

    fun parse(raw: String): Amount? {
        if (raw.length > SmartActionDetector.MAX_SELECTION) return null
        val text = raw.trim()
        val before = prefix.matchEntire(text)
        val after = if (before == null) suffix.matchEntire(text) else null
        val token = (before?.groupValues?.get(1) ?: after?.groupValues?.get(2) ?: return null).uppercase(Locale.ROOT)
        val number = (before?.groupValues?.get(2) ?: after?.groupValues?.get(1) ?: return null).replace('−', '-')
        val last = maxOf(number.lastIndexOf(','), number.lastIndexOf('.'))
        // A single separator followed by three digits denotes grouping, not a fraction.
        val normalized = if (last >= 0 && number.length - last - 1 in 1..2) {
            number.substring(0, last).replace(",", "").replace(".", "") + "." + number.substring(last + 1)
        } else number.replace(",", "").replace(".", "")
        val amount = normalized.toBigDecimalOrNull() ?: return null
        if (amount.abs() > BigDecimal("999999999999.99")) return null
        return Amount(amount, aliases[token] ?: token)
    }

    fun convert(amount: Amount, target: String, rates: Map<String, BigDecimal>): BigDecimal? {
        val from = rates[amount.code]?.takeIf { it.signum() > 0 } ?: return null
        val to = rates[target]?.takeIf { it.signum() > 0 } ?: return null
        val scale = if (target in setOf("VND", "JPY", "KRW", "IDR")) 0 else 2
        return amount.value.multiply(to).divide(from, scale, RoundingMode.HALF_UP)
    }
}
