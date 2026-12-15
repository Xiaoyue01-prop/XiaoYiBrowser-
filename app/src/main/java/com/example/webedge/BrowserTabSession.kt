package com.example.webedge

import android.os.Handler

/** The logical browser session starts after the browser's recovery and lock gates. */
internal class BrowserTabSession(handler: Handler, store: Store) {
    val tabs = TabManager()
    var revision = 0L
        private set
    val persistence = TabPersistenceController(handler, store, tabs)

    fun restore(onTabsChanged: () -> Unit) {
        persistence.restore()
        tabs.setOnChangeListener {
            revision++
            onTabsChanged()
        }
    }

    fun close() {
        tabs.clearOnChangeListener()
        persistence.close()
    }
}
