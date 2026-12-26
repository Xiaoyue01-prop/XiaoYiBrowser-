package com.example.webedge

import android.app.DownloadManager

internal fun downloadPauseLabel(reason: Int): String = when (reason) {
    DownloadManager.PAUSED_WAITING_TO_RETRY -> "Chờ Android thử lại"
    DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Chờ kết nối mạng"
    DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Chờ Wi-Fi"
    DownloadManager.PAUSED_UNKNOWN -> "Android tạm dừng tải"
    else -> "Tạm dừng (mã $reason)"
}
