package com.example.webedge

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import eightbitlab.com.blurview.BlurTarget

/** Choice surfaces inside the existing sheet window. No extra Android Dialog or global underlay blur. */
internal class SheetChoiceNavigation(
    private val activity: Activity,
    private val density: Float,
    root: FrameLayout,
    target: BlurTarget,
    private val sheet: FrameLayout,
    private val parentContent: View,
    private val header: FrameLayout,
    private val title: TextView,
    private val closeButton: View,
    private val headerPx: Int
) {
    private fun dp(n: Int) = (n * density + .5f).toInt()
    private val choiceMenu = AnchoredChoiceMenu(root, target, density, surface = sheet)
    private var page: LinearLayout? = null
    private var search: EditText? = null
    private var backButton: TextView? = null
    private var animation: ValueAnimator? = null
    private var baseTitle: CharSequence = title.text
    private var baseTitleSize = title.textSize
    private var baseMaxLines = title.maxLines
    private var disposed = false
    private var backdropGlassActive = false
    private var savedParentClip: Rect? = null
    private var clipsParent = false

    fun setBackdropGlassActive(active: Boolean) {
        if (backdropGlassActive == active) return
        backdropGlassActive = active
        page?.let { child ->
            child.setBackgroundColor(pageFill())
            updateParentClip(child)
        }
    }

    private fun pageFill(color: Int? = GlassSystem.currentPageBackground()): Int =
        if (backdropGlassActive) Color.TRANSPARENT else GlassSystem.pageSurfaceColor(color)

    // Transparent pages share the backdrop; during horizontal navigation clip
    // the outgoing content at the incoming page's edge so text never overlaps.
    private fun updateParentClip(child: View) {
        if (!backdropGlassActive || animation == null) {
            restoreParentClip()
            return
        }
        if (!clipsParent) {
            savedParentClip = parentContent.clipBounds
            clipsParent = true
        }
        val edge = (child.left + child.translationX - parentContent.left -
            parentContent.translationX).toInt().coerceIn(0, parentContent.width)
        val bounds = Rect(savedParentClip ?: Rect(0, 0, parentContent.width, parentContent.height))
        bounds.right = minOf(bounds.right, maxOf(bounds.left, edge))
        parentContent.clipBounds = bounds
    }

    private fun restoreParentClip() {
        if (!clipsParent) return
        parentContent.clipBounds = savedParentClip
        savedParentClip = null
        clipsParent = false
    }
    val hasPage: Boolean get() = page != null

    private fun colorText(view: TextView) {
        // Summit's adaptive neutral palette: dark text on light, white on dark.
        GlassSystem.setGlassTextPalette(view)
    }

    fun showForm(anchor: View, heading: String, form: View): Boolean =
        !disposed && animation == null && choiceMenu.showForm(anchor, heading, form)

    fun showMenu(anchor: View, heading: String, labels: List<String>, selected: Int, onChoice: (Int) -> Unit) {
        if (disposed || labels.isEmpty() || animation != null || !anchor.isShown) return
        if (!choiceMenu.show(anchor, heading, labels, selected, onChoice)) {
            pushChoices(heading, labels, selected, onChoice)
        }
    }

    fun pushChoices(heading: String, labels: List<String>, selected: Int, onChoice: (Int) -> Unit) {
        if (disposed || page != null || animation != null || labels.isEmpty() || sheet.width <= 0) return
        choiceMenu.dismiss()
        baseTitle = title.text; baseTitleSize = title.textSize; baseMaxLines = title.maxLines
        val child = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pageFill())
            isClickable = true; isFocusableInTouchMode = true
            setPadding(dp(16), dp(10), dp(16), 0)
        }
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            clipToPadding = false
            setPadding(0, 0, 0, dp(12))
            addView(rows, ViewGroup.LayoutParams(-1, -2))
        }
        val field = EditText(activity).apply {
            hint = "Tìm kiếm"; textSize = 15f; isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setPadding(dp(14), 0, dp(14), 0)
            colorText(this)
            background = roundedDrawable(dp(16).toFloat(), GlassSystem.pageSheetButtonColor())
        }
        fun filter(query: String) {
            rows.removeAllViews()
            labels.forEachIndexed { i, label ->
                if (label.contains(query, ignoreCase = true)) rows.addView(createChoiceRow(activity, density, label, i == selected) {
                    if (animation == null && page === child) pop { onChoice(i) }
                }, LinearLayout.LayoutParams(-1, -2))
            }
            if (rows.childCount == 0) rows.addView(TextView(activity).apply {
                text = "Không tìm thấy"; textSize = 15f; gravity = Gravity.CENTER; minHeight = dp(48); colorText(this)
            })
            scroll.scrollTo(0, 0)
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { filter(s?.toString().orEmpty().trim()) }
            override fun afterTextChanged(s: Editable?) {}
        })
        child.addView(field, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(8) })
        child.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page = child; search = field
        filter("")
        val back = TextView(activity).apply {
            text = "‹"; textSize = 32f; gravity = Gravity.CENTER; colorText(this)
            background = GlassSystem.sheetControlBackground(density)
            contentDescription = "Quay lại"
            AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
            setOnClickListener { pop() }
        }
        backButton = back
        header.addView(back, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = dp(16) })
        closeButton.visibility = View.INVISIBLE
        // Only the content moves. Keep detents, grabber, window, scrim and backdrop unchanged.
        val index = sheet.indexOfChild(parentContent)
        sheet.addView(child, index + 1, FrameLayout.LayoutParams(-1, -1).apply { topMargin = headerPx })
        child.requestFocus()
        GlassSystem.observePageTone(child) { color ->
            child.setBackgroundColor(pageFill(color))
            field.background = roundedDrawable(dp(16).toFloat(), GlassSystem.pageSheetButtonColor(color))
            field.setHintTextColor(GlassSystem.pagePrimaryText(color))
        }
        child.translationX = sheet.width.toFloat()
        parentContent.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        animatePage(child, true, heading) {
            parentContent.visibility = View.INVISIBLE
            parentContent.translationX = 0f; parentContent.alpha = 1f
            if (selected >= 0) scroll.post { if (page === child) scroll.scrollTo(0, ((rows.getChildAt(selected)?.top ?: 0) - scroll.height / 3).coerceAtLeast(0)) }
        }
    }

    private fun animatePage(child: View, forward: Boolean, heading: String = "", end: () -> Unit) {
        val w = sheet.width.toFloat()
        var titleSwapped = false
        val animator = AnimationSystem.floatTimeline(
            if (forward) 0f else 1f, if (forward) 1f else 0f, 300L, PathInterpolator(.22f, .82f, .25f, 1f)
        ).apply {
            addUpdateListener {
                val p = it.animatedValue as Float
                child.translationX = (1f - p) * w
                parentContent.translationX = -.25f * w * p
                parentContent.alpha = 1f - .15f * p
                updateParentClip(child)
                val progress = if (forward) p else 1f - p
                title.alpha = kotlin.math.abs(2f * progress - 1f)
                if (!titleSwapped && progress >= .5f) {
                    titleSwapped = true
                    if (forward) {
                        title.text = heading; title.maxLines = 1
                        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17f)
                    } else {
                        title.text = baseTitle; title.maxLines = baseMaxLines
                        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, baseTitleSize)
                    }
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    if (animation !== a) return
                    animation = null; title.alpha = 1f
                    restoreParentClip()
                    if (!disposed) end()
                }
            })
        }
        animation = animator; animator.start()
    }

    private fun pop(after: (() -> Unit)? = null) {
        val child = page ?: return
        if (animation != null) return
        search?.let {
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(it.windowToken, 0)
            it.clearFocus()
        }
        parentContent.visibility = View.VISIBLE
        animatePage(child, false) {
            clearPage(); after?.invoke()
        }
    }
    private fun clearPage() {
        restoreParentClip()
        page?.let { GlassSystem.removePageToneObserver(it); sheet.removeView(it) }
        page = null; search = null
        backButton?.let { header.removeView(it) }; backButton = null
        closeButton.visibility = View.VISIBLE
        parentContent.visibility = View.VISIBLE; parentContent.translationX = 0f; parentContent.alpha = 1f
        parentContent.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        title.alpha = 1f; title.text = baseTitle; title.maxLines = baseMaxLines
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, baseTitleSize)
    }
    fun handleBack(): Boolean {
        if (choiceMenu.handleBack()) return true
        if (page != null) { pop(); return true }
        return false
    }
    fun dispose() {
        disposed = true; choiceMenu.dismiss()
        val old = animation; animation = null; old?.cancel()
        if (page != null) clearPage()
    }
}
