package com.example.webedge

import android.content.Context

/** Reader pickers share Summit's in-window liquid glass dialog and its queue. */
internal fun showReaderSpeechSpeedPicker(context: Context, dialog: GlassDialogController, sessionKey: String) {
    val session = ReaderSpeechService.status
        ?.takeIf { it.sessionKey == sessionKey && !it.preparing } ?: return
    val speeds = ReaderSpeechService.speeds
    val labels = speeds.map { ReaderSpeechService.speedLabel(it) }
    dialog.choose("Tốc độ đọc", labels, speeds.indexOf(session.speed)) { index ->
        if (ReaderSpeechService.status?.sessionKey == sessionKey) {
            ReaderSpeechService.setSpeed(context, speeds[index])
        }
    }
}

internal fun showReaderSpeechTimerPicker(context: Context, dialog: GlassDialogController, sessionKey: String) {
    val state = ReaderSpeechService.status?.takeIf { it.sessionKey == sessionKey && !it.preparing } ?: return
    val minutes = listOf(0, 5, 10, 15, 30, 45, 60)
    val remaining = (state.timerDeadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    val title = if (remaining > 0) "Hẹn giờ · còn ${(remaining + 59999) / 60000} phút" else "Hẹn giờ dừng đọc"
    dialog.choose(title, minutes.map { if (it == 0) "Tắt hẹn giờ" else "$it phút" }, -1) { index ->
        ReaderSpeechService.setTimer(context, sessionKey, minutes[index])
    }
}
