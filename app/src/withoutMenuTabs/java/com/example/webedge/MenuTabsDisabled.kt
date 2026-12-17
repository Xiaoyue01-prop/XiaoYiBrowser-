package com.example.webedge

import androidx.activity.ComponentActivity

// Compile-time placeholders only. No recorder, UI, storage or output in standard builds.
@Suppress("UNUSED_PARAMETER")
internal class MenuTabsTrace private constructor() {
    fun mark(event: String) = Unit
    companion object {
        const val ENABLED = false
        fun begin(): MenuTabsTrace? = null
        fun stop() = Unit
    }
}

@Suppress("UNUSED_PARAMETER")
internal class MenuTabsPanel(activity: ComponentActivity, allowed: () -> Boolean) {
    fun status() = ""
    fun show() = Unit
}

// The ordinary variants never create a trace or install a frame observer.
@Suppress("UNUSED_PARAMETER")
internal class MenuTabsChromeTrace(
    trace: MenuTabsTrace,
    pill: android.view.View,
    topFade: android.view.View,
    coverAlpha: () -> Float?,
    isCurrent: (SummitWebView) -> Boolean
) {
    fun attach(web: SummitWebView) = Unit
    fun observeBottomPills(back: android.view.ViewGroup, addressText: android.widget.TextView, menu: android.view.ViewGroup) = Unit
    fun snapshot(source: String) = Unit
    fun sample(state: String) = Unit
    fun orbSample(state: String) = Unit
    fun mark(event: String) = Unit
    fun close() = Unit
}
