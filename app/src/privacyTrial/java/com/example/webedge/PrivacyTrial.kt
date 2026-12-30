package com.example.webedge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebView
import java.util.WeakHashMap

/** Process-local trial. Never persist a URL, decision or mode. */
internal object PrivacyTrial {
    fun testProxy(context: Context) {
        context.startActivity(android.content.Intent(context, ProxyTrialActivity::class.java))
    }
    const val AVAILABLE = true
    private class Page(val host: String, val site: String, val key: String)
    private val pages = WeakHashMap<WebView, Page>()
    private var engine: PrivacyEngine? = null
    private var loading = false
    private var failed = false
    private var counted = 0L
    private var matched = 0L
    private var epoch = 0L
    @Volatile var mode = 0
        private set

    @Synchronized fun select(context: Context, choice: Int, update: () -> Unit) {
        require(choice in 0..2)
        if (choice == 0) pages.clear()
        mode = choice
        reset()
        failed = false
        if (choice == 0 || engine != null || loading) {
            update()
            return
        }
        loading = true
        update()
        val assets = context.applicationContext.assets
        Thread({
            val result = runCatching {
                WebSiteIdentity.initialize(assets)
                PrivacyEngine(assets.open("easyprivacy.txt"))
            }.getOrNull()
            Handler(Looper.getMainLooper()).post {
                synchronized(this) {
                    engine = result
                    loading = false
                    failed = result == null
                }
                update()
            }
        }, "Summit-EasyPrivacy").start()
    }

    @Synchronized fun reset() { counted = 0; matched = 0; epoch++ }
    @Synchronized fun summary(): String = when {
        mode == 0 -> "Đang tắt · Chỉ áp dụng cho tab thường"
        failed -> "Không đọc được bộ lọc. Đang bỏ qua yêu cầu."
        loading -> "Đang đọc danh sách trên máy…"
        else -> "$counted yêu cầu đã xét · $matched " + if (mode == 2) "đã chặn" else "khớp quy tắc"
    }
    @Synchronized fun forget(view: WebView) { pages.remove(view) }
    @Synchronized fun handlesTrackers(view: WebView): Boolean =
        mode != 0 && !failed && engine != null && pages.containsKey(view)

    @Synchronized fun commit(view: WebView, url: String) {
        pages.remove(view)
        if (mode == 0 || HomePage.isHome(url)) return
        val id = UrlIdentity.parse(url) ?: return
        if (id.scheme != "https" || id.host.last().isDigit() || id.host.startsWith("[")) return
        val root = WebSiteIdentity.trialParty(id.host) ?: return
        val key = AdBlocker.siteKey(url) ?: return
        pages[view] = Page(id.host, root, key)
    }

    fun block(view: WebView, request: WebResourceRequest, preferences: WebRequestPreferences): Boolean {
        if (mode == 0 || request.isForMainFrame || request.method != "GET") return false
        val page: Page
        val snapshot: Long
        val rules: PrivacyEngine
        synchronized(this) {
            rules = engine ?: return false
            page = pages[view] ?: return false
            snapshot = epoch
        }
        if (preferences.isAdBlockDisabledFor(page.key)) return false
        val dest = request.requestHeaders.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", true) }?.value
        val type = when (dest) {
            "script", "image", "font" -> dest
            "style" -> "stylesheet"
            "frame", "iframe" -> "subdocument"
            "video", "audio" -> "media"
            else -> null
        }
        val verdict = rules.evaluate(page.host, page.site, request.url.toString(), type)
        synchronized(this) {
            if (mode == 0 || snapshot != epoch || pages[view] !== page ||
                preferences.isAdBlockDisabledFor(page.key) || verdict == PrivacyEngine.Verdict.NO_CONTEXT) return false
            counted++
            if (verdict != PrivacyEngine.Verdict.BLOCK) return false
            matched++
            return mode == 2
        }
    }
}
