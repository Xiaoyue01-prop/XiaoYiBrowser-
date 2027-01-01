package com.example.webedge

import android.Manifest
import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.util.Log
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat


/**
 * Bắt đầu tải file bằng DownloadManager và theo dõi tiến trình bằng [DownloadLiveUpdate].
 * Cần Activity vì phải xin quyền thông báo; tạo ở khởi tạo Activity để đăng ký launcher kịp lúc.
 */
class DownloadController(
    private val activity: ComponentActivity,
    private val toast: (String) -> Unit
) {
    class Request(
        val url: String,
        val userAgent: String,
        val cookie: String,
        val mimeType: String,
        val fileName: String,
        val referer: String = ""
    )

    private val pendingLiveUpdates = linkedMapOf<Long, String>()
    private var permissionRequestInFlight = false

    private val permissionLauncher =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionRequestInFlight = false
            val pending = pendingLiveUpdates.toMap()
            pendingLiveUpdates.clear()
            if (granted) {
                pending.forEach { (id, name) -> DownloadLiveUpdate.track(activity, id, name) }
            } else if (pending.isNotEmpty()) {
                toast("Tải xuống vẫn tiếp tục; thông báo tiến trình đang bị tắt.")
            }
        }

    /** Use the same confirmation and DownloadManager pipeline for every browser window. */
    fun attach(
        view: WebView,
        cookieHeader: (String) -> String?,
        prompt: () -> DownloadPromptController?,
        openerUrl: String? = null
    ) {
        view.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val scheme = Uri.parse(url).scheme
                if (scheme != "https") {
                    toast("Chỉ hỗ trợ tải xuống qua HTTPS")
                    return@setDownloadListener
                }
                val pageUrl = view.url?.takeUnless { it.isBlank() || it == "about:blank" } ?: openerUrl
                val request = buildRequest(
                    url, userAgent, contentDisposition, mimeType,
                    cookieHeader(url), useCookieHeader = true, pageUrl = pageUrl
                )
                val controller = prompt()
                if (controller == null) {
                    toast("Summit chưa sẵn sàng để tải xuống")
                } else {
                    controller.show(request.fileName) { enqueue(request) }
                }
            } catch (_: Exception) {
                toast("Không tải được file này")
            }
        }
    }

    /** Gói thông tin WebView đưa cho DownloadListener thành một yêu cầu tải. */
    fun buildRequest(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        cookieHeader: String? = null,
        useCookieHeader: Boolean = false,
        pageUrl: String? = null
    ) = Request(
        url = url,
        userAgent = userAgent.orEmpty(),
        cookie = if (useCookieHeader) cookieHeader.orEmpty() else CookieManager.getInstance().getCookie(url).orEmpty(),
        mimeType = mimeType.orEmpty(),
        fileName = URLUtil.guessFileName(url, contentDisposition, mimeType),
        referer = referrerFor(pageUrl, url)
    )

    /**
     * Referer theo chính sách mặc định của Chrome (strict-origin-when-cross-origin): cùng origin gửi cả URL trang,
     * khác origin chỉ gửi origin, và không gửi khi hạ cấp từ https xuống http. Nhiều CDN chặn hotlink nếu thiếu Referer,
     * khiến DownloadManager đứng ở 0 B trong khi Chrome tải bình thường.
     */
    private fun referrerFor(pageUrl: String?, targetUrl: String): String {
        if (pageUrl.isNullOrBlank()) return ""
        val page = runCatching { Uri.parse(pageUrl) }.getOrNull() ?: return ""
        val target = runCatching { Uri.parse(targetUrl) }.getOrNull() ?: return ""
        val scheme = page.scheme ?: return ""
        val host = page.host ?: return ""
        if (scheme != "http" && scheme != "https") return ""
        if (scheme == "https" && target.scheme == "http") return ""
        val port = if (page.port != -1) ":${page.port}" else ""
        val sameOrigin = target.scheme == scheme && target.host == host && target.port == page.port
        return if (sameOrigin) pageUrl.substringBefore('#') else "$scheme://$host$port/"
    }

    fun enqueue(request: Request) {
        try {
            val uri = Uri.parse(request.url)
            if (uri.scheme != "https" || uri.host.isNullOrBlank()) {
                toast("Chỉ hỗ trợ tải xuống qua HTTPS")
                return
            }
            val safeFileName = request.fileName
                .replace('/', '_')
                .replace('\\', '_')
                .ifBlank { "download" }
            val download = DownloadManager.Request(uri)
            download.setTitle(safeFileName)
            // A wildcard is not a concrete content type; let the server supply it.
            if (request.mimeType.isNotBlank() && !request.mimeType.contains('*')) {
                download.setMimeType(request.mimeType)
            }
            if (request.cookie.isNotBlank()) download.addRequestHeader("Cookie", request.cookie)
            if (request.userAgent.isNotBlank()) download.addRequestHeader("User-Agent", request.userAgent)
            if (request.referer.isNotBlank()) download.addRequestHeader("Referer", request.referer)
            val canShowLiveUpdate = ContextCompat.checkSelfPermission(
                activity, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            download.setNotificationVisibility(
                if (canShowLiveUpdate) DownloadManager.Request.VISIBILITY_HIDDEN
                else DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
            )
            download.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeFileName)
            val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val downloadId = try {
                dm.enqueue(download)
            } catch (_: SecurityException) {
                download.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                dm.enqueue(download)
            }
            Log.i("SummitDownload", "Enqueued id=$downloadId")
            // Notification errors must not be reported as failed downloads after enqueue.
            runCatching { startLiveUpdate(downloadId, safeFileName) }.onFailure {
                Log.w("SummitDownload", "Progress notification: ${it.javaClass.simpleName}")
            }
            toast("Đã đưa tệp vào hàng đợi tải xuống")
        } catch (error: Exception) {
            Log.w("SummitDownload", "Enqueue failed: ${error.javaClass.simpleName}")
            toast("Không thể bắt đầu tải (${error.javaClass.simpleName})")
        }
    }

    private fun startLiveUpdate(downloadId: Long, fileName: String) {
        val granted = ContextCompat.checkSelfPermission(
            activity, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            pendingLiveUpdates[downloadId] = fileName
            if (!permissionRequestInFlight) {
                permissionRequestInFlight = true
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            return
        }
        DownloadLiveUpdate.track(activity, downloadId, fileName)
    }
}
