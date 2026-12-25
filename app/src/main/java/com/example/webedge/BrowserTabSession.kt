package com.example.webedge

import android.os.Handler
import android.webkit.WebView

/** The logical browser session starts after the browser's recovery and lock gates. */
internal class BrowserTabSession(handler: Handler, store: Store, onTabRemoved: (Long) -> Unit) : WebViewTabState {
    val tabs = TabManager(onTabRemoved, AndroidBrowserStartupTracer)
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

    override val isPrivateMode: Boolean get() = tabs.isPrivateMode

    override fun tabId(view: WebView): Long? = tabs.getForWebView(view)?.id

    override fun tabPrivacy(view: WebView): Boolean? = tabs.getForWebView(view)?.isPrivate

    override fun updateForWebView(
        view: WebView,
        url: String,
        title: String,
        documentBoundary: Boolean,
        resetRealWeb: Boolean
    ) = tabs.updateForWebView(view, url, title, documentBoundary, resetRealWeb)

    override fun releaseRenderer(view: WebView): (() -> Long?)? {
        val tab = tabs.getForWebView(view)
        val lastUrl = view.url
        if (ThumbnailReuseTrial.ENABLED) {
            ThumbnailReuseSignals.forget(view)
            tab?.invalidateThumbnailReuseKey(ThumbnailReusePolicy.MissReason.VIEW_CHANGED)
        }
        if (tab != null) {
            if (!lastUrl.isNullOrBlank()) tab.url = lastUrl
            if (tab.webView === view) tab.webView = null
        }
        return tab?.let { released -> { released.id.takeIf { tabs.getActive() === released } } }
    }

    fun close() {
        tabs.clearOnChangeListener()
        persistence.close()
    }
}
