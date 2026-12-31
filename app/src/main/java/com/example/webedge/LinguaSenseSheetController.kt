package com.example.webedge

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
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

/** Builds only the selected action; model management stays independent of Smart Action UI. */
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

    // A single owner prevents overlapping sheets. Each entry builds only its own views.
    fun showModels() = open("LinguaSense") { buildModels() }

    fun showSmartAction(text: String, source: String? = null, currency: Boolean = false) {
        if (text.isBlank()) return
        if (currency) open("Smart Action", "Quy đổi tiền tệ") { buildCurrency(text) }
        else open("Smart Action", "Dịch văn bản") { buildTranslation(text, source) }
    }

    fun showUnit(text: String) {
        val quantity = SmartUnits.parse(text) ?: return
        open("Smart Action", "Quy đổi đơn vị") { buildUnit(quantity) }
    }

    fun showCalculation(text: String) {
        val calculation = SmartCalculation.evaluate(text) ?: return
        open("Smart Action", "Tính toán") { buildCalculation(text.trim(), calculation) }
    }

    fun showCalendar(text: String) {
        val event = SmartCalendar.parse(text) ?: return
        open("Smart Action", "Thêm vào lịch") { buildCalendar(event) }
    }

    fun showMaps(text: String) {
        val address = SmartMaps.parse(text) ?: return
        open("Smart Action", "Bản đồ") { buildMaps(address) }
    }

    fun showNotes(text: String) {
        val note = SmartNotes.parse(text) ?: return
        open("Smart Action", "Tạo ghi chú") { buildNotes(note) }
    }

    private fun open(title: String, subtitle: String? = null, build: Session.() -> Unit) {
        dismiss()
        if (activity.isFinishing || activity.isDestroyed || !BrowserLockPolicy.allowBrowserWindow(activity)) return
        val session = Session()
        sheet = session.owner; scope = session.work
        session.build()
        session.show(title, subtitle)
    }

    private inner class Session {
        val privateTab = isPrivate()
        val owner = BrowserBottomSheet(activity, density, isNight, foreground, accent, secureContent = privateTab)
        val work = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val tones = mutableListOf<(Int?) -> Unit>()
        private val cleanup = mutableListOf<() -> Unit>()
        private val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS
        }
        private val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(22))
        }
        private val scroll = ScrollView(activity).apply {
            isFillViewport = false; isVerticalScrollBarEnabled = false; clipToPadding = false
            addView(body)
        }
        private var onStart: () -> Unit = {}
        private val languageLocale = Locale.forLanguageTag("vi")
        private fun name(tag: String) = Locale.forLanguageTag(tag).getDisplayLanguage(languageLocale)
            .replaceFirstChar { it.titlecase(languageLocale) }
        private fun active() = sheet === owner && owner.isShowing && !activity.isFinishing && !activity.isDestroyed &&
            BrowserLockPolicy.allowBrowserWindow(activity) && isPrivate() == privateTab
        private fun surface(view: View, radius: Int = 20) {
            val drawable = roundedDrawable(dp(radius).toFloat(), SenseSheetStyle.cardColor())
            view.background = drawable
            tones += { color -> drawable.setColor(SenseSheetStyle.cardColor(color)) }
        }
        private fun label(value: String, size: Float = 15f, secondary: Boolean = false) = TextView(activity).apply {
            text = value; textSize = size
            GlassSystem.setGlassTextPalette(this, secondary)
        }
        private fun highlight(view: TextView) {
            fun color(tone: Int?) = if (GlassSystem.isDarkPage(tone)) 0xFFC8B6FF.toInt() else 0xFF6545A6.toInt()
            view.setTextColor(color(GlassSystem.currentPageBackground()))
            tones += { tone -> view.setTextColor(color(tone)) }
        }
        private fun button(value: String) = SheetActionButton(activity).apply {
            text = value
            textSize = 15f
            GlassSystem.setGlassTextPalette(this)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setSurface(GlassSystem.sheetControlBackground(density))
            AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
        }
        private fun picker() = label("").apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER; minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(10), dp(8))
            Icons.applyPickerChevron(this, density, GlassSystem.pageSecondaryText())
            background = GlassSystem.sheetControlBackground(density); AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
        }
        private fun addTo(parent: LinearLayout, view: View, margin: Int = 10) {
            parent.addView(view, view.sheetItemParams().apply { topMargin = dp(margin) })
        }
        private fun add(view: View, margin: Int = 12) = addTo(body, view, margin)
        private fun card(caption: String, value: TextView) = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16)); surface(this, 20)
            addTo(this, label(caption, 13f, true), 0)
            addTo(this, value, 8)
        }
        // Do not give accent text a glass-palette role: it must keep its semantic color.
        private fun value(text: String, size: Float, tinted: Boolean = false) = TextView(activity).apply {
            this.text = text; textSize = size
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            isSaveEnabled = false
            if (tinted) highlight(this) else GlassSystem.setGlassTextPalette(this)
        }
        fun show(title: String, subtitle: String?) {
            page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            page.requestFocus()
            owner.show(title, page, onDismiss = {
                work.cancel(); cleanup.forEach { it() }; cleanup.clear(); tones.clear()
                if (sheet === owner) { sheet = null; scope = null }
            }, onPageToneChanged = { color -> tones.toList().forEach { it(color) } }, subtitle = subtitle)
            if (!owner.isShowing) dismiss() else {
                page.requestFocus(); scroll.scrollTo(0, 0)
                onStart()
            }
        }

        fun buildModels() {
            val languages = TranslateLanguage.getAllLanguages().sortedBy { name(it) }
            val english = TranslateLanguage.ENGLISH
            var downloaded: Set<String>? = null
            fun ready(tag: String) = tag == english || downloaded?.contains(tag) == true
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
            fun addModelView(view: View, margin: Int = 6) = addTo(modelCard, view, margin)
            addModelView(InlineHelp.wrap(modelTitle, "Model ngôn ngữ", label(if (privateTab) "Tab riêng tư chỉ dùng model có sẵn. Quản lý model trong tab thường."
                else "Dùng chung với Smart Action, dịch hình ảnh, dịch trang web và dịch màn hình · Chỉ tải qua Wi-Fi", 12f, true)), 0)
            addModelView(modelStatus); addModelView(modelList)
            addModelView(addModel); addModelView(refreshModels)
            var modelBusy = false
            val modelActions = mutableListOf<View>()
            fun updateControls() {
                val enabled = !modelBusy
                addModel.isEnabled = !privateTab && enabled && downloaded != null && languages.any { !ready(it) }
                refreshModels.isEnabled = enabled
                (modelActions + listOf(addModel, refreshModels)).forEach {
                    if (it !== addModel && it !== refreshModels) it.isEnabled = !privateTab && enabled
                    it.alpha = if (it.isEnabled) 1f else .45f
                }
            }
            // Only successful SDK queries determine which remote models are present.
            // A failed query is not an empty list.
            suspend fun readModels() {
                downloaded = RemoteModelManager.getInstance()
                    .getDownloadedModels(TranslateRemoteModel::class.java).awaitSense()
                    .map { it.language }.filter { it in languages && it != english }.toSet()
            }
            fun modelWork(message: String, action: suspend () -> Unit, render: () -> Unit) {
                if (!active() || modelBusy) return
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
                            background = GlassSystem.sheetControlBackground(density)
                            contentDescription = "Xóa model ${name(tag)}"
                            AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
                        }
                        modelActions.add(remove)
                        row.addView(remove, LinearLayout.LayoutParams(-2, -2))
                        remove.setOnClickListener {
                            if (active() && !privateTab && !modelBusy && ready(tag)) {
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
                if (!active() || privateTab || modelBusy || downloaded == null) return@setOnClickListener
                val available = languages.filter { !ready(it) }
                if (available.isEmpty()) return@setOnClickListener
                owner.choosePage("Tải model ngôn ngữ", available.map { name(it) }, -1) { i ->
                    if (active() && !privateTab && !modelBusy && i in available.indices) {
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
            add(modelCard, 0)
            onStart = { renderModels(); refreshModelList() }
        }

        fun buildTranslation(initialText: String, initialSource: String?) {
            val languages = TranslateLanguage.getAllLanguages().sortedBy { name(it) }
            val selected = initialText.trim().take(5000)
            var source = initialSource?.takeIf { it in languages } ?: TranslateLanguage.ENGLISH
            var target = if (source == TranslateLanguage.VIETNAMESE) TranslateLanguage.ENGLISH else TranslateLanguage.VIETNAMESE
            val from = picker().apply { textSize = 14f }
            val to = picker().apply { textSize = 14f }
            val swap = TextView(activity).apply {
                text = "⇄"; textSize = 21f; gravity = Gravity.CENTER
                minHeight = dp(48); contentDescription = "Đảo ngôn ngữ"
                background = GlassSystem.sheetControlBackground(density)
                highlight(this); AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
            }
            val sourceValue = value(selected, 20f)
            val result = value("…", 22f, true).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                setTextIsSelectable(!privateTab)
            }
            val status = label("", 13f, true).apply { visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            val retry = button("Thử lại").apply { visibility = View.GONE }
            val copy = button("Sao chép bản dịch").apply { visibility = if (privateTab) View.GONE else View.VISIBLE }
            var busy = false
            var swapping = false
            var swapAnimator: ValueAnimator? = null
            var translated: String? = null
            var sourceText = selected
            fun updatePickerButtons() {
                from.text = name(source); to.text = name(target)
            }
            fun updateControls() {
                listOf(from, to, swap, retry).forEach { it.isEnabled = !busy && !swapping; it.alpha = if (busy) .55f else 1f }
                swap.isEnabled = !busy && !swapping && !translated.isNullOrBlank()
                swap.alpha = if (swap.isEnabled || swapping) 1f else .45f
                copy.isEnabled = !privateTab && !busy && !swapping && !translated.isNullOrBlank()
                copy.alpha = if (copy.isEnabled) 1f else .45f
            }
            fun message(text: String, retryable: Boolean = false) {
                // Routine progress stays inside the result card; it must not insert a row above Copy.
                status.text = if (retryable) text else ""
                status.visibility = if (retryable && text.isNotBlank()) View.VISIBLE else View.GONE
                retry.visibility = if (retryable) View.VISIBLE else View.GONE
                if (!retryable && text.isNotBlank()) result.text = text
            }
            fun publish(text: String) {
                translated = text; result.text = text; message("")
                result.animate().cancel()
                if (ValueAnimator.areAnimatorsEnabled()) {
                    result.alpha = 0f; result.translationY = dp(6).toFloat()
                    result.animate().alpha(1f).translationY(0f).setDuration(220L)
                        .setInterpolator(PathInterpolator(.25f, .65f, .25f, 1f)).start()
                } else { result.alpha = 1f; result.translationY = 0f }
            }
            fun translate(consent: Boolean = false) {
                if (!active() || busy || swapping) return
                val src = source; val dst = target; val text = sourceText
                result.animate().cancel(); result.alpha = 1f; result.translationY = 0f
                result.minimumHeight = maxOf(result.minimumHeight, result.height)
                translated = null; busy = true; updateControls()
                message("Đang dịch…")
                work.launch {
                    try {
                        if (src == dst) { if (active()) publish(text); return@launch }
                        val manager = RemoteModelManager.getInstance()
                        val missing = listOf(src, dst).distinct().filter { it != TranslateLanguage.ENGLISH }.filter {
                            !manager.isModelDownloaded(TranslateRemoteModel.Builder(it).build()).awaitSense()
                        }
                        if (!active()) return@launch
                        if (missing.isNotEmpty() && privateTab) {
                            result.text = "Chưa có bản dịch"
                            message("Thiếu model. Hãy tải model trong tab thường trước.", true); return@launch
                        }
                        if (missing.isNotEmpty() && !consent) {
                            result.text = "Chưa có bản dịch"
                            message("Cần tải model lần đầu qua Wi-Fi.", true)
                            owner.confirm("Tải model dịch?", "ML Kit cần tải model ngôn ngữ qua Wi-Fi. Văn bản chỉ được dịch trên thiết bị.", "Tải qua Wi-Fi") {
                                if (active() && sourceText == text && source == src && target == dst) translate(true)
                            }
                            return@launch
                        }
                        val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
                        try {
                            if (missing.isNotEmpty()) {
                                message("Đang tải model qua Wi-Fi…")
                                translator.downloadModelIfNeeded(DownloadConditions.Builder().requireWifi().build()).awaitSense()
                            }
                            if (!active()) return@launch
                            message("Đang dịch…")
                            val output = translator.translate(text).awaitSense()
                            if (active()) publish(output)
                        } finally { translator.close() }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { if (active()) { result.text = "Chưa có bản dịch"; message("Không thể dịch (${e.javaClass.simpleName}). Hãy thử lại.", true) } }
                    catch (e: LinkageError) { if (active()) { result.text = "Chưa có bản dịch"; message("Không khởi tạo được thư viện dịch (${e.javaClass.simpleName}).", true) } }
                    finally { if (active()) { result.minimumHeight = 0; busy = false; updateControls() } }
                }
            }
            fun choose(isSource: Boolean) {
                if (!active() || busy || swapping) return
                owner.choosePage(if (isSource) "Ngôn ngữ gốc" else "Ngôn ngữ đích", languages.map { name(it) }, languages.indexOf(if (isSource) source else target)) { i ->
                    if (active() && !busy && !swapping && i in languages.indices) {
                        if (isSource) source = languages[i] else target = languages[i]
                        updatePickerButtons(); translate()
                    }
                }
            }
            from.setOnClickListener { choose(true) }; to.setOnClickListener { choose(false) }
            fun resetSwapMotion() {
                listOf(from, to, swap, sourceValue, result).forEach {
                    it.translationX = 0f; it.translationY = 0f; it.rotation = 0f; it.alpha = 1f
                }
            }
            swap.setOnClickListener {
                val nextText = translated
                if (!active() || busy || swapping || nextText.isNullOrBlank()) return@setOnClickListener
                fun applySwap() {
                    sourceText = nextText; sourceValue.text = sourceText
                    val previous = source; source = target; target = previous
                    updatePickerButtons()
                }
                if (!ValueAnimator.areAnimatorsEnabled() || !from.isLaidOut || !to.isLaidOut) {
                    applySwap(); translate(); return@setOnClickListener
                }
                result.animate().cancel(); result.alpha = 1f; result.translationY = 0f
                swapping = true; updateControls()
                val distance = (to.left + to.width / 2f) - (from.left + from.width / 2f)
                val lift = dp(8).toFloat(); val slide = dp(12).toFloat()
                var changed = false
                var cancelled = false
                result.minimumHeight = maxOf(result.minimumHeight, result.height)
                sourceValue.minimumHeight = maxOf(sourceValue.minimumHeight, sourceValue.height)
                swapAnimator = AnimationSystem.languageTransitionAnimator().apply {
                    addUpdateListener { animator ->
                        val f = animator.animatedValue as Float
                        val arc = kotlin.math.sin(Math.PI * f).toFloat()
                        from.translationX = distance * f; to.translationX = -distance * f
                        from.translationY = -lift * arc; to.translationY = lift * arc
                        from.alpha = 1f - .65f * arc; to.alpha = from.alpha
                        swap.rotation = 180f * f
                        if (f >= .5f && !changed) {
                            changed = true
                            // Old output becomes the new input; do not present the old input as a verified reverse translation.
                            sourceValue.text = nextText
                            result.text = "Đang dịch…"
                        }
                        val phase = if (f < .5f) f * 2f else (1f - f) * 2f
                        sourceValue.alpha = 1f - phase; result.alpha = sourceValue.alpha
                        sourceValue.translationY = -slide * phase; result.translationY = slide * phase
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: Animator) { cancelled = true }
                        override fun onAnimationEnd(animation: Animator) {
                            swapAnimator = null
                            resetSwapMotion()
                            swapping = false
                            sourceValue.minimumHeight = 0
                            if (cancelled || !active()) { result.minimumHeight = 0; return }
                            applySwap()
                            translate()
                        }
                    })
                    start()
                }
            }
            retry.setOnClickListener { translate() }
            copy.setOnClickListener {
                if (active() && !privateTab && !busy && !swapping) translated?.let {
                    (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("Smart Action", it))
                }
            }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                clipChildren = false; clipToPadding = false
                addView(from, LinearLayout.LayoutParams(0, -2, 1f))
                addView(swap, LinearLayout.LayoutParams(dp(36), -2))
                addView(to, LinearLayout.LayoutParams(0, -2, 1f))
            }
            add(row, 0); add(card("Văn bản gốc", sourceValue)); add(card("Bản dịch", result))
            add(status, 8); add(retry, 8); add(copy)
            updatePickerButtons(); updateControls()
            cleanup += {
                swapAnimator?.cancel(); swapAnimator = null
                result.animate().cancel()
                sourceText = ""; translated = null; sourceValue.text = ""; result.text = ""
            }
            onStart = { translate() }
        }
        fun buildCalculation(expression: String, calculation: SmartCalculation.Result) {
            val sourceValue = value(expression, 20f)
            val rounded = calculation.value.round(java.math.MathContext(16, java.math.RoundingMode.HALF_UP)).stripTrailingZeros()
            val approximate = calculation.approximate || rounded.compareTo(calculation.value) != 0
            val display = if (rounded.signum() != 0 && (rounded.abs() < BigDecimal("0.000001") || rounded.precision() - rounded.scale() > 16)) {
                rounded.toEngineeringString().replace('.', ',')
            } else NumberFormat.getNumberInstance(languageLocale).apply {
                maximumFractionDigits = 32
                isGroupingUsed = false
            }.format(rounded)
            val result = value((if (approximate) "≈ " else "") + display, 28f, true).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            val copy = button("Sao chép kết quả").apply { if (privateTab) visibility = View.GONE }
            add(card("Biểu thức", sourceValue), 0)
            add(card("Kết quả", result))
            if (approximate) add(label("Kết quả đã được làm tròn.", 13f, true), 8)
            add(copy)
            copy.setOnClickListener {
                if (active() && !privateTab) {
                    (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                        ?.setPrimaryClip(ClipData.newPlainText("Smart Action", display))
                }
            }
            cleanup += { sourceValue.text = ""; result.text = ""; copy.setOnClickListener(null) }
        }

        fun buildUnit(quantity: SmartUnits.Quantity) {
            var target = SmartUnits.defaultTarget(quantity.unit)
            val choices = SmartUnits.targets(quantity.unit)
            fun format(number: BigDecimal): String {
                val rounded = SmartUnits.rounded(number)
                return if (rounded.signum() != 0 && rounded.abs() < BigDecimal("0.000001")) {
                    rounded.toEngineeringString().replace('.', ',')
                } else NumberFormat.getNumberInstance(languageLocale).apply {
                    maximumFractionDigits = 18
                }.format(rounded)
            }
            val sourceValue = value("${format(quantity.amount)} ${quantity.unit.symbol}", 24f)
            val targetPicker = picker()
            val converted = value("", 28f, true).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            val copy = button("Sao chép kết quả").apply { if (privateTab) visibility = View.GONE }
            var copyValue: String? = null
            fun render() {
                val exact = SmartUnits.convert(quantity, target)
                val rounded = exact?.let { SmartUnits.rounded(it) }
                copyValue = rounded?.let { "${format(it)} ${target.symbol}" }
                targetPicker.text = "Sang: ${target.symbol}"
                converted.text = copyValue?.let { if (exact != null && rounded != null && exact.compareTo(rounded) != 0) "≈ $it" else it } ?: "Không thể quy đổi"
                copy.isEnabled = !privateTab && copyValue != null
            }
            add(card("Giá trị gốc", sourceValue), 0)
            add(targetPicker)
            add(card("Kết quả", converted))
            add(copy)
            targetPicker.setOnClickListener {
                if (active()) owner.chooseMenu(targetPicker, "Đơn vị đích", choices.map { it.symbol }, choices.indexOf(target)) { i ->
                    if (active() && i in choices.indices) { target = choices[i]; render() }
                }
            }
            copy.setOnClickListener {
                if (active() && !privateTab) copyValue?.let {
                    (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                        ?.setPrimaryClip(ClipData.newPlainText("Smart Action", it))
                }
            }
            cleanup += { copyValue = null; sourceValue.text = ""; converted.text = "" }
            render()
        }

        fun buildCalendar(event: SmartCalendar.Event) {
            val zone = ZoneId.systemDefault()
            val timing = event.timing(zone)
            val date = event.date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", languageLocale))
            val time = event.time?.format(DateTimeFormatter.ofPattern("HH:mm", languageLocale))
            add(card("Ngày đã nhận diện", value(date, 24f)), 0)
            add(card("Thời gian", value(time ?: "Cả ngày", 22f, true)))
            if (time != null) add(label("Múi giờ: ${zone.id} · Thời lượng mặc định 1 giờ", 13f, true), 8)
            val status = label("", 13f, true).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                visibility = View.GONE
            }
            if (privateTab) {
                add(label("Không chuyển dữ liệu sang ứng dụng Lịch trong tab riêng tư.", 13f, true))
            } else if (timing == null) {
                add(label("Giờ này không xác định duy nhất trong múi giờ hiện tại.", 13f, true))
            } else {
                add(label("Kiểm tra ngày và giờ trước khi lưu. Summit không tự tạo sự kiện.", 13f, true), 8)
                val launch = button("Mở ứng dụng Lịch")
                add(launch)
                launch.setOnClickListener {
                    if (!active() || isPrivate()) return@setOnClickListener
                    val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
                        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, timing.beginMillis)
                        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, timing.endMillis)
                        putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, timing.allDay)
                    }
                    try {
                        activity.startActivity(intent)
                        owner.dismiss()
                    } catch (_: android.content.ActivityNotFoundException) {
                        status.text = "Không tìm thấy ứng dụng Lịch tương thích."
                        status.visibility = View.VISIBLE
                    } catch (_: SecurityException) {
                        status.text = "Không thể mở ứng dụng Lịch."
                        status.visibility = View.VISIBLE
                    }
                }
                add(status, 8)
            }
        }

        fun buildMaps(address: String) {
            val addressValue = value(address, 20f, true)
            add(card("Địa chỉ đã nhận diện", addressValue), 0)
            cleanup += { addressValue.text = "" }
            if (privateTab) {
                add(label("Không chuyển địa chỉ sang ứng dụng bản đồ trong tab riêng tư.", 13f, true))
                return
            }
            add(label("Kiểm tra địa chỉ trước khi mở. Ứng dụng bản đồ sẽ tìm vị trí; Summit không xác minh tọa độ.", 13f, true), 8)
            val launch = button("Mở bản đồ")
            val status = label("", 13f, true).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                visibility = View.GONE
            }
            add(launch); add(status, 8)
            launch.setOnClickListener {
                if (!active() || isPrivate()) return@setOnClickListener
                // Encode the entire address as one query; never treat selection as an arbitrary URI.
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(address)))
                try {
                    activity.startActivity(intent)
                    owner.dismiss()
                } catch (_: android.content.ActivityNotFoundException) {
                    status.text = "Không tìm thấy ứng dụng bản đồ tương thích."
                    status.visibility = View.VISIBLE
                } catch (_: SecurityException) {
                    status.text = "Không thể mở ứng dụng bản đồ."
                    status.visibility = View.VISIBLE
                }
            }
            cleanup += { launch.setOnClickListener(null) }
        }

        fun buildNotes(note: String) {
            val noteValue = value(note, 20f)
            add(card("Nội dung ghi chú", noteValue), 0)
            cleanup += { noteValue.text = "" }
            if (privateTab) {
                add(label("Không chuyển nội dung sang ứng dụng ghi chú trong tab riêng tư.", 13f, true))
                return
            }
            add(label("Kiểm tra nội dung trước khi chuyển sang ứng dụng ghi chú. Summit không tự lưu ghi chú.", 13f, true), 8)
            val launch = button("Tạo ghi chú")
            val fallback = button("Chọn ứng dụng để chia sẻ").apply { visibility = View.GONE }
            val status = label("", 13f, true).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                visibility = View.GONE
            }
            add(launch); add(status, 8); add(fallback)
            launch.setOnClickListener {
                if (!active() || isPrivate()) return@setOnClickListener
                // The documented text-note intent carries content, not an arbitrary URI.
                val intent = Intent("com.google.android.gms.actions.CREATE_NOTE").apply {
                    type = "text/plain"
                    putExtra("com.google.android.gms.actions.extra.TEXT", note)
                }
                try {
                    activity.startActivity(intent)
                    owner.dismiss()
                } catch (_: android.content.ActivityNotFoundException) {
                    status.text = "Ứng dụng ghi chú chưa hỗ trợ mở trực tiếp. Bạn có thể chọn ứng dụng để chia sẻ nội dung."
                    status.visibility = View.VISIBLE
                    fallback.visibility = View.VISIBLE
                } catch (_: SecurityException) {
                    status.text = "Không thể mở ứng dụng ghi chú."
                    status.visibility = View.VISIBLE
                    fallback.visibility = View.VISIBLE
                }
            }
            fallback.setOnClickListener {
                if (!active() || isPrivate()) return@setOnClickListener
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, note)
                }
                try {
                    activity.startActivity(Intent.createChooser(send, "Chọn ứng dụng ghi chú"))
                    owner.dismiss()
                } catch (_: android.content.ActivityNotFoundException) {
                    status.text = "Không tìm thấy ứng dụng nhận văn bản."
                } catch (_: SecurityException) {
                    status.text = "Không thể chia sẻ nội dung."
                }
            }
            cleanup += { launch.setOnClickListener(null); fallback.setOnClickListener(null) }
        }

        fun buildCurrency(initialText: String) {
            val amount = SmartCurrency.parse(initialText)
            val targetCode = if (amount?.code == "VND") "USD" else "VND"
            fun format(value: BigDecimal, digits: Int = 2) = NumberFormat.getNumberInstance(languageLocale).apply {
                maximumFractionDigits = digits
            }.format(value)
            val currencyResult = value("…", 28f, true).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            val rateDetail = label("", 14f, true)
            val rateTime = label("", 12f, true)
            val currencyCopy = button("Sao chép kết quả").apply {
                isEnabled = false; alpha = .45f
                if (privateTab) visibility = View.GONE
            }
            var copyValue: String? = null
            val sourceValue = value(amount?.let { "${format(it.value)} ${it.code}" } ?: "Không phải một số tiền hợp lệ", 24f)
            add(card("Số tiền gốc", sourceValue), 0)
            add(card("Quy đổi sang $targetCode", currencyResult))
            add(rateDetail, 8); add(rateTime, 4)
            val attribution = label("Rates By Exchange Rate API", 12f, true).apply {
                minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
                setOnClickListener {
                    if (active()) runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SmartCurrencyRates.ATTRIBUTION))) }
                }
            }
            add(currencyCopy); add(attribution, 4)
            currencyCopy.setOnClickListener {
                if (active() && !privateTab) copyValue?.let {
                    (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                        ?.setPrimaryClip(ClipData.newPlainText("Smart Action", it))
                }
            }
            fun startCurrency() {
                if (!active()) return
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
                                "1 ${selectedAmount.code} ≈ ${format(rate, if (rate.abs() < BigDecimal("0.01")) 8 else 4)} $targetCode"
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
            cleanup += { copyValue = null; sourceValue.text = ""; currencyResult.text = "" }
            onStart = { startCurrency() }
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
