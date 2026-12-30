package com.example.webedge

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebView
import java.util.WeakHashMap

/**
 * EasyPrivacy third-party tracker blocker (53,202 normalized rules, offline on-device).
 * Keeps page context strictly in RAM per WebView; never persists URLs or leaks private-tab hosts.
 */
internal object TrackerBlocker {
    private class Page(val host: String, val site: String, val key: String, val isPrivate: Boolean)
    data class Stats(val blockedRequests: Long, val uniqueHosts: Int, val loading: Boolean, val failed: Boolean)

    private const val MAX_UNIQUE_HOSTS = 2000
    private val pages = WeakHashMap<WebView, Page>()
    private var engine: PrivacyEngine? = null
    private var loading = false
    private var failed = false
    private var blockedCount = 0L
    private val blockedHosts = HashSet<String>()
    private var epoch = 0L

    @Synchronized fun preload(context: Context) {
        if (engine != null || loading) return
        loading = true
        failed = false
        val assets = context.applicationContext.assets
        Thread({
            val result = runCatching {
                WebSiteIdentity.initialize(assets)
                PrivacyEngine(assets.open("easyprivacy.txt"))
            }.getOrNull()
            synchronized(this) {
                engine = result
                loading = false
                failed = result == null
            }
        }, "Summit-EasyPrivacy").start()
    }

    @Synchronized fun resetStats() {
        blockedCount = 0L
        blockedHosts.clear()
        epoch++
    }

    @Synchronized fun stats(): Stats = Stats(blockedCount, blockedHosts.size, loading, failed)

    @Synchronized fun forget(view: WebView) {
        pages.remove(view)
    }

    @Synchronized fun handlesTrackers(view: WebView): Boolean =
        !failed && engine != null && pages.containsKey(view)

    @Synchronized fun commit(view: WebView, url: String, isPrivate: Boolean) {
        pages.remove(view)
        if (HomePage.isHome(url)) return
        val id = UrlIdentity.parse(url) ?: return
        if (id.scheme != "https" || id.host.last().isDigit() || id.host.startsWith("[")) return
        val root = WebSiteIdentity.trialParty(id.host) ?: return
        val key = AdBlocker.siteKey(url) ?: return
        pages[view] = Page(id.host, root, key, isPrivate)
    }

    fun shouldBlock(view: WebView, request: WebResourceRequest, preferences: WebRequestPreferences): Boolean {
        if (!preferences.linkProtectionEnabled || request.isForMainFrame || request.method != "GET") return false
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
        if (verdict != PrivacyEngine.Verdict.BLOCK) return false
        synchronized(this) {
            if (snapshot != epoch || pages[view] !== page || preferences.isAdBlockDisabledFor(page.key)) return false
            if (!page.isPrivate) {
                blockedCount++
                request.url.host?.lowercase()?.trimEnd('.')?.takeIf { it.isNotEmpty() }?.let { host ->
                    if (blockedHosts.size < MAX_UNIQUE_HOSTS) blockedHosts.add(host)
                }
            }
            return true
        }
    }

    fun readNotice(context: Context): String = runCatching {
        context.applicationContext.assets.open("EASYPRIVACY-NOTICE.txt").bufferedReader().use { it.readText().trim() }
    }.getOrDefault(
        "EasyPrivacy by The EasyList authors (https://easylist.to/)\n" +
            "Creative Commons Attribution-ShareAlike 3.0 Unported (https://creativecommons.org/licenses/by-sa/3.0/)"
    )
}
