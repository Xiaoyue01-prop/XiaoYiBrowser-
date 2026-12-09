package com.example.webedge

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Typeface
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import java.math.BigDecimal
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date

/** Separate model-management and Smart Action sheets sharing the same local ML Kit models. */
internal class LinguaSenseSheetController(
    private val activity: Activity,
    private val density: Float,
    private val isNight: () -> Boolean,
    private val foreground: Int,
    private val accent: Int,
    private val isPrivate: () -> Boolean
) {
    private var sheet: BrowserBottomSheet? = null
    private var scope: CoroutineScope? = null
    private fun dp(n: Int) = (n * density + .5f).toInt()

    fun dismiss() {
        scope?.cancel(); scope = null
        val old = sheet; sheet = null
        old?.dismiss(immediate = true)
    }

    fun showModels() = showSheet(modelsOnly = true)

    fun showSmartAction(text: String, source: String? = null, currency: Boolean = false) {
        if (text.isBlank()) return
        showSheet(modelsOnly = false, initialText = text, initialSource = source, initialCurrency = currency)
    }

    private fun showSheet(modelsOnly: Boolean, initialText: String = "", initialSource: String? = null,
                          initialCurrency: Boolean = false) {
        dismiss()
        if (activity.isFinishing || activity.isDestroyed || !BrowserLockPolicy.allowBrowserWindow(activity)) return
        val privateTab = isPrivate()
        val owner = BrowserBottomSheet(activity, density, isNight, foreground, accent,
            secureContent = privateTab)
        val work = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        sheet = owner; scope = work
        val tones = mutableListOf<(Int?) -> Unit>()
        fun active() = sheet === owner && owner.isShowing && !activity.isFinishing && !activity.isDestroyed &&
            BrowserLockPolicy.allowBrowserWindow(activity) && isPrivate() == privateTab
        fun surface(view: View, radius: Int = 20) {
            val drawable = roundedDrawable(dp(radius).toFloat(), SenseSheetStyle.cardColor())
            view.background = drawable
            tones += { color -> drawable.setColor(SenseSheetStyle.cardColor(color)) }
        }
        fun label(value: String, size: Float = 15f, secondary: Boolean = false) = TextView(activity).apply {
            text = value; textSize = size
            GlassSystem.setGlassTextPalette(this, secondary)
        }
        fun button(value: String) = label(value).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            surface(this, 28)
            AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(22))
            isFocusableInTouchMode = true
        }
        fun add(view: View, margin: Int = 10) {
            body.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(margin) })
        }
        val languageLocale = Locale.forLanguageTag("vi")
        fun name(tag: String) = Locale.forLanguageTag(tag).getDisplayLanguage(languageLocale)
            .replaceFirstChar { it.titlecase(languageLocale) }
        val languages = TranslateLanguage.getAllLanguages().sortedBy { name(it) }
        // English is built into ML Kit; never create a remote model for it.
        val english = TranslateLanguage.ENGLISH
        var downloaded: Set<String>? = null
        fun ready(tag: String) = tag == english || downloaded?.contains(tag) == true
        fun pickerNames() = languages.map { tag ->
            name(tag) + when {
                tag == english -> " · Có sẵn"
                ready(tag) -> " · Đã tải"
                downloaded == null -> " · Chưa rõ"
                else -> " · Chưa tải"
            }
        }
        var source = initialSource?.takeIf { it in languages && it != TranslateLanguage.VIETNAMESE } ?: TranslateLanguage.ENGLISH
        var target = TranslateLanguage.VIETNAMESE
        val from = button("Từ: ${name(source)}  ▾")
        val to = button("Sang: ${name(target)}  ▾")
        val input = EditText(activity).apply {
            hint = "Nhập hoặc dán văn bản"
            textSize = 17f; minLines = 4; maxLines = 8; gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            if (privateTab) imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters = arrayOf(InputFilter.LengthFilter(5000))
            setText(initialText.take(5000))
            isSaveEnabled = false
            setPadding(dp(15), dp(14), dp(15), dp(14)); surface(this)
            GlassSystem.setGlassTextPalette(this)
            setHintTextColor(GlassSystem.pageSecondaryText())
            tones += { color -> setHintTextColor(GlassSystem.pageSecondaryText(color)) }
        }
        val result = label("", 17f).apply {
            minHeight = dp(100); setPadding(dp(15), dp(14), dp(15), dp(14)); surface(this)
            setTextIsSelectable(!privateTab); isSaveEnabled = false
        }
        val status = label("", 13f, true).apply { visibility = View.GONE }
        val run = button("Dịch văn bản")
        val copy = button("Sao chép bản dịch").apply { visibility = if (privateTab) View.GONE else View.VISIBLE; isEnabled = false; alpha = .45f }
        val modelCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            surface(this)
        }
        val modelTitle = label("Model ngôn ngữ", 17f).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val modelStatus = label("Đang kiểm tra model…", 13f, true)
        val modelList = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val addModel = button("Tải thêm ngôn ngữ").apply { visibility = if (privateTab) View.GONE else View.VISIBLE }
        val refreshModels = button("Làm mới danh sách")
        fun addModelView(view: View, margin: Int = 6) {
            modelCard.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(margin) })
        }
        addModelView(InlineHelp.wrap(modelTitle, "Model ngôn ngữ", label(if (privateTab) "Tab riêng tư chỉ dùng model có sẵn. Quản lý model trong tab thường."
            else "Dùng chung với Smart Action, dịch hình ảnh, dịch trang web và dịch màn hình · Chỉ tải qua Wi-Fi", 12f, true)), 0)
        addModelView(modelStatus); addModelView(modelList)
        addModelView(addModel); addModelView(refreshModels)
        var busy = false
        var modelBusy = false
        val modelActions = mutableListOf<View>()
        fun updateControls() {
            val enabled = !busy && !modelBusy
            listOf(from, to, input, run).forEach { it.isEnabled = enabled }
            run.alpha = if (enabled) 1f else .45f
            copy.isEnabled = !privateTab && enabled && result.text.isNotBlank()
            copy.alpha = if (copy.isEnabled) 1f else .45f
            addModel.isEnabled = !privateTab && enabled && downloaded != null && languages.any { !ready(it) }
            refreshModels.isEnabled = enabled
            (modelActions + listOf(addModel, refreshModels)).forEach {
                if (it !== addModel && it !== refreshModels) it.isEnabled = !privateTab && enabled
                it.alpha = if (it.isEnabled) 1f else .45f
            }
        }
        fun setBusy(value: Boolean) { busy = value; updateControls() }
        fun updatePickerButtons() {
            from.text = "Từ: ${name(source)}${if (ready(source)) " ✓" else ""}  ▾"
            to.text = "Sang: ${name(target)}${if (ready(target)) " ✓" else ""}  ▾"
        }
        // Only successful SDK queries determine which remote models are present.
        // A failed query is not an empty list.
        suspend fun readModels() {
            downloaded = RemoteModelManager.getInstance()
                .getDownloadedModels(TranslateRemoteModel::class.java).awaitSense()
                .map { it.language }.filter { it in languages && it != english }.toSet()
        }
        fun modelWork(message: String, action: suspend () -> Unit, render: () -> Unit) {
            if (!active() || busy || modelBusy) return
            modelBusy = true; updateControls(); modelStatus.text = message
            work.launch {
                try {
                    action()
                    if (!active()) return@launch
                    readModels()
                    if (active()) modelStatus.text = "${downloaded?.size ?: 0} model đã tải · Tiếng Anh có sẵn"
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    downloaded = null
                    if (active()) modelStatus.text = "Không thể kiểm tra hoặc quản lý model (${e.javaClass.simpleName}). Hãy làm mới."
                } catch (e: LinkageError) {
                    downloaded = null
                    if (active()) modelStatus.text = "Lỗi thư viện model (${e.javaClass.simpleName})."
                } finally {
                    if (active()) { modelBusy = false; render(); updateControls() }
                }
            }
        }
        fun renderModels() {
            modelList.removeAllViews(); modelActions.clear()
            updatePickerButtons()
            if (!modelsOnly) return
            val present = listOf(english) + languages.filter { it != english && ready(it) }
            present.forEach { tag ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                }
                val info = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(label(name(tag)))
                    // Only installed models are listed; no repeated offline caption.
                }
                row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                if (tag != english && !privateTab) {
                    val remove = label("Xóa", 14f).apply {
                        gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(64)
                        contentDescription = "Xóa model ${name(tag)}"
                        AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
                    }
                    modelActions.add(remove)
                    row.addView(remove, LinearLayout.LayoutParams(-2, -2))
                    remove.setOnClickListener {
                        if (active() && !privateTab && !busy && !modelBusy && ready(tag)) {
                            owner.confirm("Xóa model ${name(tag)}?", "Dịch văn bản và dịch hình ảnh đều cần tải lại model này khi sử dụng.", "Xóa") {
                                if (active() && !privateTab && ready(tag)) modelWork("Đang xóa ${name(tag)}…", {
                                    RemoteModelManager.getInstance().deleteDownloadedModel(TranslateRemoteModel.Builder(tag).build()).awaitSense()
                                }, ::renderModels)
                            }
                        }
                    }
                }
                modelList.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }
        fun refreshModelList() = modelWork("Đang kiểm tra model…", {}, ::renderModels)
        refreshModels.setOnClickListener { refreshModelList() }
        addModel.setOnClickListener {
            if (!active() || privateTab || busy || modelBusy || downloaded == null) return@setOnClickListener
            val available = languages.filter { !ready(it) }
            if (available.isEmpty()) return@setOnClickListener
            owner.choose("Tải model ngôn ngữ", available.map { name(it) }, -1) { i ->
                if (active() && !privateTab && !busy && !modelBusy && i in available.indices) {
                    val tag = available[i]
                    owner.confirm("Tải ${name(tag)}?", "Model có thể chiếm vài chục MB. Chỉ tải qua Wi-Fi và dùng chung cho dịch hình ảnh.", "Tải qua Wi-Fi") {
                        if (active() && !privateTab && !ready(tag)) modelWork("Đang tải ${name(tag)} qua Wi-Fi…", {
                            RemoteModelManager.getInstance().download(TranslateRemoteModel.Builder(tag).build(),
                                DownloadConditions.Builder().requireWifi().build()).awaitSense()
                        }, ::renderModels)
                    }
                }
            }
        }
        fun chooseSource() {
            if (!active() || busy || modelBusy) return
            owner.choose("Ngôn ngữ gốc", pickerNames(), languages.indexOf(source)) { i ->
                if (active() && !busy && !modelBusy && i in languages.indices) {
                    source = languages[i]; updatePickerButtons()
                    result.text = ""; setBusy(false)
                }
            }
        }
        fun chooseTarget() {
            if (!active() || busy || modelBusy) return
            owner.choose("Ngôn ngữ đích", pickerNames(), languages.indexOf(target)) { i ->
                if (active() && !busy && !modelBusy && i in languages.indices) {
                    target = languages[i]; updatePickerButtons()
                    result.text = ""; setBusy(false)
                }
            }
        }
        from.setOnClickListener { chooseSource() }; to.setOnClickListener { chooseTarget() }
        fun translate(text: String, src: String, dst: String, consent: Boolean = false) {
            if (!active() || busy || modelBusy) return
            result.text = ""; setBusy(true)
            work.launch {
                var refreshAfter = false
                try {
                    if (src == dst) { if (active()) { result.text = text; status.text = "Hai ngôn ngữ giống nhau" }; return@launch }
                    status.text = "Đang kiểm tra model…"
                    val manager = RemoteModelManager.getInstance()
                    val missing = listOf(src, dst).distinct().filter { it != TranslateLanguage.ENGLISH }.filter {
                        !manager.isModelDownloaded(TranslateRemoteModel.Builder(it).build()).awaitSense()
                    }
                    if (!active()) return@launch
                    if (missing.isNotEmpty() && privateTab) {
                        status.text = "Thiếu model. Hãy tải model trong tab thường trước."; return@launch
                    }
                    if (missing.isNotEmpty() && !consent) {
                        status.text = "Cần tải model lần đầu qua Wi-Fi."
                        owner.confirm("Tải model dịch?", "ML Kit cần tải model ngôn ngữ qua Wi-Fi. Văn bản chỉ được dịch trên thiết bị.", "Tải qua Wi-Fi") {
                            if (active() && input.text.toString().trim() == text && source == src && target == dst)
                                translate(text, src, dst, true)
                        }
                        return@launch
                    }
                    refreshAfter = true
                    val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
                    try {
                        if (missing.isNotEmpty()) {
                            status.text = "Đang tải model qua Wi-Fi…"
                            translator.downloadModelIfNeeded(DownloadConditions.Builder().requireWifi().build()).awaitSense()
                        }
                        if (!active()) return@launch
                        status.text = "Đang dịch…"
                        val translated = translator.translate(text).awaitSense()
                        if (active()) { result.text = translated; status.text = "" }
                    } finally { translator.close() }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { if (active()) status.text = "Không thể dịch (${e.javaClass.simpleName}). Hãy thử lại." }
                catch (e: LinkageError) { if (active()) status.text = "Không khởi tạo được thư viện dịch (${e.javaClass.simpleName})." }
                finally { if (active()) { setBusy(false); if (refreshAfter) refreshModelList() } }
            }
        }
        run.setOnClickListener {
            val text = input.text.toString().trim()
            if (active() && !busy && !modelBusy) {
                if (text.isBlank()) status.text = "Hãy nhập văn bản cần dịch."
                else translate(text, source, target)
            }
        }
        copy.setOnClickListener {
            if (active() && !privateTab && !busy && !modelBusy && result.text.isNotBlank()) {
                (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.setPrimaryClip(ClipData.newPlainText("Smart Action", result.text))
            }
        }
        val languagesRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(from, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(to, LinearLayout.LayoutParams(0, -2, 1f))
        }
        status.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                status.visibility = if (s.isNullOrBlank()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        // The visual-sense entry never exposes text input or action results. SA is only
        // launched by the validated selection callback and uses the standard Summit sheet.
        val translationPanel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val currencyPanel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun sectionAdd(panel: LinearLayout, view: View, margin: Int = 10) {
            panel.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(margin) })
        }
        sectionAdd(translationPanel, languagesRow, 0); sectionAdd(translationPanel, input)
        sectionAdd(translationPanel, InlineHelp.wrap(run, "Dịch văn bản", label("Dịch trên thiết bị · Không gửi văn bản lên máy chủ. Công nghệ dịch Google ML Kit.", 13f, true)))
        sectionAdd(translationPanel, status)
        sectionAdd(translationPanel, label("Bản dịch", 15f)); sectionAdd(translationPanel, result, 4)
        sectionAdd(translationPanel, copy)

        val translateTab = button("Dịch")
        val currencyTab = button("Quy đổi tiền tệ")
        var currencyStarted = false
        val amount = if (modelsOnly) null else SmartCurrency.parse(initialText)
        val targetCode = if (amount?.code == "VND") "USD" else "VND"
        fun format(value: BigDecimal, digits: Int = 2) = NumberFormat.getNumberInstance(languageLocale).apply {
            maximumFractionDigits = digits
        }.format(value)
        val currencyResult = label("", 30f).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val rateDetail = label("", 14f, true)
        val rateTime = label("", 12f, true)
        val currencyCopy = button("Sao chép kết quả").apply {
            isEnabled = false; alpha = .45f
            if (privateTab) visibility = View.GONE
        }
        var copyValue: String? = null
        val resultCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16)); surface(this)
        }
        sectionAdd(resultCard, label("Số tiền đã chọn", 13f, true), 0)
        sectionAdd(resultCard, label(amount?.let { "${format(it.value)} ${it.code}" } ?: "Không phải một số tiền hợp lệ", 19f), 6)
        sectionAdd(resultCard, currencyResult, 12)
        sectionAdd(resultCard, rateDetail, 6)
        sectionAdd(resultCard, rateTime, 6)
        val attribution = label("Rates By Exchange Rate API", 12f, true).apply {
            minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                if (active()) runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SmartCurrencyRates.ATTRIBUTION))) }
            }
        }
        sectionAdd(resultCard, attribution, 4)
        sectionAdd(currencyPanel, resultCard, 0); sectionAdd(currencyPanel, currencyCopy)
        currencyCopy.setOnClickListener {
            if (active() && !privateTab) copyValue?.let {
                (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.setPrimaryClip(ClipData.newPlainText("Smart Action", it))
            }
        }
        fun startCurrency() {
            if (!active() || currencyStarted) return
            currencyStarted = true
            val selectedAmount = amount
            if (selectedAmount == null) {
                currencyResult.text = "Không thể quy đổi"
                rateDetail.text = "Hãy bôi đen một số tiền kèm mã tiền tệ, ví dụ 100 TWD."
                attribution.visibility = View.GONE
                return
            }
            fun renderRate(snapshot: SmartCurrencyRates.Snapshot?, loading: Boolean) {
                if (!active()) return
                val value = snapshot?.let { SmartCurrency.convert(selectedAmount, targetCode, it.rates) }
                copyValue = value?.let { "${format(it)} ${if (targetCode == "VND") "₫" else targetCode}" }
                currencyResult.text = copyValue?.let { "≈ $it" } ?: if (loading) "Đang lấy tỷ giá…" else "Chưa có tỷ giá"
                currencyCopy.isEnabled = !privateTab && copyValue != null
                currencyCopy.alpha = if (currencyCopy.isEnabled) 1f else .45f
                rateDetail.text = snapshot?.let { snap ->
                    snap.rates[selectedAmount.code]?.let { fromRate ->
                        snap.rates[targetCode]?.divide(fromRate, 8, java.math.RoundingMode.HALF_UP)?.let { rate ->
                            "1 ${selectedAmount.code} ≈ ${format(rate, if (rate < BigDecimal("0.01")) 8 else 4)} $targetCode"
                        }
                    }
                } ?: if (loading) "" else "Kiểm tra mạng rồi thử lại."
                rateTime.text = if (snapshot != null) {
                    val date = SimpleDateFormat("dd/MM/yyyy HH:mm", languageLocale).format(Date(snapshot.updated * 1000L))
                    "Cập nhật $date${if (snapshot.stale()) " · Tỷ giá cũ" else ""}${if (loading) " · Đang làm mới" else ""}\nTỷ giá tham khảo."
                } else "Tỷ giá tham khảo, không phải giá giao dịch."
            }
            work.launch {
                val cached = SmartCurrencyRates.cached(activity)
                renderRate(cached, cached == null || cached.stale())
                SmartCurrencyRates.schedule(activity)
                if (cached == null || cached.stale()) renderRate(SmartCurrencyRates.refresh(activity), false)
            }
        }
        fun selectAction(currency: Boolean) {
            translationPanel.visibility = if (currency) View.GONE else View.VISIBLE
            currencyPanel.visibility = if (currency) View.VISIBLE else View.GONE
            translateTab.isSelected = !currency; currencyTab.isSelected = currency
            translateTab.alpha = if (currency) .55f else 1f
            currencyTab.alpha = if (currency) 1f else .55f
            if (currency) {
                input.clearFocus(); body.requestFocus()
                input.windowToken?.let { token ->
                    (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                        ?.hideSoftInputFromWindow(token, 0)
                }
                startCurrency()
            }
        }
        if (modelsOnly) {
            add(modelCard, 0)
        } else {
            val actionRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(translateTab, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                addView(currencyTab, LinearLayout.LayoutParams(0, -2, 1f))
            }
            add(actionRow, 0); add(translationPanel); add(currencyPanel)
            translateTab.setOnClickListener { if (active() && !busy && !modelBusy) selectAction(false) }
            currencyTab.setOnClickListener { if (active() && !busy && !modelBusy) selectAction(true) }
            // Preselect before the sheet is attached; start work only once it is visible.
            translationPanel.visibility = if (initialCurrency) View.GONE else View.VISIBLE
            currencyPanel.visibility = if (initialCurrency) View.VISIBLE else View.GONE
            translateTab.alpha = if (initialCurrency) .55f else 1f
            currencyTab.alpha = if (initialCurrency) 1f else .55f
        }
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(ScrollView(activity).apply { isFillViewport = false; isVerticalScrollBarEnabled = false; clipToPadding = false; addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        body.requestFocus()
        owner.show(if (modelsOnly) "LinguaSense" else "Smart Action", page, onDismiss = {
            work.cancel(); tones.clear(); input.text.clear(); result.text = ""; copyValue = null; currencyResult.text = ""
            if (sheet === owner) { sheet = null; scope = null }
        }, onPageToneChanged = { color -> tones.toList().forEach { it(color) } })
        if (!owner.isShowing) dismiss() else {
            if (modelsOnly) {
                renderModels(); refreshModelList()
            } else {
                selectAction(initialCurrency)
                if (!initialCurrency && initialSource == source && initialText.isNotBlank())
                    translate(initialText.take(5000), source, target)
                else if (!initialCurrency) refreshModelList()
            }
        }
    }
}

private suspend fun <T> Task<T>.awaitSense(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        if (cont.isActive) {
            if (task.isCanceled) cont.cancel()
            else if (task.isSuccessful) cont.resumeWith(Result.success(task.result))
            else cont.resumeWith(Result.failure(task.exception ?: IllegalStateException("ML Kit task failed")))
        }
    }
}
