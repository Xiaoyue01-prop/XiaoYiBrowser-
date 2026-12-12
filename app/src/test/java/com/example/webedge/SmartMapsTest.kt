package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class SmartMapsTest {
    @Test fun explicitAddresses() {
        val samples = listOf(
            "12 đường Nguyễn Trãi", "Số 12 đường Nguyễn Trãi, Hà Nội",
            "12/3 phố Huế, Hà Nội", "12A Nguyễn Trãi, phường Thanh Xuân",
            "1600 Amphitheatre Parkway, Mountain View, CA",
            "10 Main Street", "123 Baker St., London", "123 Main Road, Taipei 100",
            "臺北市中正區忠孝東路一段100號", "台北市信義區市府路1號",
            "300 新竹市東區光復路二段101號", "臺中市西區臺灣大道二段100號",
            "臺北市中正區忠孝東路一段100巷5弄8號",
            "臺北市中正區忠孝東路一段100號3樓"
        )
        samples.forEach {
            assertEquals(it, it, SmartMaps.parse(it))
            assertFalse(it, SmartActionDetector.canIdentify(it))
        }
        assertEquals("12 đường Nguyễn Trãi", SmartMaps.parse("  12\u00a0đường  Nguyễn Trãi  "))
    }
    @Test fun rejectsAmbiguousOrUnsafe() {
        listOf("Hà Nội", "Taipei", "Hello world", "100 USD", "15 miles", "100x4.5",
            "2026-12-20", "ngày 20/12/2026", "15:00 ngày 20/12/2026", "12/5", "100 km",
            "1234567890", "090 123 4567", "10 Main Street and 20 Baker Road",
            "10 Main Street, 20 Baker Road", "12 đường Nguyễn Trãi và 15 đường Lê Lợi",
            "https://example.com/10%20Main%20Street", "10 Main Street?q=other",
            "10 Main Street#abc", "10 Main Street\n20 Baker Road", "10 Main Street\u202E",
            "10 Main Street,", "10 Main Street; 20 Baker Road", "10 Main Street & 20 Baker Road",
            "10 Main Street, a@b.com", "10 Main Street, "+"a".repeat(180), "100號", "忠孝東路100號",
            "10 Main Street, 10 USD", "12 đường", "12").forEach {
            assertNull(it, SmartMaps.parse(it))
        }
    }
    @Test fun otherActionsStayEligible() {
        assertNotNull(SmartCurrency.parse("100 TWD"))
        assertNotNull(SmartUnits.parse("15 miles"))
        assertNotNull(SmartCalculation.evaluate("100x4.5"))
        assertNotNull(SmartCalendar.parse("2026-12-20"))
        assertTrue(SmartActionDetector.canIdentify("Good morning"))
    }
}
