package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class SmartActionDetectorTest {
    @Test fun explicitSingleCurrency() {
        for (text in listOf("10 TWD", "10twd", "NT$1,200", "€12.50", "1.234,50 EUR", "-10 USD", "50000 VND", "10,000₫")) {
            assertTrue(text, SmartActionDetector.isCurrency(text))
            assertFalse(text, SmartActionDetector.canIdentify(text))
        }
    }
    @Test fun eligibleLanguageInputs() {
        for (text in listOf("Hello", "Good morning", "你好", "我喜欢这个浏览器。", "こんにちは", "안녕하세요", "I love Summit.", "Một đoạn tiếng Việt.", "A line.\nAnother line.", "a".repeat(500))) {
            assertTrue(text, SmartActionDetector.canIdentify(text))
        }
    }
    @Test fun rejectsNonTextAndMultipleAmounts() {
        for (text in listOf("", " ", "10", "€12", "10 TWD 20 USD", "10 USD / 20 USD", "10 USD\n20 USD", "https://example.com", "user@example.com", "a".repeat(501))) {
            assertFalse(text, SmartActionDetector.canIdentify(text))
        }
    }
    @Test fun confidenceAndContext() {
        fun c(tag: String, score: Float) = SmartActionDetector.Candidate(tag, score)
        assertEquals("en", SmartActionDetector.choose(listOf(c("en", .9f), c("vi", .1f)), "vi"))
        assertEquals("vi", SmartActionDetector.choose(listOf(c("vi", .9f), c("en", .1f)), "en"))
        val short = listOf(c("en", .48f), c("fr", .32f))
        assertNull(SmartActionDetector.choose(short))
        assertEquals("en", SmartActionDetector.choose(short, "en"))
        assertNull(SmartActionDetector.choose(short, "fr"))
        assertNull(SmartActionDetector.choose(listOf(c("und", 1f))))
        assertNull(SmartActionDetector.choose(emptyList()))
    }
}
