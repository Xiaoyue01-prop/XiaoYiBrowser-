package com.example.webedge

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * AdBlock engine: chặn request đến domain quảng cáo + ẩn element bằng CSS.
 * Danh sách domain lấy từ EasyList (rút gọn ~150 domain phổ biến nhất).
 */
object AdBlocker {
    @Volatile private var blockedDomains: Set<String> = emptySet()
    @Volatile private var adDomains: Set<String> = emptySet()
    @Volatile private var initialized = false

    // shouldInterceptRequest chạy trên luồng nền và mỗi trang bắn hàng trăm request tới vài chục host quen thuộc,
    // nên nhớ kết quả theo host để khỏi dò lại danh sách mỗi lần.
    private val hostCache = ConcurrentHashMap<String, Boolean>()
    private val adHostCache = ConcurrentHashMap<String, Boolean>()
    private val blockedRequestCount = AtomicLong(0L)
    private val blockedResourceHosts = ConcurrentHashMap.newKeySet<String>()
    private const val HOST_CACHE_MAX = 2000
    private val EMPTY_BODY = ByteArray(0)

    // Các file danh sách trong assets/ (mỗi dòng một domain, # là chú thích). File thiếu thì bỏ qua.
    // tracker_domains.txt do tools/update_tracker_list.sh sinh ra; identity_resolution_domains.txt xem ghi chú trong file.
    private const val AD_LIST_FILE = "adblock_domains.txt"
    private val LIST_FILES = listOf(AD_LIST_FILE, "tracker_domains.txt", "identity_resolution_domains.txt")

    // Host của trang đang mở theo từng WebView; ghi từ luồng UI, đọc ở luồng nền của shouldInterceptRequest.
    private data class TopSite(val party: String?, val preferenceKey: String)
    private val topSites = Collections.synchronizedMap(WeakHashMap<WebView, TopSite>())

    data class Stats(val blockedRequests: Long, val uniqueHosts: Int)

    /** Số liệu trong phiên Summit hiện tại; không tự nhận diện tracker riêng biệt. */
    fun stats(): Stats = Stats(blockedRequestCount.get(), blockedResourceHosts.size)

    fun resetStats() {
        blockedRequestCount.set(0L)
        blockedResourceHosts.clear()
    }

    /**
     * CSS ẩn quảng cáo còn sót. Dùng [class~=] (khớp nguyên từ) thay vì [class*=] để không ẩn nhầm
     * các class như "head-container" hay "read-banner" (chứa chuỗi "ad-container"/"ad-banner").
     */
    val HIDE_CSS = """
        (function(){
            if (document.getElementById('__adblock_hide')) return;
            var s = document.createElement('style');
            s.id = '__adblock_hide';
            s.textContent = `
                [class~="ad-banner"], [class~="ad-container"], [class~="ad-wrapper"],
                [class*="adsbygoogle"], [id*="google_ads"], [id~="ad-banner"], [id~="ad-container"],
                .google-ad, .ad-slot,
                iframe[src*="doubleclick"], iframe[src*="googlesyndication"],
                div[data-ad-slot], ins.adsbygoogle
                { display: none !important; }
            `;
            (document.head || document.documentElement).appendChild(s);
        })();
    """.trimIndent()

    fun init(context: Context) {
        if (initialized) return
        val loaded = HashSet<String>()
        val adsOnlySet = HashSet<String>()
        browserStartupTrace("Summit filter load domain files") {
            for (name in LIST_FILES) {
                try {
                    context.assets.open(name).bufferedReader().use { reader ->
                        reader.forEachLine { line ->
                            val domain = line.trim().lowercase()
                            if (domain.isNotEmpty() && !domain.startsWith("#")) {
                                loaded.add(domain)
                                if (name == AD_LIST_FILE) adsOnlySet.add(domain)
                            }
                        }
                    }
                } catch (_: Exception) { }
            }
        }
        browserStartupTrace("Summit filter initialize site identity") {
            WebSiteIdentity.initialize(context.assets)
        }
        blockedDomains = loaded
        adDomains = adsOnlySet
        hostCache.clear()
        adHostCache.clear()
        initialized = true
    }

    /** Ghi nhớ host của trang đang mở (gọi từ luồng UI khi điều hướng khung chính). */
    fun onMainFrameNavigation(view: WebView, url: String?) {
        val host = url?.let { runCatching { Uri.parse(it).host }.getOrNull() }
        if (host.isNullOrBlank()) topSites.remove(view) else {
            topSites[view] = TopSite(WebSiteIdentity.party(host), LinkTrackingProtection.legacyAdBlockPreferenceKey(host))
        }
    }

    fun forget(view: WebView) {
        if (PrivacyTrial.AVAILABLE) PrivacyTrial.forget(view)
        TrackerBlocker.forget(view)
        topSites.remove(view)
    }

    /** Khoá "site" (tên miền đăng ký) của một URL, dùng cho công tắc tắt chặn theo site; null nếu không phải URL có host. */
    fun siteKey(url: String?): String? {
        val host = url?.let { runCatching { Uri.parse(it).host }.getOrNull() }
        if (host.isNullOrBlank()) return null
        return LinkTrackingProtection.legacyAdBlockPreferenceKey(host)
    }

    /**
     * Không chặn khi người dùng chủ động mở trang (vd. vào thẳng sentry.io); chỉ chặn tài nguyên con.
     * Không chặn request cùng site với trang đang mở (không phải theo dõi bên thứ ba, tránh làm hỏng trang),
     * và không chặn gì trên site mà người dùng đã tắt chặn ([isSiteDisabled]).
     * Khi [adsOnly] = true (lớp EasyPrivacy mới đang hoạt động cho trang này), chỉ khớp danh sách quảng cáo
     * để tránh chặn/đếm trùng với bộ lọc tracker riêng.
     */
    fun shouldBlock(
        request: WebResourceRequest,
        view: WebView,
        isSiteDisabled: (String) -> Boolean,
        adsOnly: Boolean = false
    ): Boolean {
        if (request.isForMainFrame) return false
        val host = request.url.host ?: return false
        val top = topSites[view]
        if (top != null && isSiteDisabled(top.preferenceKey)) return false
        if (host.isEmpty()) return false
        val normalizedHost = host.lowercase().trimEnd('.')
        if (!isAdHost(normalizedHost, adsOnly)) return false
        if (top?.party != null && WebSiteIdentity.party(host) == top.party) return false
        blockedRequestCount.incrementAndGet()
        blockedResourceHosts.add(normalizedHost)
        return true
    }

    private fun isAdHost(host: String, adsOnly: Boolean): Boolean {
        val cache = if (adsOnly) adHostCache else hostCache
        cache[host]?.let { return it }
        val result = matchesBlockedDomain(host, if (adsOnly) adDomains else blockedDomains)
        if (cache.size >= HOST_CACHE_MAX) cache.clear()
        cache[host] = result
        return result
    }

    private fun matchesBlockedDomain(host: String, domains: Set<String>): Boolean {
        // Exact match
        if (domains.contains(host)) return true

        // Subdomain match: ad.example.com → check example.com
        var dotIndex = host.indexOf('.')
        while (dotIndex != -1 && dotIndex < host.length - 1) {
            if (domains.contains(host.substring(dotIndex + 1))) return true
            dotIndex = host.indexOf('.', dotIndex + 1)
        }
        return false
    }

    fun createEmptyResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain", "utf-8",
            ByteArrayInputStream(EMPTY_BODY)
        )
    }
}
