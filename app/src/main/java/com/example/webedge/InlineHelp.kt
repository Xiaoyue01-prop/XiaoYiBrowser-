package com.example.webedge

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Compact information affordance. The detail is not measured or exposed to accessibility until opened. */
internal object InlineHelp {
    fun button(context: Context, title: String, detail: View): TextView = TextView(context).apply {
        val size = (48 * resources.displayMetrics.density + .5f).toInt()
        text = "ⓘ"
        textSize = 17f
        gravity = Gravity.CENTER
        minWidth = size
        minHeight = size
        GlassSystem.setGlassTextPalette(this, secondary = true)
        detail.visibility = View.GONE
        detail.alpha = 0f
        contentDescription = "Giải thích: $title"
        isFocusable = true
        var expanded = false
        var heightAnim: AnimationSystem.FloatSpringHandle? = null
        detail.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                heightAnim?.cancel()
                heightAnim = null
                AnimationSystem.cancel(v)
            }
        })
        setOnClickListener {
            expanded = !expanded
            isSelected = expanded
            contentDescription = if (expanded) "Thu gọn giải thích: $title" else "Giải thích: $title"
            heightAnim = AnimationSystem.springDisclosure(detail, expanded, heightAnim) { expanded }
        }
        AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
    }

    /** The supplied row has its own title/actions; info is an independent sibling, not a toggle action. */
    fun wrap(row: View, title: String, detail: View, rowHeight: Int = -2): LinearLayout {
        val context = row.context
        val toggle = button(context, title, detail)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(row, LinearLayout.LayoutParams(0, rowHeight, 1f))
                addView(toggle, LinearLayout.LayoutParams(-2, -2))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(detail, LinearLayout.LayoutParams(-1, -2))
        }
    }

    fun text(context: Context, value: String): TextView = TextView(context).apply {
        text = value
        textSize = 12f
        val inset = (8 * resources.displayMetrics.density + .5f).toInt()
        setPadding(inset, 0, inset, inset)
        GlassSystem.setGlassTextPalette(this, secondary = true)
    }
}
