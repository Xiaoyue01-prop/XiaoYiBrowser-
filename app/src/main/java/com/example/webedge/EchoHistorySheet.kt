package com.example.webedge

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Local history search, using the same solid sheet and palette as the other Sense tools. */
internal class EchoHistorySheet(
    private val activity: Activity,
    private val store: Store,
    private val density: Float,
    isNight: () -> Boolean,
    foreground: Int,
    accent: Int,
    private val allowed: () -> Boolean,
    private val openUrl: (String) -> Unit
) {
    private val sheet = BrowserBottomSheet(activity, density, isNight, foreground, accent, secureContent = true)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private fun dp(value: Int) = (density * value + 0.5f).toInt()
    private fun fill(color: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
    }
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun label(size: Float, bold: Boolean = false) = TextView(activity).apply {
        textSize = size
        if (bold) typeface = medium
    }
    private fun icon() = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private fun hideKeyboard(view: View) {
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(view.windowToken, 0)
    }
    private fun emphasized(value: String, ranges: List<IntRange>, color: Int): CharSequence {
        if (ranges.isEmpty()) return value
        return SpannableString(value).apply {
            for (range in ranges) {
                setSpan(StyleSpan(Typeface.BOLD), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(color), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private data class Result(val entry: Entry, val host: String, val snippet: EchoResultText.Snippet?, val bodyMatch: Boolean)

    private fun dateLabel(time: Long): String {
        val today = Calendar.getInstance()
        val day = Calendar.getInstance().apply { timeInMillis = time }
        fun sameDay() = today.get(Calendar.YEAR) == day.get(Calendar.YEAR) &&
            today.get(Calendar.DAY_OF_YEAR) == day.get(Calendar.DAY_OF_YEAR)
        if (sameDay()) return "Hôm nay"
        today.add(Calendar.DAY_OF_YEAR, -1)
        if (sameDay()) return "Hôm qua"
        return SimpleDateFormat("dd/MM/yyyy", Locale.forLanguageTag("vi-VN")).format(Date(time))
    }

    private inner class ResultRow : LinearLayout(this@EchoHistorySheet.activity) {
        private val surface = row()
        private val badge = label(17f, true).apply { gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        private val title = label(15f, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        private val metadata = label(12f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        private val excerpt = label(13f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(dp(2).toFloat(), 1f) }
        private val arrow = icon()
        init {
            orientation = VERTICAL
            setPadding(0, 0, 0, dp(8))
            surface.setPadding(dp(13), dp(12), dp(12), dp(12))
            surface.gravity = Gravity.TOP
            surface.minimumHeight = dp(72)
            surface.isDuplicateParentStateEnabled = true
            addView(surface, LayoutParams(-1, -2))
            surface.addView(badge, LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(11) })
            val details = column()
            surface.addView(details, LayoutParams(0, -2, 1f))
            details.addView(title, LayoutParams(-1, -2))
            details.addView(metadata, LayoutParams(-1, -2).apply { topMargin = dp(3) })
            details.addView(excerpt, LayoutParams(-1, -2).apply { topMargin = dp(7) })
            surface.addView(arrow, LayoutParams(dp(16), dp(16)).apply { gravity = Gravity.CENTER_VERTICAL; marginStart = dp(8) })
        }
        fun bind(result: Result, query: String, tone: Int?) {
            val primary = GlassSystem.pagePrimaryText(tone)
            val secondary = GlassSystem.pageSecondaryText(tone)
            surface.background = RippleDrawable(ColorStateList.valueOf(GlassSystem.pageDividerColor(tone)),
                fill(SenseSheetStyle.cardColor(tone), 20), null)
            badge.background = fill(GlassSystem.pageSheetButtonColor(tone), 12)
            badge.setTextColor(primary)
            badge.text = result.host.firstOrNull()?.uppercaseChar()?.toString() ?: "•"
            title.setTextColor(primary)
            val name = result.entry.title.ifBlank { result.entry.url }
            title.text = emphasized(name, EchoResultText.highlights(name, query), primary)
            metadata.setTextColor(secondary)
            metadata.text = "${result.host} · ${dateLabel(result.entry.time)}"
            excerpt.setTextColor(secondary)
            excerpt.visibility = if (result.snippet != null || result.bodyMatch) View.VISIBLE else View.GONE
            excerpt.text = result.snippet?.let { emphasized(it.text, it.matches, primary) }
                ?: if (result.bodyMatch) "Khớp trong nội dung đã đọc" else ""
            arrow.setImageDrawable(PathIcon(Icons.ARROW_FORWARD, secondary))
        }
    }

    fun dismiss() = sheet.dismiss(immediate = true)

    fun show() {
        if (!allowed()) return
        var tone = GlassSystem.currentPageBackground()
        val page = column().apply {
            isFocusableInTouchMode = true
            isForceDarkAllowed = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        // This subtree owns its contrast, including spans and recycled rows.
        GlassSystem.preserveForegroundPalette(page)
        val query = MutableStateFlow("" to 0L)
        val intro = label(13f).apply { text = "Những điều từng đọc, chưa hẳn đã quên."; gravity = Gravity.CENTER }
        page.addView(intro, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        val search = row().apply { minimumHeight = dp(52); setPadding(dp(14), 0, dp(4), 0) }
        val searchIcon = icon()
        search.addView(searchIcon, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(9) })
        val input = EditText(activity).apply {
            hint = "Tìm từ khóa, tiêu đề, trang web"
            textSize = 15f
            setSingleLine(true)
            background = null
            setPadding(0, dp(8), 0, dp(8))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters = arrayOf(InputFilter.LengthFilter(200))
            isSaveEnabled = false
            setOnEditorActionListener { view, action, _ ->
                if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
                hideKeyboard(view)
                view.clearFocus()
                page.requestFocus()
                true
            }
        }
        search.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        val clear = icon().apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = "Xóa từ khóa"
            setPadding(dp(14), dp(14), dp(14), dp(14))
            visibility = View.INVISIBLE
            setOnClickListener { input.text.clear() }
        }
        AnimationSystem.press(clear, Constants.PRESS_SCALE_BTN)
        search.addView(clear, LinearLayout.LayoutParams(dp(48), dp(48)))
        page.addView(search, LinearLayout.LayoutParams(-1, -2))
        val count = label(12f, true).apply {
            text = "Đang tải ký ức…"
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        page.addView(count, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18); bottomMargin = dp(9); marginStart = dp(4) })
        val rows = object : BaseAdapter() {
            var entries: List<Result> = emptyList()
            var currentRequest = "" to 0L
            override fun getCount() = entries.size
            override fun getItem(position: Int) = entries[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (convertView as? ResultRow ?: ResultRow()).apply { bind(getItem(position), currentRequest.first, tone) }
        }
        val results = ListView(activity).apply {
            adapter = rows
            divider = null
            dividerHeight = 0
            setSelector(android.R.color.transparent)
            cacheColorHint = Color.TRANSPARENT
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
            setOnItemClickListener { _, _, position, _ ->
                val entry = rows.entries.getOrNull(position)?.entry
                if (allowed() && rows.currentRequest == query.value && entry != null && store.hasEchoVisit(entry)) {
                    hideKeyboard(input)
                    dismiss()
                    openUrl(entry.url)
                }
            }
        }
        val emptyIcon = icon()
        val emptyTitle = label(16f, true).apply { gravity = Gravity.CENTER }
        val emptyDetail = label(13f).apply { gravity = Gravity.CENTER; setLineSpacing(dp(3).toFloat(), 1f) }
        val empty = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(24), dp(20), dp(18))
            visibility = View.GONE
            addView(emptyIcon, LinearLayout.LayoutParams(dp(52), dp(52)).apply { bottomMargin = dp(13) })
            emptyIcon.setPadding(dp(13), dp(13), dp(13), dp(13))
            addView(emptyTitle, LinearLayout.LayoutParams(-1, -2))
            addView(emptyDetail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        val content = FrameLayout(activity).apply {
            addView(results, FrameLayout.LayoutParams(-1, -1))
            addView(empty, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        }
        page.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        // Keep the privacy footer out of the way while typing or in a short landscape window.
        val privacy = row().apply { gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0) }
        val shield = icon()
        val privacyText = label(11f).apply { text = "Dữ liệu tìm kiếm chỉ ở trên thiết bị" }
        privacy.addView(shield, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) })
        privacy.addView(privacyText, LinearLayout.LayoutParams(-2, -2))
        // Last child is the standard inset recipient of BrowserBottomSheet.
        page.addView(privacy, LinearLayout.LayoutParams(-1, -2))
        page.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) {
                val short = bottom - top < dp(360)
                intro.visibility = if (short) View.GONE else View.VISIBLE
                // Retain the footer container to receive system-bar padding even when its contents hide.
                shield.visibility = if (short) View.GONE else View.VISIBLE
                privacyText.visibility = if (short) View.GONE else View.VISIBLE
            }
        }
        fun paint(color: Int?) {
            tone = color
            val primary = GlassSystem.pagePrimaryText(color)
            val secondary = GlassSystem.pageSecondaryText(color)
            search.background = fill(SenseSheetStyle.cardColor(color), 28)
            searchIcon.setImageDrawable(PathIcon(Icons.SEARCH, secondary))
            clear.setImageDrawable(PathIcon(Icons.CLOSE, secondary))
            input.setTextColor(primary)
            input.setHintTextColor(secondary)
            input.textCursorDrawable?.setTint(primary)
            listOf(intro, count, emptyDetail, privacyText).forEach { it.setTextColor(secondary) }
            emptyTitle.setTextColor(primary)
            emptyIcon.background = fill(SenseSheetStyle.cardColor(color), 18)
            emptyIcon.setImageDrawable(PathIcon(if (query.value.first.isBlank()) Icons.HISTORY else Icons.SEARCH, primary))
            shield.setImageDrawable(PathIcon(Icons.SHIELD, secondary))
            rows.notifyDataSetChanged()
        }
        input.doAfterTextChanged {
            val next = it?.toString().orEmpty()
            if (query.value.first == next) return@doAfterTextChanged
            query.value = next to (query.value.second + 1L)
            clear.visibility = if (next.isEmpty()) View.INVISIBLE else View.VISIBLE
            // Keep the layout stable while typing; the click guard rejects stale rows.
            count.text = "Đang tìm…"
            results.alpha = .45f
            empty.visibility = View.GONE
        }
        paint(tone)
        page.requestFocus()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        sheet.show("Dư âm", page, onDismiss = { scope.cancel() }, onPageToneChanged = ::paint)
        if (!sheet.isShowing) {
            scope.cancel()
            return
        }
        scope.launch {
            combine(store.echoHistoryEntries(), store.echoHistoryPresentation, query) { history, index, request ->
                val text = request.first
                val matches = withContext(Dispatchers.Default) {
                    EchoHistorySearch.find(history, index.folded, text).map { entry ->
                        val host = runCatching { URI(entry.url).host }.getOrNull().orEmpty().removePrefix("www.").ifBlank { entry.url }
                        val body = index.original[EchoHistorySearch.visit(entry)].orEmpty()
                        val snippet = EchoResultText.snippet(body, text)
                        val bodyMatch = snippet == null && text.isNotBlank() && EchoHistorySearch.find(listOf(entry), emptyMap(), text).isEmpty()
                        Result(entry, host, snippet, bodyMatch)
                    }
                }
                matches to request
            }.collect { (matches, request) ->
                val text = request.first
                if (!allowed()) {
                    dismiss()
                    return@collect
                }
                if (query.value != request) return@collect
                val changedQuery = rows.currentRequest != request
                rows.currentRequest = request
                rows.entries = matches.filter { store.hasEchoVisit(it.entry) }
                rows.notifyDataSetChanged()
                if (changedQuery) results.setSelection(0)
                count.text = if (text.isBlank()) "Đã ghé thăm · ${rows.count} trang" else "${rows.count} kết quả"
                emptyTitle.text = if (text.isBlank()) "Chưa có ký ức" else "Không tìm thấy kết quả"
                emptyDetail.text = if (text.isBlank()) "Những trang bạn ghé thăm sẽ xuất hiện ở đây."
                    else "Thử một từ khóa ngắn hơn hoặc một từ bạn nhớ trong bài viết."
                emptyIcon.setImageDrawable(PathIcon(if (text.isBlank()) Icons.HISTORY else Icons.SEARCH, GlassSystem.pagePrimaryText(tone)))
                empty.visibility = if (rows.count == 0) View.VISIBLE else View.GONE
                results.alpha = 1f
                results.visibility = if (rows.count == 0) View.INVISIBLE else View.VISIBLE
            }
        }
    }
}
