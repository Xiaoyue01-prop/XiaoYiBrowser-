package com.example.webedge

import android.app.AlertDialog
import android.content.Context

internal fun showReaderSpeechSpeedPicker(context: Context, sessionKey: String) {
    val session = ReaderSpeechService.status
        ?.takeIf { it.sessionKey == sessionKey && !it.preparing } ?: return
    val speeds = ReaderSpeechService.speeds
    val labels = speeds.map { ReaderSpeechService.speedLabel(it) }.toTypedArray()
    AlertDialog.Builder(context)
        .setTitle("Tốc độ đọc")
        .setSingleChoiceItems(labels, speeds.indexOf(session.speed)) { dialog, index ->
            if (ReaderSpeechService.status?.sessionKey == sessionKey) {
                ReaderSpeechService.setSpeed(context, speeds[index])
            }
            dialog.dismiss()
        }
        .setNegativeButton("Đóng", null)
        .show()
}
