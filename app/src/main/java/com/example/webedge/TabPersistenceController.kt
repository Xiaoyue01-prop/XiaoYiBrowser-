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
        val inProcess = browserStartupTrace("Summit pending snapshot lookup") { store.pendingTabSnapshot() }
        if (inProcess == null) {
            lateinit var restoredTabs: List<PersistedTab>
            lateinit var restoredGroups: List<TabManager.Group>
            browserStartupTrace("Summit restore session from disk") {
                restoredTabs = store.loadTabs()
                restoredGroups = store.loadTabGroups()
            }
            tabManager.restoreTabs(restoredTabs, restoredGroups)
        } else {
            // Activity recreation may overlap a disk write. The newest accepted regular-tab
            // snapshot represents the outgoing session and owns its previews by reachability.
            browserStartupTrace("Summit restore session from memory") {
                tabManager.restoreTabs(inProcess.tabs, inProcess.groups, sharedPreviews = true)
            }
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

    /** Grid-open path only. Other saves keep calling [captureActiveTab]. */
    fun captureActiveTabForGrid(webView: WebView, captureContent: Boolean = true, darkTheme: Boolean = false) {
        tabManager.saveStateForGrid(webView, captureContent, darkTheme)
    }

    /** Flushes the UI debounce. Durability follows on the writer, independent of this Activity. */
    fun enqueueActiveTabSave(webView: WebView, captureContent: Boolean = true) {
        if (closed) return
        // On app backgrounding keep the existing preview. A first, missing regular
        // preview may be captured once; never redraw it merely to flush the writer.
        val tab = tabManager.getForWebView(webView)
        val needsInitialPreview = tab != null && !tab.isPrivate && tab.previewForDisplay() == null
        captureActiveTab(webView, withThumbnail = !ThumbnailReuseTrial.ENABLED || needsInitialPreview,
            captureContent = captureContent)
        browserStartupTrace("Summit enqueue active tab save") {
            handler.removeCallbacks(saveRunnable)
            submitSnapshot()
        }
    }

    private fun submitSnapshot() {
        if (!closed) {
            browserStartupTrace("Summit submit tab snapshot") {
                store.enqueueTabSnapshot(publisher, tabManager.snapshotForPersistence())
            }
        }
    }

    fun close() {
        if (closed) return
        if (handler.hasCallbacks(saveRunnable)) submitSnapshot()
        handler.removeCallbacks(saveRunnable)
        closed = true
    }
}
