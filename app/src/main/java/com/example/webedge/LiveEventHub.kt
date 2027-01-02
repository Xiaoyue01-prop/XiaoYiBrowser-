package com.example.webedge

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Loại sự kiện đang chạy, mỗi loại có icon riêng hiện trên orb thay cho vòng nhẫn. */
internal enum class LiveKind { DOWNLOAD, READER, READER_AUDIO, FOOTBALL, VIDEO, MUSIC, ORGANIZER, ASSISTANT }

/**
 * Một sự kiện đang chạy trong app (tải file, tiến độ đọc, trận bóng đá...).
 *
 * [progress] là 0..1, null nếu sự kiện không có tiến độ (tỉ số bóng đá, media).
 * [tabId] != null nghĩa là sự kiện thuộc về một tab: chỉ hiện khi tab đó đang xem.
 * [pageKey] là địa chỉ trang (đã bỏ phần #) mà sự kiện gắn vào: sang trang khác thì sự kiện tự mất.
 */
internal data class LiveEvent(
    val key: String,
    val kind: LiveKind,
    val title: String,
    val subtitle: String = "",
    val progress: Float? = null,
    val paused: Boolean = false,
    val tabId: Long? = null,
    val pageKey: String? = null,
    /** Lúc sự kiện bắt đầu (hub tự gán ở lần đăng đầu tiên, các lần cập nhật sau giữ nguyên). */
    val startedAt: Long = 0L,
    val preparing: Boolean = false,
    val media: LiveMediaState? = null
) {
    fun sameActivity(other: LiveEvent): Boolean =
        key == other.key && kind == other.kind && startedAt == other.startedAt &&
            tabId == other.tabId && pageKey == other.pageKey && media?.sessionKey == other.media?.sessionKey
}

internal data class LiveMediaState(
    val sessionKey: String?,
    val positionMs: Long,
    val durationMs: Long,
    val canSeek: Boolean
)

internal sealed interface LiveMediaAction {
    data object Toggle : LiveMediaAction
    data class Seek(val positionMs: Long) : LiveMediaAction
}

/**
 * Bảng tin sự kiện chung của app: mọi nguồn (tải file, Reader, bóng đá...) chỉ việc [post] / [remove],
 * còn orb đọc từ đây. Thông báo hệ thống của từng nguồn giữ nguyên, bảng tin chỉ để hiện NGAY TRONG app.
 *
 * Gọi từ luồng nào cũng được: mọi thay đổi được xếp hàng về luồng chính nên đúng thứ tự gọi.
 * Sự kiện nào bắt đầu sau cùng thì nổi lên orb ([top]); hết thì sự kiện kế tiếp hiện lại.
 */
internal object LiveEventHub {
    private val main = Handler(Looper.getMainLooper())
    private val events = LinkedHashMap<String, LiveEvent>()
    private val listeners = LinkedHashSet<() -> Unit>()
    private var activeTabId = -1L

    /** Chỉ gọi trên luồng chính. */
    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    /** Chỉ gọi trên luồng chính. */
    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    fun post(event: LiveEvent) = onMain {
        val previous = events[event.key]
        val updated = event.copy(startedAt = previous?.startedAt ?: SystemClock.uptimeMillis())
        if (updated == previous) return@onMain false
        events[event.key] = updated
        true
    }

    fun remove(key: String) = onMain { events.remove(key) != null }

    fun removeWhere(predicate: (LiveEvent) -> Boolean) = onMain {
        val before = events.size
        events.values.removeAll(predicate)
        events.size != before
    }

    /** Tab bị đóng: mọi sự kiện của tab đó không còn nghĩa. */
    fun removeForTab(tabId: Long) = removeWhere { it.tabId == tabId }

    fun setActiveTab(tabId: Long) = onMain {
        if (activeTabId == tabId) return@onMain false
        activeTabId = tabId
        true
    }

    /**
     * Tab [tabId] bắt đầu tải [url]. Sự kiện của tab đó gắn với trang khác thì mất; tải lại đúng trang hoặc
     * chỉ đổi #anchor thì giữ.
     */
    fun onNavigation(tabId: Long, url: String) {
        val page = pageKeyOf(url)
        removeWhere { it.tabId == tabId && it.pageKey != null && it.pageKey != page }
    }

    fun pageKeyOf(url: String): String = url.substringBefore('#')

    /** Các sự kiện đang hiện được, mới nhất trước. Chỉ gọi trên luồng chính. */
    fun visible(): List<LiveEvent> =
        events.values
            .filter(::isVisible)
            .sortedByDescending { it.startedAt }

    /** Sự kiện nổi nhất để orb hiện: cái bắt đầu sau cùng. Chỉ gọi trên luồng chính. */
    fun top(): LiveEvent? = events.values.asSequence().filter(::isVisible).maxByOrNull { it.startedAt }

    fun findVisible(key: String): LiveEvent? = events[key]?.takeIf(::isVisible)

    private fun isVisible(event: LiveEvent): Boolean {
        if (event.tabId != null && event.tabId != activeTabId) return false
        if (event.kind != LiveKind.READER || event.pageKey == null) return true
        // Restore the scroll progress card automatically when its audio session ends.
        return events.values.none { it.kind == LiveKind.READER_AUDIO && it.pageKey == event.pageKey }
    }

    private fun onMain(change: () -> Boolean) {
        main.post {
            if (change()) listeners.toList().forEach { it() }
        }
    }
}
