package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoHistorySearchTest {
    private val article = Entry("Cắt giảm nhân sự", "https://news.example.com/doanh-nghiep", 20)
    private val old = Entry("Lịch sử cũ", "https://news.example.com/viet-nam", 10)
    private val history = listOf(article, old)
    private val localBodies = mapOf(
        EchoHistorySearch.visit(article) to EchoHistorySearch.fold("Công ty Đức SAP đầu tư vào AI.")
    )

    @Test fun findsSapOnlyInArticleBody() {
        assertEquals(emptyList<Entry>(), EchoHistorySearch.find(history, emptyMap(), "SAP"))
        assertEquals(listOf(article), EchoHistorySearch.find(history, localBodies, "SAP"))
        assertEquals(listOf(article), EchoHistorySearch.find(history, localBodies, "sap"))
    }

    @Test fun localSnapshotsSupportVietnameseAndExistingTitleOrUrlWithoutAnIndex() {
        assertEquals(listOf(article), EchoHistorySearch.find(history, localBodies, "cong ty duc"))
        assertEquals(listOf(article), EchoHistorySearch.find(history, localBodies, "công ty Đức"))
        assertEquals(listOf(old), EchoHistorySearch.find(history, emptyMap(), "lịch sử cũ"))
        assertEquals(listOf(old), EchoHistorySearch.find(history, emptyMap(), "viet-nam"))
    }

    @Test fun onlyKnownNormalTabsCanCapture() {
        assertTrue(EchoHistorySearch.canCapture(article.url, isPrivate = false))
        assertFalse(EchoHistorySearch.canCapture(article.url, isPrivate = true))
        assertFalse(EchoHistorySearch.canCapture(article.url, isPrivate = null))
    }

    @Test fun deletedVisitsCannotMatchEvenWithStaleBodyOrAfterRevisitingSameUrl() {
        assertEquals(emptyList<Entry>(), EchoHistorySearch.find(listOf(old), localBodies, "SAP"))
        assertEquals(emptyList<Entry>(), EchoHistorySearch.find(emptyList(), localBodies, "SAP"))
        val revisit = article.copy(time = 30)
        assertEquals(emptyList<Entry>(), EchoHistorySearch.find(listOf(revisit), localBodies, "SAP"))
    }

    @Test fun ineligibleUrlsAreNotCaptured() {
        val blocked = listOf(
            "http://news.example.com/article",
            "https://192.168.1.5/story",
            "https://news.internal/story",
            "https://news.example.com/%6Cogin",
            "https://news.example.com/story?access%5Ftoken=example",
            "https://news.example.com/#/account",
            "https://user:secret@news.example.com/story",
            "https://appassets.androidplatform.net/assets/home/index.html"
        )
        for (url in blocked) assertFalse(url, EchoHistorySearch.canCapture(url, isPrivate = false))
    }
}
