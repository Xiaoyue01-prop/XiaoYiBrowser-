package com.example.webedge

import org.junit.Assert.*
import org.junit.Test

class SmartNotesTest {
    @Test fun explicitMarkers() {
        val examples = mapOf(
            "Ghi chú: Kiểm tra Summit" to "Kiểm tra Summit",
            "LƯU Ý: 100 TWD" to "100 TWD",
            "Note: Bring a notebook" to "Bring a notebook",
            "memo: 20/12/2026" to "20/12/2026",
            "備註：帶筆記本" to "帶筆記本",
            "备注: 测试" to "测试",
            "筆記：中文" to "中文",
            "メモ：確認する" to "確認する",
            "  Note\u00a0:  Line one\nLine two  " to "Line one\nLine two",
            "Ghi chú:\n- Việc một\n- Việc hai" to "- Việc một\n- Việc hai"
        )
        examples.forEach { (raw, expected) ->
            assertEquals(raw, expected, SmartNotes.parse(raw))
            assertFalse(raw, SmartActionDetector.canIdentify(raw))
        }
    }

    @Test fun rejectUnrelatedOrAmbiguous() {
        listOf("Hello", "Xin chào", "100 TWD", "100x4.5", "29 thg 1, 2026",
            "12 đường Nguyễn Trãi", "Note", "notebook: test", "Ghi chú:", "Note: ...",
            "This is a note: hello", "Note: One\nNote: Two", "Note: \u0000abc",
            "Note: \u202eabc", "Note: " + "a".repeat(495)).forEach { assertNull(it, SmartNotes.parse(it)) }
    }

    @Test fun lengthBoundAndPreservation() {
        assertEquals("a".repeat(494), SmartNotes.parse("Note: " + "a".repeat(494)))
        assertNull(SmartNotes.parse("Note: " + "a".repeat(495)))
        assertEquals("Keep  spaces\n\tand punctuation: 100×4.5", SmartNotes.parse("Note: Keep  spaces\n\tand punctuation: 100×4.5"))
    }
}
