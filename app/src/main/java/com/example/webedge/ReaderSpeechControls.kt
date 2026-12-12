package com.example.webedge

import android.os.SystemClock
import android.view.View

internal fun showReaderSpeechSpeedPicker(
    anchor: View,
    sessionKey: String,
    showChoices: (View, String, List<String>, Int, (Int) -> Unit) -> Unit
) {
    val session = ReaderSpeechService.status
        ?.takeIf { it.sessionKey == sessionKey && !it.preparing } ?: return
    val speeds = ReaderSpeechService.speeds
    val labels = speeds.map { ReaderSpeechService.speedLabel(it) }
    showChoices(anchor, "Tốc độ đọc", labels, speeds.indexOf(session.speed)) { index ->
        if (ReaderSpeechService.status?.sessionKey == sessionKey) {
            ReaderSpeechService.setSpeed(anchor.context, speeds[index])
        }
    }
}

internal fun showReaderSpeechTimerPicker(
    anchor: View,
    sessionKey: String,
    showChoices: (View, String, List<String>, Int, (Int) -> Unit) -> Unit
) {
    val state = ReaderSpeechService.status?.takeIf { it.sessionKey == sessionKey && !it.preparing } ?: return
    val minutes = listOf(0, 5, 10, 15, 30, 45, 60)
    val remaining = readerSpeechTimerMinutesLeft(state.timerDeadline)
    val title = if (remaining > 0) "Hẹn giờ · còn $remaining phút" else "Hẹn giờ dừng đọc"
    val labels = minutes.map { if (it == 0) "Tắt hẹn giờ" else "$it phút" }
    showChoices(anchor, title, labels, if (remaining == 0L) 0 else -1) { index ->
        ReaderSpeechService.setTimer(anchor.context, sessionKey, minutes[index])
    }
}

internal fun readerSpeechTimerMinutesLeft(deadline: Long): Long {
    val remaining = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    return (remaining + 59_999) / 60_000
}
