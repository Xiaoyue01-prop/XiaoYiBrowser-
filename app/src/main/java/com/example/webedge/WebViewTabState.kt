package com.example.webedge

import android.webkit.WebView

/** Main-thread callbacks scoped to TabManager-owned resources. */
internal interface WebViewTabState {
    val isPrivateMode: Boolean
    fun tabId(view: WebView): Long?
    fun tabPrivacy(view: WebView): Boolean?
    fun updateForWebView(
        view: WebView,
        url: String,
        title: String,
        documentBoundary: Boolean = true,
        resetRealWeb: Boolean = documentBoundary
    )
    /** Returns a post-destroy check that resolves only if the same tab still owns selection. */
    fun releaseRenderer(view: WebView): (() -> Long?)?
}
