package com.example.webedge

import android.webkit.WebView
import androidx.activity.ComponentActivity
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Explicit per-document local translation. No JavascriptInterface or cloud service. */
internal class PageTranslateController(
    private val activity: ComponentActivity,
    private val webProvider: () -> WebView,
    private val allowed: () -> Boolean,
    private val dialogs: () -> GlassDialogController,
    private val toast: (String) -> Unit
) {
    private data class Session(val web: WebView, val url: String, val key: String)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Session? = null
    private var job: Job? = null
    private var generation = 0L
    private val script by lazy { activity.assets.open("page_translate.js").bufferedReader().use { it.readText() }.trim() }
    val isActive: Boolean get() = session?.let { it.web === webProvider() && it.url == it.web.url } == true
    private fun canUse(web: WebView, url: String) = !activity.isDestroyed && !activity.isFinishing &&
        BrowserLockPolicy.allowBrowserWindow(activity) && allowed() && webProvider() === web && web.url == url && web.isAttachedToWindow &&
        (url.startsWith("https://") || url.startsWith("http://"))
    private fun check(s: Session) {
        if (session !== s || !canUse(s.web, s.url)) throw CancellationException("Document changed")
    }
    private fun call(s: Session, method: String, args: String = "") =
        "(function(){const p=window[${JSONObject.quote(s.key)}];return p?p.$method($args):null;})()"
    fun stop(): Boolean {
        generation++
        val old = session
        session = null
        job?.cancel(); job = null
        old?.let { runCatching { it.web.evaluateJavascript(call(it, "restore"), null) } }
        return old != null
    }
    fun destroy() { stop(); scope.cancel() }
    fun start(web: WebView, allowDownload: Boolean = false) {
        stop()
        val url = web.url ?: return
        if (!canUse(web,url)) return
        val s = Session(web,url,"__summit_pt_" + UUID.randomUUID().toString().replace("-", ""))
        session = s
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                delay(350)
                check(s)
                val sample = evaluate(s, "($script)(${JSONObject.quote(s.key)})")
                    ?: throw IllegalStateException("Không đọc được văn bản của trang.")
                val hint = TranslateLanguage.fromLanguageTag(sample.optString("lang").take(32))
                val text = sample.optString("sample").take(3500)
                val source = hint ?: if (text.isNotBlank()) {
                    val identifier = LanguageIdentification.getClient()
                    try {
                        val tag = withTimeout(10_000L) { identifier.identifyLanguage(text).awaitPage() }
                        TranslateLanguage.fromLanguageTag(tag)
                    } finally { identifier.close() }
                } else null
                check(s)
                if (source == null) throw IllegalStateException("Không nhận diện được ngôn ngữ trang.")
                if (source == TranslateLanguage.VIETNAMESE) throw IllegalStateException("Trang đã là tiếng Việt.")
                val target = TranslateLanguage.VIETNAMESE
                val missing = listOf(source,target).distinct().filter { it != TranslateLanguage.ENGLISH }.filter {
                    !withTimeout(10_000L) { RemoteModelManager.getInstance().isModelDownloaded(TranslateRemoteModel.Builder(it).build()).awaitPage() }
                }
                check(s)
                if (missing.isNotEmpty() && !allowDownload) {
                    stop()
                    val token = generation
                    dialogs().show("Tải model dịch?", "LinguaSense cần tải model ngôn ngữ qua Wi-Fi. Văn bản trang chỉ được xử lý trên thiết bị.", "Tải qua Wi-Fi", "Hủy") { ok, _ ->
                        if (ok && token == generation && canUse(web,url)) start(web,true)
                    }
                    return@launch
                }
                val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build())
                try {
                    if (missing.isNotEmpty()) {
                        toast("Đang tải model LinguaSense…")
                        withTimeout(120_000L) { translator.downloadModelIfNeeded(DownloadConditions.Builder().requireWifi().build()).awaitPage() }
                    }
                    check(s)
                    toast("Đang dịch trang sang tiếng Việt…")
                    val cache = object : LinkedHashMap<String,String>(128,.75f,true) {
                        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,String>?): Boolean = size > 512
                    }
                    var announced = false
                    var idle = 0
                    while (true) {
                        check(s)
                        if (!activity.hasWindowFocus() || !web.isShown) { delay(800); continue }
                        val batch = evaluate(s,call(s,"collect")) ?: throw CancellationException("Document changed")
                        if (batch.optBoolean("limited")) {
                            toast("Đã đạt giới hạn dịch của trang. Có thể xem lại bản gốc trong menu trang → Dịch.")
                            break
                        }
                        val rows = batch.optJSONArray("rows") ?: JSONArray()
                        val out = JSONArray()
                        var chars = 0
                        for (i in 0 until minOf(rows.length(),18)) {
                            check(s)
                            val row = rows.optJSONObject(i) ?: continue
                            val value = row.optString("text")
                            if (value.isBlank() || value.length > 4500 || chars + value.length > 9000) continue
                            chars += value.length
                            val translated = cache[value] ?: withTimeout(25_000L) { translator.translate(value).awaitPage() }.also { cache[value] = it }
                            out.put(JSONObject().put("id",row.optInt("id")).put("text",translated.take(18000)))
                        }
                        check(s)
                        if (out.length() > 0) {
                            val applied = evaluateRaw(s,call(s,"apply",out.toString())).toIntOrNull() ?: 0
                            if (applied > 0 && !announced) { announced = true; toast("Đã bật dịch trang · Menu trang → Dịch để xem bản gốc") }
                            idle = 0
                        } else idle = minOf(idle + 1, 5)
                        delay(if (idle > 2) 850L else 200L)
                    }
                } finally { translator.close() }
            } catch (e: TimeoutCancellationException) {
                if (session === s) { stop(); toast("Dịch trang quá thời gian. Hãy thử lại.") }
            } catch (_: CancellationException) {
                if (session === s) stop()
            } catch (e: Exception) {
                if (session === s) { stop(); toast(if (e is IllegalStateException) e.message ?: "Không thể dịch trang." else "Không thể dịch trang. Kiểm tra model LinguaSense.") }
            }
        }
        job?.start()
    }
    private suspend fun evaluate(s: Session, js: String): JSONObject? {
        val value = evaluateRaw(s,js)
        return if (value == "null" || value.length > 150_000) null else JSONObject(value)
    }
    private suspend fun evaluateRaw(s: Session, js: String): String = withTimeout(5000L) {
        check(s)
        val result = suspendCancellableCoroutine<String> { cont ->
            s.web.evaluateJavascript(js) { value -> if (cont.isActive) cont.resumeWith(Result.success(value ?: "null")) }
        }
        check(s)
        result
    }
}

private suspend fun <T> Task<T>.awaitPage(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        if (cont.isActive) {
            if (task.isSuccessful) cont.resumeWith(Result.success(task.result))
            else cont.resumeWith(Result.failure(task.exception ?: IllegalStateException("ML Kit task failed")))
        }
    }
}
