package com.example.webedge

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
            heightAnim?.cancel()
            heightAnim = null
            val lp = detail.layoutParams
            val parentW = (detail.parent as? View)?.let { it.width - it.paddingLeft - it.paddingRight }?.takeIf { it > 0 } ?: 0
            if (lp == null || parentW <= 0) {
                detail.visibility = if (expanded) View.VISIBLE else View.GONE
                detail.alpha = if (expanded) 1f else 0f
                return@setOnClickListener
            }
            val fromH = if (detail.visibility == View.VISIBLE) detail.height else 0
            if (expanded) {
                detail.visibility = View.VISIBLE
                detail.measure(
                    View.MeasureSpec.makeMeasureSpec(parentW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val targetH = detail.measuredHeight
                lp.height = fromH
                detail.layoutParams = lp
                AnimationSystem.fade(detail, 1f, AnimationSystem.QUICK)
                heightAnim = AnimationSystem.springFloat(
                    from = fromH.toFloat(),
                    to = targetH.toFloat(),
                    spec = AnimationSystem.SETTLE,
                    onUpdate = { h ->
                        val nh = h.toInt().coerceAtLeast(0)
                        if (lp.height != nh) {
                            lp.height = nh
                            detail.layoutParams = lp
                        }
                    },
                    onEnd = { canceled, _, _ ->
                        if (!canceled && expanded) {
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            detail.layoutParams = lp
                        }
                    }
                )
            } else {
                if (fromH <= 0) {
                    detail.visibility = View.GONE
                    detail.alpha = 0f
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    detail.layoutParams = lp
                    return@setOnClickListener
                }
                lp.height = fromH
                detail.layoutParams = lp
                AnimationSystem.fade(detail, 0f, AnimationSystem.QUICK)
                heightAnim = AnimationSystem.springFloat(
                    from = fromH.toFloat(),
                    to = 0f,
                    spec = AnimationSystem.DISMISS,
                    onUpdate = { h ->
                        val nh = h.toInt().coerceAtLeast(0)
                        if (lp.height != nh) {
                            lp.height = nh
                            detail.layoutParams = lp
                        }
                    },
                    onEnd = { canceled, _, _ ->
                        if (!canceled && !expanded) {
                            detail.visibility = View.GONE
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            detail.layoutParams = lp
                        }
                    }
                )
            }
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
