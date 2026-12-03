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

internal fun showReaderSpeechTimerPicker(context: Context, sessionKey: String) {
    val state = ReaderSpeechService.status?.takeIf { it.sessionKey == sessionKey && !it.preparing } ?: return
    val minutes = listOf(0, 5, 10, 15, 30, 45, 60)
    val remaining = (state.timerDeadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    val title = if (remaining > 0) "Hẹn giờ · còn ${(remaining + 59999) / 60000} phút" else "Hẹn giờ dừng đọc"
    AlertDialog.Builder(context).setTitle(title)
        .setItems(minutes.map { if (it == 0) "Tắt hẹn giờ" else "$it phút" }.toTypedArray()) { _, index ->
            ReaderSpeechService.setTimer(context, sessionKey, minutes[index])
        }.setNegativeButton("Đóng", null).show()
}
