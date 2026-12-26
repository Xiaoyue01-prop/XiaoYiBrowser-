package com.example.webedge

import android.app.DownloadManager
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadPauseTest {
    @Test fun pausedReasonsAreDistinct() {
        assertEquals("Chờ Android thử lại", downloadPauseLabel(DownloadManager.PAUSED_WAITING_TO_RETRY))
        assertEquals("Chờ kết nối mạng", downloadPauseLabel(DownloadManager.PAUSED_WAITING_FOR_NETWORK))
        assertEquals("Chờ Wi-Fi", downloadPauseLabel(DownloadManager.PAUSED_QUEUED_FOR_WIFI))
        assertEquals("Android tạm dừng tải", downloadPauseLabel(DownloadManager.PAUSED_UNKNOWN))
        assertEquals("Tạm dừng (mã 99)", downloadPauseLabel(99))
    }
}
