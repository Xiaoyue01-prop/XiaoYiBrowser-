package com.example.webedge

import android.content.Context
import android.graphics.Color
import android.view.View

/** Solid black/white backdrop inside the full-size BlurTarget. No sampling or animation. */
internal class AmbientBottomView(context: Context) : View(context) {
    private var dark: Boolean? = null

    fun setTone(isDark: Boolean) {
        if (dark == isDark) return
        dark = isDark
        setBackgroundColor(if (isDark) Color.BLACK else Color.WHITE)
    }
}
