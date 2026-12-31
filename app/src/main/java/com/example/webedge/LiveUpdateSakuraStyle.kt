package com.example.webedge

import android.app.Notification
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Icon

/** Shared Android 16 Live Update progress bar: sakura pink advances over Summit blue with a cherry blossom tracker. */
internal object LiveUpdateSakuraStyle {
    val SAKURA_PINK: Int = Color.rgb(255, 118, 174)
    val TRACK_BLUE: Int = Color.rgb(10, 132, 255)
    private val PAUSED_AMBER: Int = Color.rgb(255, 159, 10)

    fun build(
        context: Context,
        percent: Int,
        indeterminate: Boolean = false,
        paused: Boolean = false,
        completedColorOverride: Int? = null,
    ): Notification.ProgressStyle {
        val value = percent.coerceIn(0, 100)
        val completedColor = completedColorOverride ?: if (paused) PAUSED_AMBER else SAKURA_PINK
        val segments = buildList {
            if (indeterminate) {
                add(Notification.ProgressStyle.Segment(100).setColor(completedColor))
            } else {
                if (value > 0) add(Notification.ProgressStyle.Segment(value).setColor(completedColor))
                if (value < 100) add(Notification.ProgressStyle.Segment(100 - value).setColor(TRACK_BLUE))
            }
        }
        return Notification.ProgressStyle()
            .setStyledByProgress(false)
            .setProgress(if (indeterminate) 0 else value)
            .setProgressSegments(segments)
            .setProgressIndeterminate(indeterminate)
            .setProgressTrackerIcon(Icon.createWithResource(context, R.drawable.ic_live_sakura_tracker))
    }
}
