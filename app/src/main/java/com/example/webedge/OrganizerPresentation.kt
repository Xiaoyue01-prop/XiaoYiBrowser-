package com.example.webedge

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import android.widget.Checkable
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

/** Only presentation: the semantic grouping engine never uses these icon decisions. */
internal object OrganizerPresentation {
    fun topicIcon(name: String): String {
        val words = Normalizer.normalize(name.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").replace('đ', 'd')
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        fun has(vararg phrases: String) = phrases.any { " $words ".contains(" $it ") }
        return when {
            has("lap trinh", "programming", "code", "coding", "development", "github", "rust", "kotlin") -> Icons.ORGANIZER_CODE
            has("game", "gaming", "valorant", "fc online", "tro choi") -> Icons.ORGANIZER_GAME
            has("nau an", "am thuc", "cooking", "recipe", "food") -> Icons.ORGANIZER_COOKING
            has("bong da", "football", "soccer") -> Icons.FOOTBALL
            has("may in", "printer", "printing") -> Icons.PRINT
            has("phan cung", "build pc", "hardware", "may tinh", "computer") -> Icons.ORGANIZER_COMPUTER
            has("dien thoai", "smartphone", "huawei", "harmonyos", "magicos") -> Icons.ORGANIZER_PHONE
            has("ngoai ngu", "language", "translation", "dich") -> Icons.TRANSLATE
            has("hoc tap", "bai tap", "study", "education", "truyen", "books", "reading") -> Icons.BOOK_OPEN
            has("du lich", "travel", "flight", "khach san") -> Icons.ORGANIZER_TRAVEL
            has("thoi tiet", "weather") -> Icons.ORGANIZER_CLOUD
            has("am nhac", "music", "nhac") -> Icons.HEADPHONES
            has("phim", "video", "movie", "anime") -> Icons.VIDEO
            has("tin tuc", "news", "bao chi") -> Icons.PAGE_MENU
            has("ty gia", "gia vang", "tai chinh", "finance", "currency") -> Icons.ORGANIZER_FINANCE
            else -> Icons.ORGANIZER_FOLDER
        }
    }
}

/** 48dp accessible tap target; custom monochrome Summit check, not a platform checkbox. */
internal class OrganizerSelectionMark(
    context: Context,
    checked: Boolean,
    private val compact: Boolean = false
) : View(context), Checkable {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var marked = checked
    private var tone: Int? = GlassSystem.currentPageBackground()
    private var tick = PathIcon(Icons.CHECK, checkColor(tone))

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    private fun checkColor(color: Int?): Int =
        if (compact) GlassSystem.pagePrimaryText(color) else SenseSheetStyle.cardColor(color)

    fun setTone(color: Int?) {
        tone = color
        tick = PathIcon(Icons.CHECK, checkColor(color))
        invalidate()
    }

    override fun isChecked(): Boolean = marked

    override fun setChecked(checked: Boolean) {
        if (marked == checked) return
        marked = checked
        invalidate()
    }

    override fun toggle() = setChecked(!marked)

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.CheckBox"
        info.isCheckable = true
        info.isChecked = marked
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val x = width / 2f
        val y = height / 2f
        val radius = (if (compact) 8.5f else 10.5f) * density
        if (!marked || !compact) {
            paint.color = if (marked) GlassSystem.pagePrimaryText(tone) else GlassSystem.pageSecondaryText(tone)
            paint.style = if (marked) Paint.Style.FILL else Paint.Style.STROKE
            paint.strokeWidth = 1.5f * density
            canvas.drawCircle(x, y, radius, paint)
        }
        if (marked) {
            val half = (if (compact) 9f else 7.5f) * density
            tick.setBounds((x-half).roundToInt(), (y-half).roundToInt(), (x+half).roundToInt(), (y+half).roundToInt())
            tick.draw(canvas)
        }
    }
}

/** Animate only a card's member height (not the whole sheet, footer, or WebViews). */
internal class OrganizerGroupExpansion(
    private val panel: ViewGroup,
    private val chevron: View,
    initiallyExpanded: Boolean,
    private val onExpanded: (Boolean) -> Unit
) {
    private var animator: ValueAnimator? = null
    var expanded = initiallyExpanded
        private set

    init {
        settle(initiallyExpanded)
        panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                val old = animator
                animator = null
                old?.cancel()
                settle(expanded)
            }
        })
    }

    private fun setHeight(height: Int) {
        val lp = panel.layoutParams ?: return
        if (lp.height != height) {
            lp.height = height
            panel.layoutParams = lp
        }
    }

    private fun settle(open: Boolean) {
        panel.clipBounds = null
        setHeight(ViewGroup.LayoutParams.WRAP_CONTENT)
        panel.visibility = if (open) View.VISIBLE else View.GONE
        chevron.rotation = if (open) 180f else 0f
        chevron.contentDescription = if (open) "Thu gọn nhóm" else "Mở rộng nhóm"
    }

    fun toggle() {
        val next = !expanded
        val old = animator
        val start = if (panel.visibility != View.VISIBLE) 0
            else if (old != null) panel.layoutParams.height.coerceAtLeast(0) else panel.height
        val fromRotation = chevron.rotation
        animator = null
        old?.cancel()
        expanded = next
        onExpanded(next)
        chevron.contentDescription = if (next) "Thu gọn nhóm" else "Mở rộng nhóm"
        val parent = panel.parent as? ViewGroup
        val width = if (parent != null) parent.width - parent.paddingLeft - parent.paddingRight else 0
        if (width <= 0 || !panel.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            settle(next)
            return
        }
        panel.visibility = View.VISIBLE
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val end = if (next) panel.measuredHeight else 0
        if (start == end) {
            settle(next)
            return
        }
        setHeight(start)
        // Press animations may disable parent clipChildren. Use the panel's
        // own clip so members never paint on top of neighboring cards.
        panel.clipBounds = Rect(0, 0, width, start)
        val toRotation = if (next) 180f else 0f
        val run = AnimationSystem.floatTimeline(0f, 1f, 220L, PathInterpolator(.25f, .8f, .25f, 1f))
        animator = run
        run.addUpdateListener {
            if (animator === run) {
                val p = it.animatedValue as Float
                val height = (start + (end - start) * p).roundToInt()
                setHeight(height)
                panel.clipBounds = Rect(0, 0, width, height)
                chevron.rotation = fromRotation + (toRotation - fromRotation) * p
            }
        }
        run.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (animator !== run) return
                animator = null
                settle(next)
            }
        })
        run.start()
    }
}
