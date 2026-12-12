package com.example.webedge

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Bounded arithmetic parser, not a scripting engine. Never executes selected text. */
internal object SmartCalculation {
    data class Result(val value: BigDecimal, val approximate: Boolean)
    private val precision = MathContext(34, RoundingMode.HALF_UP)
    private val allowed = Regex("[0-9.,+*/^%() \\t-]+")
    private val percentOf = Regex("(?i)^([0-9]+(?:[.,][0-9]+)?)\\s*%\\s+(?:of|của)\\s+([0-9]+(?:[.,][0-9]+)?)$")
    private val dateLike = Regex("[0-9]{1,4}\\s*[-/]\\s*[0-9]{1,2}\\s*[-/]\\s*[0-9]{1,4}")
    private val shortDate = Regex("[0-9]{1,2}/[0-9]{1,2}")
    private val phoneLike = Regex("\\+?[0-9]{2,4}(?:[ -][0-9]{2,4}){2,}")
    private val ambiguousNumber = Regex("[1-9][0-9]{0,2}[.,][0-9]{3}")

    fun evaluate(raw: String): Result? {
        if (raw.length > 160) return null
        val trimmed = raw.trim().replace('\u00a0', ' ').replace('\u202f', ' ')
        if (trimmed.isEmpty() || dateLike.matches(trimmed) || phoneLike.matches(trimmed)) return null
        if (shortDate.matches(trimmed)) {
            val parts = trimmed.split('/').map { it.toInt() }
            if (parts[0] in 1..31 && parts[1] in 1..12) return null
        }
        // Accept the common keyboard spelling x/X for multiplication.
        // The full-expression grammar below still rejects words and units.
        val original = trimmed.replace('−', '-').replace('×', '*').replace('÷', '/')
            .replace('x', '*').replace('X', '*')
        val percent = percentOf.matchEntire(original)
        val expression = if (percent != null) "${percent.groupValues[1]}% * ${percent.groupValues[2]}" else original
        if (!allowed.matches(expression)) return null
        return try { Parser(expression).parse() } catch (_: ArithmeticException) { null }
        catch (_: IllegalArgumentException) { null }
    }

    private class Parser(private val text: String) {
        private var pos = 0
        private var operations = 0
        private var approximate = false
        private var depth = 0
        private fun skip() { while (pos < text.length && text[pos].isWhitespace()) pos++ }
        private fun take(c: Char): Boolean {
            skip()
            if (pos < text.length && text[pos] == c) { pos++; return true }
            return false
        }
        private fun op() { require(++operations <= 48) }
        private fun bounded(n: BigDecimal): BigDecimal {
            val clean = n.stripTrailingZeros()
            require(clean.precision() <= 200 && clean.scale() in -100..200)
            require(clean.precision() - clean.scale() <= 101)
            return clean
        }
        private fun divide(a: BigDecimal, b: BigDecimal): BigDecimal {
            require(b.signum() != 0)
            val exact = try { a.divide(b) } catch (_: ArithmeticException) { null }
            return bounded(exact ?: a.divide(b, precision).also { approximate = true })
        }
        private fun <T> nested(block: () -> T): T {
            require(++depth <= 32)
            try { return block() } finally { depth-- }
        }
        fun parse(): Result {
            val n = sum(); skip()
            require(pos == text.length && operations > 0)
            return Result(bounded(n), approximate)
        }
        private fun sum(): BigDecimal {
            var n = product()
            while (true) n = when {
                take('+') -> { require('%' !in text); op(); bounded(n.add(product())) }
                take('-') -> { require('%' !in text); op(); bounded(n.subtract(product())) }
                else -> return n
            }
        }
        private fun product(): BigDecimal {
            var n = unary()
            while (true) n = when {
                take('*') -> { op(); bounded(n.multiply(unary())) }
                take('/') -> { op(); divide(n, unary()) }
                else -> return n
            }
        }
        private fun unary(): BigDecimal = when {
            take('+') -> nested { unary() }
            take('-') -> nested { unary().negate() }
            else -> power()
        }
        // Right-associative power; unary minus has lower precedence than power.
        private fun power(): BigDecimal {
            val n = postfix()
            if (!take('^')) return n
            op()
            val exp = nested { unary() }.intValueExact()
            require(exp in -12..12 && !(n.signum() == 0 && exp <= 0))
            val powered = bounded(n.pow(kotlin.math.abs(exp)))
            return if (exp < 0) divide(BigDecimal.ONE, powered) else powered
        }
        private fun postfix(): BigDecimal {
            val n = atom()
            if (!take('%')) return n
            op()
            return bounded(n.movePointLeft(2))
        }
        private fun atom(): BigDecimal {
            if (take('(')) {
                val n = nested { sum() }; require(take(')')); return n
            }
            skip()
            val start = pos
            while (pos < text.length && text[pos] in '0'..'9') pos++
            require(pos > start)
            if (pos < text.length && (text[pos] == '.' || text[pos] == ',')) {
                pos++; val fraction = pos
                while (pos < text.length && text[pos] in '0'..'9') pos++
                require(pos > fraction)
            }
            val token = text.substring(start, pos)
            require(token.length <= 32 && !ambiguousNumber.matches(token))
            return bounded(token.replace(',', '.').toBigDecimal())
        }
    }
}
