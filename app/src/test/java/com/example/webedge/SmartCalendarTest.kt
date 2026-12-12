package com.example.webedge

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class SmartCalendarTest {
    @Test fun explicitDates() {
        val date = LocalDate.of(2026, 12, 20)
        listOf("20/12/2026", "2026-12-20", "ngày 20/12/2026").forEach {
            assertEquals(it, SmartCalendar.Event(date, null), SmartCalendar.parse(it))
        }
        listOf("15:00 ngày 20/12/2026", "20/12/2026 lúc 15:00", "2026-12-20T15:00", "2026-12-20 15:00").forEach {
            assertEquals(it, SmartCalendar.Event(date, LocalTime.of(15, 0)), SmartCalendar.parse(it))
            assertFalse(it, SmartActionDetector.canIdentify(it))
        }
        assertEquals(LocalDate.of(2026, 12, 9), SmartCalendar.parse("ngày 09/12/2026")?.date)
        assertNotNull(SmartCalendar.parse("2028-02-29"))
    }
    @Test fun rejectAmbiguousAndInvalid() {
        listOf("09/12/2026", "12/5", "15:00", "tomorrow", "ngày mai", "2026-02-29", "31/04/2026", "2026-12-20 24:00", "2026-12-20 15:60", "2026-12-20T15:00Z", "2026-12-20 và 2026-12-21", "100x4.5", "100 USD", "15 miles", "2026-12-20 15:00 GMT+8", "2026-12-20 15:00-17:00").forEach {
            assertNull(it, SmartCalendar.parse(it))
        }
    }
    @Test fun timing() {
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val timed = requireNotNull(SmartCalendar.parse("2026-12-20 15:00")?.timing(zone))
        assertFalse(timed.allDay)
        assertEquals(Instant.parse("2026-12-20T08:00:00Z").toEpochMilli(), timed.beginMillis)
        assertEquals(3_600_000L, timed.endMillis - timed.beginMillis)
        val allDay = requireNotNull(SmartCalendar.parse("2026-12-20")?.timing(zone))
        assertTrue(allDay.allDay)
        assertEquals(Instant.parse("2026-12-20T00:00:00Z").toEpochMilli(), allDay.beginMillis)
        assertEquals(86_400_000L, allDay.endMillis - allDay.beginMillis)
        val ny = ZoneId.of("America/New_York")
        assertNull(SmartCalendar.parse("2026-03-08 02:30")?.timing(ny))
        assertNull(SmartCalendar.parse("2026-11-01 01:30")?.timing(ny))
    }
}
