package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoResultTextTest {
    @Test fun accentInsensitiveHighlightsKeepOriginalText() {
        val body = "Công ty Đức SAP đầu tư vào trí tuệ nhân tạo."
        val snippet = checkNotNull(EchoResultText.snippet(body, "cong ty duc sap"))
        assertEquals(body, snippet.text)
        assertEquals(listOf("Công", "ty", "Đức", "SAP"), snippet.matches.map { snippet.text.substring(it) })
    }
    @Test fun excerptContainsMatchFromLaterInArticle() {
        val body = "Một đoạn văn dài. ".repeat(100) + "SAP đầu tư vào công nghệ. " + "Tin mới. ".repeat(100)
        val snippet = checkNotNull(EchoResultText.snippet(body, "sap"))
        assertTrue(snippet.text.startsWith("…"))
        assertTrue(snippet.text.endsWith("…"))
        assertTrue(snippet.text.length <= 182)
        assertEquals(listOf("SAP"), snippet.matches.map { snippet.text.substring(it) })
    }
    @Test fun noFakeExcerptForTitleOnlyOrBlankQuery() {
        assertNull(EchoResultText.snippet("Một bài viết", "SAP"))
        assertNull(EchoResultText.snippet("Một bài viết", ""))
        assertNull(EchoResultText.snippet("Một bài viết", "!!!"))
        assertNotNull(EchoResultText.snippet("Đà Nẵng", "da"))
    }
    @Test fun decomposedUnicodeHighlightsUseOriginalOffsets() {
        val text = "Co\u0302ng nghe\u0323̂"
        val ranges = EchoResultText.highlights(text, "cong nghe")
        assertEquals(2, ranges.size)
        assertEquals("Co\u0302ng", text.substring(ranges.first()))
    }
}
