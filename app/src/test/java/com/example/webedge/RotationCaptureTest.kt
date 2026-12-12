package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class RotationCaptureTest {
    @Test fun boundedCaptureRejectsOtherSessionsAndReportsOverflow() {
        val c = RotationCapture(1, limit = 2)
        c.append(2, 10, "OTHER", "")
        c.append(1, 20, "START", "config=1")
        c.append(1, 30, "SENSOR", "angle=45")
        c.append(1, 40, "STOP", "reason=manual")
        val s = c.snapshot()
        assertEquals(2, s.events.size)
        assertEquals(1, s.dropped)
        assertTrue(s.report().contains("CẢNH BÁO"))
        assertFalse(s.report().contains("event=OTHER"))
    }

    @Test fun measuresCallbacksAndOnlySettledRailDurations() {
        val c = RotationCapture(7)
        fun add(t: Long, name: String, detail: String = "") = c.append(7, t, name, detail)
        add(1000, "START", "config=1 autoRotate=1 sensor=true refreshHz=120")
        add(800_000, "SENSOR", "angle=65")
        add(1_000_000, "DISPLAY_CALLBACK", "newRot=1")
        add(1_010_000, "CONFIG_ENTER", "newConfig=2")
        add(1_050_000, "PRE_DRAW")
        add(1_060_000, "FRAME_COMMIT")
        add(3_000_000, "RAIL_REQUEST", "rail=1 show=false")
        add(3_100_000, "RAIL_INTERRUPTED", "rail=1")
        add(3_100_000, "RAIL_REQUEST", "rail=2 show=true")
        add(3_300_000, "RAIL_SETTLED", "rail=2 show=true")
        val s = c.snapshot()
        val report = s.report()
        assertTrue(report.contains("Lần đổi hướng quan sát được: 1"))
        assertTrue(report.contains("Sensor gần nhất (65°): -200.0 ms"))
        assertTrue(report.contains("CONFIG_ENTER: 10.0 ms"))
        assertTrue(report.contains("FRAME_COMMIT: 60.0 ms"))
        assertTrue(report.contains("Mở: n=1 · TB 200.0 ms"))
        assertTrue(report.contains("Đóng: chưa có mẫu hoàn tất"))
        assertTrue(report.contains("Gián đoạn/snap: 1"))
        assertTrue(report.contains("SROT session=7 t_us=800000 event=SENSOR angle=65"))
        add(4_000_000, "STOP", "reason=manual")
        assertFalse(s.report().contains("event=STOP"))
    }
}
