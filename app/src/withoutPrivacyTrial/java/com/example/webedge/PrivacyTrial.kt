package com.example.webedge

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebView

/** Default builds have no trial engine or list. All call sites are guarded by AVAILABLE. */
@Suppress("UNUSED_PARAMETER")
internal object PrivacyTrial {
    fun testProxy(context: Context) {}
    const val AVAILABLE = false
    const val mode = 0
    fun select(context: Context, choice: Int, update: () -> Unit) {}
    fun summary() = ""
    fun reset() {}
    fun forget(view: WebView) {}
    fun handlesTrackers(view: WebView) = false
    fun commit(view: WebView, url: String) {}
    fun block(view: WebView, request: WebResourceRequest, preferences: WebRequestPreferences) = false
}
