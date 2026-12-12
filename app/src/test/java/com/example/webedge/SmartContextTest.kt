package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class SmartContextTest {
    @Test fun allActionsStillResolve() {
        val examples = mapOf(
            "100 TWD" to SmartActionDetector.Kind.CURRENCY,
            "15 miles" to SmartActionDetector.Kind.UNIT,
            "100x4.5" to SmartActionDetector.Kind.CALCULATE,
            "29 thg 1, 2026" to SmartActionDetector.Kind.CALENDAR,
            "12 đường Nguyễn Trãi" to SmartActionDetector.Kind.MAPS,
            "Note: Bring a notebook" to SmartActionDetector.Kind.NOTES
        )
        examples.forEach { (raw, kind) ->
            val decision = SmartActionDetector.decide(raw)
            assertEquals(raw, kind, decision.kind)
            assertFalse(raw, decision.identifyLanguage)
        }
        listOf("Hello", "Good morning", "你好", "我喜欢这个浏览器。", "I have 2 cats", "Xin chào").forEach {
            assertTrue(it, SmartActionDetector.decide(it).identifyLanguage)
        }
    }
    @Test fun rejectsStructuredFalseTranslation() {
        listOf("29 thg 2, 2026", "29 thg 1", "31 tháng 4 năm 2026", "29 Jan 2026",
            "AB123", "RX-6600", "100x", "1,000 m", "-300°C", "10 TWD 20 USD",
            "ngày 09/13/2026", "https://example.com", "hello@example.com", "2x(3+").forEach {
            assertEquals(it, SmartActionDetector.Decision(), SmartActionDetector.decide(it))
        }
    }
    @Test fun neighbouringText() {
        val none = SmartActionDetector.Decision()
        assertEquals(none, SmartActionDetector.decide("date", "Up", " available"))
        assertEquals(none, SmartActionDetector.decide("run", "", "ning fast"))
        assertEquals(none, SmartActionDetector.decide("USD", "Price: 100 ", " each"))
        assertEquals(none, SmartActionDetector.decide("10 m", "Speed: ", "/s"))
        assertEquals(none, SmartActionDetector.decide("10 m", "Size: 2 x ", ""))
        assertEquals(none, SmartActionDetector.decide("10 in", "There are ", " total"))
        assertEquals(SmartActionDetector.Kind.UNIT, SmartActionDetector.decide("10 in", "Length: ", " wide").kind)
        assertEquals(SmartActionDetector.Kind.CURRENCY, SmartActionDetector.decide("100 TWD", "Price: ", " each").kind)
        assertTrue(SmartActionDetector.decide("Hello", "She said ", " to me").identifyLanguage)
        assertTrue(SmartActionDetector.decide("你好", "他说", "朋友").identifyLanguage)
        assertTrue(SmartActionDetector.decide(" Hello ", "A", "B").identifyLanguage)
    }
    @Test fun contextOnlyBreaksCloseTies() {
        fun c(tag: String, score: Float) = SmartActionDetector.Candidate(tag, score)
        val english = listOf(c("en", .95f), c("vi", .03f))
        val vietnamese = listOf(c("vi", .94f), c("en", .04f))
        assertEquals("en", SmartActionDetector.chooseWithContext(english, vietnamese))
        assertEquals("vi", SmartActionDetector.chooseWithContext(vietnamese, english))
        val ambiguous = listOf(c("en", .43f), c("vi", .38f))
        assertEquals("vi", SmartActionDetector.chooseWithContext(ambiguous, vietnamese))
        assertEquals("en", SmartActionDetector.chooseWithContext(ambiguous, english))
        assertNull(SmartActionDetector.chooseWithContext(ambiguous, ambiguous))
        assertNull(SmartActionDetector.chooseWithContext(listOf(c("en", .55f), c("vi", .22f)), vietnamese))
        assertNull(SmartActionDetector.chooseWithContext(listOf(c("und", 1f)), english))
        assertNull(SmartActionDetector.chooseWithContext(listOf(c("fr", .5f)), english))
    }
}
