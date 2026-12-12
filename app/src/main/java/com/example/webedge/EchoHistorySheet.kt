package com.example.webedge

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    private fun dp(value: Int) = (density * value + 0.5f).toInt()

    fun dismiss() = sheet.dismiss(immediate = true)

    fun show() {
        if (!allowed()) return
        val primary = GlassSystem.pagePrimaryText(Color.WHITE)
        val secondary = GlassSystem.pageSecondaryText(GlassSystem.currentPageBackground())
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
            setPadding(dp(16), dp(8), dp(16), 0)
        }
        val query = MutableStateFlow("")
        val input = EditText(activity).apply {
            hint = "Tìm trong lịch sử"
            setSingleLine(true)
            setTextColor(primary)
            setHintTextColor(secondary)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters = arrayOf(InputFilter.LengthFilter(200))
            isSaveEnabled = false
            doAfterTextChanged { query.value = it?.toString().orEmpty() }
            setOnEditorActionListener { view, action, _ ->
                if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
                val ime = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                ime.hideSoftInputFromWindow(view.windowToken, 0)
                true
            }
        }
        page.addView(input, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val rows = object : BaseAdapter() {
            var entries: List<Entry> = emptyList()
                set(value) {
                    field = value
                    notifyDataSetChanged()
                }

            override fun getCount() = entries.size
            override fun getItem(position: Int) = entries[position]
            override fun getItemId(position: Int) = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView as? LinearLayout ?: LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                    addView(TextView(activity).apply {
                        textSize = 16f
                        setTextColor(primary)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(TextView(activity).apply {
                        textSize = 13f
                        setTextColor(secondary)
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                val entry = getItem(position)
                (row.getChildAt(0) as TextView).text = entry.title.ifBlank { entry.url }
                (row.getChildAt(1) as TextView).text = entry.url
                return row
            }
        }
        val empty = TextView(activity).apply {
            setTextColor(secondary)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        val results = ListView(activity).apply {
            adapter = rows
            setOnItemClickListener { _, _, position, _ ->
                val entry = rows.entries.getOrNull(position)
                if (allowed() && entry != null && store.hasEchoVisit(entry)) {
                    dismiss()
                    openUrl(entry.url)
                }
            }
        }
        page.addView(FrameLayout(activity).apply {
            addView(results, FrameLayout.LayoutParams(-1, -1))
            addView(empty, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        page.requestFocus()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        sheet.show("Dư âm", page, onDismiss = { scope.cancel() })
        if (!sheet.isShowing) {
            scope.cancel()
            return
        }
        scope.launch {
            combine(store.echoHistoryEntries(), store.echoHistoryBodies, query) { history, bodies, text ->
                val matches = withContext(Dispatchers.Default) { EchoHistorySearch.find(history, bodies, text) }
                matches to text
            }.collect { (matches, text) ->
                if (!allowed()) {
                    dismiss()
                    return@collect
                }
                if (query.value != text) return@collect
                rows.entries = matches.filter(store::hasEchoVisit)
                empty.text = if (text.isBlank()) "Chưa có lịch sử duyệt web" else "Không tìm thấy trang phù hợp"
                empty.visibility = if (rows.count == 0) View.VISIBLE else View.GONE
            }
        }
    }
}
