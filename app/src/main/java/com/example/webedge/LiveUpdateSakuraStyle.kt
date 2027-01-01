package com.example.webedge

import android.app.Notification
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Icon

/** Shared Android 16 Live Update progress bar: sakura pink advances over Summit blue with a cherry blossom tracker. */
internal object LiveUpdateSakuraStyle {
    const val MAX_PROGRESS: Int = 1000
    val SAKURA_PINK: Int = Color.rgb(255, 118, 174)
    val TRACK_BLUE: Int = Color.rgb(10, 132, 255)
    private val PAUSED_AMBER: Int = Color.rgb(255, 159, 10)

    fun build(
        context: Context,
        percent: Int,
        indeterminate: Boolean = false,
        paused: Boolean = false,
        completedColorOverride: Int? = null,
    ): Notification.ProgressStyle = buildPermille(
        context = context,
        permille = percent.coerceIn(0, 100) * 10,
        indeterminate = indeterminate,
        paused = paused,
        completedColorOverride = completedColorOverride,
    )

    fun buildPermille(
        context: Context,
        permille: Int,
        indeterminate: Boolean = false,
        paused: Boolean = false,
        completedColorOverride: Int? = null,
    ): Notification.ProgressStyle {
        val value = permille.coerceIn(0, MAX_PROGRESS)
        val completedColor = completedColorOverride ?: if (paused) PAUSED_AMBER else SAKURA_PINK
        val segments = buildList {
            if (indeterminate) {
                add(Notification.ProgressStyle.Segment(MAX_PROGRESS).setColor(completedColor))
            } else {
                if (value > 0) add(Notification.ProgressStyle.Segment(value).setColor(completedColor))
                if (value < MAX_PROGRESS) add(Notification.ProgressStyle.Segment(MAX_PROGRESS - value).setColor(TRACK_BLUE))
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
