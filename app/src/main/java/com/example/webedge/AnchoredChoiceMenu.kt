package com.example.webedge

import android.content.Context
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import com.example.webedge.AnchoredChoiceMenuPlacement.Bounds
import eightbitlab.com.blurview.BlurTarget
import kotlin.math.roundToInt

internal class AnchoredChoiceMenu(
    private val root: FrameLayout,
    private val target: BlurTarget,
    private val density: Float,
    private val surface: View? = null
) {
    private data class Geometry(
        val viewport: Bounds,
        val anchor: Bounds,
        val surfaceTop: Int,
        val rootX: Int,
        val rootY: Int,
        val orientation: Int
    )

    private val context = root.context
    private var layer: FrameLayout? = null
    private var panel: FrameLayout? = null
    private var closing = false
    private var removeListeners: (() -> Unit)? = null

    val isShowing: Boolean get() = layer != null

    private fun dp(n: Int) = (n * density + .5f).toInt()

    // Placement follows layout, not the source button's press/rebound transform.
    // Mapping its parent in float coordinates avoids subtracting a fractional pivot
    // offset from getLocationOnScreen()'s already-rounded integer coordinates.
    private val anchorMatrix = Matrix()
    private val anchorRect = RectF()

    private fun layoutAnchorBounds(anchor: View): Bounds? {
        val parent = anchor.parent as? View ?: return null
        if (anchor.width <= 0 || anchor.height <= 0) return null
        anchorMatrix.reset()
        LiveAffineCoordinates.toGlobal(parent, anchorMatrix)
        root.transformMatrixToLocal(anchorMatrix)
        anchorRect.set(
            (anchor.left - parent.scrollX).toFloat(),
            (anchor.top - parent.scrollY).toFloat(),
            (anchor.right - parent.scrollX).toFloat(),
            (anchor.bottom - parent.scrollY).toFloat()
        )
        anchorMatrix.mapRect(anchorRect)
        return Bounds(anchorRect.left.roundToInt(), anchorRect.top.roundToInt(),
            anchorRect.right.roundToInt(), anchorRect.bottom.roundToInt())
    }

    private fun geometry(anchor: View, sourceHiddenByMorph: Boolean = false): Geometry? {
        if (!root.isAttachedToWindow || !target.isAttachedToWindow || !anchor.isShown ||
            (!sourceHiddenByMorph && anchor.alpha <= 0f) || root.width <= 0 || root.height <= 0 ||
            anchor.windowToken != root.windowToken) return null
        val visible = Rect()
        if (!anchor.getGlobalVisibleRect(visible)) return null
        val bounds = layoutAnchorBounds(anchor) ?: return null

        val insets = ViewCompat.getRootWindowInsets(root)
        val bars = insets?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val imeBottom = insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
        val window = root.rootView
        val location = IntArray(2)
        root.getLocationOnScreen(location)
        val rootX = location[0]
        val rootY = location[1]
        window.getLocationOnScreen(location)
        val windowX = location[0] - rootX
        val windowY = location[1] - rootY
        val safe = Bounds(
            maxOf(0, windowX + (bars?.left ?: 0)) + dp(12),
            maxOf(0, windowY + (bars?.top ?: 0)) + dp(12),
            minOf(root.width, windowX + window.width - (bars?.right ?: 0)) - dp(12),
            minOf(root.height, windowY + window.height - maxOf(bars?.bottom ?: 0, imeBottom)) - dp(12)
        )
        // getGlobalVisibleRect uses coordinates relative to the window's root view.
        visible.offset(windowX, windowY)
        if (!visible.intersect(safe.left - dp(12), safe.top - dp(12), safe.right + dp(12), safe.bottom + dp(12))) {
            return null
        }
        // A sheet can be translated by its detent. Keep the glass over its opaque surface.
        val surfaceTop = surface?.let {
            it.getLocationOnScreen(location)
            location[1] - rootY + dp(8)
        } ?: safe.top
        return Geometry(safe, bounds, surfaceTop, rootX, rootY,
            root.resources.configuration.orientation)
    }

    /** A measured form uses the same sheet backdrop, origin morph and dismissal as a choice list. */
    fun showForm(anchor: View, heading: String, form: View): Boolean =
        present(anchor, heading, emptyList(), -1, form) {}

    // A closed banner no longer has an attached source. Keep a non-interactive
    // layout anchor at its last button bounds for both directions of the morph.
    fun showFromBanner(rect: RectF, heading: String, labels: List<String>, onChoice: (Int) -> Unit): Boolean {
        val loc = IntArray(2).also(root::getLocationOnScreen)
        val x = rect.left.roundToInt() - loc[0]
        val y = rect.top.roundToInt() - loc[1]
        val w = rect.width().roundToInt()
        val h = rect.height().roundToInt()
        if (w <= 0 || h <= 0) return false
        val marker = View(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        root.addView(marker, FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = x
            topMargin = y
        })
        marker.layout(x, y, x + w, y + h)
        if (!show(marker, heading, labels, 0, onChoice)) {
            root.removeView(marker)
            return false
        }
        val cleanup = removeListeners
        removeListeners = {
            cleanup?.invoke()
            root.removeView(marker)
        }
        return true
    }

    /** Returns false when the caller needs its compact-layout fallback. */
    fun show(anchor: View, heading: String, labels: List<String>, selected: Int, onChoice: (Int) -> Unit): Boolean =
        present(anchor, heading, labels, selected, null, onChoice)

    private fun present(anchor: View, heading: String, labels: List<String>, selected: Int,
                        form: View?, onChoice: (Int) -> Unit): Boolean {
        dismiss()
        if (form == null && labels.isEmpty()) return false
        val initial = geometry(anchor) ?: return false
        val bounds = if (form != null) {
            val safe = initial.viewport
            val top = maxOf(initial.surfaceTop, safe.top)
            val width = minOf(dp(348), safe.right - safe.left)
            if (width < dp(120) || safe.bottom - top < dp(60)) return false
            form.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val height = minOf(form.measuredHeight, safe.bottom - top)
            val x = ((initial.anchor.left + initial.anchor.right - width) / 2).coerceIn(safe.left, safe.right - width)
            val y = ((initial.anchor.top + initial.anchor.bottom - height) / 2).coerceIn(top, safe.bottom - height)
            Bounds(x, y, x + width, y + height)
        } else {
            val paint = TextView(context).apply { textSize = 15f }.paint
            val labelWidth = labels.maxOf { paint.measureText(it).toInt() }
            AnchoredChoiceMenuPlacement.place(density, initial.viewport, initial.anchor,
                initial.surfaceTop, labelWidth, labels.size) ?: return false
        }
        val layer = FrameLayout(context).apply {
            setOnClickListener { close() }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val panel = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = heading
        }
        val blur = GlassSystem.attachSubmenuGlass(panel, target, density)
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val scroll = (if (form == null) ScrollView(context) else ElasticScrollView(context)).apply {
            isFillViewport = false
            addView(form ?: rows, ViewGroup.LayoutParams(-1, -2))
        }
        labels.forEachIndexed { i, label ->
            rows.addView(createChoiceRow(context, density, label, i == selected) {
                if (!closing && this.layer === layer) close { onChoice(i) }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        panel.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val height = bounds.bottom - bounds.top
        // Align the selected row to its control before the first visible frame.
        var panelTop = bounds.top
        var initialScroll = 0
        if (form == null) {
            rows.measure(View.MeasureSpec.makeMeasureSpec(bounds.right - bounds.left, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val center = (initial.anchor.top + initial.anchor.bottom) / 2
            val rowCenter = if (selected in labels.indices) {
                rows.paddingTop + (0 until selected).sumOf { rows.getChildAt(it).measuredHeight } +
                    rows.getChildAt(selected).measuredHeight / 2
            } else height / 2
            initialScroll = (rowCenter - height / 2).coerceIn(0, (rows.measuredHeight - height).coerceAtLeast(0))
            panelTop = (center - rowCenter + initialScroll).coerceIn(
                maxOf(initial.surfaceTop, initial.viewport.top), initial.viewport.bottom - height)
            initialScroll = (panelTop + rowCenter - center).coerceIn(0, (rows.measuredHeight - height).coerceAtLeast(0))
        }
        layer.addView(panel, FrameLayout.LayoutParams(bounds.right - bounds.left, height, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = bounds.left
            topMargin = panelTop
        })
        this.layer = layer
        this.panel = panel
        panel.alpha = 0f
        root.addView(layer, FrameLayout.LayoutParams(-1, -1))

        // Insets and translated parents can change while the root keeps the same layout size.
        val observer = root.viewTreeObserver
        val handler = root.handler
        val layoutListener = ViewTreeObserver.OnPreDrawListener {
            // The real-source morph intentionally makes the anchor transparent.
            // Keep testing layout, insets, attachment and clipping during that handoff.
            val hiddenByMorph = LiquidMotionEngine.isSourceHiddenBy(panel, anchor)
            if (geometry(anchor, sourceHiddenByMorph = hiddenByMorph) != initial) dismiss()
            true
        }
        val detachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                // The parent may be iterating its children during the detach dispatch.
                handler?.post { if (this@AnchoredChoiceMenu.layer === layer) dismiss() }
            }
        }
        observer.addOnPreDrawListener(layoutListener)
        root.addOnAttachStateChangeListener(detachListener)
        anchor.addOnAttachStateChangeListener(detachListener)
        removeListeners = {
            if (observer.isAlive) observer.removeOnPreDrawListener(layoutListener)
            root.removeOnAttachStateChangeListener(detachListener)
            anchor.removeOnAttachStateChangeListener(detachListener)
        }
        panel.doOnLayout {
            if (this.panel !== panel || closing) return@doOnLayout
            // The actual control is the seed. Hand off its press scale before the
            // morph takes ownership so the two springs cannot fight over scale.
            AnimationSystem.settlePressScaleForMorph(anchor)
            if (form == null) scroll.scrollTo(0, initialScroll)
            panel.alpha = 1f
            val started = LiquidMotionEngine.open(panel, origin = anchor,
                endCornerRadiusPx = GlassSystem.Preset.MENU_CARD.radiusDp * density, springSpec = AnimationSystem.MENU_MORPH,
                glass = blur, contentViews = { listOf<View>(scroll) }, contentStart = 0f, contentSpan = .25f)
            if (!started) {
                dismiss()
                return@doOnLayout
            }
        }
        return true
    }

    fun handleBack(): Boolean {
        if (!isShowing) return false
        close()
        return true
    }

    private fun close(after: (() -> Unit)? = null) {
        val panel = panel ?: return
        if (closing) return
        closing = true
        LiquidMotionEngine.close(panel, AnimationSystem.MENU_MORPH_CLOSE) {
            if (this.panel === panel) {
                dismiss()
                after?.invoke()
            }
        }
    }

    fun dismiss() {
        val panel = panel
        val layer = layer
        this.panel = null
        this.layer = null
        closing = false
        removeListeners?.invoke()
        removeListeners = null
        panel?.let(LiquidMotionEngine::cancel)
        layer?.let { root.removeView(it) }
    }
}

internal fun createChoiceRow(context: Context, density: Float, label: String, selected: Boolean, click: () -> Unit): View {
    fun dp(n: Int) = (n * density + .5f).toInt()
    return LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        contentDescription = if (selected) "$label, đang chọn" else label
        isSelected = selected
        isFocusable = true
        minimumHeight = dp(48)
        setPadding(dp(14), dp(4), dp(14), dp(4))
        background = context.roundedPressBackground(GlassSystem.isDarkPage(), insetHDp = 0f, insetVDp = 0f)
        addView(TextView(context).apply {
            text = label; textSize = 15f; maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            GlassSystem.setGlassTextPalette(this)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(context).apply {
            text = if (selected) "✓" else ""
            textSize = 17f; gravity = Gravity.END or Gravity.CENTER_VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            GlassSystem.setGlassTextPalette(this)
        }, LinearLayout.LayoutParams(dp(25), -2))
        setOnClickListener { click() }
    }
}
