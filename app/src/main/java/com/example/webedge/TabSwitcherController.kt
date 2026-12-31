package com.example.webedge

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView

/** UI đa tab tách riêng khỏi Activity để MainActivity tập trung điều phối trình duyệt. */

// Mờ dần ở mép trên và mép dưới của lưới thẻ (kiểu Safari): thẻ trôi tới sát mép thì càng mờ,
// không bị cắt cứng. Đơn vị dp / hệ số 0–1.
class TabSwitcherController(
    private val activity: ComponentActivity,
    private val tabManager: TabManager,
    private val store: Store,
    private val hostRoot: FrameLayout,
    private val isNight: () -> Boolean,
    private val accentColor: Int,
    private val captureActiveTab: () -> Unit,
    private val onActivateTab: (TabManager.Tab) -> Unit,
    private val onCloseTab: (TabManager.Tab) -> Unit,
    private val onCreateTab: () -> Unit,
    private val shortUrl: (String) -> String,
    private val onOverlayOpened: () -> Unit = {},
    private val onOverlayClosed: () -> Unit = {},
    private val onModeChange: (Boolean) -> Boolean = { false },
    private val onReopenClosedTab: (Entry) -> Unit = {},
    /** Đóng nhiều tab một lượt (chế độ chọn); mặc định đóng lần lượt từng tab. */
    private val onCloseTabs: (List<TabManager.Tab>) -> Unit = { tabs -> tabs.forEach(onCloseTab) },
    /** Hộp thoại kính dùng chung (đặt tên / xóa nhóm thẻ) và toast của Activity. */
    private val dialogs: GlassDialogController? = null,
    private val toast: (String) -> Unit = {}
) {
    private fun menuTabsSurfaceColor(dark: Boolean): Int =
        GlassSystem.pageSurfaceColor(if (dark) Color.BLACK else Color.WHITE)

    // Owned only by the current grid. Retain no off-screen cache of filtered pages.
    private class TabCard(
        context: android.content.Context,
        val owner: TabManager.Tab,
        val previewHeight: Int,
        val shownUrl: String
    ) : LinearLayout(context) {
        private val title = owner.title
        private val url = owner.url
        private val active = owner.isActive
        private var image = owner.previewForDisplay()
        private var thumbnailView: ImageView? = null
        lateinit var previewContent: FrameLayout
        lateinit var closeButton: ImageView
        var selectionDot: FrameLayout? = null
        var pendingEnter: Runnable? = null

        fun displays(bitmap: Bitmap?): Boolean = bitmap != null && image === bitmap

        /** Replace only this card's preview content in place; never rebuild the grid. */
        fun bindThumbnail(bitmap: Bitmap): Boolean {
            if (!::previewContent.isInitialized || bitmap.isRecycled) return false
            val view = thumbnailView ?: ImageView(getContext()).also { imageView ->
                imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                imageView.setBackgroundColor(Color.TRANSPARENT)
                previewContent.addView(imageView, 0, FrameLayout.LayoutParams(-1, -1))
                thumbnailView = imageView
            }
            view.setImageBitmap(bitmap)
            image = bitmap
            return true
        }

        fun matches(tab: TabManager.Tab, height: Int, displayUrl: String): Boolean =
            owner === tab && tab.title == title && tab.url == url && tab.isActive == active &&
                height == previewHeight && shownUrl == displayUrl &&
                image === tab.previewForDisplay()

        fun cancelEnter() {
            pendingEnter?.let { removeCallbacks(it) }
            pendingEnter = null
        }
    }

    private class PendingCardThumbnail(
        val token: Long,
        val handle: ThumbnailLoadHandle<Bitmap>,
        val version: Long,
        val url: String,
        var priority: Int
    )

    private var activeThumbnailCancel: (() -> Unit)? = null

    private fun cancelActiveThumbnails() {
        val cancel = activeThumbnailCancel
        activeThumbnailCancel = null
        cancel?.invoke()
    }

    // TextView hiển thị "N tab"; cập nhật khi đóng tab mà không dựng lại bảng.
    private var countLabel: TextView? = null
    private var activeContainer: FrameLayout? = null
    internal var activatingTrace: MenuTabsTrace? = null
        private set
    internal var samplingTarget: BlurTarget? = null
        private set
    // A retained GPU display list can contain an earlier private grid. Only a
    // target that has never hosted private thumbnails may back a tool sheet.
    private var samplingTargetHasPrivateHistory = true
    internal val normalSheetSamplingTarget: BlurTarget?
        get() = samplingTarget?.takeIf { !samplingTargetHasPrivateHistory && !tabManager.isPrivateMode }
    private var activeClose: (() -> Unit)? = null
    private var activeRotationDismiss: (() -> Unit)? = null
    private var previousLightStatusBars: Boolean? = null
    private var modeControl: GlassSystem.SegmentedControl? = null

    // WebView colors can change while the grid is visible, including during tab removal.
    private var menuDark = false
    private val menuTone: Int get() = if (menuDark) Color.BLACK else Color.WHITE

    val isShowing: Boolean get() = activeContainer?.isAttachedToWindow == true
    internal val frozenStatusBarLight: Boolean? get() = if (isShowing) !menuDark else null

    fun destroy() {
        cancelActiveThumbnails()
        GlassSystem.releaseMenuTabsTone(this, animate = false)
        closedTabsSheet.dismiss(immediate = true)
        activeClose = null
        activeRotationDismiss = null
        modeControl = null
        previousLightStatusBars?.let { wasLight ->
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                .isAppearanceLightStatusBars = wasLight
        }
        previousLightStatusBars = null
        val container = activeContainer ?: return
        activeContainer = null
        LiquidMotionEngine.cancel(container)
        if (container.parent === hostRoot) hostRoot.removeView(container)
    }

    fun close() { activeClose?.invoke() }

    fun dismissForRotation() {
        activeRotationDismiss?.invoke()
    }

    /** Nút ✓ kiểu Safari: tròn đặc màu nhấn, dấu tick trắng đậm, to hơn các nút khác. */
    private fun createDoneButton(onClick: () -> Unit): FrameLayout {
        val button = FrameLayout(activity).apply {
            background = ovalDrawable(accentColor)
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true
            contentDescription = "Xong"
        }
        button.addView(ImageView(activity).apply {
            setImageDrawable(StrokeGlyph(StrokeGlyph.Kind.CHECK, Color.WHITE, dp(3).toFloat()))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }, FrameLayout.LayoutParams(-1, -1))
        button.setOnClickListener { onClick() }
        AnimationSystem.attachGlassPress(button)
        return button
    }

    private fun createCircleIconButton(
        target: BlurTarget,
        symbol: String,
        iconColor: Int,
        fillColor: Int,
        strokeColor: Int,
        iconTextSize: Float,
        onLongClick: ((View) -> Unit)? = null,
        longClickEnabled: () -> Boolean = { true },
        onClick: () -> Unit
    ): FrameLayout {
        val button = FrameLayout(activity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fillColor)
                if (strokeColor != Color.TRANSPARENT) setStroke(dp(1), strokeColor)
            }
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true
        }
        // Frosted-glass inset layer: keep the outer oval border visible and let the
        // parent remain unclipped so the press animation can expand smoothly.
        button.addView(GlassSystem.createBlurView(
            activity, target, GlassSystem.Preset.TABS_BUTTON,
            activity.resources.displayMetrics.density, menuDark, rim = false
        ).apply {
            background = ovalDrawable(fillColor)
            clipToOutline = true
            isClickable = false
            isFocusable = false
        }, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(dp(1), dp(1), dp(1), dp(1))
        })
        // Dấu + vẽ nét đậm cùng độ dày và cỡ với dấu ✓ của nút Xong.
        button.addView(ImageView(activity).apply {
            setImageDrawable(StrokeGlyph(StrokeGlyph.Kind.PLUS, iconColor, dp(3).toFloat()))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }, FrameLayout.LayoutParams(-1, -1))
        button.setOnClickListener { onClick() }
        if (onLongClick != null) {
            button.setOnLongClickListener {
                if (!longClickEnabled()) return@setOnLongClickListener false
                it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                onLongClick(it)
                true
            }
        }
        AnimationSystem.attachGlassPress(button)
        return button
    }

    // Sheet "Tab đã đóng gần đây" (giữ lâu nút +); dùng chung khung với các sheet công cụ khác của menu.
    private val closedTabsSheet by lazy {
        BrowserBottomSheet(
            activity, activity.resources.displayMetrics.density, { menuDark },
            GlassSystem.pagePrimaryText(menuTone), accentColor
        )
    }

    /**
     * Hiện bottom sheet các tab thường đã đóng gần đây; chạm một mục để mở lại qua [onPick].
     * Ở chế độ riêng tư không hiện gì vì tab riêng tư không bao giờ được ghi lại.
     */
    private fun showClosedTabsSheet(onPick: (Entry) -> Unit) {
        if (tabManager.isPrivateMode) return
        val dark = menuDark
        val primary = GlassSystem.pagePrimaryText(menuTone)
        val secondary = GlassSystem.pageSecondaryText(menuTone)

        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(22))
        }
        val scroll = ScrollView(activity).apply {
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun label(text: String, sizeSp: Float, color: Int) = TextView(activity).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
        }

        fun render() {
            body.removeAllViews()
            val entries = store.closedTabs()
            if (entries.isEmpty()) {
                body.addView(label("Chưa có tab nào đã đóng gần đây", 15f, secondary).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(48), dp(8), dp(48))
                }, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
                return
            }
            entries.forEach { entry ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    background = activity.roundedPressBackground(dark)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        closedTabsSheet.dismiss()
                        onPick(entry)
                    }
                }
                row.addView(label(entry.title.ifBlank { entry.url }, 16f, primary))
                row.addView(label(shortUrl(entry.url), 13f, secondary))
                AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
                body.addView(row, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            body.addView(label("Xóa danh sách", 16f, Theme.DANGER_RED).apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(16), dp(14), dp(16))
                background = activity.roundedPressBackground(dark)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    store.clearClosedTabs()
                    render()
                }
            }, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        render()
        closedTabsSheet.show("Tab đã đóng gần đây", page)
    }

    /**
     * Viên thuốc đáy dạng segmented: ô trái "N tab", ô phải "Riêng tư". Nền mờ thật (BlurView) lót dưới,
     * viền và viên kính trượt do [GlassSystem.SegmentedControl] lo để giống mọi thanh phân đoạn khác.
     * [onModeChange] nhận true khi chọn "Riêng tư".
     */
    private fun createModePill(target: BlurTarget, onModeChange: (Boolean) -> Boolean): FrameLayout {
        val density = activity.resources.displayMetrics.density
        val dark = menuDark
        val backdrop = GlassSystem.createBlurView(
            activity, target, GlassSystem.Preset.TABS_BUTTON, density, dark, rim = false
        ).apply {
            isClickable = false
            isFocusable = false
        }
        lateinit var control: GlassSystem.SegmentedControl
        control = GlassSystem.SegmentedControl(
            context = activity,
            density = density,
            isNight = dark,
            labels = listOf("${tabManager.count()} tab", "Riêng tư"),
            initialIndex = if (tabManager.isPrivateMode) 1 else 0,
            selectedColor = Theme.safariButtonBlue(dark),
            normalColor = if (dark) Color.argb(190, 236, 237, 242) else Color.argb(150, 60, 60, 67),
            trackFill = roundedDrawable(dp(24).toFloat(), if (dark) Color.argb(94, 36, 38, 44) else Color.argb(118, 255, 255, 255)),
            backdrop = backdrop,
            textSizeSp = 15f,
            opticalTarget = target
        ) { index ->
            val requestedPrivate = index == 1
            if (!onModeChange(requestedPrivate)) {
                control.select(if (requestedPrivate) 0 else 1)
            }
        }
        countLabel = control.options[0]
        modeControl = control
        return control.view
    }

    /** [origin] là nút Tab: bảng tab bung ra từ nút này và thu ngược về đúng nút khi đóng. */
    fun show(animate: Boolean = true, origin: View? = null) {
        if (isShowing) return

        browserStartupTrace("Summit open tab grid") {
        menuDark = isNight()
        // Freeze the shared foreground/material engine as well as the opaque sheet.
        // Otherwise its global layout listener can recolor card text under a fixed background.
        GlassSystem.freezeMenuTabsTone(this, menuDark)
        onOverlayOpened()
        var modeToneSampler: PillBackdropSampler? = null
        var groupToneSampler: PillBackdropSampler? = null
        var searchToneSampler: PillBackdropSampler? = null
        var groupToneAnimator: android.animation.ValueAnimator? = null
        var overlayRestored = false
        fun restoreOverlayState() {
            if (overlayRestored) return
            overlayRestored = true
            modeToneSampler?.destroy()
            modeToneSampler = null
            groupToneSampler?.destroy()
            groupToneSampler = null
            searchToneSampler?.destroy()
            searchToneSampler = null
            AnimationSystem.discardTimeline(groupToneAnimator)
            groupToneAnimator = null
            GlassSystem.releaseMenuTabsTone(this)
            onOverlayClosed()
        }

        // Save metadata, then use the tab’s existing representative preview; no WebView draw.
        captureActiveTab()

        val container = TouchWatchFrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true
            // Overlay phải nổi trên Orb/toolbar; Orb được tháo khỏi root trong thời gian này.
            elevation = dp(12).toFloat()
        }
        var closing = false
        // Chế độ chọn (nhiều tab). Các hàm thật nằm ở khối "Chế độ chọn" phía dưới; khai báo hook ở đây vì
        // thẻ tab, nút ⋯ và pill tìm kiếm được dựng trước đó.
        val selection = MenuTabSelection()
        var onCardToggle: (TabManager.Tab) -> Unit = {}
        var onSelectRequested: () -> Unit = {}
        var onSelectAllRequested: () -> Unit = {}
        var onMoreClicked: () -> Unit = {}
        var morphAddButton: (Boolean) -> Unit = {}

        var closingTrace: MenuTabsTrace? = null
        var afterDismiss: (() -> Unit)? = null
        fun finishDismiss() {
            if (activeContainer !== container) return
            cancelActiveThumbnails()
            LiquidMotionEngine.cancel(container)
            if (container.parent === hostRoot) hostRoot.removeView(container)
            activeContainer = null
            activeClose = null
            activeRotationDismiss = null
            modeControl = null
            previousLightStatusBars?.let { wasLight ->
                WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                    .isAppearanceLightStatusBars = wasLight
            }
            previousLightStatusBars = null
            restoreOverlayState()
            val action = afterDismiss
            afterDismiss = null
            action?.invoke()
        }

        var beforeDismiss: () -> Unit = {}
        fun dismissAnimated(beforeClose: (() -> Unit)? = null, after: (() -> Unit)? = null) {
            if (closing) return
            closing = true
            cancelActiveThumbnails()
            container.blockTouches = true
            afterDismiss = after
            beforeDismiss()
            beforeClose?.invoke()
            // Restore the underlying webpage toolbar palette before the overlay shrinks away,
            // preventing a white-on-white flash when dark app theme closes over a light page.
            GlassSystem.releaseMenuTabsTone(this, animate = false)

            if (animate) {
                LiquidMotionEngine.close(container) {
                    closingTrace?.mark("morph_end")
                    finishDismiss()
                }
            } else {
                closingTrace?.mark("dismiss_immediate")
                finishDismiss()
            }
        }
        activeContainer = container
        activeClose = { dismissAnimated() }
        activeRotationDismiss = {
            closingTrace?.mark("dismiss_rotation")
            if (!closing) {
                closing = true
                beforeDismiss()
            }
            finishDismiss()
        }

        val configuration = activity.resources.configuration
        val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val safeWindow = ViewCompat.getRootWindowInsets(hostRoot)?.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val width = hostRoot.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        val gridWidth = width - (safeWindow?.left ?: 0) - (safeWindow?.right ?: 0) - dp(24)
        val columnCount = TabGridPacking.columnCount((gridWidth / activity.resources.displayMetrics.density).toInt(), landscape)

        val target = BlurTarget(activity)
        // BlurTarget records its children. The opaque sheet is also the source for
        // the grid's glass controls, independent from the webpage behind the grid.
        val sheet = View(activity)
        target.addView(sheet, FrameLayout.LayoutParams(-1, -1))
        samplingTargetHasPrivateHistory = tabManager.isPrivateMode
        samplingTarget = target
        container.addView(target, FrameLayout.LayoutParams(-1, -1))
        val glassOverlay = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
        }
        container.addView(glassOverlay, FrameLayout.LayoutParams(-1, -1))
        container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                if (samplingTarget === target) samplingTarget = null
                countLabel = null
                restoreOverlayState()
            }
        })
        val cardsTarget = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
        }
        GlassSystem.preserveForegroundPalette(cardsTarget)
        target.addView(cardsTarget, FrameLayout.LayoutParams(-1, -1))

        // One Edge-style gradient above the scrolling cards; no bottom fade.
        val statusFade = GlassSystem.createTopFade(activity, menuDark)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(24), dp(12), dp(12))
            clipChildren = false
            clipToPadding = false
            setOnApplyWindowInsetsListener { view, insets ->
                view.setPadding(dp(12), insets.systemWindowInsetTop + dp(8), dp(12), dp(12))
                insets
            }
        }
        GlassSystem.preserveForegroundPalette(root)

        // Header gọn hơn để dành nhiều diện tích cho lưới tab kiểu Safari.
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(6))
        }
        // Thay chữ "Tab đang mở" bằng nút ba chấm (cùng kiểu Lịch sử / Dấu trang): chạm thì nở thành viên
        // kính lúp + chọn; kính lúp kéo dài thành thanh nhập từ khóa.
        // Khung chồng để viên kính tìm kiếm bung đè lên viên "Nhóm thẻ" bên phải (viên này mờ dần khi bung).
        var tabQuery = ""
        var onQueryChanged: () -> Unit = {}
        val headWrap = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
        }
        // Viên "Nhóm thẻ" ở góc phải: hiện tên nhóm đang xem (chạm để mở menu nhóm); tab riêng tư thì hiện "Riêng tư"
        // và không bấm được (tab riêng tư không chia nhóm).
        val groupText = TextView(activity).apply {
            textSize = 15f
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            GlassSystem.setGlassTextPalette(this)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            maxWidth = dp(150)
            setPadding(dp(16), 0, dp(16), 0)
        }
        // Cố định chiều rộng viên theo chuỗi dài nhất, để đổi sang "Đã chọn N" không bị giật kích thước.
        val groupPillWidth = run {
            val p = groupText.paint
            val w = maxOf(p.measureText("Nhóm thẻ") + dp(20), p.measureText("Đã chọn 999"), p.measureText("Riêng tư"))
            (w + dp(32)).toInt() // 32dp = padding trái/phải 16dp của groupText
        }
        val groupPill = GlassSystem.createGlassPill(
            activity, target, activity.resources.displayMetrics.density, menuDark, rimOnShell = true
        )
        groupPill.addView(groupText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40), Gravity.CENTER))
        // Chế độ chọn: viên này đổi thành ô hiện số tab đã chọn (không bấm được); thoát chế độ chọn thì về như cũ.
        var groupShowsSelect = false
        fun updateGroupPill() {
            val priv = tabManager.isPrivateMode
            val name = tabManager.currentGroup().name
            if (groupShowsSelect != selection.active) {
                groupShowsSelect = selection.active
                groupText.alpha = 0f
                AnimationSystem.fade(groupText, 1f)
            }
            if (selection.active) {
                val n = selection.count
                groupText.text = "Đã chọn $n"
                Icons.clearPickerChevron(groupText)
                groupPill.isClickable = false
                groupPill.contentDescription = "Đã chọn $n tab"
            } else {
                // Mặc định chỉ hiện "Nhóm thẻ"; muốn biết đang ở nhóm nào thì chạm mở menu (nhóm đang xem có dấu ✓).
                groupText.text = if (priv) "Riêng tư" else "Nhóm thẻ"
                if (priv) Icons.clearPickerChevron(groupText)
                else Icons.applyPickerChevron(groupText, activity.resources.displayMetrics.density, GlassSystem.pageSecondaryText(menuTone), sizeDp = 15, gapDp = 4)
                groupPill.isClickable = !priv
                groupPill.contentDescription = if (priv) "Riêng tư" else "Nhóm thẻ: $name"
            }
        }
        updateGroupPill()
        val searchPill = GlassSearchPill(
            activity = activity,
            blurTarget = target,
            isNight = menuDark,
            iconColor = GlassSystem.pagePrimaryText(menuTone),
            hintText = "Tìm trong tab",
            onQueryChange = { q ->
                val next = q.trim()
                if (tabQuery != next) {
                    tabQuery = next
                    onQueryChanged()
                }
            },
            onSelect = { onSelectRequested() },
            onSelectAll = { onSelectAllRequested() },
            onSearchProgress = { p -> groupPill.alpha = 1f - (p * 3f).coerceIn(0f, 1f) }
        )
        headWrap.addView(
            groupPill,
            FrameLayout.LayoutParams(
                groupPillWidth, dp(40),
                Gravity.END or Gravity.CENTER_VERTICAL
            )
        )
        headWrap.addView(
            searchPill.view,
            FrameLayout.LayoutParams(searchPill.restWidthPx, dp(40), Gravity.START or Gravity.CENTER_VERTICAL)
        )
        // Chạm ra ngoài viên thuốc (kính lúp + chọn) thì thu về ba chấm.
        container.onTouchDown = { ev -> searchPill.collapseActionsIfOutside(ev.rawX, ev.rawY) }
        headWrap.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL) searchPill.setMaxWidth(headWrap.width)
        }
        beforeDismiss = { searchPill.hideKeyboard() }
        header.addView(headWrap, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        if (landscape) searchPill.keepKeyboardInline()

        // Các cột độc lập cùng cuộn, với chiều cao từng thẻ giữ nguyên khi xếp lại.
        val scroll = ElasticScrollView(activity).apply {
            isFillViewport = false
            clipToPadding = false
            setPadding(0, dp(2), 0, dp(4))
            clipChildren = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val columns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            clipChildren = false
            clipToPadding = false
        }
        val gridColumns = List(columnCount) {
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
                columns.addView(this, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        val previewHeights = if (landscape && configuration.screenHeightDp <= 420) {
            intArrayOf(116, 138, 124, 104, 148, 120)
        } else intArrayOf(174, 214, 188, 156, 226, 180)
        val cardViews = HashMap<Long, TabCard>()
        val closingIds = HashSet<Long>()
        val finishedExits = LinkedHashMap<Long, TabManager.Tab>()
        val pendingThumbnails = HashMap<Long, PendingCardThumbnail>()
        var thumbnailToken = 0L
        var thumbnailScanPosted = false
        var thumbnailsDisposed = false

        fun cancelPendingThumbnail(id: Long) {
            pendingThumbnails.remove(id)?.handle?.cancel()
        }

        fun cancelAllPendingThumbnails() {
            if (pendingThumbnails.isEmpty()) return
            val pending = pendingThumbnails.values.toList()
            pendingThumbnails.clear()
            thumbnailToken++
            for (item in pending) item.handle.cancel()
        }

        fun onCardThumbnail(
            tab: TabManager.Tab,
            card: TabCard,
            expectedUrl: String,
            expectedVersion: Long,
            token: Long,
            bitmap: Bitmap
        ) {
            if (thumbnailsDisposed || closing) return
            val pending = pendingThumbnails[tab.id] ?: return
            if (pending.token != token) return
            pendingThumbnails.remove(tab.id)
            if (cardViews[tab.id] !== card || tab.id in closingIds) return
            if (!tabManager.owns(tab) || tab.isPrivate || tabManager.isPrivateMode) return
            if (tab.url != expectedUrl || tab.thumbnailUrl != expectedUrl ||
                tab.thumbnailVersion != expectedVersion) return
            if (tab.previewForDisplay() !== bitmap) return
            card.bindThumbnail(bitmap)
        }

        fun bindAttachedThumbnail(tab: TabManager.Tab, card: TabCard) {
            val attached = tab.previewForDisplay() ?: return
            pendingThumbnails.remove(tab.id)?.handle?.cancel()
            if (!card.displays(attached)) card.bindThumbnail(attached)
        }

        fun scanVisibleThumbnails() {
            if (thumbnailsDisposed || closing || !container.isAttachedToWindow) return
            if (scroll.width <= 0 || scroll.height <= 0 || !scroll.isAttachedToWindow) return
            if (tabManager.isPrivateMode) {
                cancelAllPendingThumbnails()
                return
            }
            val scrollLoc = IntArray(2)
            scroll.getLocationInWindow(scrollLoc)
            val buffer = dp(260)
            val viewportTop = scrollLoc[1]
            val viewportBottom = scrollLoc[1] + scroll.height
            val windowTop = viewportTop - buffer
            val windowBottom = viewportBottom + buffer
            val wanted = HashMap<Long, Int>()
            val cardLoc = IntArray(2)
            for ((id, card) in cardViews) {
                if (id in closingIds) continue
                val tab = card.owner
                if (!tabManager.owns(tab) || tab.isPrivate || tab.id != id) continue
                if (!card.isAttachedToWindow || card.height <= 0) continue
                card.getLocationInWindow(cardLoc)
                val cardBottom = cardLoc[1] + card.height
                val inBuffer = cardBottom >= windowTop && cardLoc[1] <= windowBottom
                if (!inBuffer && !tab.isActive) continue
                val inViewport = cardBottom >= viewportTop && cardLoc[1] <= viewportBottom
                val priority = when {
                    tab.isActive -> ThumbnailLoadPriority.ACTIVE
                    !inViewport -> ThumbnailLoadPriority.BUFFER
                    else -> ThumbnailLoadPriority.VISIBLE
                }
                wanted[id] = priority
            }
            if (pendingThumbnails.isNotEmpty()) {
                val iterator = pendingThumbnails.entries.iterator()
                while (iterator.hasNext()) {
                    val (id, pending) = iterator.next()
                    val card = cardViews[id]
                    val tab = card?.owner
                    val valid = id in wanted && card != null && tab != null && tab.id == id &&
                        tabManager.owns(tab) && !tab.isPrivate && tab.url == pending.url &&
                        tab.thumbnailVersion == pending.version && tab.thumbnail == null
                    if (!valid) {
                        iterator.remove()
                        pending.handle.cancel()
                    }
                }
            }
            val ordered = wanted.keys.sortedWith(
                compareBy<Long> { wanted.getValue(it) }.thenBy { it }
            )
            for (id in ordered) {
                val priority = wanted.getValue(id)
                val card = cardViews[id] ?: continue
                val tab = card.owner
                if (!tabManager.owns(tab) || tab.isPrivate || tab.id != id) continue
                val attached = tab.previewForDisplay()
                if (attached != null) {
                    bindAttachedThumbnail(tab, card)
                    continue
                }
                if (tab.thumbnail != null || tab.url.isBlank() || tab.thumbnailVersion <= 0L) continue
                val pending = pendingThumbnails[id]
                if (pending != null && pending.url == tab.url && pending.version == tab.thumbnailVersion) {
                    if (priority < pending.priority) {
                        pending.priority = priority
                        pending.handle.promote(priority)
                    }
                    continue
                }
                if (pending != null) {
                    pendingThumbnails.remove(id)
                    pending.handle.cancel()
                }
                val requestUrl = tab.url
                val requestVersion = tab.thumbnailVersion
                val token = ++thumbnailToken
                val handle = store.requestThumbnailLoad(tabManager, tab, priority) { bitmap ->
                    onCardThumbnail(tab, card, requestUrl, requestVersion, token, bitmap)
                } ?: continue
                pendingThumbnails[id] =
                    PendingCardThumbnail(token, handle, requestVersion, requestUrl, priority)
            }
        }

        fun scheduleThumbnailScan() {
            if (thumbnailsDisposed || closing || thumbnailScanPosted) return
            thumbnailScanPosted = true
            scroll.post {
                thumbnailScanPosted = false
                if (!thumbnailsDisposed && !closing) scanVisibleThumbnails()
            }
        }

        fun disposeThumbnailQueue() {
            thumbnailsDisposed = true
            cancelAllPendingThumbnails()
        }
        activeThumbnailCancel = { disposeThumbnailQueue() }
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> scheduleThumbnailScan() }
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scheduleThumbnailScan() }
        container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                scheduleThumbnailScan()
            }

            override fun onViewDetachedFromWindow(v: View) {
                cardViews.values.forEach { it.cancelEnter() }
                disposeThumbnailQueue()
            }
        })

        // Viền thẻ: chế độ thường = tab đang xem; chế độ chọn = các tab đã chọn.
        fun strokeFor(t: TabManager.Tab): Pair<Int, Int> {
            val highlighted = if (selection.active) t.id in selection else t.isActive
            return Pair(if (highlighted) 2 else 1, if (highlighted) accentColor else GlassSystem.pageDividerColor(menuTone))
        }

        // Vòng chọn trên thẻ: rỗng = chưa chọn; đặc màu nhấn + dấu ✓ = đã chọn.
        fun styleDot(dot: FrameLayout, selected: Boolean) {
            (dot.background as? GradientDrawable)?.apply {
                setColor(if (selected) accentColor else Color.argb(150, 255, 255, 255))
                setStroke(dp(2), if (selected) accentColor else Color.argb(210, 110, 110, 118))
            }
            val check = dot.getChildAt(0) ?: return
            AnimationSystem.fade(check, if (selected) 1f else 0f)
            if (selected) {
                check.scaleX = 0.5f
                check.scaleY = 0.5f
                AnimationSystem.scaleTo(check, 1f, 1f)
            }
        }

        fun ensureDot(card: TabCard): FrameLayout {
            card.selectionDot?.let { return it }
            val preview = card.closeButton.parent as FrameLayout
            val dot = FrameLayout(activity).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
                contentDescription = "Chọn tab"
                addView(ImageView(activity).apply {
                    setImageDrawable(StrokeGlyph(StrokeGlyph.Kind.CHECK, Color.WHITE, dp(2).toFloat()))
                    setPadding(dp(5), dp(5), dp(5), dp(5))
                    alpha = 0f
                }, FrameLayout.LayoutParams(-1, -1))
            }
            preview.addView(dot, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(7), dp(7), 0)
            })
            dot.visibility = View.GONE
            card.selectionDot = dot
            return dot
        }

        fun refreshStroke(tab: TabManager.Tab) {
            val card = cardViews[tab.id] ?: return
            val (strokeDp, strokeColor) = strokeFor(tab)
            (card.background as? GradientDrawable)?.setStroke(dp(strokeDp), strokeColor)
        }

        fun refreshCards() {
            val current = tabManager.getCurrentTabs()
            current.forEach(::refreshStroke)
            countLabel?.text = "${current.size} tab"
        }

        fun removeCard(id: Long) {
            cancelPendingThumbnail(id)
            val card = cardViews.remove(id) ?: return
            card.cancelEnter()
            (card.parent as? ViewGroup)?.removeView(card)
        }

        // Only move cards whose column or slot changed. Filtering retains original heights.
        fun placeCards(tabs: List<TabManager.Tab>) {
            browserStartupTrace("Summit place tab cards") {
            val packing = TabGridPacking.Packing(gridColumns.size)
            val offsets = IntArray(gridColumns.size)
            for (tab in tabs) {
                val card = cardViews[tab.id] ?: continue
                val side = packing.add(card.previewHeight + 68)
                val column = gridColumns[side]
                val slot = offsets[side]++
                if (column.getChildAt(slot) !== card) {
                    (card.parent as? ViewGroup)?.removeView(card)
                    column.addView(card, slot, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        setMargins(dp(4), dp(4), dp(4), dp(7))
                    })
                }
            }
            }
            scheduleThumbnailScan()
        }

        fun showEmptyCards() {
            gridColumns.first().addView(TextView(activity).apply {
                text = if (tabQuery.trim().isNotEmpty()) "Không tìm thấy tab nào" else "Nhóm này chưa có tab nào.\nBấm + để tạo tab mới."
                textSize = 15f
                setTextColor(GlassSystem.pageSecondaryText(menuTone))
                setPadding(dp(8), dp(24), dp(8), dp(8))
            })
        }

        fun releaseClosedThumbnail(tab: TabManager.Tab) {
            tab.releasePreview()
        }

        // Wait for all in-flight exits before one FLIP repack. A search/group/tone rebuild
        // may replace the grid meanwhile; an old callback must never mutate the new grid.
        fun finishCardExit(tab: TabManager.Tab, card: View) {
            if (cardViews[tab.id] !== card || tab.id !in closingIds) {
                releaseClosedThumbnail(tab)
                return
            }
            finishedExits[tab.id] = tab
            if (!finishedExits.keys.containsAll(closingIds)) return
            val survivors = tabManager.getCurrentTabs().filter { it.id !in closingIds && it.id in cardViews }
            val views = survivors.mapNotNull { cardViews[it.id] }
            AnimationSystem.reflow(columns, views) {
                finishedExits.forEach { (id, removed) ->
                    removeCard(id)
                    releaseClosedThumbnail(removed)
                }
                finishedExits.clear()
                closingIds.clear()
                placeCards(survivors)
                if (gridColumns.all { it.childCount == 0 }) showEmptyCards()
            }
        }

        fun animateCardExit(tab: TabManager.Tab, card: View) {
            if (cardViews[tab.id] !== card || tab.id !in closingIds) {
                releaseClosedThumbnail(tab)
                return
            }
            card.isClickable = false
            cardViews[tab.id]?.closeButton?.isEnabled = false
            card.pivotX = card.width / 2f
            card.pivotY = card.height / 2f
            AnimationSystem.exit(card) { finishCardExit(tab, card) }
        }

        // Thẻ co lại + mờ dần, rồi các thẻ còn lại trượt lấp chỗ trống (không dựng lại cả bảng).
        fun closeTabAnimated(tab: TabManager.Tab) {
            val card = cardViews[tab.id] ?: return
            if (closing || tab.id in closingIds) return
            cancelPendingThumbnail(tab.id)
            if (tabManager.count() <= 1) {
                if (tab.isPrivate) {
                    // Đóng private tab cuối cùng sẽ kết thúc phiên và quay về nhóm tab thường.
                    onCloseTab(tab)
                    card.postDelayed({
                        tab.releasePreview()
                    }, 450L)
                } else {
                    // Giống Safari: tab thường cuối cùng được thay bằng một tab mới.
                    onCreateTab()
                    onCloseTab(tab)
                }
                dismissAnimated()
                return
            }
            closingIds.add(tab.id)
            onCloseTab(tab)
            refreshCards()
            animateCardExit(tab, card)
        }

        fun renderCards(filterChanged: Boolean = false) {
            if (closing) return
            cancelAllPendingThumbnails()
            browserStartupTrace("Summit render tab cards") {
            // Selection, profile/group changes and in-flight exits keep the full teardown.
            val reusable = filterChanged && !selection.active && closingIds.isEmpty() && cardViews.isNotEmpty()
            val stale = if (reusable) cardViews.keys.toMutableSet() else null
            if (!reusable) {
                cardViews.values.forEach { it.cancelEnter() }
                gridColumns.forEach { it.removeAllViews() }
                finishedExits.values.forEach { releaseClosedThumbnail(it) }
                finishedExits.clear()
                cardViews.clear()
                closingIds.clear()
            }
            // Lọc theo tiêu đề / URL; chiều cao xem trước tính theo vị trí trong danh sách đầy đủ để thẻ
            // không nhảy chiều cao khi đang gõ.
            val allTabs = tabManager.getCurrentTabs()
            if (tabManager.isPrivateMode || allTabs.any { it.isPrivate }) samplingTargetHasPrivateHistory = true
            val q = tabQuery
            browserStartupTrace("Summit build tab cards") {
            for ((thisIndex, tab) in allTabs.withIndex()) {
                if (q.isNotEmpty() && !tab.title.contains(q, ignoreCase = true) &&
                    !tab.url.contains(q, ignoreCase = true)) continue
                val previewHeight = previewHeights[thisIndex % previewHeights.size]
                val shownUrl = tab.url.ifBlank { store.homeUrl }
                if (stale?.remove(tab.id) == true) {
                    if (cardViews.getValue(tab.id).matches(tab, previewHeight, shownUrl)) continue
                    removeCard(tab.id)
                }
                val card = TabCard(activity, tab, previewHeight, shownUrl).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(6), dp(6), dp(6), dp(9))
                    clipChildren = false
                    clipToPadding = false
                    elevation = dp(2).toFloat()
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(22).toFloat()
                        setColor(GlassSystem.pageCardColor(menuTone))
                        val (strokeDp, strokeColor) = strokeFor(tab)
                        setStroke(dp(strokeDp), strokeColor)
                    }
                }

                // The rounded thumbnail viewport clips only webpage pixels; Safari-style controls
                // are siblings above it, so their press animation can expand without being cut off.
                val preview = FrameLayout(activity).apply {
                    background = roundedDrawable(dp(14).toFloat(), Color.argb(28, 120, 120, 132))
                    clipChildren = false
                    clipToPadding = false
                }
                val previewContent = FrameLayout(activity).apply {
                    background = roundedDrawable(dp(14).toFloat(), GlassSystem.pageCardColor(menuTone))
                    clipToOutline = true
                }
                card.previewContent = previewContent
                preview.addView(previewContent, FrameLayout.LayoutParams(-1, -1))

                val thumbnail = tab.previewForDisplay()
                if (thumbnail != null) {
                    card.bindThumbnail(thumbnail)
                }

                // Nút đóng kiểu Safari: dấu × đơn giản, không nền tròn; có quầng trắng mờ để đọc được trên mọi ảnh.
                val close = ImageView(activity).apply {
                    setImageDrawable(
                        StrokeGlyph(
                            StrokeGlyph.Kind.CROSS, Color.rgb(72, 72, 78), dp(2).toFloat(),
                            Color.argb(170, 255, 255, 255)
                        )
                    )
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    contentDescription = "Đóng tab"
                }
                preview.addView(close, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP or Gravity.END).apply {
                    setMargins(0, dp(2), dp(2), 0)
                })
                AnimationSystem.attachGlassPress(close)
                close.setOnClickListener { closeTabAnimated(tab) }

                card.closeButton = close
                if (selection.active) {
                    val dot = ensureDot(card)
                    dot.visibility = View.VISIBLE
                    dot.alpha = 1f
                    styleDot(dot, tab.id in selection)
                    close.visibility = View.INVISIBLE
                    close.alpha = 0f
                }

                card.addView(preview, LinearLayout.LayoutParams(-1, dp(previewHeight)))
                card.addView(TextView(activity).apply {
                    text = tab.title.ifBlank { tab.url.ifBlank { "Tab mới" } }
                    textSize = 14f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(GlassSystem.pagePrimaryText(menuTone))
                    maxLines = 1
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(3), dp(9), dp(3), 0)
                })
                card.addView(TextView(activity).apply {
                    text = if (HomePage.isHome(shownUrl)) "Trang chủ" else shortUrl(shownUrl)
                    textSize = 12f
                    setTextColor(GlassSystem.pageSecondaryText(menuTone))
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    maxLines = 1
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(3), dp(3), dp(3), 0)
                })

                cardViews[tab.id] = card
                card.setOnClickListener {
                    if (closing || tab.id in closingIds) return@setOnClickListener
                    if (selection.active) {
                        onCardToggle(tab)
                        return@setOnClickListener
                    }
                    if (tab.isActive) {
                        dismissAnimated()
                    } else {
                        val trace = if (MenuTabsTrace.ENABLED && !tab.isPrivate && !tabManager.isPrivateMode)
                            MenuTabsTrace.begin() else null
                        closingTrace = trace
                        dismissAnimated(beforeClose = {
                            if (tabManager.owns(tab) && tab.isPrivate == tabManager.isPrivateMode) {
                                activatingTrace = trace
                                try {
                                    onActivateTab(tab)
                                } finally {
                                    activatingTrace = null
                                }
                            } else {
                                trace?.mark("activate_skipped")
                            }
                        })
                    }
                }
                AnimationSystem.press(card, Constants.PRESS_SCALE_CARD)
                card.alpha = 0f
                val delay = 35L + (thisIndex * 28L).coerceAtMost(240L)
                val enter = Runnable {
                    card.pendingEnter = null
                    if (!closing && cardViews[tab.id] === card && tab.id !in closingIds) AnimationSystem.enter(card)
                }
                card.pendingEnter = enter
                card.postDelayed(enter, delay)
            }
            }
            stale?.forEach(::removeCard)
            // placeCards ignores filtered-out IDs and preserves the original tab order.
            if (cardViews.isEmpty()) showEmptyCards() else placeCards(allTabs)
            }
            scheduleThumbnailScan()
        }
        onQueryChanged = {
            browserStartupTrace("Summit filter tab grid") {
                renderCards(filterChanged = true)
            }
        }

        // ---------------- Menu "Nhóm thẻ" ----------------
        // Thẻ kính mọc đúng tại viên "Nhóm thẻ" rồi bung xuống/sang trái, cùng LiquidMotionEngine
        // và hằng số nảy với menu trang. Dựng ngay trong container (bảng tab nổi trên menuLayer của MenuController).
        var groupLayer: FrameLayout? = null
        var groupCard: MenuCardLayout? = null
        var closingGroupLayer: FrameLayout? = null

        fun afterGroupChanged() {
            updateGroupPill()
            countLabel?.text = "${tabManager.count()} tab"
            renderCards()
        }

        // Hiệu ứng nhấn (nhả tay nảy ~0.5s) vẫn đang ghi scale của nút khi menu bắt đầu mở, nên đoạn nảy
        // (MENU_POP) bị spring nhấn ghi đè và nút trông như không nảy. Dừng spring nhấn, đưa nút về trạng thái nghỉ
        // để nút nảy về phía trung tâm giống nút Tab / menu trang.
        fun settleBeforePop(v: View) {
            AnimationSystem.cancel(v)
            v.translationX = 0f
            v.translationY = 0f
            v.scaleX = 1f
            v.scaleY = 1f
        }

        fun discardClosingGroupMenu() {
            val layer = closingGroupLayer ?: return
            closingGroupLayer = null
            layer.getChildAt(0)?.let(LiquidMotionEngine::cancel)
            glassOverlay.removeView(layer)
        }

        fun dismissGroupMenu(animate: Boolean = true) {
            if (!animate) discardClosingGroupMenu()
            val card = groupCard ?: return
            val layer = groupLayer
            groupCard = null
            groupLayer = null
            if (animate) {
                closingGroupLayer = layer
                LiquidMotionEngine.close(card, AnimationSystem.MENU_MORPH_CLOSE) {
                    if (closingGroupLayer === layer) closingGroupLayer = null
                    layer?.let { glassOverlay.removeView(it) }
                }
            } else {
                LiquidMotionEngine.cancel(card)
                AnimationSystem.cancel(card)
                layer?.let { glassOverlay.removeView(it) }
            }
        }

        fun askNewGroup() {
            dialogs?.show(
                title = "Nhóm thẻ mới",
                message = "Đặt tên cho nhóm (tối đa 24 ký tự).",
                positive = "Tạo",
                negative = "Hủy",
                defaultInput = ""
            ) { confirmed, input ->
                if (!confirmed || input == null) return@show
                val group = tabManager.addGroup(input)
                if (group == null) {
                    toast("Tên trống hoặc đã có nhóm khác dùng tên này")
                } else {
                    tabManager.setCurrentGroup(group.id)
                    afterGroupChanged()
                }
            }
        }

        fun askRenameGroup(group: TabManager.Group) {
            dialogs?.show(
                title = "Đổi tên nhóm",
                message = "Tối đa 24 ký tự.",
                positive = "Lưu",
                negative = "Hủy",
                defaultInput = group.name
            ) { confirmed, input ->
                if (!confirmed || input == null) return@show
                if (tabManager.renameGroup(group.id, input)) afterGroupChanged()
                else toast("Tên trống hoặc đã có nhóm khác dùng tên này")
            }
        }

        // Giữ lâu một nhóm: đổi tên, hoặc xóa (trừ nhóm mặc định); tab của nhóm bị xóa chuyển về nhóm mặc định.
        fun manageGroup(group: TabManager.Group) {
            val isMain = group.id == TabManager.MAIN_GROUP_ID
            val mainName = tabManager.getGroups().first { it.id == TabManager.MAIN_GROUP_ID }.name
            dialogs?.show(
                title = "Nhóm “${group.name}”",
                message = if (isMain) "Nhóm mặc định: đổi tên được nhưng không xóa được."
                else "Xóa nhóm thì các tab chuyển về nhóm “$mainName”, không bị đóng.",
                positive = "Đổi tên",
                negative = "Hủy",
                neutral = if (isMain) null else "Xóa nhóm",
                onNeutral = {
                    dialogs?.show(
                        title = "Xóa nhóm “${group.name}”?",
                        message = "Các tab trong nhóm sẽ chuyển về nhóm “$mainName”.",
                        positive = "Xóa",
                        negative = "Hủy"
                    ) { ok, _ ->
                        if (ok && tabManager.deleteGroup(group.id)) afterGroupChanged()
                    }
                }
            ) { confirmed, _ -> if (confirmed) askRenameGroup(group) }
        }

        fun showGroupMenu() {
            if (groupCard != null || tabManager.isPrivateMode) return
            discardClosingGroupMenu()
            val d = activity.resources.displayMetrics.density
            val night = menuDark
            val fg = GlassSystem.pagePrimaryText(menuTone)
            val radiusPx = GlassSystem.Preset.MENU_CARD.radiusDp * d

            val layer = object : FrameLayout(activity) {
                override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
                    (!landscape || groupLayer === this) && super.dispatchTouchEvent(ev)
            }.apply { setOnClickListener { dismissGroupMenu() } }
            val containerLoc = IntArray(2).also(container::getLocationOnScreen)
            val anchorLoc = IntArray(2).also(groupPill::getLocationOnScreen)
            val anchorTop = anchorLoc[1] - containerLoc[1]
            val anchorRight = anchorLoc[0] - containerLoc[0] + groupPill.width
            val preferredHeight =
                (activity.resources.displayMetrics.heightPixels * Constants.MENU_MAX_HEIGHT_FRACTION).toInt()
            val placement = if (landscape) {
                val insets = ViewCompat.getRootWindowInsets(container)
                val safe = insets?.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime()) ?: androidx.core.graphics.Insets.NONE
                TabGroupMenuLayout.landscape(dp(TabGroupMenuLayout.LANDSCAPE_WIDTH_DP),
                    DockLayout.Box(anchorRight - groupPill.width, anchorTop, anchorRight, anchorTop + groupPill.height),
                    DockLayout.Box(safe.left + dp(12), safe.top + dp(6),
                        container.width - safe.right - dp(12), container.height - safe.bottom - dp(8)),
                    dp(99), preferredHeight)
            } else null
            val panelWidth = placement?.width ?: run {
                val maxPanelWidth = (container.width - dp(24)).coerceAtLeast(dp(160))
                (container.width * 0.55f).toInt().coerceIn(minOf(dp(180), maxPanelWidth), maxPanelWidth)
            }
            val card = MenuCardLayout(activity).apply {
                maxHeightPx = placement?.height
                    ?: minOf(preferredHeight, (container.height - anchorTop - dp(16)).coerceAtLeast(dp(120)))
                background = GlassSystem.create(GlassSystem.Preset.MENU_CARD, d, night)
                clipToOutline = true
                clipChildren = true
                clipToPadding = true
                isClickable = true
                foreground = GlassSystem.createBorder(GlassSystem.Preset.MENU_CARD.radiusDp, d, night)
            }
            val glass = GlassSystem.createBlurView(
                activity, target, GlassSystem.Preset.MENU_CARD, d, night, rim = false, liveAffine = true
            ).apply {
                isClickable = false
                isFocusable = false
            }
            card.addView(glass, FrameLayout.LayoutParams(-1, -1))

            // Lists scroll within the measured card. Very short windows also scroll the action row.
            val scrollAll = placement != null && placement.height < dp(99)
            val content = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
            }
            val groupScroll = object : ElasticScrollView(activity) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    // Chừa chỗ cho đường phân cách và hàng tạo nhóm để chúng luôn nhìn thấy được.
                    val minGroupHeight = if (placement != null) 1 else dp(46)
                    val maxGroupHeight = (card.maxHeightPx - dp(53)).coerceAtLeast(minGroupHeight)
                    val parentMode = View.MeasureSpec.getMode(heightMeasureSpec)
                    val parentSize = View.MeasureSpec.getSize(heightMeasureSpec)
                    val heightCap = if (parentMode == View.MeasureSpec.UNSPECIFIED) {
                        maxGroupHeight
                    } else {
                        minOf(parentSize, maxGroupHeight)
                    }
                    super.onMeasure(
                        widthMeasureSpec,
                        View.MeasureSpec.makeMeasureSpec(heightCap, View.MeasureSpec.AT_MOST)
                    )
                }
            }.apply {
                isFillViewport = false
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                clipToPadding = false
            }
            val groupList = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, 0)
            }
            if (scrollAll) {
                content.addView(groupList, LinearLayout.LayoutParams(-1, -2))
            } else {
                groupScroll.addView(groupList, FrameLayout.LayoutParams(-1, -2))
                content.addView(groupScroll, LinearLayout.LayoutParams(-1, -2))
            }

            fun addRow(
                target: LinearLayout,
                label: String,
                trailing: String?,
                icon: Drawable?,
                onClick: () -> Unit,
                onLongClick: (() -> Unit)? = null
            ) {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), 0, dp(18), 0)
                    minimumHeight = dp(46)
                    isClickable = true
                    background = activity.roundedPressBackground(night)
                    setOnClickListener {
                        dismissGroupMenu()
                        container.post { onClick() }
                    }
                    if (onLongClick != null) {
                        setOnLongClickListener {
                            it.parent?.requestDisallowInterceptTouchEvent(true)
                            it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                            dismissGroupMenu()
                            container.post { onLongClick() }
                            true
                        }
                    }
                }
                // Ô icon luôn rộng cố định (kể cả khi trống) để chữ các hàng thẳng cột.
                row.addView(
                    ImageView(activity).apply { if (icon != null) setImageDrawable(icon) },
                    LinearLayout.LayoutParams(dp(18), dp(18))
                )
                row.addView(
                    TextView(activity).apply {
                        text = label
                        textSize = 15f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(fg)
                        maxLines = 1
                        setSingleLine(true)
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(12), dp(4), 0, dp(4))
                    },
                    LinearLayout.LayoutParams(0, -2, 1f)
                )
                if (trailing != null) {
                    row.addView(
                        TextView(activity).apply {
                            text = trailing
                            textSize = 13f
                            setTextColor(GlassSystem.pageSecondaryText(menuTone))
                            setPadding(dp(10), 0, 0, 0)
                        },
                        LinearLayout.LayoutParams(-2, -2)
                    )
                }
                AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
                target.addView(row, LinearLayout.LayoutParams(-1, -2))
            }

            val groups = tabManager.getGroups()
            groups.forEach { g ->
                val checked = g.id == tabManager.currentGroupId
                addRow(
                    target = groupList,
                    label = g.name,
                    trailing = null,
                    icon = if (checked) PathIcon(Icons.CHECK, fg) else null,
                    onClick = {
                        tabManager.setCurrentGroup(g.id)
                        afterGroupChanged()
                    },
                    onLongClick = { manageGroup(g) }
                )
            }
            content.addView(
                View(activity).apply { setBackgroundColor(GlassSystem.pageDividerColor(menuTone)) },
                LinearLayout.LayoutParams(-1, 1).apply { setMargins(dp(16), dp(3), dp(16), dp(3)) }
            )
            addRow(
                target = content,
                label = "Nhóm thẻ mới",
                trailing = null,
                icon = StrokeGlyph(StrokeGlyph.Kind.PLUS, fg, dp(2).toFloat()),
                onClick = { askNewGroup() }
            )
            val page = if (scrollAll) ElasticScrollView(activity).apply {
                addView(content, FrameLayout.LayoutParams(-1, -2))
            } else content
            card.addView(page, FrameLayout.LayoutParams(-1, -2))

            // Thẻ mọc ĐÚNG tại chỗ viên (góc trên-phải của thẻ trùng góc trên-phải của viên, che luôn viên)
            // rồi bung xuống/sang trái. Đặt bằng margin (x/y sẽ bị spring translation của morph ghi đè).
            layer.addView(
                card,
                FrameLayout.LayoutParams(panelWidth, -2, Gravity.TOP or Gravity.END).apply {
                    if (placement == null) {
                        topMargin = anchorTop
                        marginEnd = (container.width - anchorRight).coerceAtLeast(0)
                    } else {
                        gravity = Gravity.LEFT or if (placement.above) Gravity.BOTTOM else Gravity.TOP
                        leftMargin = placement.left
                        if (placement.above) bottomMargin = container.height - placement.pinY
                        else topMargin = placement.pinY
                    }
                }
            )
            // Giữ thẻ gần như vô hình trong lúc BlurView vẽ khung thật đầu tiên, để lớp kính dự phòng không nháy.
            card.alpha = 0.01f

            glassOverlay.addView(layer, FrameLayout.LayoutParams(-1, -1))
            groupLayer = layer
            groupCard = card

            var started = false
            fun startAnimation() {
                if (groupCard !== card || started) return
                started = true
                settleBeforePop(groupPill)
                val morphing = LiquidMotionEngine.open(
                    card,
                    groupPill,
                    endCornerRadiusPx = radiusPx,
                    springSpec = AnimationSystem.MENU_OPEN,
                    glass = glass,
                    contentViews = { listOf(page) },
                    contentStart = 0f,
                    contentSpan = 0.25f,
                    popScale = Constants.MENU_POP_SCALE,
                    popTowardTarget = Constants.MENU_POP_TOWARD,
                    popDelayMs = Constants.MENU_POP_DELAY_MS
                )
                if (!morphing) {
                    card.pivotX = card.width.toFloat()
                    card.pivotY = 0f
                    AnimationSystem.enter(card, spec = AnimationSystem.MENU_MORPH)
                }

            }

            val observer = glass.viewTreeObserver
            if (observer.isAlive) {
                observer.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        if (glass.viewTreeObserver.isAlive) glass.viewTreeObserver.removeOnPreDrawListener(this)
                        // Chờ thêm 2 nhịp vsync (thẻ vẫn ẩn) để frame đầu của animation không lộ lớp kính trong.
                        val choreographer = android.view.Choreographer.getInstance()
                        choreographer.postFrameCallback { choreographer.postFrameCallback { startAnimation() } }
                        return true
                    }
                })
            }
            card.postDelayed({ startAnimation() }, 200L)
        }

        groupPill.setOnClickListener {
            searchPill.hideKeyboard()
            searchPill.collapseActions()
            showGroupMenu()
        }
        AnimationSystem.press(groupPill, Constants.PRESS_SCALE_PILL)

        // ---------------- Chế độ chọn + menu ⋯ ----------------
        // Chạm nút chọn: thẻ hiện vòng tròn thay dấu ×, "+" thành "⋯" (giữ lâu bị ẩn), ba chấm thành nút chọn tất cả
        // và viên Nhóm thẻ thành ô "Đã chọn N". Menu ⋯ mọc từ chính nút ⋯ lên trên, phủ lên viên chuyển chế độ tab.
        var popupLayer: FrameLayout? = null
        var popupCard: MenuCardLayout? = null
        var selectMenuAnchor: View? = null

        fun dismissPopup(animate: Boolean = true) {
            val card = popupCard ?: return
            val layer = popupLayer
            popupCard = null
            popupLayer = null
            if (animate) {

                LiquidMotionEngine.close(card, AnimationSystem.MENU_MORPH_CLOSE) {
                    layer?.let { glassOverlay.removeView(it) }
                }
            } else {
                LiquidMotionEngine.cancel(card)
                AnimationSystem.cancel(card)
                layer?.let { glassOverlay.removeView(it) }
            }
        }

        // Thẻ kính mọc từ [anchor] (nút ⋯ ở đáy) lên trên: góc dưới-trái của thẻ trùng góc dưới-trái của nút.
        fun showPopup(anchor: View, items: List<PopupItem>) {
            if (popupCard != null) return
            val d = activity.resources.displayMetrics.density
            val night = menuDark
            val fg = GlassSystem.pagePrimaryText(menuTone)
            val radiusPx = GlassSystem.Preset.MENU_CARD.radiusDp * d

            val layer = FrameLayout(activity).apply { setOnClickListener { dismissPopup() } }
            val maxPanelWidth = (container.width - dp(24)).coerceAtLeast(dp(160))
            val panelWidth = (container.width * 0.55f).toInt()
                .coerceIn(minOf(dp(180), maxPanelWidth), maxPanelWidth)
            val containerLoc = IntArray(2).also { container.getLocationOnScreen(it) }
            val anchorLoc = IntArray(2).also { anchor.getLocationOnScreen(it) }
            val anchorBottom = anchorLoc[1] + anchor.height - containerLoc[1]
            val anchorLeft = anchorLoc[0] - containerLoc[0]
            val availableHeight = (anchorBottom - dp(16)).coerceAtLeast(dp(120))
            val card = MenuCardLayout(activity).apply {
                maxHeightPx = minOf(
                    (activity.resources.displayMetrics.heightPixels * Constants.MENU_MAX_HEIGHT_FRACTION).toInt(),
                    availableHeight
                )
                background = GlassSystem.create(GlassSystem.Preset.MENU_CARD, d, night)
                clipToOutline = true
                clipChildren = true
                clipToPadding = true
                isClickable = true
                foreground = GlassSystem.createBorder(GlassSystem.Preset.MENU_CARD.radiusDp, d, night)
            }
            val glass = GlassSystem.createBlurView(
                activity, target, GlassSystem.Preset.MENU_CARD, d, night, rim = false, liveAffine = true
            ).apply {
                isClickable = false
                isFocusable = false
            }
            card.addView(glass, FrameLayout.LayoutParams(-1, -1))

            // Trang hiện tại của thẻ; chạm mục có submenu thì đổi sang trang mới trong cùng thẻ (xem swapPage).
            var swapPage: (List<PopupItem>) -> Unit = {}
            fun buildPage(list: List<PopupItem>): LinearLayout {
                val page = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                }
                list.forEach { item ->
                    if (item.dividerBefore) {
                        page.addView(
                            View(activity).apply { setBackgroundColor(GlassSystem.pageDividerColor(menuTone)) },
                            LinearLayout.LayoutParams(-1, 1).apply { setMargins(dp(16), dp(3), dp(16), dp(3)) }
                        )
                    }
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(16), 0, dp(18), 0)
                        minimumHeight = dp(46)
                        isClickable = true
                        background = activity.roundedPressBackground(night)
                        setOnClickListener {
                            val sub = item.submenu
                            if (sub != null) {
                                swapPage(sub())
                            } else if (item.instantDismiss) {
                                dismissPopup(false)
                                item.onClick()
                            } else {
                                dismissPopup()
                                container.post { item.onClick() }
                            }
                        }
                    }
                    row.addView(
                        ImageView(activity).apply { if (item.icon != null) setImageDrawable(item.icon) },
                        LinearLayout.LayoutParams(dp(18), dp(18))
                    )
                    row.addView(
                        TextView(activity).apply {
                            text = item.label
                            textSize = 15f
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            setTextColor(item.color ?: fg)
                            setSingleLine(true)
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(dp(12), dp(4), 0, dp(4))
                        },
                        LinearLayout.LayoutParams(0, -2, 1f)
                    )
                    AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
                    page.addView(row, LinearLayout.LayoutParams(-1, -2))
                }
                return page
            }
            var content = buildPage(items)
            card.addView(content, FrameLayout.LayoutParams(-1, -2))
            // Giống chuyển trang Lịch sử trong menu ba chấm (MenuController.setMenuPage): trang cũ mờ đi (QUICK),
            // trang mới hiện sau 40ms (SETTLE), thẻ đổi kích thước bằng spring (animateSizeFrom), góc neo đứng yên.
            swapPage = { list ->
                val old = content
                val oldW = card.width
                val oldH = card.height
                val page = buildPage(list)
                content = page
                card.dropLeavingPages()
                if (oldW > 0 && oldH > 0 && old.parent === card) {
                    card.holdLeaving(listOf(old))
                    AnimationSystem.fade(old, 0f, AnimationSystem.QUICK) { card.removeLeaving(old) }
                    card.addView(page, FrameLayout.LayoutParams(-1, -2))
                    page.alpha = 0f
                    page.postDelayed({ AnimationSystem.fade(page, 1f, AnimationSystem.SETTLE) }, 40L)
                    card.animateSizeFrom(oldW, oldH)

                } else {
                    if (card.childCount > 1) card.removeViews(1, card.childCount - 1)
                    card.addView(page, FrameLayout.LayoutParams(-1, -2))
                }
            }
            layer.addView(
                card,
                FrameLayout.LayoutParams(panelWidth, -2, Gravity.BOTTOM or Gravity.START).apply {
                    bottomMargin = (container.height - anchorBottom).coerceAtLeast(0)
                    marginStart = anchorLeft.coerceAtLeast(0)
                }
            )
            card.alpha = 0.01f

            glassOverlay.addView(layer, FrameLayout.LayoutParams(-1, -1))
            popupLayer = layer
            popupCard = card

            var started = false
            fun startAnimation() {
                if (popupCard !== card || started) return
                started = true
                settleBeforePop(anchor)
                val morphing = LiquidMotionEngine.open(
                    card,
                    anchor,
                    endCornerRadiusPx = radiusPx,
                    springSpec = AnimationSystem.MENU_OPEN,
                    glass = glass,
                    contentViews = { listOf<View>(content) },
                    contentStart = 0f,
                    contentSpan = 0.25f,
                    popScale = Constants.MENU_POP_SCALE,
                    popTowardTarget = Constants.MENU_POP_TOWARD,
                    popDelayMs = Constants.MENU_POP_DELAY_MS
                )
                if (!morphing) {
                    card.pivotX = 0f
                    card.pivotY = card.height.toFloat()
                    AnimationSystem.enter(card, spec = AnimationSystem.MENU_MORPH)
                }

            }

            val observer = glass.viewTreeObserver
            if (observer.isAlive) {
                observer.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        if (glass.viewTreeObserver.isAlive) glass.viewTreeObserver.removeOnPreDrawListener(this)
                        val choreographer = android.view.Choreographer.getInstance()
                        choreographer.postFrameCallback { choreographer.postFrameCallback { startAnimation() } }
                        return true
                    }
                })
            }
            card.postDelayed({ startAnimation() }, 200L)
        }

        // Header chế độ chọn: viên Nhóm thẻ hiện "Đã chọn N"; nút chọn tất cả (chỗ ba chấm) đặc khi đã chọn hết.
        fun updateSelectHeader() {
            val n = selection.count
            updateGroupPill()
            searchPill.setAllSelected(n > 0 && n >= tabManager.count())
        }

        // Đồng bộ ×/vòng chọn và viền của mọi thẻ theo chế độ hiện tại.
        fun applySelectUi() {
            for (t in tabManager.getCurrentTabs()) {
                val card = cardViews[t.id] ?: continue
                val close = card.closeButton
                val dot = if (selection.active) ensureDot(card) else card.selectionDot
                if (selection.active) {
                    close.let { v ->
                        if (v.visibility == View.VISIBLE) {
                            AnimationSystem.fade(v, 0f) { if (selection.active) v.visibility = View.INVISIBLE }
                        }
                    }
                    dot?.let { v ->
                        if (v.visibility != View.VISIBLE) {
                            v.alpha = 0f
                            v.visibility = View.VISIBLE
                        }
                        AnimationSystem.fade(v, 1f)
                        styleDot(v, t.id in selection)
                    }
                } else {
                    dot?.let { v ->
                        if (v.visibility == View.VISIBLE) {
                            AnimationSystem.fade(v, 0f) { if (!selection.active) v.visibility = View.GONE }
                        }
                    }
                    close.let { v ->
                        v.visibility = View.VISIBLE
                        AnimationSystem.fade(v, 1f)
                    }
                }
            }
            refreshCards()
            updateSelectHeader()
        }

        fun exitSelectMode(animate: Boolean = true) {
            if (!selection.active) return
            selection.exit()
            dismissPopup(false)
            searchPill.exitSelectMode(animate)
            morphAddButton(false)
            applySelectUi()
        }

        onSelectRequested = {
            if (!selection.active && !closing && popupCard == null) {
                searchPill.hideKeyboard()
                dismissGroupMenu(false)
                selection.enter()
                searchPill.enterSelectMode()
                morphAddButton(true)
                applySelectUi()
            }
        }

        onCardToggle = { tab ->
            selection.toggle(tab.id)
            cardViews[tab.id]?.selectionDot?.let { styleDot(it, tab.id in selection) }
            refreshStroke(tab)
            updateSelectHeader()
        }

        onSelectAllRequested = {
            val current = tabManager.getCurrentTabs()
            selection.toggleAll(current.map { it.id })
            for (t in current) cardViews[t.id]?.selectionDot?.let { styleDot(it, t.id in selection) }
            refreshCards()
            updateSelectHeader()
        }

        // Xóa các tab đã chọn: xóa hết tab của nhóm thì thay bằng một tab trống mới (như đóng tab cuối); còn lại
        // thì các thẻ co lại rồi lưới trượt lấp chỗ. Toast "Hoàn tác" chung do Activity hiện.
        fun deleteSelected() {
            val ids = selection.snapshot()
            val inView = tabManager.getCurrentTabs()
            val tabs = inView.filter { it.id in ids }
            if (tabs.isEmpty()) return
            tabs.forEach { cancelPendingThumbnail(it.id) }
            if (tabs.size >= inView.size) {
                if (tabManager.isPrivateMode) {
                    onCloseTabs(tabs)
                    container.postDelayed({
                        tabs.forEach { t ->
                            t.releasePreview()
                        }
                    }, 450L)
                } else {
                    onCreateTab()
                    onCloseTabs(tabs)
                }
                dismissAnimated()
                return
            }
            val doomed = tabs.mapNotNull { t -> cardViews[t.id]?.let { t to it } }
            doomed.forEach { (t, _) -> closingIds.add(t.id) }
            onCloseTabs(tabs)
            exitSelectMode()
            val visibleIds = doomed.mapTo(HashSet<Long>()) { (t, _) -> t.id }
            tabs.filter { it.id !in visibleIds }.forEach { releaseClosedThumbnail(it) }
            doomed.forEach { (t, card) -> animateCardExit(t, card) }
        }

        fun moveSelectedToGroup(groupId: Long) {
            val ids = selection.snapshot()
            val name = tabManager.getGroups().firstOrNull { it.id == groupId }?.name ?: return
            val moving = tabManager.getCurrentTabs().count { it.id in ids && it.groupId != groupId }
            if (moving == 0) {
                toast("Các tab đã chọn đã ở nhóm “$name”")
                return
            }
            tabManager.moveTabsToGroup(ids, groupId)
            exitSelectMode()
            countLabel?.text = "${tabManager.count()} tab"
            renderCards()
            toast("Đã chuyển $moving tab sang nhóm “$name”")
        }

        fun askNewGroupAndMove() {
            dialogs?.show(
                title = "Nhóm thẻ mới",
                message = "Đặt tên cho nhóm (tối đa 24 ký tự).",
                positive = "Tạo",
                negative = "Hủy",
                defaultInput = ""
            ) { confirmed, input ->
                if (!confirmed || input == null) return@show
                val group = tabManager.addGroup(input)
                if (group == null) toast("Tên trống hoặc đã có nhóm khác dùng tên này")
                else moveSelectedToGroup(group.id)
            }
        }

        // "Chuyển nhóm thẻ": trang con liệt kê các nhóm khác nhóm đang xem + "Nhóm thẻ mới"; hiện ngay trong cùng thẻ ⋯.
        fun moveGroupItems(): List<PopupItem> {
            val fg = GlassSystem.pagePrimaryText(menuTone)
            val others = tabManager.getGroups().filter { it.id != tabManager.currentGroupId }
            val items = mutableListOf<PopupItem>()
            others.forEach { g -> items.add(PopupItem(label = g.name, onClick = { moveSelectedToGroup(g.id) })) }
            items.add(
                PopupItem(
                    label = "Nhóm thẻ mới",
                    icon = StrokeGlyph(StrokeGlyph.Kind.PLUS, fg, dp(2).toFloat()),
                    dividerBefore = others.isNotEmpty(),
                    onClick = { askNewGroupAndMove() }
                )
            )
            return items
        }

        onMoreClicked = {
            val anchor = selectMenuAnchor
            if (anchor != null && popupCard == null) {
                if (selection.count == 0) {
                    toast("Chưa chọn tab nào")
                } else {
                    val fg = GlassSystem.pagePrimaryText(menuTone)
                    val red = Color.rgb(255, 69, 58)
                    val items = mutableListOf(
                        PopupItem(
                            label = "Xóa tab đã chọn",
                            icon = PathIcon(Icons.CLOSE, red),
                            color = red,
                            onClick = { deleteSelected() }
                        )
                    )
                    // Tab riêng tư không chia nhóm nên không có "Chuyển nhóm thẻ".
                    if (!tabManager.isPrivateMode) {
                        items.add(
                            PopupItem(
                                label = "Chuyển nhóm thẻ",
                                icon = PathIcon(Icons.TABS, fg),
                                submenu = { moveGroupItems() }
                            )
                        )
                    }
                    showPopup(anchor, items)
                }
            }
        }

        // Back / đóng bảng: thu menu nhóm trước; đóng hẳn thì đưa nhóm đang xem về nhóm của tab đang hiển thị.
        // Back: thu menu đang mở trước, rồi thoát chế độ chọn, cuối cùng mới đóng bảng.
        activeClose = {
            when {
                popupCard != null -> dismissPopup()
                groupCard != null -> dismissGroupMenu()
                selection.active -> exitSelectMode()
                searchPill.isOpen -> searchPill.collapse()
                else -> dismissAnimated()
            }
        }

        beforeDismiss = {
            // Do not refresh backdrop or rebuild cards while shrinking the surface.
            searchPill.hideKeyboard()
            dismissGroupMenu(false)
            dismissPopup(false)
            tabManager.syncGroupToActive()
        }
        renderCards()

        scroll.addView(columns)
        cardsTarget.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        cardsTarget.addView(statusFade, FrameLayout.LayoutParams(-1, 0, Gravity.TOP))
        // Khoảng trống đẩy thanh đáy xuống; lưới cuộn dưới header và thanh đáy qua padding của scroll.
        root.addView(View(activity), LinearLayout.LayoutParams(-1, 0, 1f))

        // Thanh đáy cố định: tạo tab, số lượng tab và hoàn tất.
        val bottomBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(4))
            clipChildren = false
            clipToPadding = false
        }
        val addButton = createCircleIconButton(
            target,
            symbol = "+",
            iconColor = Theme.safariButtonBlue(menuDark),
            fillColor = if (menuDark) Color.argb(88, 68, 70, 78) else Color.argb(105, 255, 255, 255),
            strokeColor = if (menuDark) Color.argb(115, 220, 220, 230) else Color.argb(135, 125, 125, 136),
            iconTextSize = 27f,
            onLongClick = {
                showClosedTabsSheet { entry ->
                    dismissAnimated { onReopenClosedTab(entry) }
                }
            },
            longClickEnabled = { !selection.active }
        ) {
            if (selection.active) {
                onMoreClicked()
            } else {
                dismissAnimated { onCreateTab() }
            }
        }
        bottomBar.addView(addButton, LinearLayout.LayoutParams(dp(52), dp(52)).apply {
            setMargins(dp(4), 0, dp(8), 0)
        })
        // Chế độ chọn: dấu + chuyển thành ⋯ (cùng bộ spring), giữ lâu bị tắt; chạm ⋯ mở menu thao tác.
        val moreGlyph = ImageView(activity).apply {
            setImageDrawable(PathIcon(Icons.MORE_HORIZ, Theme.safariButtonBlue(menuDark)))
            setPadding(dp(11), dp(11), dp(11), dp(11))
            alpha = 0f
            visibility = View.INVISIBLE
            scaleX = 0.6f
            scaleY = 0.6f
        }
        addButton.addView(moreGlyph, FrameLayout.LayoutParams(-1, -1))
        val plusGlyph = addButton.getChildAt(1)
        selectMenuAnchor = addButton
        morphAddButton = { toMore ->
            val shown = if (toMore) moreGlyph else plusGlyph
            val hidden = if (toMore) plusGlyph else moreGlyph
            AnimationSystem.fade(hidden, 0f) { if (selection.active == toMore) hidden.visibility = View.INVISIBLE }
            AnimationSystem.scaleTo(hidden, 0.6f, 0.6f)
            shown.visibility = View.VISIBLE
            AnimationSystem.fade(shown, 1f)
            AnimationSystem.scaleTo(shown, 1f, 1f)
            addButton.contentDescription = if (toMore) "Thao tác với tab đã chọn" else "Tab mới"
        }

        // Đổi chế độ sẽ chuyển WebView sang nhóm tương ứng rồi dựng lại lưới từ danh sách độc lập.
        val countPill = createModePill(target) { isPrivate ->
            if (closing) return@createModePill false
            val changed = onModeChange(isPrivate)
            if (changed) {
                if (selection.active) exitSelectMode(animate = false)
                dismissGroupMenu(false)
                dismissPopup(false)
                tabQuery = ""
                searchPill.collapse(animate = false)
                updateGroupPill()
                countLabel?.text = "${tabManager.count()} tab"
                renderCards()
                modeToneSampler?.reset()
                groupToneSampler?.reset()
                searchToneSampler?.reset()
            }
            changed
        }
        // Keep the outer actions in their weighted row. Only the segmented control is capped.
        val pillSlot = object : FrameLayout(activity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = View.MeasureSpec.getSize(widthMeasureSpec)
                val portraitChrome = 2 * dp(12) + bottomBar.paddingLeft + bottomBar.paddingRight +
                    2 * (dp(52) + dp(4) + dp(8) + dp(8))
                val safeWidth = if (hostRoot.width > hostRoot.height)
                    (hostRoot.height - portraitChrome).coerceIn(0, available) else available
                val preferred = modeControl?.preferredWidthPx(dp(48)) ?: safeWidth
                countPill.layoutParams.width = minOf(safeWidth, preferred)
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply { clipChildren = false; clipToPadding = false }
        bottomBar.addView(pillSlot, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            setMargins(dp(8), 0, dp(8), 0)
        })
        pillSlot.addView(countPill, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

        val doneButton = createDoneButton { if (selection.active) exitSelectMode() else dismissAnimated() }
        bottomBar.addView(doneButton, LinearLayout.LayoutParams(dp(52), dp(52)).apply {
            setMargins(dp(8), 0, dp(4), 0)
        })
        root.addView(bottomBar)
        GlassSystem.preserveForegroundPalette(groupPill)
        GlassSystem.preserveForegroundPalette(searchPill.view)
        var groupToneProgress = if (menuDark) 1f else 0f
        fun applyGroupTone(dark: Boolean, animate: Boolean = true) {
            val targetDark = if (dark) 1f else 0f
            val lightInk = GlassSystem.pagePrimaryText(Color.WHITE)
            val darkInk = GlassSystem.pagePrimaryText(Color.BLACK)
            fun applyProgress(p: Float) {
                groupToneProgress = p
                groupText.setTextColor(GlassTonePalette.blend(lightInk, darkInk, p))
                GlassSystem.applyGlassPillTone(groupPill, p)
            }
            AnimationSystem.discardTimeline(groupToneAnimator)
            groupToneAnimator = null
            if (!animate || !groupPill.isAttachedToWindow || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
                applyProgress(targetDark)
                return
            }
            val startDark = groupToneProgress
            if (startDark == targetDark) return
            val anim = AnimationSystem.glassToneAnimator(startDark, targetDark).apply {
                addUpdateListener { a -> applyProgress(a.animatedValue as Float) }
            }
            groupToneAnimator = anim
            anim.start()
        }
        modeToneSampler = PillBackdropSampler(
            window = activity.window,
            toolbar = bottomBar,
            pill = countPill,
            activePage = { cardsTarget },
            pillIsAbsorbed = { false },
            menuCard = { null },
            needsInitialTone = { true },
            drawHost = cardsTarget,
            onToneChanged = { dark ->
                if (!closing) modeControl?.applyPageTone(dark, selectedTextColor = Theme.safariButtonBlue(dark))
            }
        )
        groupToneSampler = PillBackdropSampler(
            window = activity.window,
            toolbar = header,
            pill = groupPill,
            activePage = { cardsTarget },
            pillIsAbsorbed = { false },
            menuCard = { null },
            needsInitialTone = { true },
            drawHost = cardsTarget,
            onToneChanged = { dark ->
                if (!closing) applyGroupTone(dark)
            }
        )
        searchToneSampler = PillBackdropSampler(
            window = activity.window,
            toolbar = header,
            pill = searchPill.view,
            activePage = { cardsTarget },
            pillIsAbsorbed = { false },
            menuCard = { null },
            needsInitialTone = { true },
            drawHost = cardsTarget,
            onToneChanged = { dark ->
                if (!closing) searchPill.applyBackdropTone(dark)
            }
        )

        val statusController = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        previousLightStatusBars = statusController.isAppearanceLightStatusBars

        fun applyPageTone(dark: Boolean) {
            val tone = if (dark) Color.BLACK else Color.WHITE
            val surface = menuTabsSurfaceColor(dark)
            sheet.setBackgroundColor(surface)

            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                .isAppearanceLightStatusBars = !dark
            statusFade.background = GlassSystem.topFadeGradient(dark, surface)
            applyGroupTone(dark, animate = false)
            searchPill.applyBackdropTone(dark, animate = false)
            modeControl?.applyPageTone(dark, selectedTextColor = Theme.safariButtonBlue(dark), animate = false)
            val addFill = GlassSystem.tabAddButtonFillColor(if (dark) Color.BLACK else Color.WHITE)
            val addStroke = GlassSystem.tabAddButtonStrokeColor(if (dark) Color.BLACK else Color.WHITE)
            (addButton.background as? GradientDrawable)?.apply {
                setColor(addFill)
                setStroke(dp(1), addStroke)
            }
            (addButton.getChildAt(0) as? BlurView)?.background = ovalDrawable(addFill)
            cardViews.values.forEach { card ->
                (card.background as? GradientDrawable)?.setColor(GlassSystem.pageCardColor(tone))
                (card.previewContent.background as? GradientDrawable)?.setColor(GlassSystem.pageCardColor(tone))
                for (i in 0 until card.childCount) {
                    val child = card.getChildAt(i)
                    if (child is TextView) {
                        child.setTextColor(if (i == 1) GlassSystem.pagePrimaryText(menuTone) else GlassSystem.pageSecondaryText(menuTone))
                    }
                }
            }
            refreshCards() // preserve the active outline and existing thumbnail views
            statusFade.invalidate()
        }
        applyPageTone(menuDark)

        // Follow header height after layout (including rotation and window insets).
        fun updateTopFadeHeight(height: Int) {
            val lp = statusFade.layoutParams as FrameLayout.LayoutParams
            if (lp.height != height) {
                lp.height = height
                statusFade.layoutParams = lp
            }
        }
        var initialScrollDone = false
        fun scrollToActiveTabIfNeeded() {
            if (initialScrollDone || closing || !scroll.isAttachedToWindow) return
            if (scroll.scrollY != 0) {
                initialScrollDone = true
                return
            }
            val activeCard = cardViews.values.firstOrNull { it.owner.isActive } ?: return
            if (scroll.height <= 0 || columns.height <= 0 || activeCard.height <= 0) return
            val topPad = if (header.height > 0) header.bottom + dp(2) else scroll.paddingTop
            val botPad = if (bottomBar.height > 0 && root.height > 0) (root.height - bottomBar.top) + dp(4) else scroll.paddingBottom
            if (scroll.paddingTop != topPad || scroll.paddingBottom != botPad) {
                scroll.setPadding(scroll.paddingLeft, topPad, scroll.paddingRight, botPad)
            }
            var y = activeCard.top
            var p = activeCard.parent as? View
            while (p != null && p !== columns) {
                y += p.top
                p = p.parent as? View
            }
            val visibleH = (scroll.height - topPad - botPad).coerceAtLeast(1)
            val maxScroll = (columns.height - visibleH).coerceAtLeast(0)
            val targetY = (y + activeCard.height / 2 - visibleH / 2).coerceIn(0, maxScroll)
            initialScrollDone = true
            if (targetY > 0) {
                scroll.scrollTo(0, targetY)
                scheduleThumbnailScan()
            }
        }
        header.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, _ ->
            updateTopFadeHeight(bottom + dp(GlassSystem.TOP_FADE_EXTRA_DP))
            scroll.post {
                val top = bottom + dp(2)
                if (scroll.paddingTop != top) scroll.setPadding(scroll.paddingLeft, top, scroll.paddingRight, scroll.paddingBottom)
                if (bottomBar.height > 0) scrollToActiveTabIfNeeded()
            }
        }
        bottomBar.addOnLayoutChangeListener { _, _, top, _, _, _, _, _, _ ->
            scroll.post {
                val pad = (root.height - top) + dp(4)
                if (scroll.paddingBottom != pad) scroll.setPadding(scroll.paddingLeft, scroll.paddingTop, scroll.paddingRight, pad)
                if (header.height > 0) scrollToActiveTabIfNeeded()
            }
        }

        // Ẩn bảng cho tới khi morph đã đặt xong trạng thái đầu (thu nhỏ tại nút Tab).
        // Nếu không, khung hình đầu tiên vẽ bảng ở kích thước đầy đủ rồi mới bung -> nháy.
        if (animate) container.alpha = 0f
        glassOverlay.addView(root, FrameLayout.LayoutParams(-1, -1))
        root.clipChildren = false
        root.clipToPadding = false
        hostRoot.addView(container, FrameLayout.LayoutParams(-1, -1))

        statusController.isAppearanceLightStatusBars = !menuDark
        ViewCompat.setOnApplyWindowInsetsListener(container) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val imeBottom = if (landscape) insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
            val bottomInset = maxOf(safe.bottom, imeBottom)
            if (header.height == 0) updateTopFadeHeight(safe.top + dp(GlassSystem.TOP_FADE_EXTRA_DP))
            root.setPadding(safe.left + dp(12), safe.top + dp(8), safe.right + dp(12), bottomInset + dp(8))
            scroll.setPadding(safe.left, scroll.paddingTop, safe.right, scroll.paddingBottom)
            insets
        }
        ViewCompat.requestApplyInsets(container)

        if (animate) {
            // Chờ overlay có kích thước thực trước khi morph từ nút Tab; giữ nguyên controller gốc.
            var morphStarted = false
            fun startMorph() {
                if (morphStarted || closing || !container.isAttachedToWindow) return
                if (container.width <= 0 || container.height <= 0) return
                morphStarted = true
                scrollToActiveTabIfNeeded()

                // Nút Tab nảy lên trước rồi bảng mới nở ra, giống menu ba chấm. Thanh dưới thu gọn (nút ẩn) thì bỏ qua.
                val canPop = origin != null && origin.isShown && origin.alpha > 0.9f
                if (!LiquidMotionEngine.open(
                        container,
                        origin,
                        // Backdrop fills the moving contour. Keep the tab grid and controls
                        // proportional within it, rather than revealing a full-size slice.
                        fillContent = true,
                        contentViews = { listOf(target, glassOverlay) },
                        proportionalContentViews = { listOf(cardsTarget, root) },
                        popScale = if (canPop) Constants.MENU_POP_SCALE else 1f,
                        popTowardTarget = if (canPop) Constants.MENU_POP_TOWARD else 0f,
                        popDelayMs = if (canPop) Constants.MENU_POP_DELAY_MS else 0L,
                        popMaxDistancePx = dp(Constants.TAB_POP_MAX_DP).toFloat(),
                        allowSoftDeformation = false,
                    )) {
                    // enter tự đặt alpha = 0 rồi fade lên, không cần hiện thủ công.
                    AnimationSystem.enter(container)
                }
                // Alpha do morph tự quản (open() đã áp trạng thái đầu); không ép = 1 ở đây vì lúc chờ nút nảy thẻ phải ẩn.
            }
            // Phòng hờ: nếu vì lý do nào đó morph không chạy thì không để bảng ẩn mãi.
            container.postDelayed({
                if (!morphStarted && !closing && container.isAttachedToWindow) container.alpha = 1f
            }, 300L)
            container.post {
                startMorph()
                if (!morphStarted) {
                    val observer = container.viewTreeObserver
                    if (observer.isAlive) {
                        val listener = object : ViewTreeObserver.OnPreDrawListener {
                            override fun onPreDraw(): Boolean {
                                if (container.viewTreeObserver.isAlive) {
                                    container.viewTreeObserver.removeOnPreDrawListener(this)
                                }
                                container.post { startMorph() }
                                return true
                            }
                        }
                        observer.addOnPreDrawListener(listener)
                    }
                }
            }
        }
        }

    }

}

/** Một hàng trong menu kính nổi của bảng tab (menu ⋯ và danh sách "Chuyển nhóm thẻ"). */
private class PopupItem(
    val label: String,
    val icon: Drawable? = null,
    val color: Int? = null,
    val dividerBefore: Boolean = false,
    /** true: đóng menu ngay không animation rồi chạy [onClick] (để mở menu kế tiếp từ cùng nút gốc). */
    val instantDismiss: Boolean = false,
    /** Khác null: chạm thì đổi trang ngay trong cùng thẻ sang danh sách này (như mục Lịch sử của menu ba chấm), không đóng menu. */
    val submenu: (() -> List<PopupItem>)? = null,
    val onClick: () -> Unit = {}
)

/** FrameLayout báo lại mọi lần chạm xuống (ACTION_DOWN) trước khi con xử lý, để bảng tab biết có chạm ra ngoài một viên đang nở. */
private class TouchWatchFrameLayout(context: android.content.Context) : FrameLayout(context) {
    var onTouchDown: ((android.view.MotionEvent) -> Unit)? = null
    var blockTouches = false

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (blockTouches) return true
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) onTouchDown?.invoke(ev)
        return super.dispatchTouchEvent(ev)
    }
}
