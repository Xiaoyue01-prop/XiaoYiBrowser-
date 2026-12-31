package com.example.webedge

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DecimalFormat
import java.util.Date

/** Giao diện Downloads và Privacy Dashboard được mở từ MenuController. */
class BrowserToolsController(
    private val activity: Activity,
    private val store: Store,
    private val webView: () -> WebView,
    private val allWebViews: () -> List<WebView>,
    private val currentUrl: () -> String,
    private val cookieManager: () -> CookieManager,
    private val webStorage: () -> WebStorage,
    private val isPrivateMode: () -> Boolean,
    private val density: Float,
    private val isNight: () -> Boolean,
    private val foreground: Int,
    private val accent: Int,
    private val toast: (String) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val muted: Int get() = if (isNight()) Color.rgb(190, 192, 200) else Color.rgb(105, 105, 112)
    private val cardColor: Int get() = GlassSystem.pageCardColor(if (isNight()) Color.BLACK else Color.WHITE)
    private val sheet = BrowserBottomSheet(activity, density, isNight, foreground, accent)
    // Keep explicit surface callbacks only for the currently open in-app sheet.
    private val activeToneUpdates = mutableListOf<(Boolean) -> Unit>()

    private fun applyActivePageTone(color: Int?) {
        val dark = GlassSystem.isDarkPage(color)
        activeToneUpdates.toList().forEach { update -> runCatching { update(dark) } }
    }

    private fun clearActiveToneUpdates() {
        activeToneUpdates.clear()
    }

    private data class DownloadItem(
        val id: Long,
        val title: String,
        val mime: String,
        val uri: String,
        val status: Int,
        val downloaded: Long,
        val total: Long,
        val reason: Int,
        val modifiedAt: Long
    )

    private data class DownloadRowViews(
        val card: LinearLayout,
        val title: TextView,
        val status: TextView,
        val progress: ProgressBar,
        val size: TextView,
        val actions: LinearLayout,
        var actionType: String = ""
    )

    private val downloadRows = mutableMapOf<Long, DownloadRowViews>()
    private var downloadEmptyView: View? = null
    private val pendingSince = mutableMapOf<Long, Long>()

        fun dismiss() {
        handler.removeCallbacksAndMessages(null)
        sheet.dismiss(immediate = true)
    }

    fun showDownloads() {
        // Dọn sheet cũ TRƯỚC khi dựng nội dung mới: onDismiss cũ đụng các field dùng chung.
        sheet.dismiss(immediate = true)
        clearActiveToneUpdates()
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(18))
        }
        val summaryCard = card()
        val summary = text("Đang tải 0 tệp", 15f, foreground, true)
        val summaryDetail = text("Các tệp tải bằng Summit sẽ xuất hiện tại đây.", 12f, muted)
        summaryCard.addView(InlineHelp.wrap(summary, "Tải xuống", InlineHelp.text(activity, "Android DownloadManager không cung cấp nút tạm dừng/tiếp tục trực tiếp. Summit có thể theo dõi tiến trình, hủy tải, mở hoặc xóa tệp.")))
        summaryCard.addView(summaryDetail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        // Thẻ tổng quan nằm trong vùng cuộn để cuộn xuống dưới tiêu đề cùng danh sách.
        val scroll = ScrollView(activity).apply { clipToPadding = false }
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scrollBody = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        (summaryCard.parent as? ViewGroup)?.removeView(summaryCard)
        scrollBody.addView(summaryCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        scrollBody.addView(list)
        scroll.addView(scrollBody)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        downloadRows.clear()
        downloadEmptyView = null
        val refresh = object : Runnable {
            override fun run() {
                if (!sheet.isShowing) return
                val items = queryDownloads()
                val pendingIds = items.filter { it.status == DownloadManager.STATUS_PENDING }.map { it.id }.toSet()
                pendingSince.keys.retainAll(pendingIds)
                val active = items.count { isActive(it.status) }
                summary.text = "Đang tải $active tệp"
                summaryDetail.text = if (items.isEmpty()) {
                    "Chưa có tệp tải xuống nào trong Summit."
                } else {
                    "${items.size} mục trong danh sách · cập nhật tự động"
                }
                renderDownloadItems(list, items)
                handler.postDelayed(this, DOWNLOAD_REFRESH_MS)
            }
        }

        sheet.show(
            "Tải xuống", page,
            onDismiss = {
                handler.removeCallbacks(refresh)
                downloadRows.clear()
                downloadEmptyView = null
                clearActiveToneUpdates()
            },
            onPageToneChanged = { applyActivePageTone(it) }
        )
        handler.post(refresh)
    }

    private fun queryDownloads(): List<DownloadItem> {
        val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val items = mutableListOf<DownloadItem>()
        runCatching { manager.query(DownloadManager.Query()) }.getOrNull()?.use { cursor ->
            val idCol = cursor.getColumnIndex(DownloadManager.COLUMN_ID)
            val titleCol = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
            val mimeCol = cursor.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE)
            val uriCol = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
            val statusCol = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val downloadedCol = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalCol = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val reasonCol = cursor.getColumnIndex(DownloadManager.COLUMN_REASON)
            val modifiedCol = cursor.getColumnIndex(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP)
            while (cursor.moveToNext()) {
                val id = if (idCol >= 0) cursor.getLong(idCol) else continue
                items += DownloadItem(
                    id = id,
                    title = if (titleCol >= 0) cursor.getString(titleCol).orEmpty().ifBlank { "Tệp tải xuống" } else "Tệp tải xuống",
                    mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else "",
                    uri = if (uriCol >= 0) cursor.getString(uriCol).orEmpty() else "",
                    status = if (statusCol >= 0) cursor.getInt(statusCol) else -1,
                    downloaded = if (downloadedCol >= 0) cursor.getLong(downloadedCol) else 0L,
                    total = if (totalCol >= 0) cursor.getLong(totalCol) else -1L,
                    reason = if (reasonCol >= 0) cursor.getInt(reasonCol) else 0,
                    modifiedAt = if (modifiedCol >= 0) cursor.getLong(modifiedCol) else 0L
                )
            }
        }
        return items.sortedByDescending { it.modifiedAt }
    }

    private fun renderDownloadItems(container: LinearLayout, items: List<DownloadItem>) {
        if (items.isEmpty()) {
            if (downloadRows.isEmpty() && downloadEmptyView != null) return
            container.removeAllViews()
            downloadRows.clear()
            val empty = card()
            empty.addView(text("Chưa có bản tải xuống", 15f, foreground, true))
            container.addView(empty)
            downloadEmptyView = empty
            return
        }

        downloadEmptyView?.let {
            container.removeView(it)
            downloadEmptyView = null
        }
        val visibleItems = items.take(MAX_DOWNLOAD_ROWS)
        val visibleIds = visibleItems.mapTo(mutableSetOf()) { it.id }
        downloadRows.keys.filter { it !in visibleIds }.toList().forEach { id ->
            downloadRows.remove(id)?.let { container.removeView(it.card) }
        }

        visibleItems.forEachIndexed { index, item ->
            val row = downloadRows.getOrPut(item.id) { createDownloadRow(item) }
            bindDownloadRow(row, item)
            val currentIndex = container.indexOfChild(row.card)
            if (currentIndex != index) {
                (row.card.parent as? ViewGroup)?.removeView(row.card)
                container.addView(row.card, index.coerceAtMost(container.childCount),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (index == 0) 0 else dp(10) })
            } else {
                // Rows are reused across refreshes/removals; the first row must not retain a gap.
                val lp = row.card.layoutParams as LinearLayout.LayoutParams
                val gap = if (index == 0) 0 else dp(10)
                if (lp.topMargin != gap) {
                    lp.topMargin = gap
                    row.card.layoutParams = lp
                }
            }
        }
    }

    private fun createDownloadRow(item: DownloadItem): DownloadRowViews {
        val itemCard = card()
        val title = text(item.title, 14f, foreground, true).apply { maxLines = 2 }
        itemCard.addView(title)
        val status = text("", 12f, muted).apply { setPadding(0, dp(4), 0, 0) }
        itemCard.addView(status)
        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(
                if (isNight()) Color.rgb(74, 74, 80) else Color.rgb(225, 225, 230)
            )
        }
        activeToneUpdates += { dark ->
            progress.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(
                if (dark) Color.rgb(74, 74, 80) else Color.rgb(225, 225, 230)
            )
        }
        itemCard.addView(progress, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(10) })
        val size = text("", 11f, muted).apply { setPadding(0, dp(5), 0, 0) }
        itemCard.addView(size)
        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        itemCard.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        return DownloadRowViews(itemCard, title, status, progress, size, actions)
    }

    private fun bindDownloadRow(row: DownloadRowViews, item: DownloadItem) {
        row.title.text = item.title
        row.status.text = downloadStatus(item)
        val active = isActive(item.status)
        row.progress.visibility = if (active) View.VISIBLE else View.GONE
        row.progress.progress = if (item.total > 0L) {
            ((item.downloaded * 100L) / item.total).toInt().coerceIn(0, 100)
        } else 0
        row.size.visibility = if (active || item.status == DownloadManager.STATUS_SUCCESSFUL) View.VISIBLE else View.GONE
        row.size.text = if (item.total > 0L) {
            "${formatBytes(item.downloaded)} / ${formatBytes(item.total)}"
        } else formatBytes(item.downloaded)

        val actionType = when {
            item.status == DownloadManager.STATUS_PAUSED &&
                (item.reason == DownloadManager.PAUSED_WAITING_FOR_NETWORK ||
                    item.reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI) -> "network"
            active -> "active"
            item.status == DownloadManager.STATUS_SUCCESSFUL -> "complete"
            else -> "other"
        }
        if (row.actionType != actionType) {
            row.actions.removeAllViews()
            if (actionType == "network") {
                row.actions.addView(actionButton("Kết nối mạng", accent) {
                    runCatching {
                        activity.startActivity(Intent(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
                    }.onFailure { toast("Hãy kiểm tra mạng trong Cài đặt") }
                }, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(6) })
            } else if (actionType == "complete") {
                row.actions.addView(actionButton("Mở", accent) { openDownload(item) },
                    LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(6) })
                row.actions.addView(actionButton("Chia sẻ", muted) { shareDownload(item) },
                    LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(6) })
            }
            val removeLabel = if (active) "Hủy tải" else "Xóa"
            row.actions.addView(actionButton(removeLabel, if (active) muted else Theme.DANGER_RED) {
                confirmRemove(item)
            }, LinearLayout.LayoutParams(-2, dp(38)))
            row.actionType = actionType
        }
    }

    private fun isActive(status: Int): Boolean = status == DownloadManager.STATUS_PENDING ||
        status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PAUSED

    private fun downloadStatus(item: DownloadItem): String = when (item.status) {
        DownloadManager.STATUS_PENDING -> {
            val now = android.os.SystemClock.elapsedRealtime()
            val firstSeen = pendingSince.getOrPut(item.id) { now }
            val elapsed = now - firstSeen
            if (elapsed < 30_000L) "Đang chờ hệ thống bắt đầu tải"
            else "Chưa bắt đầu sau ${elapsed / 1000}s · ${pendingNetworkHint()}"
        }
        DownloadManager.STATUS_RUNNING -> {
            val percent = if (item.total > 0L) ((item.downloaded * 100L) / item.total).toInt().coerceIn(0, 100) else null
            if (percent == null) "Đang tải xuống" else "Đang tải xuống · $percent%"
        }
        DownloadManager.STATUS_PAUSED -> downloadPauseLabel(item.reason)
        DownloadManager.STATUS_SUCCESSFUL -> "Đã tải xong · ${formatDate(item.modifiedAt)}"
        DownloadManager.STATUS_FAILED -> "Tải thất bại · ${failureReason(item.reason)} (mã ${item.reason})"
        else -> "Không xác định"
    }

    // This describes the app's network only, not DownloadManager's scheduler state.
    private fun pendingNetworkHint(): String = runCatching {
        val cm = activity.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> "Summit chưa có mạng hoạt động"
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> "mạng chưa được Android xác thực"
            else -> "mạng Summit đã xác thực; kiểm tra trình quản lý tải xuống của hệ thống"
        }
    }.getOrDefault("kiểm tra trình quản lý tải xuống của hệ thống")

    private fun failureReason(reason: Int): String = when (reason) {
        DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "tệp đã tồn tại"
        DownloadManager.ERROR_FILE_ERROR -> "lỗi ghi tệp"
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "thiếu dung lượng"
        DownloadManager.ERROR_DEVICE_NOT_FOUND -> "không tìm thấy bộ nhớ"
        DownloadManager.ERROR_CANNOT_RESUME -> "không thể tiếp tục tải"
        DownloadManager.ERROR_HTTP_DATA_ERROR -> "lỗi dữ liệu HTTP"
        DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "chuyển hướng quá nhiều"
        DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "phản hồi HTTP không hỗ trợ"
        in 400..599 -> "máy chủ trả HTTP $reason"
        else -> "lỗi hệ thống"
    }

    private fun openDownload(item: DownloadItem) {
        val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri = runCatching { manager.getUriForDownloadedFile(item.id) }.getOrNull()
            ?: item.uri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        if (uri == null) {
            toast("Không tìm thấy tệp đã tải")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mime.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { activity.startActivity(Intent.createChooser(intent, "Mở tệp")) }
            .onFailure { toast("Không tìm thấy ứng dụng mở loại tệp này") }
    }

    private fun shareDownload(item: DownloadItem) {
        val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri = runCatching { manager.getUriForDownloadedFile(item.id) }.getOrNull()
            ?: item.uri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        if (uri == null) {
            toast("Không tìm thấy tệp để chia sẻ")
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = item.mime.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { activity.startActivity(Intent.createChooser(intent, "Chia sẻ tệp")) }
            .onFailure { toast("Không thể chia sẻ tệp này") }
    }

    private fun confirmRemove(item: DownloadItem) {
        val active = isActive(item.status)
        sheet.confirm(
            title = if (active) "Hủy tải xuống?" else "Xóa tệp tải xuống?",
            message = if (active) "Summit sẽ hủy tiến trình tải ${item.title}." else "Tệp ${item.title} sẽ bị xóa khỏi danh sách tải xuống và thiết bị.",
            positive = if (active) "Hủy tải" else "Xóa",
            negative = "Giữ lại"
        ) {
            if (active) {
                DownloadLiveUpdate.cancel(activity, item.id, item.title)
            } else {
                val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                manager.remove(item.id)
            }
            toast(if (active) "Đã hủy tải xuống" else "Đã xóa tệp tải xuống")
        }
    }

    fun showPrivacy() {
        // renderPrivacy() đăng ký tone callback TRƯỚC sheet.show(), nên phải dọn ở đây.
        sheet.dismiss(immediate = true)
        clearActiveToneUpdates()
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(22))
        }
        val scroll = ElasticScrollView(activity).apply { clipToPadding = false }
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        var activeTab = 0
        val tabs = GlassSystem.SegmentedControl(
            activity, density, isNight(), listOf("Bảo mật", "Quyền website", "Ghi công"), 0,
            accent, muted, GlassSystem.createSegmentedTrack(PILL_RADIUS_DP, density, isNight())
        ) { index ->
            val dir = if (index == activeTab) 0 else if (index > activeTab) 1 else -1
            activeTab = index
            when (index) {
                0 -> renderPrivacy(body)
                1 -> renderPermissions(body)
                else -> renderAttribution(body)
            }
            scroll.scrollTo(0, 0)
            AnimationSystem.springSectionReveal(body, dir, dp(16).toFloat())
        }
        list.addView(tabs.view, LinearLayout.LayoutParams(-2, dp(48)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(14)
        })
        list.addView(body, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(list)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        renderPrivacy(body)

        val refreshStats = object : Runnable {
            override fun run() {
                if (!sheet.isShowing) return
                val stats = AdBlocker.stats()
                blockedSummary?.text = "${stats.blockedRequests} quảng cáo bị chặn · ${stats.uniqueHosts} máy chủ"
                if (!PrivacyTrial.AVAILABLE) trackerBlockedSummary?.text = formatTrackerSummary()
                if (PrivacyTrial.AVAILABLE) trialCounter?.text = PrivacyTrial.summary()
                val youtubeStats = YouTubeAdBlocker.stats()
                youtubeBlockedSummary?.text = "${youtubeStats.blockedRequests} yêu cầu quảng cáo YouTube bị chặn · ${youtubeStats.uniqueHosts} máy chủ"
                handler.postDelayed(this, PRIVACY_REFRESH_MS)
            }
        }
        sheet.show(
            "Privacy Dashboard", page,
            onDismiss = {
                handler.removeCallbacks(refreshStats)
                trialCounter = null
                blockedSummary = null
                trackerBlockedSummary = null
                youtubeBlockedSummary = null
                clearActiveToneUpdates()
            },
            onPageToneChanged = {
                tabs.applyPageTone(GlassSystem.isDarkPage(it), accent, GlassSystem.pageSecondaryText(it))
                applyActivePageTone(it)
            }
        )
        handler.post(refreshStats)
    }

    private var trialCounter: TextView? = null
    private var blockedSummary: TextView? = null
    private var trackerBlockedSummary: TextView? = null
    private var youtubeBlockedSummary: TextView? = null

    private fun formatTrackerSummary(): String {
        val t = TrackerBlocker.stats()
        return when {
            !store.linkProtectionEnabled -> "Chặn theo dõi đang tắt"
            t.failed -> "Không đọc được EasyPrivacy · đang dùng bộ lọc dự phòng"
            t.loading -> "Đang tải bộ lọc EasyPrivacy trên máy…"
            else -> "${t.blockedRequests} theo dõi bị chặn · ${t.uniqueHosts} máy chủ"
        }
    }

    private fun addAdaptiveSecurityCard(body: LinearLayout) {
        val security = card()
        val host = activity as? ComponentActivity
        val greenLight = Color.rgb(0, 112, 66)
        val greenDark = Color.rgb(86, 214, 148)
        var dark = GlassSystem.isDarkPage()
        val toneViews = mutableListOf<Pair<TextView, Boolean>>()
        val verified = mutableSetOf<TextView>()
        val dividers = mutableListOf<View>()
        fun primary() = if (dark) Color.WHITE else Color.rgb(20, 20, 22)
        fun secondary() = if (dark) Color.rgb(202, 204, 212) else Color.rgb(95, 95, 104)
        fun green() = if (dark) greenDark else greenLight
        fun styled(value: String, size: Float, strong: Boolean = false): TextView =
            text(value, size, if (strong) primary() else secondary(), strong).also { toneViews += it to strong }
        fun line() {
            val v = View(activity).apply { setBackgroundColor(if (dark) 0x38FFFFFF else 0x22000000) }
            dividers += v
            security.addView(v, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(10) })
        }
        fun section(label: String) {
            security.addView(styled(label, 11f, true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
        }
        fun row(label: String, initial: String): TextView {
            val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP; setPadding(0, dp(5), 0, dp(5)) }
            r.addView(styled(label, 13f), LinearLayout.LayoutParams(0, -2, 0.9f).apply { marginEnd = dp(12) })
            val v = styled(initial, 13f, true).apply { gravity = Gravity.END }
            r.addView(v, LinearLayout.LayoutParams(0, -2, 1.1f))
            security.addView(r)
            return v
        }
        val header = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val shield = PathIcon(Icons.SHIELD, secondary())
        val image = android.widget.ImageView(activity).apply { setImageDrawable(shield); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        header.addView(image, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(12) })
        val heading = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(styled("Device Security", 20f, true))
        val headline = styled("Chưa kiểm tra phần cứng", 12f)
        heading.addView(headline)
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        security.addView(header)
        line()
        section("THIẾT BỊ")
        val deviceRows = DeviceSecurityInfo.rows()
        val name = row(deviceRows.first().first, deviceRows.first().second)
        deviceRows.drop(1).forEach { (label, value) -> row(label, value) }
        host?.lifecycleScope?.launch {
            val commercial = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DeviceSecurityInfo.marketingName }
            name.text = commercial
        }
        line()
        section("BẢO MẬT PHẦN CỨNG")
        row("Nhà cung cấp", "Android Keystore")
        val advertised = row("StrongBox (hệ thống)", "Chưa kiểm tra")
        val defaultProbe = row("Keystore mặc định", "Chưa kiểm tra")
        val strongProbe = row("StrongBox", "Chưa kiểm tra")
        line()
        section("DỮ LIỆU CỤC BỘ")
        val recordState = row("Lịch sử, bookmark, tab, nhóm tab", "Đang đọc…")
        val journalState = row("Nhật ký đồng bộ trên máy", "Đang đọc…")
        val keyState = row("Khóa bảo vệ dữ liệu", "Đang đọc…")
        val note = styled("Không mã hóa ảnh xem trước tab, cookie, dữ liệu WebView hoặc bản sao trên Drive. Khóa ứng dụng bên dưới là kiểm soát giao diện, chưa ràng buộc khóa mã hóa.", 11f)
        security.addView(note, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        var running = false
        var enabled = false
        var hardwareVerified = false
        fun tone() {
            for ((v, strong) in toneViews) v.setTextColor(if (v in verified) green() else if (strong) primary() else secondary())
            shield.setAdaptiveForegroundColor(if (hardwareVerified) green() else secondary())
            dividers.forEach { it.setBackgroundColor(if (dark) 0x38FFFFFF else 0x22000000) }
        }
        fun set(v: TextView, value: String, ok: Boolean = false) {
            v.text = value
            if (ok) verified.add(v) else verified.remove(v)
            v.setTextColor(if (ok) green() else primary())
        }
        lateinit var enableButton: TextView
        lateinit var checkButton: TextView
        fun showStorage(status: ProtectedRecords.Status) {
            enabled = status.enabled
            val label = when {
                !status.healthy && enabled -> "Đã mã hóa · lỗi lưu trữ"
                !status.healthy -> "Chưa bật · lỗi lưu trữ"
                enabled -> "Đã mã hóa · AES-256-GCM"
                else -> "Chưa bật · chờ xác nhận"
            }
            set(recordState, label, enabled && status.healthy)
            set(journalState, label, enabled && status.healthy)
            set(keyState, if (enabled && status.healthy) "${status.protection} · ${status.encryptedCount} bản ghi" else status.protection,
                enabled && status.healthy && status.protection in setOf("TEE", "StrongBox"))
            enableButton.visibility = if (enabled || !status.healthy) View.GONE else View.VISIBLE
            if (!status.healthy) note.text = "Lưu trữ gặp lỗi. Summit giữ bản ghi hiện có và tạm dừng ghi/đồng bộ; hãy khởi động lại để kiểm tra. Không xóa dữ liệu ứng dụng."
        }
        fun showReport(report: AdaptiveSecurity.Report) {
            hardwareVerified = report.defaultProbe == "TEE · AES-GCM OK" || report.defaultProbe == "StrongBox · AES-GCM OK" || report.strongBoxProbe == "StrongBox · AES-GCM OK"
            set(headline, if (hardwareVerified) "Đã xác minh khóa phần cứng" else "Chưa xác minh khóa phần cứng", hardwareVerified)
            set(advertised, if (report.advertised) "Có" else "Không")
            set(defaultProbe, report.defaultProbe, report.defaultProbe in setOf("TEE · AES-GCM OK", "StrongBox · AES-GCM OK"))
            set(strongProbe, report.strongBoxProbe, report.strongBoxProbe == "StrongBox · AES-GCM OK")
            tone()
        }
        fun busy(value: Boolean) {
            running = value
            checkButton.isEnabled = !value
            enableButton.isEnabled = !value
            checkButton.alpha = if (value) 0.6f else 1f
            enableButton.alpha = if (value) 0.6f else 1f
        }
        checkButton = actionButton("Kiểm tra bảo mật thiết bị", accent, standalone = true) {
            if (running || host == null) return@actionButton
            busy(true)
            checkButton.text = "Đang kiểm tra…"
            host.lifecycleScope.launch {
                try {
                    val report = AdaptiveSecurity.diagnose(host)
                    val storage = ProtectedRecords.status(host)
                    if (security.isAttachedToWindow) {
                        showReport(report)
                        showStorage(storage)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { if (security.isAttachedToWindow) set(headline, "Kiểm tra thất bại") }
                finally { busy(false); checkButton.text = "Kiểm tra lại bảo mật" }
            }
        }
        enableButton = actionButton("Bật mã hóa dữ liệu trên máy", accent, standalone = true) {
            if (running || enabled || host == null) return@actionButton
            sheet.confirm("Bật mã hóa dữ liệu?", "Lịch sử, dấu trang, tab, nhóm tab và nhật ký đồng bộ sẽ được mã hóa bằng khóa gắn với thiết bị. Nếu mất khóa Keystore vĩnh viễn, dữ liệu đã mã hóa có thể không khôi phục được. Android Backup không lưu các bản ghi này; Drive chỉ đồng bộ lịch sử và dấu trang. Hãy sao lưu dữ liệu quan trọng trước. Không đọc được bằng Summit cũ; không mã hóa dữ liệu trên Drive hay ảnh tab.", "Bật mã hóa") {
                if (running || enabled) return@confirm
                busy(true)
                enableButton.text = "Đang mã hóa…"
                host.lifecycleScope.launch {
                    try {
                        val status = ProtectedRecords.enable(host)
                        if (security.isAttachedToWindow) showStorage(status)
                        toast(if (status.enabled && status.healthy) "Đã bật mã hóa dữ liệu cục bộ" else "Chưa hoàn tất mã hóa; không xóa dữ liệu ứng dụng")
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { toast("Không bật được mã hóa") }
                    finally { busy(false); enableButton.text = "Bật mã hóa dữ liệu trên máy" }
                }
            }
        }.apply { visibility = View.GONE }
        security.addView(checkButton, sheetActionParams().apply { topMargin = dp(12) })
        security.addView(enableButton, sheetActionParams().apply { topMargin = dp(8) })
        line()
        section("KHÓA SINH TRẮC HỌC")
        val gateHost = activity as? BiometricBrowserActivity
        val available = BrowserLockPolicy.availability(activity) == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
        row("Xác thực hệ thống", if (available) "Khả dụng" else "Chưa khả dụng")
        val lockRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val lockText = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        lockText.addView(styled("Khóa Summit", 14f, true))
        lockRow.addView(lockText, LinearLayout.LayoutParams(0, -2, 1f))
        lateinit var lockSwitch: GlassSystem.GlassSwitch
        lockSwitch = GlassSystem.GlassSwitch(activity, density, dark, accent, BrowserLockPolicy.enabled(activity)) { desired ->
            lockSwitch.setCheckedSilently(BrowserLockPolicy.enabled(activity))
            val gate = gateHost ?: return@GlassSwitch
            lockSwitch.isEnabled = false
            gate.configureBrowserLock(desired) { _, message ->
                lockSwitch.setCheckedSilently(BrowserLockPolicy.enabled(activity), animate = true)
                lockSwitch.isEnabled = true
                toast(message)
            }
        }.apply { contentDescription = "Khóa Summit"; isEnabled = available && gateHost != null }
        lockRow.addView(lockSwitch, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        security.addView(InlineHelp.wrap(lockRow, "Khóa Summit", styled("Tự khóa sau 15 giây rời ứng dụng. Dùng sinh trắc học mạnh hoặc mã khóa Android. PiP bị tắt khi khóa được bật. Không thay đổi khóa AES hoặc dữ liệu Drive. Tab riêng tư dùng cùng khóa ứng dụng; chưa có khóa riêng độc lập.", 11f)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        activeToneUpdates += { next -> lockSwitch.setTone(next) }
        activeToneUpdates += { next -> dark = next; tone() }
        body.addView(security, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        AdaptiveSecurity.lastDiagnosisSnapshot()?.let {
            showReport(it)
            checkButton.text = "Kiểm tra lại bảo mật"
        }
        security.post {
            if (host != null && security.isAttachedToWindow && !running) {
                busy(true)
                host.lifecycleScope.launch {
                    try {
                        val report = AdaptiveSecurity.lastDiagnosis(host)
                        val status = ProtectedRecords.status(host)
                        if (security.isAttachedToWindow) {
                            if (report != null) {
                                showReport(report)
                                checkButton.text = "Kiểm tra lại bảo mật"
                            }
                            showStorage(status)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { if (security.isAttachedToWindow) set(headline, "Không đọc được kết quả") }
                    finally { busy(false) }
                }
            }
        }
    }

    private fun renderPrivacy(body: LinearLayout) {
        activeToneUpdates.clear()
        body.removeAllViews()
        addAdaptiveSecurityCard(body)
        val stats = AdBlocker.stats()
        val statsCard = card()
        statsCard.addView(InlineHelp.wrap(text("Bảo vệ trong phiên này", 14f, foreground, true), "Thống kê chặn", InlineHelp.text(activity, "Đếm các yêu cầu quảng cáo và theo dõi (EasyPrivacy) bị chặn thực tế trong phiên hiện tại. Tab riêng tư không ghi nhận vào thống kê.")))
        blockedSummary = text(
            "${stats.blockedRequests} quảng cáo bị chặn · ${stats.uniqueHosts} máy chủ",
            13f, muted
        ).apply { setPadding(0, dp(5), 0, 0) }
        statsCard.addView(blockedSummary)
        trackerBlockedSummary = if (!PrivacyTrial.AVAILABLE && !isPrivateMode()) {
            text(formatTrackerSummary(), 13f, muted).apply {
                setPadding(0, dp(3), 0, 0)
            }.also { statsCard.addView(it) }
        } else null
        val trialSummary = if (PrivacyTrial.AVAILABLE && !isPrivateMode()) {
            text(PrivacyTrial.summary(), 12f, muted)
        } else null
        trialCounter = trialSummary
        val resetStats = actionButton("Đặt lại thống kê", muted, standalone = true) {
            AdBlocker.resetStats()
            TrackerBlocker.resetStats()
            if (PrivacyTrial.AVAILABLE) {
                PrivacyTrial.reset()
                trialSummary?.text = PrivacyTrial.summary()
            }
            YouTubeAdBlocker.resetStats()
            blockedSummary?.text = "0 quảng cáo bị chặn · 0 máy chủ"
            if (!PrivacyTrial.AVAILABLE) trackerBlockedSummary?.text = formatTrackerSummary()
            youtubeBlockedSummary?.text = "0 yêu cầu quảng cáo YouTube bị chặn · 0 máy chủ"
        }
        statsCard.addView(resetStats, sheetActionParams().apply { topMargin = dp(10) })
        body.addView(statsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        if (PrivacyTrial.AVAILABLE && trialSummary != null) {
            val trial = card()
            trial.addView(text("EasyPrivacy · Thử nghiệm", 14f, foreground, true))
            trial.addView(text("Tab thường · Chọn chế độ rồi tải lại trang. Chỉ xét tài nguyên HTTPS sau khi trang hiển thị. Tự tắt khi ứng dụng dừng hẳn.", 12f, muted))
            val modes = GlassSystem.SegmentedControl(
                activity, density, isNight(), listOf("Tắt", "Quan sát", "Chặn"), PrivacyTrial.mode,
                accent, muted, GlassSystem.createSegmentedTrack(PILL_RADIUS_DP, density, isNight())
            ) { choice ->
                PrivacyTrial.select(activity, choice) { trialSummary.text = PrivacyTrial.summary() }
            }
            activeToneUpdates += { dark -> modes.applyPageTone(dark, accent, muted) }
            trial.addView(modes.view, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            trial.addView(trialSummary.apply { setPadding(0, dp(8), 0, 0) })
            trial.addView(actionButton("Thử đóng proxy cục bộ", accent, standalone = true) {
                PrivacyTrial.testProxy(activity)
            }, sheetActionParams().apply { topMargin = dp(10) })
            body.addView(trial, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }

        val adSite = if (isPrivateMode()) null else AdBlocker.siteKey(currentUrl())
        if (adSite != null) {
            addSectionTitle(body, "Trang hiện tại")
            val currentCard = card()
            currentCard.addView(text(adSite, 13f, foreground, true))
            val siteRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            val siteTexts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            siteTexts.addView(text("Chặn trên trang này", 14f, foreground, true))
            siteRow.addView(siteTexts, LinearLayout.LayoutParams(0, -2, 1f))
            val siteSwitch = GlassSystem.GlassSwitch(activity, density, isNight(), accent, !store.isAdBlockDisabledFor(adSite)) { checked ->
                store.setAdBlockDisabledFor(adSite, !checked)
                runCatching { webView().reload() }
                toast(if (checked) "Đã bật chặn trên $adSite" else "Đã tắt chặn trên $adSite")
            }.apply { contentDescription = "Chặn quảng cáo và tracker trên trang này" }
            activeToneUpdates += { dark -> siteSwitch.setTone(dark) }
            siteRow.addView(siteSwitch, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            currentCard.addView(InlineHelp.wrap(siteRow, "Chặn trên trang này", InlineHelp.text(activity, "Tắt nếu trang bị lỗi. Chỉ áp dụng cho $adSite và các trang con; trang sẽ tải lại.")))
            body.addView(currentCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        }

        addSectionTitle(body, "Mặc định mọi trang")

        val filterCard = card()
        val filterRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val filterTexts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        filterTexts.addView(text("Chặn quảng cáo", 14f, foreground, true))
        filterRow.addView(filterTexts, LinearLayout.LayoutParams(0, -2, 1f))
        // Công tắc kiểu iOS 26 (thon dài, viên gạt kính): xem GlassSystem.GlassSwitch.
        val enabled = GlassSystem.GlassSwitch(activity, density, isNight(), accent, store.adBlockEnabled) { checked ->
            store.adBlockEnabled = checked
            val js = if (checked) AdBlocker.HIDE_CSS
                else "document.getElementById('__adblock_hide')?.remove();"
            runCatching { webView().evaluateJavascript(js, null) }
            toast(if (checked) "Đã bật chặn quảng cáo" else "Đã tắt chặn quảng cáo")
        }.apply { contentDescription = "Chặn quảng cáo" }
        activeToneUpdates += { dark -> enabled.setTone(dark) }
        filterRow.addView(enabled, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        filterCard.addView(InlineHelp.wrap(filterRow, "Chặn quảng cáo", InlineHelp.text(activity, "Chặn miền quảng cáo theo danh sách EasyList rút gọn và ẩn khung quảng cáo trên trang.")))
        body.addView(filterCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val trackerCard = card()
        val trackerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val trackerTexts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        trackerTexts.addView(text("Chặn theo dõi", 14f, foreground, true))
        trackerTexts.addView(
            text("EasyPrivacy · Gỡ mã theo dõi link", 11f, muted)
                .apply { setPadding(0, dp(4), 0, 0) }
        )
        trackerRow.addView(trackerTexts, LinearLayout.LayoutParams(0, -2, 1f))
        val trackerEnabled = GlassSystem.GlassSwitch(activity, density, isNight(), accent, store.linkProtectionEnabled) { checked ->
            store.linkProtectionEnabled = checked
            if (checked && !PrivacyTrial.AVAILABLE) TrackerBlocker.preload(activity)
            if (!PrivacyTrial.AVAILABLE) trackerBlockedSummary?.text = formatTrackerSummary()
            toast(if (checked) "Đã bật chặn theo dõi" else "Đã tắt chặn theo dõi")
        }.apply { contentDescription = "Chặn theo dõi" }
        activeToneUpdates += { dark -> trackerEnabled.setTone(dark) }
        trackerRow.addView(trackerEnabled, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        trackerCard.addView(InlineHelp.wrap(trackerRow, "Chặn theo dõi", InlineHelp.text(activity, "Chặn tài nguyên theo dõi bên thứ ba bằng bộ quy tắc EasyPrivacy (chạy cục bộ) và gỡ mã theo dõi click (fbclid, gclid...) khi mở link. Giữ nguyên tham số UTM.")))
        body.addView(trackerCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val youtubeCard = card()
        val youtubeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val youtubeTexts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        youtubeTexts.addView(text("YouTube AdBlock", 14f, foreground, true))

        youtubeTexts.addView(
            text("0 yêu cầu quảng cáo YouTube bị chặn · 0 máy chủ", 11f, muted)
                .apply { setPadding(0, dp(5), 0, 0) }
                .also { youtubeBlockedSummary = it }
        )
        youtubeRow.addView(youtubeTexts, LinearLayout.LayoutParams(0, -2, 1f))
        val youtubeEnabled = GlassSystem.GlassSwitch(activity, density, isNight(), accent, store.youtubeAdBlockEnabled) { checked ->
            store.youtubeAdBlockEnabled = checked
            allWebViews().forEach { page ->
                YouTubeAdBlocker.updateDocumentStart(page, checked)
                YouTubeAdBlocker.sync(page, page.url, checked)
            }
            toast(if (checked) "Đã bật YouTube AdBlock" else "Đã tắt YouTube AdBlock")
        }.apply { contentDescription = "YouTube AdBlock" }
        activeToneUpdates += { dark -> youtubeEnabled.setTone(dark) }
        youtubeRow.addView(youtubeEnabled, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        youtubeCard.addView(InlineHelp.wrap(youtubeRow, "YouTube AdBlock", InlineHelp.text(activity, "Ẩn thẻ quảng cáo, lọc dữ liệu quảng cáo của trình phát và tự nhấn Bỏ qua khi nút xuất hiện.")))
        body.addView(youtubeCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        addSectionTitle(body, "Dữ liệu website")
        val dataCard = card()
        dataCard.addView(InlineHelp.wrap(text("Xóa bộ nhớ website hiện tại", 13f, foreground, true), "Bộ nhớ website", InlineHelp.text(activity, "Xóa local storage và dữ liệu Web Storage của origin đang mở.")))
        dataCard.addView(actionButton("Xóa dữ liệu website", Theme.DANGER_RED, standalone = true) {
            val site = SiteOrigin.fromUrl(currentUrl())
            if (site == null) {
                toast("Không xác định được website hiện tại")
            } else {
                sheet.confirm(
                    title = "Xóa dữ liệu website?",
                    message = "Dữ liệu Web Storage của $site sẽ bị xóa. Cookie không bị xóa bởi thao tác này.",
                    positive = "Xóa"
                ) {
                    runCatching { webStorage().deleteOrigin(site) }
                    toast("Đã xóa dữ liệu Web Storage của website")
                }
            }
        }, sheetActionParams())
        val divider = View(activity)
        fun updateDividerTone(dark: Boolean) {
            divider.setBackgroundColor(if (dark) Color.rgb(70, 70, 76) else Color.rgb(225, 225, 230))
        }
        updateDividerTone(isNight())
        activeToneUpdates += ::updateDividerTone
        dataCard.addView(divider, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(10) })
        dataCard.addView(InlineHelp.wrap(text("Cookie và cache", 13f, foreground, true), "Cookie và cache", InlineHelp.text(activity, "Cookie và dữ liệu lưu trữ đi theo profile đang dùng; phiên riêng tư không chia sẻ với tab thường.")))
        val globalActions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        globalActions.addView(actionButton("Xóa cookie", Theme.DANGER_RED) {
            sheet.confirm(
                title = "Xóa tất cả cookie?",
                message = if (isPrivateMode()) "Thao tác này xóa cookie của toàn bộ website trong phiên riêng tư hiện tại." else "Thao tác này đăng xuất các website trong profile thông thường của Summit.",
                positive = "Xóa cookie"
            ) {
                val manager = cookieManager()
                manager.removeAllCookies {
                    manager.flush()
                    toast(if (isPrivateMode()) "Đã xóa cookie của phiên riêng tư" else "Đã xóa cookie của Summit")
                }
            }
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) })
        globalActions.addView(actionButton("Xóa cache", muted) {
            sheet.confirm(
                title = "Xóa cache trình duyệt?",
                message = "Cache tài nguyên của tất cả website trong Summit sẽ bị xóa. Cookie và dữ liệu đăng nhập không bị ảnh hưởng.",
                positive = "Xóa cache"
            ) {
                runCatching { webView().clearCache(true) }
                toast("Đã xóa cache trình duyệt")
            }
        }, LinearLayout.LayoutParams(0, dp(38), 1f))
        dataCard.addView(globalActions)
        body.addView(dataCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        applyActivePageTone(GlassSystem.currentPageBackground())
    }

    private fun renderPermissions(body: LinearLayout) {
        activeToneUpdates.clear()
        body.removeAllViews()
        trialCounter = null
        blockedSummary = null
        youtubeBlockedSummary = null
        val privateSession = isPrivateMode()
        val current = SiteOrigin.fromUrl(currentUrl())
        val vault = store.sitePermissions
        val saved = if (privateSession) emptyMap() else vault.entries()
        fun domain(origin: String, permissions: SitePermissions) {
            // Anchor on an unscaled parent. Rounding a pressed card under a fractional
            // sheet detent can otherwise move the measured origin by one pixel.
            val anchor = android.widget.FrameLayout(activity)
            val row = card()
            anchor.addView(row, android.widget.FrameLayout.LayoutParams(-1, -2))
            row.addView(text(origin, 14f, foreground, true).apply {
                textDirection = View.TEXT_DIRECTION_LTR
                GlassSystem.setGlassTextPalette(this)
            })
            val summary = SiteCapability.entries.filter { permissions[it] != PermissionState.ASK }
                .joinToString(" · ") { "${it.label} · ${permissionLabel(permissions[it])}" }
            row.addView(text(summary.ifEmpty { "Hỏi lại khi truy cập" }, 12f, muted).apply {
                setPadding(0, dp(5), 0, 0)
                GlassSystem.setGlassTextPalette(this, secondary = true)
            })
            if (!privateSession && saved != null) {
                row.setOnClickListener {
                    if (!isPrivateMode()) openPermissionForm(anchor, origin) {
                        if (body.isAttachedToWindow && anchor.parent === body) renderPermissions(body)
                    }
                }
                AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
            }
            body.addView(anchor, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        addSectionTitle(body, "Website hiện tại")
        when {
            current == null -> body.addView(text("Chưa mở website HTTP hoặc HTTPS.", 13f, muted))
            saved == null -> body.addView(text(current, 14f, foreground, true))
            else -> domain(current, saved[current] ?: SitePermissions())
        }
        if (privateSession) {
            body.addView(text("Phiên riêng tư luôn hỏi lại. Lựa chọn chỉ áp dụng lần này và không được lưu.", 13f, muted))
        } else {
            addSectionTitle(body, "Website đã lưu")
            when {
                saved == null -> body.addView(text("Không đọc được kho quyền. Summit tạm chặn yêu cầu mới để bảo vệ bạn.", 13f, muted))
                saved.keys.none { it != current } -> body.addView(text("Chưa có website khác được lưu quyền.", 13f, muted))
                else -> saved.forEach { (origin, permissions) -> if (origin != current) domain(origin, permissions) }
            }
            body.addView(actionButton("Đặt lại tất cả quyền đã lưu", Theme.DANGER_RED, standalone = true) {
                sheet.confirm(
                    title = "Đặt lại mọi quyền website?",
                    message = "Tất cả website sẽ trở về Hỏi lại. Hãy tải lại trang để dừng phiên sử dụng máy ảnh hoặc micro đang chạy.",
                    positive = "Đặt lại"
                ) {
                    if (!isPrivateMode()) {
                        if (vault.reset()) clearLocation(null) else toast("Không đặt lại được kho quyền")
                        renderPermissions(body)
                    }
                }
            }, sheetActionParams().apply { topMargin = dp(10) })
        }
        applyActivePageTone(GlassSystem.currentPageBackground())
    }

    private fun clearLocation(origin: String?) {
        // Normal profile only. WebView also receives retain=false for every new prompt.
        runCatching {
            val geo = android.webkit.GeolocationPermissions.getInstance()
            if (origin == null) geo.clearAll() else {
                geo.clear(origin)
                geo.clear("$origin/")
            }
        }.onFailure { toast("Không thể xóa quyền vị trí trong WebView. Hãy tải lại trang.") }
    }

    private fun openPermissionForm(anchor: View, origin: String, refresh: () -> Unit) {
        val vault = store.sitePermissions
        val initial = vault.lookup(origin, false) ?: return toast("Không đọc được kho quyền")
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(16), dp(14), dp(12))
        }
        form.addView(text(origin, 15f, foreground, true).apply {
            textDirection = View.TEXT_DIRECTION_LTR
            GlassSystem.setGlassTextPalette(this)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        val choices = listOf(PermissionState.ALLOW, PermissionState.ASK, PermissionState.DENY)
        var changed = false
        SiteCapability.entries.forEach { kind ->
            form.addView(text(kind.label, 13f, foreground, true).apply { GlassSystem.setGlassTextPalette(this) })
            var selected = choices.indexOf(initial[kind])
            lateinit var control: GlassSystem.SegmentedControl
            control = GlassSystem.SegmentedControl(
                activity, density, isNight(), listOf("Cho phép", "Hỏi lại", "Chặn"), selected,
                accent, muted, GlassSystem.createSegmentedTrack(PILL_RADIUS_DP, density, isNight())
            ) { index ->
                val state = choices[index]
                if (isPrivateMode() || !form.isAttachedToWindow || !vault.update(origin, kind, state)) {
                    control.select(selected, animate = false)
                    toast("Không lưu được quyền website")
                } else {
                    changed = true
                    selected = index
                    if (kind == SiteCapability.LOCATION && state != PermissionState.ALLOW) clearLocation(origin)
                }
            }
            control.view.contentDescription = kind.label
            form.addView(control.view, LinearLayout.LayoutParams(-2, dp(48)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(5)
                bottomMargin = dp(10)
            })
        }
        form.addView(text("Quyền Android được kiểm tra riêng. Nếu trang đang dùng máy ảnh, micro hoặc vị trí, hãy tải lại trang để áp dụng thay đổi.", 12f, muted).apply {
            GlassSystem.setGlassTextPalette(this, secondary = true)
        })
        form.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                if (changed) anchor.post { refresh() }
            }
        })
        if (!sheet.showForm(anchor, origin, form)) toast("Không đủ chỗ mở menu. Hãy kéo bảng lên.")
    }

    private fun renderAttribution(body: LinearLayout) {
        activeToneUpdates.clear()
        body.removeAllViews()
        blockedSummary = null
        trackerBlockedSummary = null
        trialCounter = null
        youtubeBlockedSummary = null

        addSectionTitle(body, "Nguồn dữ liệu bảo vệ")

        fun creditCard(title: String, author: String, summary: String, license: String) {
            val item = card()
            item.addView(text(title, 14f, foreground, true))
            item.addView(text(author, 12f, accent).apply { setPadding(0, dp(3), 0, 0) })
            item.addView(text(summary, 12f, muted).apply { setPadding(0, dp(6), 0, 0) })
            item.addView(text("Giấy phép: $license", 11.5f, muted).apply { setPadding(0, dp(5), 0, 0) })
            body.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        creditCard(
            title = "EasyPrivacy",
            author = "The EasyList authors · easylist.to",
            summary = "Bộ quy tắc chặn tài nguyên theo dõi bên thứ ba (53.202 quy tắc đã chuẩn hóa, chạy hoàn toàn cục bộ trên thiết bị, không gửi lịch sử hay URL ra ngoài).",
            license = "CC BY-SA 3.0 Unported"
        )
        creditCard(
            title = "EasyList",
            author = "The EasyList authors · easylist.to",
            summary = "Cơ sở cho danh sách tên miền quảng cáo rút gọn (adblock_domains.txt) giúp chặn các mạng quảng cáo phổ biến.",
            license = "GPL v3 / CC BY-SA 3.0"
        )
        creditCard(
            title = "Public Suffix List (PSL)",
            author = "Mozilla Foundation & cộng đồng · publicsuffix.org",
            summary = "Xác định ranh giới tên miền cùng trang và bên thứ ba để áp dụng ngoại lệ chính xác, hạn chế chặn nhầm tính năng của website.",
            license = "MPL 2.0"
        )

        addSectionTitle(body, "Thông báo bản quyền EasyPrivacy")
        val noticeCard = card()
        noticeCard.addView(text(TrackerBlocker.readNotice(activity), 11.5f, muted).apply {
            setTextIsSelectable(true)
        })
        body.addView(noticeCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    private fun permissionLabel(state: PermissionState): String = when (state) {
        PermissionState.ASK -> "Hỏi mỗi lần"
        PermissionState.ALLOW -> "Đã cho phép"
        PermissionState.DENY -> "Đã chặn"
    }

    private fun addSectionTitle(parent: LinearLayout, title: String) {
        parent.addView(text(title, 14f, foreground, true).apply {
            setPadding(dp(3), dp(3), dp(3), dp(8))
        })
    }

    private fun card(): LinearLayout {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(14), dp(13), dp(14), dp(13))
        }
        val surface = roundedDrawable(dp(18).toFloat(), cardColor)
        card.background = surface
        activeToneUpdates += { dark ->
            surface.setColor(GlassSystem.pageCardColor(if (dark) Color.BLACK else Color.WHITE))
            card.invalidate()
        }
        return card
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    private fun actionButton(label: String, color: Int, standalone: Boolean = false, onClick: () -> Unit): TextView {
        val button = (if (standalone) SheetActionButton(activity) else TextView(activity)).apply {
            text = label
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
        }
        val usesMutedColor = color == muted
        button.setTextColor(if (usesMutedColor) foreground else color)
        button.setActionSurface(GlassSystem.sheetControlBackground(density))
        button.setOnClickListener { onClick() }
        AnimationSystem.press(button, Constants.PRESS_SCALE_PILL)
        return button
    }

    private fun formatBytes(value: Long): String {
        if (value < 0L) return "Không rõ dung lượng"
        if (value < 1024L) return "$value B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var amount = value.toDouble()
        var index = -1
        do {
            amount /= 1024.0
            index++
        } while (amount >= 1024.0 && index < units.lastIndex)
        return "${DecimalFormat("#0.0").format(amount)} ${units[index]}"
    }

    private fun formatDate(timestamp: Long): String = if (timestamp <= 0L) "" else
        DateFormat.format("dd/MM · HH:mm", Date(timestamp)).toString()

    private companion object {
        const val DOWNLOAD_REFRESH_MS = 1100L
        const val PRIVACY_REFRESH_MS = 1400L
        const val MAX_DOWNLOAD_ROWS = 40
    }
}
