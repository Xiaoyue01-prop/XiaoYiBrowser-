package com.example.webedge

import android.app.Activity
import android.webkit.WebView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import org.json.JSONObject
import org.json.JSONTokener
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.dynamicanimation.animation.DynamicAnimation

/** Manage Notify Me subscriptions and delivery settings. */
internal class NotifyMeSheetController(
    private val activity: Activity,
    private val density: Float,
    isNight: () -> Boolean,
    foreground: Int,
    private val accent: Int,
    private val isPrivate: () -> Boolean,
    private val toast: (String) -> Unit,
    private val webView: () -> WebView,
    private val openInNewTab: (String) -> Unit,
) {
    // Use the standard overlay header and top gradient, just like the other browser sheets.
    private val sheet = BrowserBottomSheet(activity, density, isNight, foreground, accent)
    private val tones = mutableListOf<(Int?) -> Unit>()
    private fun dp(value: Int) = (value * density + .5f).toInt()
    private fun allowed(): Boolean {
        if (!isPrivate() && !activity.isFinishing && !activity.isDestroyed) return true
        toast("Notify Me không khả dụng trong tab riêng tư")
        return false
    }
    fun dismiss() {
        sheet.dismiss(immediate = true)
        tones.clear()
    }
    fun showForPage(url: String, title: String?) = showUnified(url, title, 0)
    fun showDashboard(url: String, title: String?) = showUnified(url, title, 1)

    private fun begin(): LinearLayout {
        sheet.dismiss(immediate = true)
        tones.clear()
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(22))
            isFocusableInTouchMode = true
            requestFocus()
        }
    }
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private fun add(parent: LinearLayout, view: View, top: Int = 0) {
        parent.addView(view, view.sheetItemParams().apply { topMargin = dp(top) })
    }
    private fun label(value: String, size: Float, secondary: Boolean = false, bold: Boolean = false) = TextView(activity).apply {
        text = value
        textSize = size
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val update: (Int?) -> Unit = { color -> setTextColor(if (secondary) GlassSystem.pageSecondaryText(color) else GlassSystem.pagePrimaryText(color)) }
        update(GlassSystem.currentPageBackground())
        tones += update
    }
    private fun surface(view: View, radius: Int = 20) {
        val drawable = GradientDrawable().apply { cornerRadius = dp(radius).toFloat() }
        view.background = drawable
        val update: (Int?) -> Unit = { color ->
            drawable.setColor(SenseSheetStyle.cardColor(color))
        }
        update(GlassSystem.currentPageBackground())
        tones += update
    }
    private fun card() = column().apply {
        clipChildren = false
        clipToPadding = false
        setPadding(dp(15), dp(14), dp(15), dp(14))
        surface(this)
    }
    private fun icon(path: String): ImageView = ImageView(activity).apply {
        val update: (Int?) -> Unit = { color -> setImageDrawable(PathIcon(path, GlassSystem.pagePrimaryText(color))) }
        update(GlassSystem.currentPageBackground())
        tones += update
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private fun divider(parent: LinearLayout) {
        val line = View(activity)
        val update: (Int?) -> Unit = { color -> line.setBackgroundColor(GlassSystem.pageDividerColor(color)) }
        update(GlassSystem.currentPageBackground())
        tones += update
        parent.addView(line, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(10) })
    }
    private fun button(
        value: String, primary: Boolean = false, inRow: Boolean = false, action: () -> Unit
    ): TextView = (if (inRow) TextView(activity) else SheetActionButton(activity)).apply {
        text = value
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        minHeight = dp(48)
        if (primary) {
            // Own both foreground and background. Do not register the generic label tone
            // callback, which would replace the enabled/disabled text palette.
            GlassSystem.preserveForegroundPalette(this)
            isForceDarkAllowed = false
            backgroundTintList = null
            val states = arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf())
            var appliedDark: Boolean? = null
            val update: (Int?) -> Unit = { color ->
                val dark = GlassSystem.isDarkPage(color)
                if (appliedDark != dark) {
                    val fill = ColorStateList(states, intArrayOf(
                        if (dark) Color.rgb(63, 65, 73) else Color.rgb(224, 225, 230),
                        if (dark) Color.WHITE else Color.rgb(25, 26, 30)
                    ))
                    setActionSurface(GlassSystem.localControlBackground(density, PILL_RADIUS_DP, fill))
                    foreground = null
                    backgroundTintList = null
                    setTextColor(ColorStateList(states, intArrayOf(
                        if (dark) Color.rgb(202, 204, 212) else Color.rgb(82, 82, 88),
                        if (dark) Color.rgb(25, 26, 30) else Color.WHITE
                    )))
                    if (inRow) setPadding(dp(12), dp(10), dp(12), dp(10))
                    refreshDrawableState()
                    appliedDark = dark
                }
            }
            update(GlassSystem.currentPageBackground())
            tones += update
        } else {
            val update: (Int?) -> Unit = { color -> setTextColor(GlassSystem.pagePrimaryText(color)) }
            update(GlassSystem.currentPageBackground())
            tones += update
            setActionSurface(GlassSystem.sheetControlBackground(density))
        }
        if (inRow) setPadding(dp(12), dp(10), dp(12), dp(10))
        setOnClickListener { if (allowed()) action() }
        AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
    }
    private fun toggle(parent: LinearLayout, title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val r = row()
        val text = column().apply {
            addView(label(title, 15f, bold = true))
        }
        r.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        val switch = GlassSystem.GlassSwitch(activity, density, GlassSystem.isDarkPage(), accent, checked, onChange)
        switch.contentDescription = title
        tones += { color -> switch.setTone(GlassSystem.isDarkPage(color)) }
        r.addView(switch, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        add(parent, InlineHelp.wrap(r, title, label(detail, 12f, true)))
    }
    private class ExpandableCard(
        val view: LinearLayout,
        private val chevron: View,
        private val detailWrap: FrameLayout,
        private val detailContent: LinearLayout,
        private val slidePx: Float,
    ) {
        var isExpanded: Boolean = false
            private set
        private var heightAnim: AnimationSystem.FloatSpringHandle? = null

        fun setExpanded(on: Boolean, animate: Boolean) {
            if (isExpanded == on && animate) return
            isExpanded = on
            heightAnim?.cancel()
            heightAnim = null
            if (animate) {
                AnimationSystem.spring(chevron, DynamicAnimation.ROTATION, if (on) 180f else 0f, AnimationSystem.SETTLE)
            } else {
                AnimationSystem.cancel(chevron, DynamicAnimation.ROTATION)
                chevron.rotation = if (on) 180f else 0f
            }
            val lp = detailWrap.layoutParams
            val width = (view.width - view.paddingLeft - view.paddingRight).takeIf { it > 0 } ?: 0
            if (!animate || width <= 0 || lp == null) {
                AnimationSystem.cancel(detailContent)
                detailContent.alpha = if (on) 1f else 0f
                detailContent.translationY = 0f
                detailWrap.visibility = if (on) View.VISIBLE else View.GONE
                lp?.let { it.height = ViewGroup.LayoutParams.WRAP_CONTENT; detailWrap.layoutParams = it }
                return
            }
            val fromH = if (detailWrap.visibility == View.VISIBLE) detailWrap.height else 0
            if (on) {
                detailWrap.visibility = View.VISIBLE
                detailContent.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val targetH = detailContent.measuredHeight
                lp.height = fromH
                detailWrap.layoutParams = lp
                if (fromH == 0) {
                    detailContent.alpha = 0f
                    detailContent.translationY = -slidePx
                }
                AnimationSystem.fade(detailContent, 1f, AnimationSystem.QUICK)
                AnimationSystem.spring(detailContent, DynamicAnimation.TRANSLATION_Y, 0f, AnimationSystem.SETTLE)
                heightAnim = AnimationSystem.springFloat(
                    from = fromH.toFloat(),
                    to = targetH.toFloat(),
                    spec = AnimationSystem.SETTLE,
                    onUpdate = { h ->
                        val nh = h.toInt().coerceAtLeast(0)
                        if (lp.height != nh) {
                            lp.height = nh
                            detailWrap.layoutParams = lp
                        }
                    },
                    onEnd = { canceled, _, _ ->
                        if (!canceled && isExpanded) {
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            detailWrap.layoutParams = lp
                        }
                    }
                )
            } else {
                if (fromH <= 0) {
                    detailWrap.visibility = View.GONE
                    detailContent.alpha = 0f
                    detailContent.translationY = 0f
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    detailWrap.layoutParams = lp
                    return
                }
                lp.height = fromH
                detailWrap.layoutParams = lp
                AnimationSystem.fade(detailContent, 0f, AnimationSystem.QUICK)
                AnimationSystem.spring(detailContent, DynamicAnimation.TRANSLATION_Y, -slidePx, AnimationSystem.DISMISS)
                heightAnim = AnimationSystem.springFloat(
                    from = fromH.toFloat(),
                    to = 0f,
                    spec = AnimationSystem.DISMISS,
                    onUpdate = { h ->
                        val nh = h.toInt().coerceAtLeast(0)
                        if (lp.height != nh) {
                            lp.height = nh
                            detailWrap.layoutParams = lp
                        }
                    },
                    onEnd = { canceled, _, _ ->
                        if (!canceled && !isExpanded) {
                            detailWrap.visibility = View.GONE
                            detailContent.translationY = 0f
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            detailWrap.layoutParams = lp
                        }
                    }
                )
            }
        }

        fun cancel() {
            heightAnim?.cancel()
            heightAnim = null
            AnimationSystem.cancel(chevron)
            AnimationSystem.cancel(detailContent)
        }
    }

    private fun expandablePageCard(
        draft: NotifyMeDraft,
        status: String,
        initiallyExpanded: Boolean,
        onToggle: (ExpandableCard) -> Unit,
        buildDetail: (LinearLayout) -> Unit,
    ): ExpandableCard {
        val container = card()
        val r = row()
        r.addView(icon(Icons.BELL), LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(12) })
        val info = column()
        add(info, label(draft.title, 17f, bold = true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        add(info, label(draft.domain, 12f, true), 3)
        add(info, label(status, 12f, true), 5)
        r.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        val chevron = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
            val update: (Int?) -> Unit = { color -> setImageDrawable(PathIcon(Icons.CHEVRON_UP_DOWN, GlassSystem.pageSecondaryText(color))) }
            update(GlassSystem.currentPageBackground())
            tones += update
        }
        r.addView(chevron, LinearLayout.LayoutParams(dp(26), dp(26)))
        add(container, r)
        val detailContent = column().apply {
            clipChildren = false
            clipToPadding = false
        }
        buildDetail(detailContent)
        val detailWrap = FrameLayout(activity).apply {
            clipChildren = true
            clipToPadding = true
            addView(detailContent, FrameLayout.LayoutParams(-1, -2))
        }
        add(container, detailWrap)
        val expandable = ExpandableCard(container, chevron, detailWrap, detailContent, dp(8).toFloat())
        expandable.setExpanded(initiallyExpanded, animate = false)
        r.setOnClickListener { if (allowed()) onToggle(expandable) }
        AnimationSystem.press(r, Constants.PRESS_SCALE_BTN)
        return expandable
    }

    private fun settings(initial: NotifyMeDraft, onChange: (NotifyMeDraft) -> Unit): LinearLayout {
        var draft = initial
        fun change(value: NotifyMeDraft) { draft = value; onChange(value) }
        val settings = card()
        val r = row()
        r.addView(label("Chu kỳ kiểm tra", 15f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        val interval = label(intervalLabel(draft.intervalMinutes), 14f).apply {
            minHeight = dp(44); gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(8), 0)
            val updateChevron: (Int?) -> Unit = { color -> Icons.applyPickerChevron(this, density, GlassSystem.pageSecondaryText(color)) }
            updateChevron(GlassSystem.currentPageBackground())
            tones += updateChevron
            background = GlassSystem.sheetControlBackground(density)
            AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
            setOnClickListener {
                if (!allowed()) return@setOnClickListener
                val intervals = NotifyMeDraft.intervals.toList()
                val owner = AuthManager.account(activity)
                sheet.chooseMenu(this, "Chu kỳ kiểm tra", intervals.map(::intervalLabel), intervals.indexOf(draft.intervalMinutes)) { index ->
                    if (allowed() && sheet.isShowing && AuthManager.account(activity) == owner) {
                        val minutes = intervals[index]
                        change(draft.copy(intervalMinutes = minutes))
                        text = intervalLabel(minutes)
                    }
                }
            }
        }
        r.addView(interval, LinearLayout.LayoutParams(-2, -2))
        add(settings, InlineHelp.wrap(r, "Chu kỳ kiểm tra", label("Lịch nền cố định 1 giờ. Android có thể trì hoãn. Live Update luôn được yêu cầu khi có chương/tập mới nếu hệ thống hỗ trợ.", 12f, true)))
        divider(settings)
        toggle(settings, "Hybrid", "Theo dõi dự phòng khi ngoại tuyến", draft.hybrid) { change(draft.copy(hybrid = it)) }
        divider(settings)
        toggle(settings, "Instant Open", "Tải trước trang khi có chương hoặc tập mới. Cài đặt lưu trên máy này.", draft.instantOpen) {
            change(draft.copy(instantOpen = it))
        }
        return settings
    }

    /** Both menu entry points use one dialog; changing sections only replaces its content. */
    private fun showUnified(url: String, title: String?, initialTab: Int) {
        if (!allowed()) return
        val page = begin()
        page.clipChildren = false; page.clipToPadding = false
        val current = NotifyMeDraft.fromPage(url, title)
        var draft = current
        var expanded = false
        var preview: JSONObject? = null
        var registered = emptyList<NotifyWatch>()
        var blockedUploads = 0
        var listLoaded = false
        var busy = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val source = webView()
        val sheetAccount = AuthManager.account(activity)
        lateinit var redraw: () -> Unit
        fun active() = scope.isActive && !activity.isDestroyed && !activity.isFinishing && !isPrivate() && AuthManager.account(activity) == sheetAccount
        fun sourceOK(): Boolean = active() && source === webView() && source.url?.substringBefore('#') == current?.url
        fun consent(payload: JSONObject, onAllow: () -> Unit) {
            if (!active()) return
            sheet.styledDialog("Phân tích bằng AI",
                "Cho phép gửi dữ liệu trang cần thiết đến Cloudflare AI để nhận diện nội dung mới",
                "Cho phép", detail = payload.toString(2), secure = true) {
                if (active()) onAllow()
            }
        }
        fun network(action: suspend () -> Unit) {
            if (!active() || busy) return
            busy = true; redraw()
            scope.launch {
                try { action() }
                catch (e: kotlinx.coroutines.TimeoutCancellationException) { if (active()) toast("Quá thời gian đọc trang") }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (active()) toast(SummitCloud.message(e))
                }
                finally { busy = false; if (active()) redraw() }
            }
        }
        suspend fun loadLocalList() {
            val account = sheetAccount ?: return
            val (watches, initialized, blocked) = withContext(Dispatchers.IO) {
                val subject = AuthManager.subjectFor(activity, account) ?: return@withContext Triple(emptyList(), false, 0)
                val store = NotifyLocalStore.get(activity)
                Triple(store.watches(subject), store.initialized(subject), store.blockedUploads(subject))
            }
            if (active()) {
                registered = watches
                listLoaded = initialized
                blockedUploads = blocked
                redraw()
            }
        }

        fun refresh() = network {
            NotifyCatalog.refresh(activity, sheetAccount) {
                AuthManager.request(activity, sheetAccount, "/v1/watches")
            }
            loadLocalList()
            NotifyBackground.schedule(activity)
        }
        fun previewPage() {
            if (!active() || busy) return
            if (!sourceOK()) { toast("Trang đã thay đổi, hãy mở lại Notify Me"); return }
            val d = current ?: return
            if (!d.url.startsWith("https://") || java.net.URI(d.url).rawQuery != null) { toast("Chỉ hỗ trợ trang HTTPS công khai không có query"); return }
            network {
                val config = AuthManager.request(activity, sheetAccount, "/v1/config")
                // New Worker accepts public HTTPS domains; retain old Worker compatibility.
                if (!config.optBoolean("openPublicHttps", false)) {
                    val hosts = config.getJSONArray("hosts")
                    if (!(0 until hosts.length()).any { hosts.optString(it) == d.domain }) throw SummitCloud.Failure("url_not_allowed")
                }
                if (!sourceOK()) return@network
                val script = activity.assets.open("notify_me_extract.js").bufferedReader().use { it.readText() }
                val raw = withTimeout(10000L) {
                    suspendCancellableCoroutine<String?> { continuation ->
                        source.evaluateJavascript(script) { result -> if (continuation.isActive) continuation.resume(result) }
                    }
                }
                if (!sourceOK()) return@network
                val payload = runCatching { JSONTokener(raw ?: "null").nextValue() as JSONObject }.getOrNull()
                if (payload == null || payload.has("error") || payload.optString("url") != d.url || !payload.has("groups")) {
                    val reason = when {
                        payload == null -> "Không đọc được cấu trúc trang này"
                        payload.optString("error") == "private_or_unsupported_page" -> "Trang có biểu mẫu đăng nhập hoặc không hỗ trợ theo dõi công khai"
                        payload.optString("url") != d.url -> "Trang vừa đổi địa chỉ, hãy mở lại Notify Me"
                        else -> "Không tìm thấy danh sách tập/chương công khai phù hợp"
                    }
                    toast(reason); return@network
                }
                if (payload.toString().toByteArray(Charsets.UTF_8).size > 16000) {
                    toast("Dữ liệu nhận diện quá lớn, bản thử này chưa hỗ trợ trang đó"); return@network
                }
                // Consent is explicit; the exact payload remains available in expandable details.
                consent(payload) {
                    if (!sourceOK()) { toast("Trang đã thay đổi"); return@consent }
                    network {
                        val result = AuthManager.request(activity, sheetAccount, "/v1/analyze", payload)
                        if (sourceOK()) { result.getJSONObject("rule"); result.getJSONObject("ticket"); preview = result; expanded = true }
                    }
                }
            }
        }
        var expandedWatch: String? = null
        var tab = initialTab
        var lastRunLabel: TextView? = null
        fun lastRunText() = "Lần chạy nền gần nhất: ${NotifyLocalCheck.workerSummary(activity)}"
        fun runTest(afterOneMinute: Boolean) {
            NotifyBackground.runTest(activity, afterOneMinute) { message ->
                activity.runOnUiThread { if (active()) toast(message) }
            }
        }
        // One scrollable column: the glass selector is a normal item above the section body.
        // The fixed header owns its own inset; the selector scrolls with the section body.
        val scrollContent = column().apply {
            clipChildren = false
            clipToPadding = false
        }
        val body = column().apply {
            clipChildren = false
            clipToPadding = false
        }
        val scroll = ScrollView(activity).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(scrollContent, FrameLayout.LayoutParams(-1, -2))
        }
        lateinit var control: GlassSystem.SegmentedControl
        val cards = mutableListOf<ExpandableCard>()
        fun render(resetScroll: Boolean = false, slideDir: Int = 0) {
            cards.forEach { it.cancel() }
            cards.clear()
            tones.clear()
            lastRunLabel = null
            body.removeAllViews()
            when (tab) {
                0 -> {
                    val d = draft
                    if (d == null) {
                        add(body, card().apply {
                            add(this, label("Chưa có trang web", 16f, bold = true))
                            add(this, label("Mở một trang HTTP hoặc HTTPS để thiết lập theo dõi.", 13f, true), 6)
                        })
                    } else {
                        val rule = preview?.optJSONObject("rule")
                        val unit = if (rule?.optString("kind") == "episode") "Tập" else "Chương"
                        val shown = if (rule != null) d.copy(title = rule.optString("title", d.title)) else d
                        val item = expandablePageCard(
                            draft = shown,
                            status = if (rule != null) "$unit ${rule.optString("latest")} · Đã xác minh trên server" else "Chưa phân tích AI",
                            initiallyExpanded = expanded,
                            onToggle = { card ->
                                val next = !card.isExpanded
                                expanded = next
                                card.setExpanded(next, animate = true)
                            },
                        ) { detail ->
                            divider(detail)
                            if (rule != null) {
                                add(detail, label("Tên nội dung: ${rule.optString("title")}", 15f, bold = true))
                                add(detail, label("$unit ${rule.optString("latest")} · ${rule.optString("latest_url")}", 13f, true), 5)
                                add(detail, button("Phân tích lại") { if (!busy) { preview = null; previewPage(); redraw() } }.apply { isEnabled = !busy }, 8)
                            } else {
                                add(detail, InlineHelp.wrap(button(if (busy) "Đang xử lý…" else "AI phân tích", primary = true, inRow = true) { previewPage() }.apply { isEnabled = !busy }, "AI phân tích", label("AI chọn danh sách tập/chương; server kiểm tra lại trang công khai.", 13f, true)), 8)
                            }
                        }
                        cards += item
                        add(body, item.view)
                        add(body, settings(d) { draft = it }, 14)
                        val save = button("Đăng ký theo dõi trên server", primary = true) {
                            val ticket = preview?.optJSONObject("ticket") ?: return@button
                            if (!sourceOK()) { toast("Trang đã thay đổi, hãy phân tích lại"); return@button }
                            network {
                                val saved = NotifyCatalog.add(activity, sheetAccount) {
                                    AuthManager.request(activity, sheetAccount, "/v1/watches", JSONObject().put("ticket", ticket))
                                }
                                if (active()) {
                                    sheetAccount?.let {
                                        NotifyReleaseOptions(instantOpen = d.instantOpen).save(activity, it, saved.id)
                                    }
                                    loadLocalList()
                                    preview = null
                                    NotifyBackground.schedule(activity)
                                    if (activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 9041)
                                    toast("Đã đăng ký D1 · đã yêu cầu lịch nền")
                                    tab = 1; control.select(1)
                                }
                            }
                        }
                        save.isEnabled = rule != null && !busy
                        add(body, save, 14)
                    }
                }
                1 -> {
                    add(body, card().apply {
                        add(this, InlineHelp.wrap(label(if (listLoaded) "${registered.size} đã đăng ký" else "Danh sách theo dõi", 20f, bold = true), "Danh sách theo dõi", label("Đọc trên máy mỗi giờ · Android có thể trì hoãn.", 13f, true)))
                        add(this, label(lastRunText(), 13f, true).also { lastRunLabel = it }, 4)
                        if (blockedUploads > 0) {
                            add(this, label("$blockedUploads cập nhật bị máy chủ từ chối. Đồng bộ danh sách để thử lại.", 13f, true), 4)
                        }
                        if (DeveloperTools.ENABLED) {
                            add(this, button("Kiểm tra nền ngay") {
                                toast("Đã yêu cầu chạy, đợi tối đa 25 giây để xem trạng thái…")
                                runTest(afterOneMinute = false)
                            }, 8)
                            add(this, button("Thử sau 1 phút") {
                                runTest(afterOneMinute = true)
                            }, 8)
                        }
                        add(this, button(if (busy) "Đang tải…" else "Đồng bộ danh sách") { refresh() }.apply { isEnabled = !busy }, 8)
                    })
                    if (registered.isEmpty()) add(body, card().apply {
                        add(this, label(if (listLoaded) "Chưa có nội dung đăng ký" else "Chưa tải danh sách", 16f, bold = true))
                        if (!listLoaded) add(this, label("Đồng bộ danh sách một lần để bắt đầu đọc trên máy.", 13f, true), 6)
                    }, 10)
                    var activeWatchCard: ExpandableCard? = null
                    registered.forEach { saved ->
                        val url = saved.url
                        val rowDraft = NotifyMeDraft.fromPage(url, saved.title) ?: return@forEach
                        val unit = if (saved.kind == "episode") "Tập" else "Chương"
                        val status = when (saved.status) {
                            "ok" -> "đọc trên máy: ok"
                            "challenge" -> "web yêu cầu xác minh"
                            "empty" -> "chưa thấy danh sách"
                            "regressed" -> "trang đang hiện chương/tập cũ hơn"
                            "loading", "" -> "chưa đọc được danh sách"
                            else -> "lỗi đọc trên máy"
                        }
                        val initiallyOpen = expandedWatch == url
                        val item = expandablePageCard(
                            draft = rowDraft,
                            status = "$unit ${NotifyReleaseNumber.display(saved.latest)} · $status",
                            initiallyExpanded = initiallyOpen,
                            onToggle = { card ->
                                val next = !card.isExpanded
                                if (next && activeWatchCard != null && activeWatchCard !== card) {
                                    activeWatchCard?.setExpanded(false, animate = true)
                                }
                                card.setExpanded(next, animate = true)
                                activeWatchCard = if (next) card else null
                                expandedWatch = if (next) url else null
                            },
                        ) { detail ->
                            divider(detail)
                            val watchId = saved.id
                            sheetAccount?.let { account ->
                                var options = NotifyReleaseOptions.get(activity, account, watchId)
                                toggle(detail, "Instant Open", "Tải trước trang khi có chương hoặc tập mới. Lịch đọc mỗi giờ; Live Update tự động khi có tập mới.", options.instantOpen) {
                                    if (!active()) return@toggle
                                    options = options.copy(instantOpen = it)
                                    options.save(activity, account, watchId)
                                }
                            }
                            add(detail, button("Bỏ theo dõi") {
                                sheet.styledDialog("Bỏ theo dõi?", rowDraft.title, "Xóa", destructive = true, secure = true) {
                                    network {
                                        NotifyCatalog.delete(activity, sheetAccount, watchId) {
                                            AuthManager.request(activity, sheetAccount, "/v1/watches/delete", JSONObject().put("id", watchId))
                                        }
                                        sheetAccount?.let { NotifyReleaseOptions().save(activity, it, watchId) }
                                        loadLocalList()
                                        expandedWatch = null
                                    }
                                }
                            }.apply { isEnabled = !busy }, 8)
                        }
                        if (initiallyOpen) activeWatchCard = item
                        cards += item
                        add(body, item.view, 10)
                    }
                    if (DeveloperTools.ENABLED) {
                        add(body, button("Test Live Update (DEMO)") { toast(NotifyMeLiveUpdateProbe.post(activity)) }, 14)
                    }
                }
                2 -> {
                    val saved = sheetAccount?.let { NotifyReleaseInbox.list(activity, it) }.orEmpty()
                    val items = if (DeveloperTools.ENABLED) NotifyMePreviewLater.list() else emptyList()
                    if (saved.isEmpty() && items.isEmpty()) add(body, card().apply {
                        add(this, label("Chưa có nội dung xem sau", 16f, bold = true))
                        // Empty state needs no second instructional line.
                    })
                    if (sheetAccount != null) saved.forEach { item ->
                        add(body, card().apply {
                            add(this, label(item.title, 17f, bold = true))
                            add(this, label(item.label, 13f, true), 5)
                            fun remove(): Boolean {
                                if (!active()) return false
                                if (NotifyReleaseInbox.remove(activity, sheetAccount, item.id)) return true
                                toast("Chưa cập nhật được Xem sau")
                                return false
                            }
                            val actions = row()
                            actions.addView(button("Xem ngay", inRow = true) {
                                if (remove()) {
                                    dismiss()
                                    openInNewTab(item.url)
                                }
                            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
                            actions.addView(button("Xóa", inRow = true) { if (remove()) render() }, LinearLayout.LayoutParams(0, -2, 1f))
                            add(this, actions, 8)
                        }, 10)
                    }
                    items.forEach { item ->
                        add(body, card().apply {
                            add(this, label(item.title, 17f, bold = true))
                            add(this, label(item.episode + " · DEMO", 13f, true), 5)
                            val actions = row()
                            actions.addView(button("Xem ngay (DEMO)", inRow = true) {
                                NotifyMePreviewLater.remove(item.id); toast("DEMO: Đã mở mẫu, không điều hướng web"); render()
                            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
                            actions.addView(button("Xóa", inRow = true) { NotifyMePreviewLater.remove(item.id); render() }, LinearLayout.LayoutParams(0, -2, 1f))
                            add(this, actions, 8)
                        }, 10)
                    }
                }
            }
            if (resetScroll) scroll.scrollTo(0, 0)
            AnimationSystem.springSectionReveal(body, slideDir, dp(16).toFloat())
        }
        val dark = GlassSystem.isDarkPage()
        control = GlassSystem.SegmentedControl(
            context = activity, density = density, isNight = dark,
            labels = listOf("Tổng quan", "Following", "Xem sau"), initialIndex = tab,
            selectedColor = accent, normalColor = GlassSystem.pageSecondaryText(GlassSystem.currentPageBackground()),
            trackFill = GlassSystem.createSegmentedTrack(28, density, dark)
        ) { index ->
            if (allowed()) {
                val dir = if (index >= tab) 1 else -1
                tab = index
                render(resetScroll = true, slideDir = dir)
            }
        }
        // Keep the selector attached while switching sections so its glass thumb can animate.
        scrollContent.addView(control.view, LinearLayout.LayoutParams(-2, dp(48)).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(14)
        })
        scrollContent.addView(body, LinearLayout.LayoutParams(-1, -2))
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        redraw = { render() }
        render()
        page.requestFocus()
        val stopObserving = AuthManager.observeAccount(activity) {
            if (AuthManager.account(activity) != sheetAccount) {
                page.visibility = View.INVISIBLE
                sheet.dismiss(immediate = true)
            }
        }
        val stopObservingWorker = NotifyLocalCheck.observeWorker(activity) {
            if (active()) {
                lastRunLabel?.text = lastRunText()
                if (tab == 1) scope.launch { loadLocalList() }
            }
        }
        scope.launch { loadLocalList() }
        sheet.show("Notify Me", page, onDismiss = {
            cards.forEach { it.cancel() }
            cards.clear()
            AnimationSystem.cancel(body)
            stopObservingWorker(); stopObserving(); scope.cancel(); tones.clear()
        }, onPageToneChanged = { color ->
            control.applyPageTone(GlassSystem.isDarkPage(color), accent, GlassSystem.pageSecondaryText(color))
            tones.toList().forEach { it(color) }
        })
    }

    private fun intervalLabel(minutes: Int) = when (minutes) {
        30 -> "30 phút"
        60 -> "1 giờ"
        90 -> "1,5 giờ"
        180 -> "3 giờ"
        else -> "$minutes phút"
    }
}
