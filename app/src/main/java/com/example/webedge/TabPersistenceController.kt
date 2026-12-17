package com.example.webedge

import android.os.Handler
import android.webkit.WebView
import androidx.annotation.MainThread

/** Captures browser state on main and submits it to the process-wide persistence writer. */
@MainThread
class TabPersistenceController(
    private val handler: Handler,
    private val store: Store,
    private val tabManager: TabManager
) {
    private val publisher = store.openTabPublisher()
    private var closed = false
    private val saveRunnable = Runnable { submitSnapshot() }

    fun restore() {
        val inProcess = store.pendingTabSnapshot()
        if (inProcess == null) {
            tabManager.restoreTabs(store.loadTabs(), store.loadTabGroups())
        } else {
            // Activity recreation may overlap a disk write. The newest accepted regular-tab
            // snapshot represents the outgoing session and owns its previews by reachability.
            tabManager.restoreTabs(inProcess.tabs, inProcess.groups, sharedPreviews = true)
        }
    }

    fun scheduleSave() {
        if (closed) return
        handler.removeCallbacks(saveRunnable)
        handler.postDelayed(saveRunnable, Constants.SAVE_TABS_DEBOUNCE_MS)
    }

    fun captureActiveTab(webView: WebView, withThumbnail: Boolean = true, captureContent: Boolean = true) {
        tabManager.saveState(webView, withThumbnail, captureContent)
    }

    /** Flushes the UI debounce. Durability follows on the writer, independent of this Activity. */
    fun enqueueActiveTabSave(webView: WebView, captureContent: Boolean = true) {
        if (closed) return
        captureActiveTab(webView, captureContent = captureContent)
        handler.removeCallbacks(saveRunnable)
        submitSnapshot()
    }

    private fun submitSnapshot() {
        if (!closed) store.enqueueTabSnapshot(publisher, tabManager.snapshotForPersistence())
    }

    fun close() {
        if (closed) return
        if (handler.hasCallbacks(saveRunnable)) submitSnapshot()
        handler.removeCallbacks(saveRunnable)
        closed = true
    }
}
