package com.example.webedge

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Lõi chạy ngầm của Trợ lý Summit:
 * - Tìm nhanh 5-10 web công khai (không cần mở tab mới hay làm gián đoạn trang người dùng đang đọc).
 * - Tải & trích nhóm tập/chương bằng WebView ẩn (không dùng @JavascriptInterface), gửi /v1/analyze và đăng ký Notify Me.
 */
internal object SummitAssistantEngine {
    data class SearchHit(val title: String, val url: String, val host: String)
    data class FollowResult(val title: String, val url: String, val latestLabel: String)

    private val linkRegex = Regex(
        """<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val tagRegex = Regex("<[^>]+>")

    suspend fun searchWeb(query: String, limit: Int = 10): List<SearchHit> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val target = URL("https://html.duckduckgo.com/html/?q=" + Uri.encode(clean))
        val c = target.openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = true
            c.connectTimeout = 12_000
            c.readTimeout = 12_000
            c.useCaches = false
            c.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 16; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
            )
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml")
            c.setRequestProperty("Accept-Language", "vi-VN,vi;q=0.9,en;q=0.8")
            if (c.responseCode !in 200..299) return@withContext emptyList()
            val html = c.inputStream.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    if (out.size() + n > 384_000) break
                    out.write(buf, 0, n)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            }
            parseSearchHits(html, limit)
        } finally {
            c.disconnect()
        }
    }

    private fun parseSearchHits(html: String, limit: Int): List<SearchHit> {
        val out = mutableListOf<SearchHit>()
        val seenUrls = LinkedHashSet<String>()
        for (m in linkRegex.findAll(html)) {
            if (out.size >= limit) break
            val rawHref = decodeHtml(m.groupValues[1])
            val resolved = resolveDuckUrl(rawHref) ?: continue
            val parsed = runCatching { Uri.parse(resolved) }.getOrNull() ?: continue
            if (parsed.scheme != "https") continue
            val host = parsed.host?.lowercase()?.removePrefix("www.") ?: continue
            if (host.endsWith("duckduckgo.com") || host.contains("bing.com/aclick")) continue
            val normalized = resolved.substringBefore('#')
            if (!seenUrls.add(normalized)) continue
            val title = decodeHtml(m.groupValues[2].replace(tagRegex, " "))
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(110)
            if (title.isBlank()) continue
            out += SearchHit(title = title, url = normalized, host = host)
        }
        return out
    }

    private fun resolveDuckUrl(href: String): String? {
        if (href.startsWith("https://")) return href
        val idx = href.indexOf("uddg=")
        if (idx < 0) return null
        val encoded = href.substring(idx + 5).substringBefore('&')
        return runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull()
    }

    private fun decodeHtml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")

    /**
     * Tải trang bằng WebView ẩn và chạy [assets/notify_me_extract.js] để trích danh sách nhóm tập/chương
     * mà không làm gián đoạn tab người dùng đang đọc.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun extractNotifyPayloadInBackground(context: Context, url: String): JSONObject {
        val cleanUrl = url.substringBefore('#')
        val script = withContext(Dispatchers.IO) {
            context.assets.open("notify_me_extract.js").bufferedReader().use { it.readText() }
        }
        return withContext(Dispatchers.Main) {
            val view = WebView(context.applicationContext)
            try {
                view.settings.javaScriptEnabled = true
                view.settings.domStorageEnabled = true
                view.settings.loadsImagesAutomatically = false
                view.settings.blockNetworkImage = true
                view.settings.mediaPlaybackRequiresUserGesture = true
                val handler = Handler(Looper.getMainLooper())
                withTimeout(22_000L) {
                    suspendCancellableCoroutine<Unit> { cont ->
                        var settled = false
                        fun done() {
                            if (!settled && cont.isActive) {
                                settled = true
                                cont.resume(Unit)
                            }
                        }
                        view.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean =
                                req.url.scheme != "https"
                            override fun onPageFinished(v: WebView, finishedUrl: String?) {
                                handler.postDelayed({ done() }, 1200L)
                            }
                            override fun onReceivedError(
                                v: WebView,
                                req: WebResourceRequest,
                                err: android.webkit.WebResourceError
                            ) {
                                if (req.isForMainFrame && !settled && cont.isActive) {
                                    settled = true
                                    cont.resumeWithException(SummitCloud.Failure("network_error"))
                                }
                            }
                        }
                        view.loadUrl(cleanUrl)
                    }
                }
                val raw = withTimeout(10_000L) {
                    suspendCancellableCoroutine<String?> { cont ->
                        view.evaluateJavascript(script) { result ->
                            if (cont.isActive) cont.resume(result)
                        }
                    }
                }
                val payload = runCatching { JSONTokener(raw ?: "null").nextValue() as JSONObject }.getOrNull()
                    ?: throw SummitCloud.Failure("ai_uncertain")
                if (payload.has("error") || !payload.has("groups")) {
                    throw SummitCloud.Failure("ai_uncertain")
                }
                if (payload.toString().toByteArray(Charsets.UTF_8).size > 16_000) {
                    throw SummitCloud.Failure("body_too_large")
                }
                payload
            } finally {
                view.stopLoading()
                view.webViewClient = WebViewClient()
                view.destroy()
            }
        }
    }

    /** Phân tích ngầm và đăng ký theo dõi Notify Me cho [url]. */
    suspend fun followInBackground(
        activity: ComponentActivity,
        account: String,
        url: String,
        fallbackTitle: String,
        onProgress: (String, Float) -> Unit
    ): FollowResult {
        val cleanUrl = url.substringBefore('#')
        if (!cleanUrl.startsWith("https://") || runCatching { java.net.URI(cleanUrl).rawQuery != null }.getOrDefault(true)) {
            throw SummitCloud.Failure("url_not_allowed")
        }
        onProgress("Đang đọc cấu trúc trang...", 0.35f)
        val payload = extractNotifyPayloadInBackground(activity, cleanUrl)
        onProgress("AI đang nhận diện tập/chương...", 0.65f)
        val preview = AuthManager.request(activity, account, "/v1/analyze", payload)
        val ticket = preview.optJSONObject("ticket") ?: throw SummitCloud.Failure("ai_uncertain")
        val rule = preview.optJSONObject("rule")
        onProgress("Đang lưu vào Notify Me...", 0.88f)
        val saved = NotifyCatalog.add(activity, account) {
            AuthManager.request(activity, account, "/v1/watches", JSONObject().put("ticket", ticket))
        }
        NotifyBackground.schedule(activity)
        val latest = rule?.optString("latestLabel").orEmpty().ifBlank { rule?.optString("latest").orEmpty() }
        val title = saved.title.ifBlank { fallbackTitle }
        return FollowResult(title = title, url = saved.url, latestLabel = latest)
    }
}
