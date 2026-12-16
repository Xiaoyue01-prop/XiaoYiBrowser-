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
