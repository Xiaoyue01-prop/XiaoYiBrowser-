package com.example.webedge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.OptionalModuleApi
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONTokener
import kotlin.math.roundToInt

/** Explicit, foreground live viewport translation. No persistent cache or DOM modifications. */
internal class ScreenTranslateController(
    private val activity: ComponentActivity,
    private val root: FrameLayout,
    private val webProvider: () -> WebView,
    private val captureBounds: () -> Rect,
    private val allowed: () -> Boolean,
    private val dialogs: () -> GlassDialogController,
    private val toast: (String) -> Unit
) {
    companion object {
        val scripts = listOf("Tự động (theo ngôn ngữ trang)", "Latin (Anh, Pháp…)", "Tiếng Trung", "Tiếng Nhật", "Tiếng Hàn")
        private const val MAX_SIDE = 2048
        private const val MAX_BLOCKS = 80
    }
    private data class Snapshot(val web: WebView, val url: String?, val rect: Rect, val x: Int, val y: Int, val scale: Float)
    private data class Block(val rect: Rect, val text: String)
    private data class Patch(val rect: Rect, val color: Int, val layout: StaticLayout)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var generation = 0L
    private var live: LiveViewportState<Snapshot>? = null
    private var processingRevision = -1L
    private val ocrMutex = Mutex()
    private fun now() = SystemClock.uptimeMillis()
    private class ViewportChanged : CancellationException("Viewport changed")
    private var job: Job? = null
    private var translationOverlay: TranslationView? = null
    private var controls: LinearLayout? = null
    private var observer: ViewTreeObserver? = null
    private var listener: ViewTreeObserver.OnPreDrawListener? = null
    val isActive: Boolean get() = job != null || controls != null
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density).roundToInt()
    private fun secure() = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
    private fun canUse() = !activity.isFinishing && !activity.isDestroyed && activity.hasWindowFocus() &&
        BrowserLockPolicy.allowBrowserWindow(activity) && !secure() && allowed()

    @Suppress("DEPRECATION")
    private fun current(web: WebView): Snapshot? {
        if (!canUse() || webProvider() !== web || !web.isShown || !web.isAttachedToWindow || web.alpha < .95f) return null
        val visible = Rect()
        if (!web.getGlobalVisibleRect(visible)) return null
        val rootLocation = IntArray(2); web.rootView.getLocationInWindow(rootLocation)
        visible.offset(rootLocation[0], rootLocation[1])
        val loc = IntArray(2); web.getLocationInWindow(loc)
        if (!visible.intersect(loc[0], loc[1], loc[0] + web.width, loc[1] + web.height) ||
            !visible.intersect(captureBounds()) || visible.width() < 32 || visible.height() < 32) return null
        return Snapshot(web, web.url, visible, web.scrollX, web.scrollY, web.scale)
    }
    private fun valid(token: Long, frame: Snapshot) = token == generation && live?.valid(processingRevision) == true && current(frame.web) == frame
    private fun requireCurrent(token: Long, frame: Snapshot) {
        if (token == generation) live?.let { observe(it, frame.web, frame.url) }
        if (!valid(token, frame)) throw ViewportChanged()
    }
    fun stop(): Boolean {
        val wasActive = isActive
        generation++
        live = null
        job?.cancel(); job = null
        listener?.let { if (observer?.isAlive == true) observer?.removeOnPreDrawListener(it) }
        listener = null; observer = null
        translationOverlay?.let(root::removeView); translationOverlay = null
        controls?.let(root::removeView); controls = null
        return wasActive
    }
    fun destroy() { stop(); scope.cancel() }
    private fun clearOverlay() {
        translationOverlay?.let(root::removeView); translationOverlay = null
    }
    private fun motionChanged(state: LiveViewportState<Snapshot>) {
        clearOverlay()
        controls?.visibility = View.VISIBLE
        status(if (state.paused) "Đang xem bản gốc" else "Đợi dừng cuộn…")
    }
    fun onTouch(event: MotionEvent) {
        val state = live ?: return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val bounds = Rect()
                val bar = controls
                if (bar != null && bar.visibility == View.VISIBLE && bar.getGlobalVisibleRect(bounds)) {
                    val screen = IntArray(2); bar.rootView.getLocationOnScreen(screen)
                    bounds.offset(screen[0], screen[1])
                    if (bounds.contains(event.rawX.toInt(), event.rawY.toInt())) return
                }
                state.touch(true, now()); motionChanged(state)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (state.touching) {
                state.touch(false, now()); motionChanged(state)
            }
        }
        // Never consume events: WebView gestures and links continue normally.
    }
    private fun observe(state: LiveViewportState<Snapshot>, web: WebView, url: String?) {
        if (webProvider() !== web || web.url != url || !canUse()) { stop(); return }
        if (state.observe(current(web), now())) motionChanged(state)
    }
    private fun watch(state: LiveViewportState<Snapshot>, web: WebView, url: String?) {
        val check = ViewTreeObserver.OnPreDrawListener {
            if (live === state) observe(state, web, url)
            true
        }
        observer = root.viewTreeObserver; listener = check
        observer?.addOnPreDrawListener(check)
    }
    fun start(web: WebView, script: Int, approvedModels: Set<String> = emptySet()) {
        stop()
        val url = web.url
        val token = generation
        val state = LiveViewportState<Snapshot>()
        val cache = LinkedHashMap<String, String>()
        live = state
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                // Wait for the explicit chooser/menu exit before taking a clean frame.
                delay(550)
                val initial = withTimeoutOrNull(1800L) {
                    var candidate: Snapshot? = null
                    while (candidate == null && token == generation && webProvider() === web && web.url == url) {
                        candidate = current(web)
                        if (candidate == null) delay(32)
                    }
                    candidate
                } ?: throw IllegalStateException("Không thể chụp trang hiện tại.")
                state.observe(initial, now())
                showControls(initial, "Đợi dừng cuộn…")
                watch(state, web, url)
                while (currentCoroutineContext().isActive && token == generation) {
                    observe(state, web, url)
                    if (token != generation) break
                    val frame = state.frame
                    if (frame != null && state.ready(now())) {
                        processingRevision = state.attempt()
                        positionControls(frame)
                        try {
                            translateFrame(web, url, script, approvedModels, token, frame, cache)
                        } catch (_: ViewportChanged) {
                            // Discard obsolete coordinates; the next settled frame will run.
                        } catch (_: TimeoutCancellationException) {
                            if (valid(token, frame)) status("Quá thời gian · Cuộn để thử lại")
                        } catch (e: CancellationException) { throw e }
                        catch (e: IllegalStateException) {
                            if (valid(token, frame)) status(e.message ?: "Không thể dịch màn hình")
                        } catch (_: Exception) {
                            if (valid(token, frame)) status("Lỗi ML Kit · Cuộn để thử lại")
                        } finally {
                            if (token == generation) controls?.visibility = View.VISIBLE
                        }
                    }
                    delay(100)
                }
            } catch (_: CancellationException) {
                // Explicit exit, navigation, or lifecycle cancellation.
            } catch (e: IllegalStateException) {
                if (token == generation) toast(e.message ?: "Không thể dịch màn hình")
            } catch (_: LinkageError) {
                if (token == generation) toast("Thư viện ML Kit không tương thích.")
            } catch (_: Exception) {
                if (token == generation) toast("Không thể dịch màn hình.")
            } finally {
                cache.clear()
                if (token == generation) stop()
            }
        }
        job?.start()
    }
    private suspend fun translateFrame(web: WebView, url: String?, script: Int, approvedModels: Set<String>,
        token: Long, frame: Snapshot, cache: LinkedHashMap<String, String>) {
        var bitmap: Bitmap? = null
        try {
            val pageHint = if (script == 0) readLanguage(web) else ""
            requireCurrent(token, frame)
            controls?.visibility = View.INVISIBLE
            awaitFrame(web)
            requireCurrent(token, frame)
            val image = capture(frame.rect) { bitmap = it }
            requireCurrent(token, frame)
            val first = image.getPixel(0, 0)
            if (!(0..12).any { y -> (0..12).any { x -> image.getPixel(x * (image.width - 1) / 12, y * (image.height - 1) / 12) != first } })
                throw IllegalStateException("Không nhận được nội dung màn hình. Hãy thử lại.")
            controls?.visibility = View.VISIBLE
            status("Đang nhận diện…")
            if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(activity) != ConnectionResult.SUCCESS)
                throw IllegalStateException("Cần Google Play Services tương thích.")
            val preferred = if (script != 0) script else when {
                pageHint.startsWith("zh", true) -> 2
                pageHint.startsWith("ja", true) -> 3
                pageHint.startsWith("ko", true) -> 4
                else -> 1
            }
            val blocks = ocrMutex.withLock {
                requireCurrent(token, frame)
                recognize(image, preferred, token, frame)
            }
            requireCurrent(token, frame)
            if (blocks.isEmpty()) { status("Không tìm thấy chữ · Cuộn để dịch tiếp"); return }
            val source = when (script) {
                2 -> TranslateLanguage.CHINESE
                3 -> TranslateLanguage.JAPANESE
                4 -> TranslateLanguage.KOREAN
                else -> identify(blocks, token, frame)
            } ?: throw IllegalStateException("Không xác định được ngôn ngữ. Thử chọn bộ chữ khác.")
            if (source == TranslateLanguage.VIETNAMESE) { status("Đã là tiếng Việt"); return }
            requireCurrent(token, frame)
            val missing = listOf(source, TranslateLanguage.VIETNAMESE).distinct().filter { it != TranslateLanguage.ENGLISH }
                .filter { !RemoteModelManager.getInstance().isModelDownloaded(TranslateRemoteModel.Builder(it).build()).awaitScreen() }
            requireCurrent(token, frame)
            if (missing.any { it !in approvedModels }) {
                stop()
                val consentGeneration = generation
                dialogs().show("Tải model dịch?", "LinguaSense cần tải model ${missing.joinToString(", ")} qua Wi-Fi (có thể vài chục MB mỗi model). Nội dung chỉ được dịch trên thiết bị.", "Tải qua Wi-Fi", "Hủy") { ok, _ ->
                    if (ok && consentGeneration == generation && !activity.isDestroyed && BrowserLockPolicy.allowBrowserWindow(activity) && !secure() && webProvider() === web && web.url == url)
                        start(web, script, approvedModels = approvedModels + missing)
                }
                return
            }
            val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(source)
                .setTargetLanguage(TranslateLanguage.VIETNAMESE).build())
            val translated = try {
                if (missing.isNotEmpty()) {
                    status("Đang tải model qua Wi-Fi…")
                    withTimeout(120_000L) { translator.downloadModelIfNeeded(DownloadConditions.Builder().requireWifi().build()).awaitScreen() }
                }
                requireCurrent(token, frame)
                status("Đang dịch…")
                withTimeout(60_000L) {
                    blocks.mapNotNull { block ->
                        requireCurrent(token, frame)
                        val key = source + "\u0000" + block.text
                        val text = cache[key] ?: translator.translate(block.text).awaitScreen().also {
                            if (cache.size >= 512) cache.remove(cache.keys.first())
                            cache[key] = it
                        }
                        if (text.isBlank() || text.trim() == block.text.trim()) null else block.copy(text = text)
                    }
                }
            } finally { runCatching { translator.close() } }
            requireCurrent(token, frame)
            val patches = withContext(Dispatchers.Default) {
                translated.mapNotNull { block ->
                    ensureActive()
                    patch(image, block)
                }
            }
            requireCurrent(token, frame)
            if (patches.isEmpty()) throw IllegalStateException("Không có bản dịch vừa vùng chữ. Hãy thử phóng to trang.")
            showOverlay(frame, image.width, image.height, patches)
            status("Live Translate · ${patches.size} vùng")
        } finally { bitmap?.recycle() }
    }
    private suspend fun readLanguage(web: WebView): String = withTimeoutOrNull(800L) {
        suspendCancellableCoroutine<String> { cont ->
            try {
                web.evaluateJavascript("(document.documentElement.lang || '').slice(0,32)") { raw ->
                    val lang = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                    if (cont.isActive) cont.resumeWith(Result.success(lang))
                }
            } catch (_: Exception) { if (cont.isActive) cont.resumeWith(Result.success("")) }
        }
    }.orEmpty()
    private suspend fun awaitFrame(web: WebView) = withTimeout(1500L) {
        suspendCancellableCoroutine<Unit> { cont ->
            web.postVisualStateCallback(0L, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    web.postOnAnimation { web.postOnAnimation { if (cont.isActive) cont.resumeWith(Result.success(Unit)) } }
                }
            })
        }
    }
    private suspend fun capture(rect: Rect, own: (Bitmap) -> Unit): Bitmap = withTimeout(2500L) {
        suspendCancellableCoroutine<Bitmap> { cont ->
            val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(rect.width(), rect.height()))
            val bmp = Bitmap.createBitmap((rect.width() * scale).roundToInt(), (rect.height() * scale).roundToInt(), Bitmap.Config.ARGB_8888)
            try {
                if (secure()) throw IllegalStateException("Màn hình đang được bảo vệ.")
                PixelCopy.request(activity.window, Rect(rect), bmp, { result ->
                    if (result == PixelCopy.SUCCESS && cont.isActive) {
                        // The caller owns the bitmap before resuming, including a timeout race.
                        own(bmp)
                        cont.resumeWith(Result.success(bmp))
                    } else {
                        bmp.recycle()
                        if (cont.isActive) cont.resumeWith(Result.failure(IllegalStateException("Không thể chụp màn hình.")))
                    }
                }, Handler(Looper.getMainLooper()))
            } catch (e: Exception) {
                bmp.recycle()
                if (cont.isActive) cont.resumeWith(Result.failure(e))
            }
        }
    }
    private suspend fun module(api: OptionalModuleApi, name: String, token: Long, frame: Snapshot) {
        val client = ModuleInstall.getClient(activity)
        withTimeout(60_000L) {
            if (client.areModulesAvailable(api).awaitScreen().areModulesAvailable()) return@withTimeout
            requireCurrent(token, frame)
            status("Đang chuẩn bị $name…")
            client.installModules(ModuleInstallRequest.newBuilder().addApi(api).build()).awaitScreen()
            while (!client.areModulesAvailable(api).awaitScreen().areModulesAvailable()) {
                requireCurrent(token, frame); delay(1000)
            }
        }
    }
    private suspend fun recognize(image: Bitmap, script: Int, token: Long, frame: Snapshot): List<Block> {
        val recognizer: TextRecognizer = when (script) {
            2 -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            3 -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            4 -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }
        try {
            module(recognizer, "OCR", token, frame)
            requireCurrent(token, frame)
            status("Đang nhận diện…")
            // ML Kit may still read the bitmap after cancellation. Keep it alive until the Task finishes.
            val result = withContext(NonCancellable) { recognizer.process(InputImage.fromBitmap(image, 0)).awaitScreen() }
            requireCurrent(token, frame)
            return result.textBlocks.mapNotNull { b ->
                val rect = b.boundingBox?.let { Rect(it) } ?: return@mapNotNull null
                if (!rect.intersect(0, 0, image.width, image.height) || b.text.isBlank()) null
                else Block(rect, b.text.take(2000))
            }.take(MAX_BLOCKS)
        } finally { runCatching { recognizer.close() } }
    }
    private suspend fun identify(blocks: List<Block>, token: Long, frame: Snapshot): String? {
        val id = LanguageIdentification.getClient()
        try {
            module(id, "nhận diện ngôn ngữ", token, frame)
            requireCurrent(token, frame)
            val tag = withTimeout(10_000L) { id.identifyLanguage(blocks.joinToString("\n") { it.text }.take(4000)).awaitScreen() }
            return if (tag == "und") null else TranslateLanguage.fromLanguageTag(tag)
        } finally { runCatching { id.close() } }
    }
    private fun patch(image: Bitmap, block: Block): Patch? {
        val r = Rect(block.rect)
        if (r.width() < 12 || r.height() < 10) return null
        // Sample just outside the recognized block; prefer a representative flat background.
        val samples = ArrayList<Int>(20)
        for (i in 0..4) {
            val x = r.left + (r.width() - 1) * i / 4; val y = r.top + (r.height() - 1) * i / 4
            samples.add(image.getPixel(x, (r.top - 2).coerceAtLeast(0)))
            samples.add(image.getPixel(x, (r.bottom + 1).coerceAtMost(image.height - 1)))
            samples.add(image.getPixel((r.left - 2).coerceAtLeast(0), y))
            samples.add(image.getPixel((r.right + 1).coerceAtMost(image.width - 1), y))
        }
        fun lum(c: Int) = .2126 * Color.red(c) + .7152 * Color.green(c) + .0722 * Color.blue(c)
        val bg = samples.sortedBy { lum(it) }[samples.size / 2]
        val fg = if (lum(bg) > 140) Color.BLACK else Color.WHITE
        val inset = 2
        val width = r.width() - inset * 2
        val height = r.height() - inset * 2
        if (width < 8 || height < 8) return null
        var size = minOf(64f, height.toFloat())
        while (size >= 8f) {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = fg; textSize = size }
            val layout = StaticLayout.Builder.obtain(block.text, 0, block.text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
            if (layout.height <= height) return Patch(r, bg, layout)
            size *= .88f
        }
        return null // Keep original readable when translation cannot fit.
    }
    private fun showOverlay(frame: Snapshot, w: Int, h: Int, patches: List<Patch>) {
        val view = TranslationView(activity, w, h, patches)
        translationOverlay = view
        val loc = IntArray(2); root.getLocationInWindow(loc)
        val lp = FrameLayout.LayoutParams(frame.rect.width(), frame.rect.height(), Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = frame.rect.left - loc[0]; topMargin = frame.rect.top - loc[1]
        }
        val index = controls?.let { root.indexOfChild(it) } ?: root.childCount
        root.addView(view, index.coerceAtLeast(0), lp)
        controls?.bringToFront()
    }
    private fun status(value: String) {
        val label = controls?.getChildAt(0) as? TextView ?: return
        if (label.text.toString() != value) label.text = value
    }
    private fun showControls(frame: Snapshot, value: String) {
        val bg = if (GlassSystem.isDarkPage()) Color.rgb(34, 34, 38) else Color.rgb(248, 248, 250)
        val fg = if (GlassSystem.isDarkPage()) Color.WHITE else Color.BLACK
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = roundedDrawable(dp(22).toFloat(), bg)
            setPadding(dp(10), 0, dp(4), 0); elevation = dp(5).toFloat()
            isClickable = true; isSaveEnabled = false
        }
        fun text(label: String) = TextView(activity).apply {
            text = label; textSize = 12f; setTextColor(fg); gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), 0); isSaveEnabled = false
        }
        row.addView(text(value).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, dp(44), 1f))
        val toggle = text("Gốc").apply {
            contentDescription = "Hiện văn bản gốc hoặc bản dịch"
            setOnClickListener {
                val state = this@ScreenTranslateController.live ?: return@setOnClickListener
                state.pause(!state.paused, now())
                motionChanged(state)
                text = if (state.paused) "Dịch" else "Gốc"
            }
        }
        row.addView(toggle, LinearLayout.LayoutParams(dp(56), dp(44)))
        row.addView(text("✕").apply { contentDescription = "Đóng dịch màn hình"; setOnClickListener { stop() } }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val loc = IntArray(2); root.getLocationInWindow(loc)
        root.addView(row, FrameLayout.LayoutParams(minOf(dp(330), frame.rect.width() - dp(16)).coerceAtLeast(1), dp(44), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = frame.rect.top - loc[1] + dp(8)
        })
        controls = row
        LiquidMotionEngine.enter(row, 18f, 22, LiquidMotionEngine.Preset.CAPSULE)
    }
    private fun positionControls(frame: Snapshot) {
        val row = controls ?: return
        val loc = IntArray(2); root.getLocationInWindow(loc)
        val lp = row.layoutParams as FrameLayout.LayoutParams
        val w = minOf(dp(330), frame.rect.width() - dp(16)).coerceAtLeast(1)
        val top = frame.rect.top - loc[1] + dp(8)
        if (lp.width != w || lp.topMargin != top) {
            lp.width = w; lp.topMargin = top; row.layoutParams = lp
        }
    }
    private class TranslationView(activity: ComponentActivity, private val sourceW: Int, private val sourceH: Int, private val patches: List<Patch>) : View(activity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        init { isClickable = false; isFocusable = false; isSaveEnabled = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(canvas: Canvas) {
            canvas.save()
            canvas.scale(width.toFloat() / sourceW, height.toFloat() / sourceH)
            for (patch in patches) {
                canvas.save(); canvas.clipRect(patch.rect)
                paint.color = patch.color; canvas.drawRect(patch.rect, paint)
                canvas.translate(patch.rect.left + 2f, patch.rect.top + 2f)
                patch.layout.draw(canvas); canvas.restore()
            }
            canvas.restore()
        }
    }
}

private suspend fun <T> Task<T>.awaitScreen(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        if (cont.isActive) {
            if (task.isSuccessful) cont.resumeWith(Result.success(task.result))
            else cont.resumeWith(Result.failure(task.exception ?: IllegalStateException("ML Kit task failed")))
        }
    }
}
