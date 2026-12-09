package com.example.webedge

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small anchored result card. Only an explicit tap opens it or triggers a rate refresh. */
internal class SmartCurrencyPopup(private val activity: Activity) {
    private var active: PopupWindow? = null
    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density + .5f).toInt()
    private fun format(value: BigDecimal, max: Int = 2) = NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")).apply {
        maximumFractionDigits = max
    }.format(value)

    fun dismiss() { active?.dismiss(); active = null }

    fun show(host: View, anchor: Rect, amount: SmartCurrency.Amount) {
        dismiss()
        if (!host.isAttachedToWindow || activity.isFinishing || activity.isDestroyed) return
        val target = if (amount.code == "VND") "USD" else "VND"
        val primary = GlassSystem.pagePrimaryText()
        val secondary = GlassSystem.pageSecondaryText()
        val accent = if (GlassSystem.isDarkPage()) 0xFFCFBFFF.toInt() else 0xFF6245A5.toInt()
        fun label(value: String, size: Float, color: Int, weight: Int = 400) = TextView(activity).apply {
            text = value; textSize = size; setTextColor(color)
            typeface = Typeface.create(Typeface.DEFAULT, weight, false)
            setPadding(0, dp(3), 0, dp(3))
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply {
                setColor(GlassSystem.pageSurfaceColor())
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), GlassSystem.pageDividerColor())
            }
        }
        column.addView(label("Quy đổi tiền tệ", 13f, secondary, 600))
        column.addView(label("${format(amount.value)} ${amount.code}", 16f, primary, 600))
        val result = label("Đang lấy tỷ giá…", 23f, accent, 700)
        result.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        column.addView(result)
        val detail = label("", 12f, secondary)
        column.addView(detail)
        val timestamp = label("Tỷ giá tham khảo, không phải giá giao dịch.", 11f, secondary)
        column.addView(timestamp)
        val source = label("Rates By Exchange Rate API", 11f, accent).apply {
            minHeight = dp(40); gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                // A fixed attribution URL; the user's amount and browsing context are not shared.
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SmartCurrencyRates.ATTRIBUTION))) }
            }
        }
        column.addView(source)
        var copyValue: String? = null
        val copy = label("Sao chép kết quả", 14f, primary, 600).apply {
            gravity = Gravity.CENTER; minHeight = dp(44); isEnabled = false; alpha = .45f
            background = GradientDrawable().apply { setColor(GlassSystem.pageSheetButtonColor()); cornerRadius = dp(22).toFloat() }
            setOnClickListener {
                val value = copyValue ?: return@setOnClickListener
                runCatching {
                    val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Quy đổi tiền tệ", value))
                    dismiss()
                }
            }
        }
        column.addView(copy)
        val bounds = Rect(); host.getWindowVisibleDisplayFrame(bounds)
        val width = minOf(dp(286), bounds.width() - 2 * dp(8))
        if (width <= 0) return
        // Reserve a stable card height even while the asynchronous result changes.
        val scroll = android.widget.ScrollView(activity).apply { isFillViewport = false; addView(column) }
        val height = minOf(dp(280), bounds.height() - 2 * dp(8))
        if (height <= 0) return
        val popup = PopupWindow(scroll, width, height, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); isOutsideTouchable = true
            elevation = dp(8).toFloat(); inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            animationStyle = 0
        }
        val screen = IntArray(2); val window = IntArray(2)
        host.getLocationOnScreen(screen); host.getLocationInWindow(window)
        val offsetX = screen[0] - window[0]; val offsetY = screen[1] - window[1]
        val x = (anchor.centerX() - width / 2).coerceIn(bounds.left + dp(8), bounds.right - width - dp(8))
        val y = (if (anchor.bottom + dp(8) + height <= bounds.bottom) anchor.bottom + dp(8)
            else anchor.top - dp(8) - height).coerceIn(bounds.top + dp(8), bounds.bottom - height - dp(8))
        var job: Job? = null
        val owner = activity as? LifecycleOwner
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) { popup.dismiss() }
        }
        val detach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { popup.dismiss() }
        }
        popup.setOnDismissListener {
            job?.cancel()
            owner?.lifecycle?.removeObserver(observer)
            host.removeOnAttachStateChangeListener(detach)
            if (active === popup) active = null
        }
        try { popup.showAtLocation(host, Gravity.TOP or Gravity.LEFT, x - offsetX, y - offsetY) }
        catch (_: RuntimeException) { return }
        active = popup
        owner?.lifecycle?.addObserver(observer)
        host.addOnAttachStateChangeListener(detach)
        fun render(snapshot: SmartCurrencyRates.Snapshot?, loading: Boolean) {
            if (active !== popup || !popup.isShowing) return
            val value = snapshot?.let { SmartCurrency.convert(amount, target, it.rates) }
            copyValue = value?.let { "${format(it)} ${if (target == "VND") "₫" else target}" }
            result.text = copyValue?.let { "≈ $it" } ?: if (loading) "Đang lấy tỷ giá…" else "Chưa có tỷ giá"
            copy.isEnabled = copyValue != null; copy.alpha = if (copy.isEnabled) 1f else .45f
            detail.text = snapshot?.let {
                it.rates[amount.code]?.let { from ->
                    it.rates[target]?.divide(from, 8, java.math.RoundingMode.HALF_UP)?.let { rate ->
                        "1 ${amount.code} ≈ ${format(rate, 8)} $target"
                    }
                }
            } ?: if (!loading) "Kiểm tra mạng rồi thử lại." else ""
            timestamp.text = if (snapshot != null) {
                val date = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.forLanguageTag("vi-VN")).format(Date(snapshot.updated * 1000L))
                "Cập nhật $date${if (snapshot.stale()) " · Tỷ giá cũ" else ""}${if (loading) " · Đang làm mới" else ""}\nTỷ giá tham khảo."
            } else "Tỷ giá tham khảo, không phải giá giao dịch."
        }
        job = CoroutineScope(Dispatchers.Main).launch {
            val cached = SmartCurrencyRates.cached(activity)
            render(cached, cached == null || cached.stale())
            SmartCurrencyRates.schedule(activity)
            if (cached == null || cached.stale()) render(SmartCurrencyRates.refresh(activity), false)
        }
    }
}
