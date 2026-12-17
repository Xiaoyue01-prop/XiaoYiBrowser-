package com.example.webedge

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** An opaque, touch-blocking sheet over the page while real content is being prepared. */
internal class TabLoadingSurface(context: Context) : FrameLayout(context) {
    private val message = TextView(context).apply { gravity = Gravity.CENTER }
    private val retry = Button(context).apply { text = "Thử lại" }
    private val actions = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(message)
        addView(retry)
    }

    init {
        visibility = View.GONE
        isClickable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(actions, LayoutParams(-1, -2, Gravity.CENTER))
    }

    fun show(state: TabPagePresentation.Surface, dark: Boolean, onRetry: (() -> Unit)?) {
        if (state == TabPagePresentation.Surface.NONE) {
            visibility = View.GONE
            retry.setOnClickListener(null)
            return
        }
        val tone = if (dark) Color.BLACK else Color.WHITE
        setBackgroundColor(GlassSystem.pageSurfaceColor(tone))
        message.setTextColor(GlassSystem.pagePrimaryText(tone))
        message.text = when (state) {
            TabPagePresentation.Surface.SLOW -> "Trang đang mất nhiều thời gian để tải"
            TabPagePresentation.Surface.FAILED -> "Không tải được trang"
            else -> ""
        }
        actions.visibility = if (onRetry == null) View.GONE else View.VISIBLE
        retry.setOnClickListener { onRetry?.invoke() }
        visibility = View.VISIBLE
    }
}
