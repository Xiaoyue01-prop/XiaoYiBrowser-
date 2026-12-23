package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrganizerTopicIconTest {
    @Test fun recognizedTopicsUseSharedStrokedSymbols() {
        val names = mapOf(
            "LẬP TRÌNH" to Icons.ORGANIZER_CODE,
            "Nấu ăn & công thức" to Icons.ORGANIZER_COOKING,
            "Game" to Icons.ORGANIZER_GAME,
            "FC Online" to Icons.ORGANIZER_GAME,
            "Bóng đá" to Icons.FOOTBALL,
            "Điện thoại" to Icons.ORGANIZER_PHONE,
            "Phần cứng" to Icons.ORGANIZER_COMPUTER,
            "Tin tức" to Icons.PAGE_MENU,
            "Mục riêng" to Icons.ORGANIZER_FOLDER
        )
        for ((name, expected) in names) {
            assertEquals(expected, OrganizerPresentation.topicIcon(name))
            assertTrue(Icons.strokeWidth(expected) > 0f)
        }
    }
}
