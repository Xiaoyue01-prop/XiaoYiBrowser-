package com.example.webedge

import android.graphics.Color

/** The solid content-card palette used by Notify Me and Sense tools. */
internal object SenseSheetStyle {
    fun cardColor(color: Int? = GlassSystem.currentPageBackground()): Int =
        if (GlassSystem.isDarkPage(color)) Color.rgb(43, 45, 52) else Color.rgb(244, 244, 247)
}
