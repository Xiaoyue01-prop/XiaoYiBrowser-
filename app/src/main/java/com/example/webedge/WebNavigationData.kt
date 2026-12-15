package com.example.webedge

/** Live filtering preferences read by navigation and background interception. */
internal interface WebRequestPreferences {
    val adBlockEnabled: Boolean
    val youtubeAdBlockEnabled: Boolean
    val linkProtectionEnabled: Boolean
    fun isAdBlockDisabledFor(site: String): Boolean
}

/** Read/write operations for visits originating from regular-tab WebView callbacks on main. */
internal interface BrowserVisitHistory {
    val echoDeletionVersion: Long
    fun addHistory(title: String, url: String): Entry?
    fun hasEchoVisit(entry: Entry): Boolean
    fun indexHistoryArticle(entry: Entry, text: String)
}
