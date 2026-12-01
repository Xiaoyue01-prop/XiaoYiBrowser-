package com.example.webedge

import android.app.Activity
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
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ProgressBar
import android.util.Log
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.google.mlkit.vision.text.TextRecognizer
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.OptionalModuleApi
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKitException
import com.google.android.gms.common.api.ApiException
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
    private val isPrivate: (VisualImageCapture.Target) -> Boolean,
    private val dialogs: () -> GlassDialogController
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var probeJob: Job? = null
    private var viewerJob: Job? = null
    private var sheet: BrowserBottomSheet? = null
    private var captureJob: Job? = null
    private var generation = 0
    private val density get() = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density + .5f).toInt()
    private fun alive() = !activity.isFinishing && !activity.isDestroyed
    private fun valid(target: VisualImageCapture.Target) = alive() && BrowserLockPolicy.allowBrowserWindow(activity) && isCurrent(target)
    private fun newSheet(privateTab: Boolean) = BrowserBottomSheet(activity, density,
        { GlassSystem.isDarkPage() }, GlassSystem.pagePrimaryText(), Color.rgb(0, 122, 255),
        overlayHeader = false, secureContent = privateTab)
    private fun label(value: String, size: Float = 14f, secondary: Boolean = false) = TextView(activity).apply {
        text = value; textSize = size; GlassSystem.setGlassTextPalette(this, secondary)
    }
    private fun button(value: String) = Button(activity).apply {
        text = value; isAllCaps = false; textSize = 14f; minHeight = dp(44); minimumHeight = dp(44)
        setPadding(dp(12), 0, dp(12), 0); backgroundTintList = null
        background = roundedDrawable(dp(22).toFloat(), GlassSystem.pageSheetButtonColor())
        GlassSystem.setGlassTextPalette(this)
        AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
    }
    private fun column() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(16))
    }
    private fun LinearLayout.addControl(view: View, height: Int = -2) {
        addView(view, LinearLayout.LayoutParams(-1, if (height < 0) height else dp(height)).apply { bottomMargin = dp(8) })
    }
    private fun showSheet(owner: BrowserBottomSheet, title: String, body: View, onDismiss: () -> Unit = {}) {
        sheet = owner
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(ScrollView(activity).apply { isFillViewport = true; addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        fun recolor(view: View, color: Int?) {
            when (view) {
                is Button -> view.background = roundedDrawable(dp(22).toFloat(), GlassSystem.pageSheetButtonColor(color))
                is ImagePreview -> view.background = roundedDrawable(dp(16).toFloat(), GlassSystem.pageCardColor(color))
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) recolor(view.getChildAt(i), color)
        }
        owner.show(title, page, onDismiss = {
            if (sheet === owner) { sheet = null; viewerJob?.cancel(); viewerJob = null; onDismiss() }
        }, onPageToneChanged = { color -> recolor(body, color) })
    }
    private fun diagnostic(e: Throwable): String = when (e) {
        is MlKitException -> "ML Kit ${e.errorCode}"
        is ApiException -> "Google Play ${e.statusCode}"
        else -> e.javaClass.simpleName
    }
    private fun failure(stage: String, e: Throwable) {
        // Do not log URLs, recognized text or raw exception messages (private browsing).
        // Only log stack frame metadata, not exception messages or page data.
        val frames = e.stackTrace.take(8).joinToString(" <- ") {
            "${it.className}.${it.methodName}:${it.lineNumber}"
        }
        Log.w("SummitVisual", "$stage: ${diagnostic(e)}; $frames")
    }
    private fun closeVisual(stage: String, close: () -> Unit) {
        try { close() }
        catch (e: Exception) { failure(stage, e) }
        catch (e: LinkageError) { failure(stage, e) }
    }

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
        catch (e: Exception) {
            failure("module", e)
            if (active()) status.text = "Không thể chuẩn bị $label (${diagnostic(e)}). Kiểm tra Google Play Services và mạng."
            false
        }
    }

    fun cancelProbe() { probeJob?.cancel(); probeJob = null }
    fun close() {
        generation++; captureJob?.cancel(); captureJob = null
        cancelProbe(); viewerJob?.cancel(); viewerJob = null
        val old = sheet; sheet = null; old?.dismiss(immediate = true)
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
        val token = generation
        dialogs().showStyled("Tìm hình ảnh",
            "Địa chỉ hình ảnh sẽ được gửi đến Google để tìm kiếm. Không tiếp tục nếu ảnh hoặc địa chỉ chứa thông tin riêng tư.",
            "Tìm bằng Google Lens", "Hủy") { confirmed ->
            if (confirmed && token == generation && valid(target) && !isPrivate(target)) { close(); open() }
        }
    }

    fun showQr(target: VisualImageCapture.Target, values: List<String>) {
        if (!valid(target) || values.isEmpty()) return
        close()
        val body = column()
        body.addControl(label(values.joinToString("\n\n"), 16f).apply { setTextIsSelectable(true); autoLinkMask = 0 })
        showSheet(newSheet(isPrivate(target)), "Nội dung mã QR", body)
    }

    fun open(target: VisualImageCapture.Target, translate: Boolean) {
        if (!valid(target)) return
        close()
        val token = generation
        captureJob = scope.launch {
            val image = try { VisualImageCapture.read(target, activity) { token == generation && valid(target) } }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { failure("capture", e); null }
            if (token != generation || !valid(target)) return@launch
            present(target, translate, image)
        }
    }

    private fun present(target: VisualImageCapture.Target, translate: Boolean, captured: VisualImageCapture.Captured?) {
        val privateTab = isPrivate(target)
        val owner = newSheet(privateTab)
        val root = column()
        val status = label(if (captured == null) "Không lấy được ảnh. Hãy mở ảnh trong tab riêng hoặc thử lại." else "Đang chuẩn bị nhận diện…", 13f, true)
        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true; visibility = View.GONE
        }
        val scriptNames = listOf("Tự nhận diện hệ chữ", "Latin (Việt, Anh…)", "中文 (Trung)", "日本語 (Nhật)", "한국어 (Hàn)")
        var selectedScript = 0
        val script = button(scriptNames[selectedScript] + "  ▾").apply {
            setOnClickListener {
                if (sheet !== owner || !owner.isShowing || !valid(target)) return@setOnClickListener
                owner.choose("Chọn hệ chữ", scriptNames, selectedScript) { index ->
                    if (sheet === owner && owner.isShowing && valid(target) && isEnabled) {
                        selectedScript = index
                        text = scriptNames[index] + "  ▾"
                    }
                }
            }
        }
        val action = button(if (captured == null) "Lấy ảnh lại" else "Nhận diện lại")
        val translateButton = button("Dịch sang tiếng Việt")
        val qrButton = button("Quét QR")
        val modelsButton = button("Quản lý model dịch").apply { visibility = if (privateTab) View.GONE else View.VISIBLE }
        val preview = ImagePreview(activity).apply {
            contentDescription = "Ảnh và các vùng văn bản nhận diện"
            bitmap = captured?.bitmap
            background = roundedDrawable(dp(16).toFloat(), GlassSystem.pageCardColor())
            clipToOutline = true
            visibility = if (captured == null) View.GONE else View.VISIBLE
        }
        val captureNotice = label("Ảnh khác nguồn · Chỉ phần ảnh đang hiển thị", 12f, true).apply {
            visibility = if (captured?.visibleOnly == true) View.VISIBLE else View.GONE
        }
        val selectable = label("", 16f).apply { setTextIsSelectable(true); autoLinkMask = 0; setPadding(0, dp(8), 0, dp(8)) }
        val copyButton = button("Sao chép văn bản").apply { visibility = if (privateTab) View.GONE else View.VISIBLE }
        val controls = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(translateButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            addView(copyButton, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val extra = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(qrButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            addView(modelsButton, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val results = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addControl(script, 46); root.addControl(status); root.addControl(progress, 4)
        root.addControl(preview, 260); root.addControl(captureNotice); root.addControl(controls)
        root.addControl(action); root.addControl(extra); root.addControl(selectable); root.addControl(results)
        showSheet(owner, if (translate) "Dịch hình ảnh" else "Nhận diện văn bản", root)
        var blocks = emptyList<VisualBlock>()
        var translated = emptyList<VisualBlock>()
        fun active() = sheet === owner && owner.isShowing && valid(target)
        fun display(items: List<VisualBlock>) {
            preview.blocks = items; preview.invalidate()
            selectable.text = items.joinToString("\n\n") { it.text }
            preview.onSelect = { block -> selectable.text = block?.text ?: items.joinToString("\n\n") { it.text } }
        }
        fun busy(value: Boolean) {
            progress.visibility = if (value) View.VISIBLE else View.GONE
            script.isEnabled = !value
            action.isEnabled = !value
            translateButton.isEnabled = !value && blocks.isNotEmpty()
            qrButton.isEnabled = !value && captured != null
            modelsButton.isEnabled = !value
            copyButton.isEnabled = !value && blocks.isNotEmpty()
            listOf(action, translateButton, qrButton, modelsButton, copyButton).forEach { it.alpha = if (it.isEnabled) 1f else .45f }
        }
        suspend fun translateBlocks(allowDownload: Boolean) {
            if (!active() || blocks.isEmpty()) return
            val identifier = try { LanguageIdentification.getClient() }
            catch (e: Exception) { failure("language ID init", e); if (active()) status.text = "Không khởi tạo được nhận diện ngôn ngữ (${diagnostic(e)})."; return }
            catch (e: LinkageError) { failure("language ID init", e); if (active()) status.text = "Lỗi thư viện nhận diện ngôn ngữ (${diagnostic(e)})."; return }
            val tag = try {
                if (!ensureModule(identifier, "nhận diện ngôn ngữ", privateTab, status, ::active) && (privateTab || !active())) return
                status.text = "Đang xác định ngôn ngữ…"
                identifier.identifyLanguage(blocks.joinToString("\n") { it.text }.take(4000)).awaitVisual()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure("language identification", e); if (active()) status.text = "Không nhận diện được ngôn ngữ (${diagnostic(e)}). Thử dịch lại."; return }
            finally { closeVisual("language ID close") { identifier.close() } }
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
                owner.confirm("Tải model dịch?", "ML Kit cần tải model ngôn ngữ (có thể vài chục MB mỗi model). Văn bản được dịch trên thiết bị.", "Tải qua Wi-Fi") {
                    if (active()) {
                        viewerJob?.cancel()
                        viewerJob = scope.launch {
                            busy(true)
                            try { translateBlocks(true) }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { failure("translation model", e); if (active()) status.text = "Không thể tải model hoặc dịch (${diagnostic(e)}). Hãy thử lại." }
                            catch (e: LinkageError) { failure("translation library", e); if (active()) status.text = "Lỗi thư viện dịch (${diagnostic(e)})." }
                            finally { if (active()) busy(false) }
                        }
                    }
                }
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
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure("translation or model download", e); if (active()) status.text = "Không thể tải model hoặc dịch (${diagnostic(e)}). Hãy thử lại." }
            finally { closeVisual("translator close") { translator.close() } }
        }
        fun launchWork(work: suspend () -> Unit) {
            viewerJob?.cancel()
            viewerJob = scope.launch {
                busy(true)
                try { work() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { failure("visual task", e); if (active()) status.text = "Thao tác thất bại (${diagnostic(e)}). Nhận diện hoặc dịch lại." }
                catch (e: LinkageError) { failure("visual library", e); if (active()) status.text = "Lỗi thư viện ML Kit (${diagnostic(e)})." }
                finally { if (active()) busy(false) }
            }
        }
        suspend fun recognize(autoTranslate: Boolean) {
            val image = captured ?: return
            if (!hasPlayServices()) { status.text = "Thiết bị cần Google Play Services tương thích để nhận diện chữ."; return }
            blocks = emptyList(); translated = emptyList(); preview.showTranslation = false; display(blocks)
            translateButton.text = "Dịch sang tiếng Việt"
            status.text = "Đang nhận diện văn bản…"
            fun recognizerFor(index: Int): TextRecognizer = when (index) {
                2 -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                3 -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                4 -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
                else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            }
            val hint = image.languageHint.lowercase(Locale.ROOT)
            val preferred = when {
                hint.startsWith("zh") -> 2
                hint.startsWith("ja") -> 3
                hint.startsWith("ko") -> 4
                else -> 1
            }
            val manual = selectedScript
            val first = if (manual > 0) manual else preferred
            val candidates = if (manual > 0) listOf(first) else listOf(first, 1, 2, 3, 4).distinct()
            var best = emptyList<VisualBlock>()
            var bestScore = -1
            var lastError: String? = null
            var preferredError: String? = null
            for (index in candidates) {
                if (!active()) return
                var recognizer: TextRecognizer? = null
                var stage = "khởi tạo OCR"
                try {
                    val client = recognizerFor(index)
                    recognizer = client
                    stage = "chuẩn bị model OCR"
                    if (index == first) {
                        val ready = ensureModule(client, "OCR ${scriptNames[index]}", privateTab, status, ::active)
                        if (!active()) return
                        if (!ready) {
                            preferredError = status.text.toString()
                            if (privateTab) { if (manual > 0) return; continue }
                            // Explicit normal-tab request: SDK can also request its own model.
                            // Do not let a failed availability API block the actual recognizer.
                        }
                    } else if (withTimeoutOrNull(1800L) { moduleReady(client) } != true) continue
                    if (!active()) return
                    stage = "nhận diện OCR"
                    status.text = "Đang nhận diện · ${scriptNames[index]}…"
                    val input = InputImage.fromBitmap(image.bitmap, 0)
                    val result = withTimeoutOrNull(30_000L) { client.process(input).awaitVisual() }
                    if (!active()) return
                    if (result == null) {
                        lastError = "OCR ${scriptNames[index]} quá thời gian xử lý. Hãy thử lại."
                        if (index == first) preferredError = lastError
                        if (manual > 0) break
                        continue
                    }
                    stage = "đọc kết quả OCR"
                    val found = result.textBlocks.mapNotNull { block -> block.boundingBox?.let { VisualBlock(Rect(it), block.text.take(2000)) } }
                        .filter { it.text.isNotBlank() }.take(60)
                    val score = found.sumOf { block -> block.text.count { it.isLetterOrDigit() } }
                    if (score > bestScore) { bestScore = score; best = found }
                    if (manual > 0 || (index == preferred && score >= 12)) break
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    failure("$stage script=$index", e)
                    lastError = if (e is MlKitException && e.errorCode == MlKitException.UNAVAILABLE)
                        "Model OCR ${scriptNames[index]} chưa sẵn sàng (${diagnostic(e)}). Hãy nhận diện lại sau khi tải xong."
                    else "$stage ${scriptNames[index]} thất bại (${diagnostic(e)})."
                    if (index == first) preferredError = lastError
                    if (manual > 0) break
                } catch (e: LinkageError) {
                    failure("$stage script=$index", e)
                    lastError = "Lỗi thư viện OCR ${scriptNames[index]} (${diagnostic(e)})."
                    if (index == first) preferredError = lastError
                    if (manual > 0) break
                } finally { recognizer?.let { client -> closeVisual("OCR close script=$index") { client.close() } } }
            }
            if (!active()) return
            if (bestScore < 0 || (best.isEmpty() && preferredError != null)) {
                status.text = preferredError ?: lastError ?: "Chưa có bộ OCR sẵn sàng. Chọn bộ chữ để thử lại."
                return
            }
            blocks = best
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
                        results.removeAllViews()
                        results.addControl(label("Nội dung mã QR", 15f))
                        results.addControl(label(values.joinToString("\n\n"), 16f).apply { setTextIsSelectable(true); autoLinkMask = 0 })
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
                results.removeAllViews()
                results.addControl(label("Model dịch đã tải · Chọn để xóa", 15f))
                models.forEach { model ->
                    val name = Locale.forLanguageTag(model.language).getDisplayLanguage(Locale.forLanguageTag("vi"))
                    val row = button("Xóa model $name")
                    row.setOnClickListener {
                        if (active()) owner.confirm("Xóa model $name?", "Có thể tải lại khi cần dịch.", "Xóa") {
                            if (active()) launchWork {
                                manager.deleteDownloadedModel(model).awaitVisual()
                                if (active()) { results.removeView(row); status.text = "Đã xóa model $name." }
                            }
                        }
                    }
                    results.addControl(row)
                }
            }
        }
        action.setOnClickListener {
            if (captured == null) { close(); open(target, translate) }
            else launchWork { recognize(translate) }
        }
        copyButton.setOnClickListener {
            if (active() && !privateTab && selectable.text.isNotBlank()) {
                (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("Summit", selectable.text))
                status.text = "Đã sao chép văn bản."
            }
        }
        translateButton.setOnClickListener {
            if (translated.isNotEmpty()) {
                preview.showTranslation = !preview.showTranslation
                display(if (preview.showTranslation) translated else blocks)
                translateButton.text = if (preview.showTranslation) "Hiện văn bản gốc" else "Hiện bản dịch"
            } else launchWork { translateBlocks(false) }
        }
        busy(false)
        if (captured != null && owner.isShowing) launchWork { recognize(translate) }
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
