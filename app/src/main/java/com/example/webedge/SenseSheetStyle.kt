package com.example.webedge

import android.graphics.Color

/** The solid content-card palette used by Notify Me and Sense tools. */
internal object SenseSheetStyle {
    fun cardColor(color: Int? = GlassSystem.currentPageBackground()): Int =
        GlassSystem.pageCardColor(color)
}
