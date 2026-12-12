package com.example.webedge

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class SmartCalendarVietnameseDateTest {
    @Test fun vietnameseDates() {
        val expected = SmartCalendar.Event(LocalDate.of(2026, 1, 29), null)
        listOf("29 thg 1, 2026", "29 thg. 1, 2026", "29 tháng 1 năm 2026",
            "ngày 29 tháng 1 năm 2026", "29 THG 1, 2026", "29\u00a0thg\u202f1, 2026").forEach {
            assertEquals(it, expected, SmartCalendar.parse(it))
            assertFalse(it, SmartActionDetector.canIdentify(it))
        }
        assertEquals(LocalDate.of(2026, 12, 9), SmartCalendar.parse("9 thg 12, 2026")?.date)
    }

    @Test fun vietnameseDateTime() {
        val expected = SmartCalendar.Event(LocalDate.of(2026, 1, 29), LocalTime.of(15, 0))
        listOf("29 thg 1, 2026 lúc 15:00", "15:00 ngày 29 tháng 1 năm 2026").forEach {
            assertEquals(it, expected, SmartCalendar.parse(it))
        }
    }

    @Test fun invalidAndAmbiguous() {
        listOf("29 thg 2, 2026", "31 tháng 4 năm 2026", "29 thg 13, 2026", "29 thg 1",
            "29 thg 1, 2026 lúc 24:00", "29 thg 1, 2026 và 30 thg 1, 2026", "09/12/2026").forEach {
            assertNull(it, SmartCalendar.parse(it))
        }
    }
}
