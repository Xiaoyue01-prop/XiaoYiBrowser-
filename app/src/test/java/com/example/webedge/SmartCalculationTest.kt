package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class SmartCalculationTest {
    @Test fun arithmetic() {
        val cases = mapOf(
            "125 + 75" to "200", "10-5" to "5", "2+3*4" to "14", "(2+3)×4" to "20",
            "100 ÷ 4" to "25", "6÷2" to "3", "6÷2÷3" to "1", "2^3^2" to "512", "-2^2" to "-4", "(-2)^2" to "4",
            "2^-3" to "0.125", "2,5 + 1,2" to "3.7", "15% of 200" to "30",
            "15% của 200" to "30", "200*15%" to "30", "15%" to "0.15", "1 / 2" to "0.5",
            "100-(-5)" to "105", "1.2+3.4" to "4.6", "3−2" to "1"
        )
        cases.forEach { (expression, expected) ->
            val result = requireNotNull(SmartCalculation.evaluate(expression)) { expression }
            assertEquals(expression, 0, result.value.compareTo(expected.toBigDecimal()))
            assertFalse(expression, result.approximate)
        }
        assertTrue(requireNotNull(SmartCalculation.evaluate("1 / 3")).approximate)
    }
    @Test fun keyboardMultiplication() {
        val cases = mapOf(
            "100x4.5" to "450", "100X4.5" to "450", "100 x 4,5" to "450",
            "100x4,5x4,5" to "2025", "2 x (3+4)" to "14", "2+3x4" to "14",
            "100×4.5" to "450", "100*4.5" to "450"
        )
        cases.forEach { (expression, expected) ->
            val result = requireNotNull(SmartCalculation.evaluate(expression)) { expression }
            assertEquals(expression, 0, result.value.compareTo(expected.toBigDecimal()))
            assertFalse(expression, result.approximate)
            assertFalse(expression, SmartActionDetector.canIdentify(expression))
        }
        listOf("Xiaomi", "x+2", "100x", "100x4.5 mm", "100x4.5 O-ring", "2xx3", "2x2=4", "1,000x2").forEach {
            assertNull(it, SmartCalculation.evaluate(it))
        }
    }
    @Test fun rejectsAmbiguousOrInvalid() {
        listOf("2026-12-09", "09/12/2026", "12/5", "090-123-4567", "100 USD", "15 miles", "Hello", "1,000+2",
            "100+10%", "2(3)", "5%2", "1/0", "0^0", "2^13", "2^1.5", "123", "-12", "(1+2", "1+2=", "2+2 apples",
            "1+2\n3+4", "(".repeat(40)+"1+2"+")".repeat(40), "1+".repeat(90)+"1").forEach {
            assertNull(it, SmartCalculation.evaluate(it))
        }
    }
    @Test fun priority() {
        assertFalse(SmartActionDetector.canIdentify("15% of 200"))
        assertTrue(SmartActionDetector.isCurrency("100 TWD"))
        assertNotNull(SmartUnits.parse("15 miles"))
        assertTrue(SmartActionDetector.canIdentify("Good morning"))
    }
}
