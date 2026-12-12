package com.example.webedge

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/** Reads numbered release links in a WebView using the existing read-only extractor. */
internal object NotifyLocalCheck {
    private const val PREFS = "summit_notify_local"
    private const val PAGE_TIMEOUT_MS = 30_000L
    private val selectorRe = Regex("""^(?:[a-z][a-z0-9-]*)?(?:[.#][a-zA-Z_][\w-]*)*(?:\s+(?:[a-z][a-z0-9-]*)?(?:[.#][a-zA-Z_][\w-]*)*)*$""")
    private val anchorRe = Regex("""(^|\s)a(?:[.#][\w-]+)*$""")

    fun validSelector(selector: String) = selector.length <= 180 &&
        selectorRe.matches(selector) && anchorRe.containsMatchIn(selector) && selector.any { it == '.' || it == '#' }

    data class Page(val state: String, val links: JSONArray? = null)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun clear(c: Context) { prefs(c).edit().clear().apply() }

    /** Last time the background worker ran at all, so a silent worker can be told apart from a failing reader. */
    fun markWorker(c: Context, session: String?, text: String) {
        if (AuthManager.account(c) != session) return
        prefs(c).edit().putString("w_session", session).putLong("w_t", System.currentTimeMillis())
            .putString("w_r", text).apply()
    }

    fun workerSummary(c: Context): String {
        val data = prefs(c).all
        val t = data["w_t"] as? Long ?: 0L
        if (t == 0L || data["w_session"] != AuthManager.account(c)) return "chưa chạy lần nào"
        val time = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.getDefault()).format(java.util.Date(t))
        return "${(data["w_r"] as? String).orEmpty()} · $time"
    }

    fun observeWorker(c: Context, changed: () -> Unit): () -> Unit {
        val settings = prefs(c)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "w_t" || key == "w_r" || key == null) changed()
        }
        settings.registerOnSharedPreferenceChangeListener(listener)
        return { settings.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun norm(host: String?) = (host ?: "").lowercase().removePrefix("www.")

    suspend fun read(c: Context, watch: NotifyWatch): Page {
        val url = watch.url
        val selector = watch.selector
        if (!validSelector(selector) || NotifySavedRelease.validUrl(url) == null) return Page("invalid_rule")
        return readPage(c, url, selector)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun readPage(c: Context, url: String, selector: String): Page {
        val source = withContext(Dispatchers.IO) { c.assets.open("notify_local_read.js").bufferedReader().use { it.readText() } }
        val script = "($source)(${JSONObject.quote(selector)})"
        val host = norm(Uri.parse(url).host)
        return withContext(Dispatchers.Main) {
            val wv = WebView(c.applicationContext)
            try {
                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    blockNetworkImage = true
                    mediaPlaybackRequiresUserGesture = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                }
                var mainError: String? = null
                wv.webViewClient = object : WebViewClient() {
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) mainError = "read_error"
                    }

                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                        if (request.isForMainFrame) mainError = if (response.statusCode == 403) "challenge" else "http_${response.statusCode}"
                    }

                    // Same site, HTTPS only. Anything else is blocked.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        !(request.url.scheme == "https" && norm(request.url.host) == host)
                }
                wv.onResume()
                wv.resumeTimers()
                wv.loadUrl(url)
                val deadline = SystemClock.elapsedRealtime() + PAGE_TIMEOUT_MS
                var last = Page("loading", null)
                delay(3000)
                while (SystemClock.elapsedRealtime() < deadline) {
                    mainError?.let { return@withContext Page(it) }
                    val currentUrl = Uri.parse(wv.url.orEmpty())
                    if (currentUrl.scheme == "https" && norm(currentUrl.host) == host) {
                        val result = parse(withTimeoutOrNull(2_000L) { wv.eval(script) })
                        mainError?.let { return@withContext Page(it) }
                        if (result != null && wv.url == currentUrl.toString()) {
                            last = result
                            if (last.state == "ok") break
                        }
                    }
                    delay(2000)
                }
                last
            } finally {
                runCatching { wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy() }
            }
        }
    }

    private suspend fun WebView.eval(js: String): String? =
        suspendCancellableCoroutine { cont -> evaluateJavascript(js) { cont.resume(it) } }

    private fun parse(raw: String?): Page? {
        if (raw == null || raw == "null") return null
        return try {
            val text = JSONTokener(raw).nextValue() as? String ?: return null
            val o = JSONObject(text)
            Page(o.optString("s"), o.optJSONArray("links"))
        } catch (_: Exception) { null }
    }
}
