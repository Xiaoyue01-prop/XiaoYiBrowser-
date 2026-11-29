package com.example.webedge

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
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
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** Local, user-initiated visual actions. No cloud OCR, AI points, or persistent content cache. */
internal class VisualIntelligenceController(
    private val activity: Activity,
    private val isCurrent: (VisualImageCapture.Target) -> Boolean,
    private val isPrivate: (VisualImageCapture.Target) -> Boolean
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var probeJob: Job? = null
    private var viewerJob: Job? = null
    private var dialog: AlertDialog? = null
    private var confirm: AlertDialog? = null
    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density + .5f).toInt()
    private fun alive() = !activity.isFinishing && !activity.isDestroyed
    private fun valid(target: VisualImageCapture.Target) = alive() && isCurrent(target)

    private fun hasPlayServices() = GoogleApiAvailability.getInstance()
        .isGooglePlayServicesAvailable(activity) == ConnectionResult.SUCCESS

    private suspend fun moduleReady(api: OptionalModuleApi): Boolean =
        ModuleInstall.getClient(activity).areModulesAvailable(api).awaitVisual().areModulesAvailable()

    // An accepted install request is not proof of completion. Check availability before process().
    // Do not request an install from passive probes or private tabs.
    private suspend fun ensureModule(api: OptionalModuleApi, label: String, privateTab: Boolean,
                                     status: TextView, active: () -> Boolean): Boolean {
        if (!active()) return false
        if (!hasPlayServices()) {
            status.text = "Cần Google Play Services tương thích để dùng $label."
            return false
        }
        return try {
            val ready = withTimeoutOrNull(60_000L) {
                if (moduleReady(api)) return@withTimeoutOrNull true
                if (!active() || privateTab) return@withTimeoutOrNull false
                status.text = "Đang tải $label lần đầu qua Google Play Services…"
                val client = ModuleInstall.getClient(activity)
                client.installModules(ModuleInstallRequest.newBuilder().addApi(api).build()).awaitVisual()
                while (active()) {
                    if (moduleReady(api)) return@withTimeoutOrNull true
                    delay(1000L)
                }
                false
            } == true
            if (!ready && active()) status.text = if (privateTab)
                "Thiếu $label. Hãy tải ở tab thường trước."
            else "Bộ $label chưa sẵn sàng. Kiểm tra mạng rồi thử lại."
            ready && active()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            if (active()) status.text = "Không thể chuẩn bị $label. Kiểm tra Google Play Services và mạng."
            false
        }
    }

    fun cancelProbe() { probeJob?.cancel(); probeJob = null }
    fun close() {
        cancelProbe(); viewerJob?.cancel(); viewerJob = null
        confirm?.dismiss(); confirm = null
        dialog?.dismiss(); dialog = null
    }
    fun destroy() { close(); scope.cancel() }

    fun probeQr(target: VisualImageCapture.Target, result: (List<String>) -> Unit) {
        cancelProbe()
        probeJob = scope.launch {
            try {
                // Do not compete with the initial menu morph; cancel when the menu closes.
                delay(200L)
                if (!valid(target) || !hasPlayServices()) return@launch
                val scanner = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
                val codes = try {
                    if (withTimeoutOrNull(2000L) { moduleReady(scanner) } != true) return@launch
                    val image = VisualImageCapture.read(target) { valid(target) } ?: return@launch
                    if (!valid(target)) return@launch
                    scanner.process(InputImage.fromBitmap(image.bitmap, 0)).awaitVisual()
                } finally { scanner.close() }
                val values = codes.mapNotNull { it.rawValue?.take(4096)?.takeIf(String::isNotBlank) }.distinct().take(8)
                if (valid(target) && values.isNotEmpty()) result(values)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { /* Optional row stays hidden. */ }
        }
    }

    fun confirmLens(target: VisualImageCapture.Target, open: () -> Unit) {
        if (!valid(target) || isPrivate(target)) return
        close()
        val d = AlertDialog.Builder(activity).setTitle("Tìm bằng Google Lens")
            .setMessage("Địa chỉ hình ảnh sẽ được gửi đến Google để tìm kiếm. Không tiếp tục nếu ảnh hoặc địa chỉ chứa thông tin riêng tư.")
            .setNegativeButton("Hủy", null).setPositiveButton("Tìm kiếm") { _, _ ->
                if (valid(target) && !isPrivate(target)) open()
            }.create()
        showDialog(d, false)
    }

    fun showQr(target: VisualImageCapture.Target, values: List<String>) {
        if (!valid(target) || values.isEmpty()) return
        close()
        val body = TextView(activity).apply {
            text = values.joinToString("\n\n"); setTextIsSelectable(true); textSize = 16f
            setPadding(dp(20), dp(12), dp(20), dp(12)); autoLinkMask = 0
        }
        val scroll = ScrollView(activity).apply { addView(body) }
        val d = AlertDialog.Builder(activity).setTitle("Nội dung mã QR").setView(scroll)
            .setNegativeButton("Đóng", null).create()
        showDialog(d, isPrivate(target))
    }

    fun open(target: VisualImageCapture.Target, translate: Boolean) {
        if (!valid(target)) return
        close()
        val privateTab = isPrivate(target)
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val status = TextView(activity).apply { textSize = 13f; text = "Đang lấy hình ảnh…" }
        val script = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Latin (Việt, Anh…)", "中文 (Trung)", "日本語 (Nhật)", "한국어 (Hàn)"))
        }
        val action = Button(activity).apply { text = "Nhận diện lại"; isEnabled = false }
        val translateButton = Button(activity).apply { text = "Dịch sang tiếng Việt"; isEnabled = false }
        val qrButton = Button(activity).apply { text = "Quét QR"; isEnabled = false }
        val modelsButton = Button(activity).apply { text = "Quản lý model dịch"; visibility = if (privateTab) View.GONE else View.VISIBLE }
        val preview = ImagePreview(activity)
        val captureNotice = TextView(activity).apply {
            textSize = 12f; text = "Ảnh khác nguồn: chỉ xử lý vùng ảnh đang hiển thị."; visibility = View.GONE
        }
        val selectable = TextView(activity).apply {
            textSize = 16f; setTextIsSelectable(true); autoLinkMask = 0; setPadding(0, dp(12), 0, dp(12))
        }
        root.addView(status); root.addView(script); root.addView(action)
        root.addView(preview, LinearLayout.LayoutParams(-1, dp(260)))
        root.addView(captureNotice)
        root.addView(translateButton); root.addView(qrButton); root.addView(modelsButton); root.addView(selectable)
        val scroll = ScrollView(activity).apply { addView(root) }
        val d = AlertDialog.Builder(activity).setTitle(if (translate) "Dịch hình ảnh" else "Nhận diện văn bản")
            .setView(scroll).setNegativeButton("Đóng", null).create()
        showDialog(d, privateTab)
        var captured: VisualImageCapture.Captured? = null
        preview.contentDescription = "Ảnh và các vùng văn bản nhận diện"
        var blocks = emptyList<VisualBlock>()
        var translated = emptyList<VisualBlock>()
        fun active() = dialog === d && d.isShowing && valid(target)
        fun display(items: List<VisualBlock>) {
            preview.blocks = items; preview.invalidate()
            selectable.text = items.joinToString("\n\n") { it.text }
            preview.onSelect = { block -> selectable.text = block?.text ?: items.joinToString("\n\n") { it.text } }
        }
        fun busy(value: Boolean) {
            script.isEnabled = !value
            action.isEnabled = !value && captured != null
            translateButton.isEnabled = !value && blocks.isNotEmpty()
            qrButton.isEnabled = !value && captured != null
            modelsButton.isEnabled = !value
        }
        suspend fun translateBlocks(allowDownload: Boolean) {
            if (!active() || blocks.isEmpty()) return
            val identifier = LanguageIdentification.getClient()
            val tag = try {
                if (!ensureModule(identifier, "nhận diện ngôn ngữ", privateTab, status, ::active)) return
                identifier.identifyLanguage(blocks.joinToString("\n") { it.text }.take(4000)).awaitVisual()
            } finally { identifier.close() }
            val source = TranslateLanguage.fromLanguageTag(tag)
            if (source == null || tag == "und") { status.text = "Chưa xác định được ngôn ngữ. Chọn bộ chữ rồi thử lại."; return }
            if (source == TranslateLanguage.VIETNAMESE) { status.text = "Văn bản đã là tiếng Việt."; return }
            val manager = RemoteModelManager.getInstance()
            val languages = listOf(source, TranslateLanguage.VIETNAMESE).distinct().filter { it != TranslateLanguage.ENGLISH }
            val missing = languages.filter { !manager.isModelDownloaded(TranslateRemoteModel.Builder(it).build()).awaitVisual() }
            if (!active()) return
            if (missing.isNotEmpty() && !allowDownload) {
                if (privateTab) { status.text = "Thiếu model dịch. Hãy tải ở tab thường trước."; return }
                status.text = "Cần tải model dịch lần đầu qua Wi-Fi."
                confirm = AlertDialog.Builder(activity).setTitle("Tải model dịch?")
                    .setMessage("ML Kit cần tải model ngôn ngữ (có thể vài chục MB mỗi model). Văn bản không được gửi đi để dịch.")
                    .setNegativeButton("Hủy", null).setPositiveButton("Tải qua Wi-Fi") { _, _ ->
                        if (active()) {
                            viewerJob = scope.launch {
                                busy(true)
                                try { translateBlocks(true) }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { if (active()) status.text = "Không thể tải hoặc dịch. Hãy thử lại." }
                                finally { if (active()) busy(false) }
                            }
                        }
                    }.create().also { it.show() }
                return
            }
            if (privateTab && missing.isNotEmpty()) return
            val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(TranslateLanguage.VIETNAMESE).build())
            try {
                if (missing.isNotEmpty()) {
                    status.text = "Đang tải model qua Wi-Fi…"
                    translator.downloadModelIfNeeded(DownloadConditions.Builder().requireWifi().build()).awaitVisual()
                }
                if (!active()) return
                status.text = "Đang dịch trên thiết bị…"
                translated = blocks.map { block -> block.copy(text = translator.translate(block.text).awaitVisual()) }
                if (!active()) return
                preview.showTranslation = true; display(translated)
                status.text = "Bản dịch trên thiết bị · Bản dịch của Google Translate"
                translateButton.text = "Hiện văn bản gốc"
            } finally { translator.close() }
        }
        fun launchWork(work: suspend () -> Unit) {
            viewerJob?.cancel()
            viewerJob = scope.launch {
                busy(true)
                try { work() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { if (active()) status.text = "Không thể xử lý hình ảnh. Hãy thử lại." }
                finally { if (active()) busy(false) }
            }
        }
        suspend fun recognize(autoTranslate: Boolean) {
            val image = captured ?: return
            if (!hasPlayServices()) { status.text = "Thiết bị cần Google Play Services tương thích để nhận diện chữ."; return }
            status.text = "Đang nhận diện văn bản…"
            val recognizer = when (script.selectedItemPosition) {
                1 -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                2 -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                3 -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
                else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            }
            val result = try {
                if (!ensureModule(recognizer, "OCR ${script.selectedItem}", privateTab, status, ::active)) return
                status.text = "Đang nhận diện văn bản…"
                recognizer.process(InputImage.fromBitmap(image.bitmap, 0)).awaitVisual()
            } finally { recognizer.close() }
            if (!active()) return
            blocks = result.textBlocks.mapNotNull { block -> block.boundingBox?.let { VisualBlock(Rect(it), block.text.take(2000)) } }
                .filter { it.text.isNotBlank() }.take(60)
            translated = emptyList(); preview.showTranslation = false; display(blocks)
            translateButton.text = "Dịch sang tiếng Việt"
            status.text = if (blocks.isEmpty()) "Không tìm thấy chữ. Thử chọn bộ chữ khác." else "Chạm vùng chữ trên ảnh để chọn · ${blocks.size} vùng"
            if (image.visibleOnly) status.append(" · Chỉ phần ảnh đang thấy")
            if (autoTranslate && blocks.isNotEmpty()) translateBlocks(false)
        }
        qrButton.setOnClickListener {
            launchWork {
                val image = captured ?: return@launchWork
                if (!hasPlayServices()) { status.text = "Cần Google Play Services để quét QR."; return@launchWork }
                val scanner = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
                val values = try {
                    if (!ensureModule(scanner, "quét QR", privateTab, status, ::active)) return@launchWork
                    scanner.process(InputImage.fromBitmap(image.bitmap, 0)).awaitVisual()
                        .mapNotNull { it.rawValue?.take(4096)?.takeIf(String::isNotBlank) }.distinct().take(8)
                } finally { scanner.close() }
                if (active()) {
                    status.text = if (values.isEmpty()) "Không tìm thấy mã QR." else "Đã nhận diện mã QR."
                    if (values.isNotEmpty()) {
                        val textView = TextView(activity).apply {
                            text = values.joinToString("\n\n"); setTextIsSelectable(true); autoLinkMask = 0
                            setPadding(dp(20), dp(12), dp(20), dp(12))
                        }
                        confirm = AlertDialog.Builder(activity).setTitle("Nội dung mã QR")
                            .setView(ScrollView(activity).apply { addView(textView) }).setPositiveButton("Đóng", null)
                            .create().also { qrDialog ->
                                if (privateTab) qrDialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                                qrDialog.show()
                                if (privateTab) qrDialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                            }
                    }
                }
            }
        }
        modelsButton.setOnClickListener {
            launchWork {
                if (privateTab || !active()) return@launchWork
                val manager = RemoteModelManager.getInstance()
                val models = manager.getDownloadedModels(TranslateRemoteModel::class.java).awaitVisual()
                    .sortedBy { it.language }
                if (!active()) return@launchWork
                if (models.isEmpty()) { status.text = "Chưa có model dịch tải về."; return@launchWork }
                val names = models.map { Locale.forLanguageTag(it.language).getDisplayLanguage(Locale.forLanguageTag("vi")) }.toTypedArray()
                confirm = AlertDialog.Builder(activity).setTitle("Model dịch đã tải · Chọn để xóa")
                    .setItems(names) { _, index ->
                        if (active()) {
                            confirm = AlertDialog.Builder(activity).setTitle("Xóa model ${names[index]}?")
                                .setMessage("Có thể tải lại khi cần dịch. Không xóa nội dung trang web.")
                                .setNegativeButton("Hủy", null).setPositiveButton("Xóa") { _, _ ->
                                    if (active()) launchWork {
                                        manager.deleteDownloadedModel(models[index]).awaitVisual()
                                        if (active()) status.text = "Đã xóa model ${names[index]}."
                                    }
                                }.create().also { it.show() }
                        }
                    }.setNegativeButton("Đóng", null).create().also { it.show() }
            }
        }
        action.setOnClickListener { launchWork { recognize(translate) } }
        translateButton.setOnClickListener {
            if (translated.isNotEmpty()) {
                preview.showTranslation = !preview.showTranslation
                display(if (preview.showTranslation) translated else blocks)
                translateButton.text = if (preview.showTranslation) "Hiện văn bản gốc" else "Hiện bản dịch"
            } else launchWork { translateBlocks(false) }
        }
        launchWork {
            val image = VisualImageCapture.read(target) { active() }
            if (!active()) return@launchWork
            if (image == null) { status.text = "Không đọc được ảnh. Hãy mở ảnh trong tab riêng rồi thử lại."; return@launchWork }
            captured = image; preview.bitmap = image.bitmap; preview.invalidate()
            captureNotice.visibility = if (image.visibleOnly) View.VISIBLE else View.GONE
            recognize(translate)
        }
    }

    private fun showDialog(d: AlertDialog, privateTab: Boolean) {
        dialog = d
        d.setOnDismissListener {
            if (dialog === d) { dialog = null; viewerJob?.cancel(); viewerJob = null; confirm?.dismiss(); confirm = null }
        }
        if (privateTab) d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        d.show()
        if (privateTab) d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private data class VisualBlock(val rect: Rect, val text: String)
    private class ImagePreview(activity: Activity) : View(activity) {
        var bitmap: Bitmap? = null
        var blocks = emptyList<VisualBlock>()
        var showTranslation = false
        var onSelect: (VisualBlock?) -> Unit = {}
        private val imageRect = RectF()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        private var selected: VisualBlock? = null
        private fun scale(): Float = bitmap?.let { minOf(width.toFloat() / it.width, height.toFloat() / it.height) } ?: 1f
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val image = bitmap ?: return
            val s = scale(); if (s <= 0f) return
            imageRect.set((width - image.width * s) / 2, (height - image.height * s) / 2,
                (width + image.width * s) / 2, (height + image.height * s) / 2)
            paint.color = Color.WHITE; paint.style = Paint.Style.FILL
            canvas.drawBitmap(image, null, imageRect, paint)
            canvas.save(); canvas.translate(imageRect.left, imageRect.top); canvas.scale(s, s)
            for (block in blocks) {
                val r = RectF(block.rect)
                if (r.width() < 2 || r.height() < 2) continue
                if (showTranslation) {
                    paint.color = Color.argb(235, 255, 255, 255); paint.style = Paint.Style.FILL
                    canvas.drawRect(r, paint)
                    val maxWidth = r.width().toInt().coerceAtLeast(1)
                    textPaint.textSize = (r.height() / 2).coerceIn(8f, 36f)
                    var layout = StaticLayout.Builder.obtain(block.text, 0, block.text.length, textPaint, maxWidth)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
                    while (layout.height > r.height() && textPaint.textSize > 8f) {
                        textPaint.textSize = (textPaint.textSize * .8f).coerceAtLeast(8f)
                        layout = StaticLayout.Builder.obtain(block.text, 0, block.text.length, textPaint, maxWidth).setIncludePad(false).build()
                    }
                    canvas.save(); canvas.clipRect(r); canvas.translate(r.left, r.top); layout.draw(canvas); canvas.restore()
                } else {
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f / s
                    paint.color = if (selected == block) Color.CYAN else Color.argb(190, 71, 163, 255)
                    canvas.drawRect(r, paint); paint.style = Paint.Style.FILL
                }
            }
            canvas.restore()
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN) return true
            if (event.action == MotionEvent.ACTION_UP) {
                val s = scale(); if (s <= 0f) return false
                val x = ((event.x - imageRect.left) / s).toInt(); val y = ((event.y - imageRect.top) / s).toInt()
                selected = blocks.firstOrNull { it.rect.contains(x, y) }; onSelect(selected); invalidate(); performClick(); return true
            }
            return true
        }
        override fun performClick(): Boolean { super.performClick(); return true }
    }
}

private suspend fun <T> Task<T>.awaitVisual(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        if (cont.isActive) {
            if (task.isCanceled) cont.cancel()
            else if (task.isSuccessful) cont.resumeWith(Result.success(task.result))
            else cont.resumeWith(Result.failure(task.exception ?: IllegalStateException("ML Kit task failed")))
        }
    }
}
