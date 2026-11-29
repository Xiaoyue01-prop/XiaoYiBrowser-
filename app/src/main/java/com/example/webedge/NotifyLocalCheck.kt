package com.example.webedge

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * On-device reader for watches whose source refuses the cloud Worker (HTTP 403 / Cloudflare challenge).
 * A real WebView loads the public page like a normal browser visit, the page's own scripts run, and only
 * numbered release links are sent to /v1/observe. No cookies or page HTML leave the device, no CAPTCHA is
 * solved or bypassed: if the page still shows a challenge the result is simply "challenge".
 */
internal object NotifyLocalCheck {
    private const val TAG = "SummitNotifyLocal"
    private const val PREFS = "summit_notify_local"
    private const val MAX_PER_RUN = 3
    private const val PAGE_TIMEOUT_MS = 30_000L
    private const val MIN_GAP_MS = 45 * 60_000L
    private const val STICKY_MS = 7 * 86_400_000L
    private val selectorRe = Regex("^[A-Za-z0-9_.#\\s-]{1,180}\$")
    private val authCodes = setOf("google_token_missing", "google_sign_in_required", "google_account_mismatch",
        "session_ended", "session_expired", "unauthorized")

    private class Page(val state: String, val links: JSONArray?)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun record(c: Context, id: String, result: String) {
        prefs(c).edit().putLong("t_$id", System.currentTimeMillis()).putString("r_$id", result).apply()
    }

    /** Short status for the Following card, or null if this watch was never read on the device. */
    fun summary(c: Context, id: String): String? {
        val p = prefs(c)
        val t = p.getLong("t_$id", 0L)
        val r = p.getString("r_$id", null) ?: return null
        if (t == 0L) return null
        val label = when (r) {
            "ok" -> "ok"
            "challenge" -> "bị challenge, cần mở trang"
            "empty" -> "không thấy danh sách"
            else -> r
        }
        val time = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.getDefault()).format(java.util.Date(t))
        return "đọc trên máy: $label · $time"
    }

    fun clear(c: Context) { prefs(c).edit().clear().apply() }

    /** Last time the background worker ran at all, so a silent worker can be told apart from a failing reader. */
    fun markWorker(c: Context, text: String) {
        prefs(c).edit().putLong("w_t", System.currentTimeMillis()).putString("w_r", text).apply()
    }

    fun workerSummary(c: Context): String {
        val p = prefs(c)
        val t = p.getLong("w_t", 0L)
        if (t == 0L) return "chưa chạy lần nào"
        val time = java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.getDefault()).format(java.util.Date(t))
        return "${p.getString("w_r", "")} · $time"
    }

    fun observeWorker(c: Context, changed: () -> Unit): () -> Unit {
        val settings = prefs(c)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "w_t" || key == "w_r" || key == null) changed()
        }
        settings.registerOnSharedPreferenceChangeListener(listener)
        return { settings.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /** Auth failures propagate to the caller; everything else is logged and skipped. */
    suspend fun run(c: Context, account: String, manual: Boolean, active: () -> Boolean) {
        val watches = AuthManager.backgroundRequest(c, account, "/v1/watches").optJSONArray("watches") ?: return
        val now = System.currentTimeMillis()
        val p = prefs(c)
        val candidates = ArrayList<JSONObject>()
        for (i in 0 until watches.length()) {
            val w = watches.optJSONObject(i) ?: continue
            val id = w.optString("id")
            if (id.isEmpty()) continue
            val forbidden = w.optString("status") == "source_forbidden" || w.optString("last_error") == "source_forbidden"
            if (forbidden) p.edit().putLong("f_$id", now).apply()
            // Stay on the device reader for a week even if the server briefly shows "ok" after our own observation.
            val seen = p.getLong("f_$id", 0L)
            if (!forbidden && !(seen > 0L && now - seen < STICKY_MS)) continue
            if (!manual && now - p.getLong("t_$id", 0L) < MIN_GAP_MS) continue
            candidates.add(w)
        }
        candidates.sortBy { p.getLong("t_${it.optString("id")}", 0L) }
        for (w in candidates.take(MAX_PER_RUN)) {
            if (!active()) return
            checkOne(c, account, w, active)
        }
    }

    private suspend fun checkOne(c: Context, account: String, w: JSONObject, active: () -> Boolean) {
        val id = w.optString("id")
        val url = w.optString("url")
        val selector = w.optString("selector")
        if (!url.startsWith("https://") || !selectorRe.matches(selector)) { record(c, id, "invalid_rule"); return }
        val page = try { readPage(c, url, selector) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.w(TAG, "webview failed", e); record(c, id, "webview_error"); return }
        catch (e: LinkageError) { Log.w(TAG, "webview unavailable", e); record(c, id, "webview_error"); return }
        val links = page.links
        if (page.state != "ok" || links == null || links.length() == 0) {
            Log.i(TAG, "result=${page.state}")
            record(c, id, page.state)
            return
        }
        if (!active()) return
        try {
            AuthManager.backgroundRequest(c, account, "/v1/observe", JSONObject().put("id", id).put("links", links))
            record(c, id, "ok")
            Log.i(TAG, "observed ${links.length()} links")
        } catch (e: SummitCloud.Failure) {
            if (e.code in authCodes) throw e
            Log.w(TAG, "observe rejected: ${e.code}")
            record(c, id, "server_" + e.code.take(40))
        }
    }

    private fun norm(host: String?) = (host ?: "").lowercase().removePrefix("www.")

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
                wv.webViewClient = object : WebViewClient() {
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
                    parse(wv.eval(script))?.let { last = it }
                    if (last.state == "ok") break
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
