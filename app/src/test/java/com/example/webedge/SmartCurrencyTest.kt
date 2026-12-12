package com.example.webedge

import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Test

class SmartCurrencyTest {
    @Test fun amountFormats() {
        val cases = mapOf("10twd" to "10", "NT$1,200" to "1200", "1.234,50 EUR" to "1234.50",
            "USD1,234.56" to "1234.56", "−1.2 GBP" to "-1.2", "10,000₫" to "10000")
        for ((input, expected) in cases) {
            assertEquals(input, 0, SmartCurrency.parse(input)!!.value.compareTo(BigDecimal(expected)))
            assertTrue(SmartActionDetector.isCurrency(input))
        }
        assertEquals("TWD", SmartCurrency.parse("NT$10")?.code)
        assertEquals("VND", SmartCurrency.parse("10₫")?.code)
    }
    @Test fun ambiguousAndMultipleAmounts() {
        for (input in listOf("$10", "¥10", "10 TWD 20 USD", "10 USD / 20 USD", "1,23,456 USD", "1.234.56 USD", "1234567890123 USD")) {
            assertNull(input, SmartCurrency.parse(input))
        }
    }
    @Test fun crossRates() {
        val rates = mapOf("USD" to BigDecimal.ONE, "TWD" to BigDecimal("32"), "VND" to BigDecimal("25600"))
        assertEquals(BigDecimal("8000"), SmartCurrency.convert(SmartCurrency.parse("10 TWD")!!, "VND", rates))
        assertEquals(BigDecimal("1.00"), SmartCurrency.convert(SmartCurrency.parse("25600 VND")!!, "USD", rates))
        assertNull(SmartCurrency.convert(SmartCurrency.parse("10 EUR")!!, "VND", rates))
    }
    @Test fun cacheValidation() {
        val sample = """{"result":"success","base_code":"USD","time_last_update_unix":100000,"time_next_update_unix":186400,"rates":{"USD":1,"TWD":32,"VND":25600}}"""
        val snapshot = SmartCurrencyRates.parse(sample, 100100)!!
        assertFalse(snapshot.stale(100100))
        assertTrue(snapshot.stale(186400))
        assertNull(SmartCurrencyRates.parse(sample.replace("\"USD\":1", "\"USD\":2"), 100100))
        assertNull(SmartCurrencyRates.parse(sample.replace("25600", "0"), 100100))
        assertNull(SmartCurrencyRates.parse(sample, 1))
    }
}
