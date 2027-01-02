package com.example.webedge

import android.animation.ValueAnimator
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import eightbitlab.com.blurview.BlurTarget

/** Những gì [ToolbarController] cần từ Activity. */
internal interface ToolbarHost {
    fun canNavigateBack(): Boolean
    val autoHideBar: Boolean
    val isNight: Boolean
    val density: Float
    val foreground: Int
    val imeBottom: Int
    val isAddressImeSession: Boolean
    fun onAddressFocusChanged(focused: Boolean)
    val currentUrl: String
    val blurTarget: BlurTarget
    val rootView: View
    /** Vệt mờ dưới cùng, co/giãn cùng thanh địa chỉ. */
    val bottomFade: View
    val isMenuOpen: Boolean
    val canChangeRailOnScroll: Boolean
    val isFindBarShown: Boolean
    fun goBack()
    fun toggleMenu()
    fun openTabSwitcher()
    /** Mở menu trang (chia sẻ, lưu trang, tải lại, cỡ chữ...) từ nút trong viên thuốc địa chỉ. */
    fun togglePageMenu()
    fun load(input: String)
    fun scheduleSuggest(query: String)
    fun hideSuggestions()
    fun syncOrbMenuVisibility()
    /** Ép kính mờ chụp lại nền mỗi khung hình trong [durationMs] (lúc thanh đang chuyển động). */
    fun syncBlur(durationMs: Long)
    /** Sao chép [value] vào clipboard (kèm thông báo). */
    fun copyText(value: String)
    /** Hiện menu kính ngay phía trên [anchor], căn theo điểm chạm [rawX]. */
    fun showAddressMenu(anchor: View, rawX: Float, actions: List<ContextMenuController.Action>)
    /** Đóng menu Sao chép / Dán / Dán và đi nếu đang mở (nội dung ô nhập đã đổi hoặc rời chế độ nhập). */
    fun dismissAddressMenu()
    fun pushBottomReserve()
}

/**
 * Thanh dưới nổi: nút quay lại, viên thuốc địa chỉ (tab, ô nhập, menu trang), nút ba chấm,
 * cùng trạng thái thu gọn/ẩn. Sở hữu các view của thanh; Activity đọc lại qua các thuộc tính.
 */
internal class ToolbarController(
    private val activity: ComponentActivity,
    private val host: ToolbarHost,
    private val bottomBarHeightDp: Int,
    private val accent: Int,
    private val tabGlassFade: TabGlassFade
) {
    lateinit var bar: LinearLayout
        private set
    lateinit var urlPill: LinearLayout
        private set
    lateinit var urlPillFrame: FrameLayout
        private set
    lateinit var urlBar: AddressEditText
        private set
    lateinit var backBtn: FrameLayout
        private set
    lateinit var menuBtn: FrameLayout
        private set
    // Publish the resolved ink, including intermediate tab-fade colors.
    private var pillInk: Int? = null
    var onPillInkChanged: ((Int) -> Unit)? = null
        set(value) {
            field = value
            value?.invoke(pillInk ?: host.foreground)
        }

    lateinit var pageMenuBtn: ImageView
        private set
    lateinit var tabBtn: ImageView
        private set
    private lateinit var searchIcon: ImageView
    private lateinit var clearQueryBtn: ImageView
    private lateinit var cancelSearchBtn: FrameLayout
    lateinit var pillProgress: PillProgress
        private set

    private lateinit var rail: FrameLayout
    val sideRailView: View get() = rail
    private lateinit var railGlass: LiquidGlassBlurView
    private lateinit var railScroll: ScrollView
    private lateinit var railColumn: LinearLayout
    private lateinit var railFusion: RailFusionRenderer
    private val sideRailButtons: List<View> get() = listOf(tabBtn, pageMenuBtn, menuBtn, orbSlot)
    val sideRailRows: Int get() = sideRailButtons.size
    lateinit var orbSlot: FrameLayout
        private set
    lateinit var sideSearchButton: FrameLayout
        private set
    private var dockEdge = DockEdge.BOTTOM
    private var sideChromeVisible = true
    private var railSuppressed = false
    private var railInteractive = false
    private var sideMenuBlocksRailInput = false
    private val railMorph = RailMorphState()
    private var railStretch = false
    private var reachFold = false
    private var committingReach = false
    private var reachGuard: android.view.ViewTreeObserver.OnPreDrawListener? = null
    private var reachSlide: AnimationSystem.FloatSpringHandle? = null

    val reachMoving get() = reachGuard != null
    val dockMotionBusy get() = reachMoving || railMorph.running || railStretch || hasSideAddressHandoff

    fun recheckReachMove() {
        if (reachMoving) sideSearchButton.rootView.postInvalidateOnAnimation()
    }

    private fun syncReachInput() {
        updateRailInput()
        updateSideSearchAccessibility()
    }

    fun cancelReachMove() {
        val guard = reachGuard ?: return
        reachGuard = null
        if (rail.viewTreeObserver.isAlive) rail.viewTreeObserver.removeOnPreDrawListener(guard)
        reachSlide?.cancel()
        reachSlide = null
        sideSearchButton.translationX = 0f
        reachFold = false
        updateRail(animate = false)
        syncReachInput()
    }

    fun moveReach(edge: DockEdge, targetX: Int, allowed: () -> Boolean, uiAvailable: () -> Boolean,
                  canFinish: () -> Boolean, phase: (String) -> Unit, commit: () -> Unit) {
        if (dockMotionBusy || !allowed()) return
        val distance = targetX - sideSearchButton.left
        val transfer = ReachTransfer(reopen = !barHidden)
        lateinit var guard: android.view.ViewTreeObserver.OnPreDrawListener

        fun release() {
            if (reachGuard !== guard) return
            rail.viewTreeObserver.removeOnPreDrawListener(guard)
            reachGuard = null
            reachSlide = null
            reachFold = false
            syncReachInput()
        }
        fun handoff() {
            if (reachGuard !== guard) return
            if (transfer.commit(canFinish())) {
                dockEdge = edge
                // Keep the button at its visual destination across the layout traversal.
                sideSearchButton.translationX = 0f
                sideSearchButton.offsetLeftAndRight(targetX - sideSearchButton.left)
                committingReach = true
                try { commit() } finally { committingReach = false }
                phase("COMMIT")
                rail.requestLayout()
                return
            }
            val ready = !rail.isLayoutRequested && !sideSearchButton.isLayoutRequested &&
                rail.left == targetX && sideSearchButton.left == targetX
            if (!transfer.layoutReady(ready)) return
            if (transfer.stage == ReachTransfer.Stage.DONE) { release(); return }
            reachFold = false
            phase("OPEN")
            updateRail(animate = true) { if (transfer.opened()) release() }
        }
        fun slide() {
            if (reachGuard !== guard || !transfer.startSlide()) return
            phase("SLIDE")
            fun land() {
                sideSearchButton.translationX = distance.toFloat()
                if (!transfer.land()) return
                handoff()
            }
            if (!ValueAnimator.areAnimatorsEnabled() || distance == 0) { land(); return }
            reachSlide = AnimationSystem.springFloat(0f, distance.toFloat(), AnimationSystem.SETTLE,
                onUpdate = { value ->
                    if (reachGuard === guard) sideSearchButton.translationX = ReachTransfer.boundedOffset(value, distance)
                }, onEnd = { canceled, _, _ ->
                    if (!canceled && reachGuard === guard) land()
                })
        }
        guard = android.view.ViewTreeObserver.OnPreDrawListener {
            if (!uiAvailable() || transfer.stage < ReachTransfer.Stage.LAYOUT && !allowed()) cancelReachMove() else handoff()
            true
        }
        reachGuard = guard
        syncReachInput()
        rail.viewTreeObserver.addOnPreDrawListener(guard)
        reachFold = true
        phase("START")
        if (barHidden) slide() else updateRail(animate = true, onFinished = ::slide)
    }
    private var addressOpen = false
    private var addressClosing = false
    private var addressLayout: OneShotPreDrawListener? = null
    private val addressRailReturn = SideAddressRailReturn()
    private var railRestoreLayout: OneShotPreDrawListener? = null
    val isSideAddressShowing: Boolean get() = addressOpen || addressClosing
    val hasSideAddressHandoff: Boolean get() = isSideAddressShowing || addressRailReturn.saved != null

    /** Toàn bộ view của thanh được dựng cùng lúc trong [createToolbar]. */
    val isCreated: Boolean get() = ::bar.isInitialized

    private var addressPull: ((MotionEvent) -> Unit)? = null
    fun observeAddressPull(event: MotionEvent) { addressPull?.invoke(event) }

    private var programmatic = false
    private var searchMode = false
    private var backVisibilityBeforeSearch = View.VISIBLE
    private var menuVisibilityBeforeSearch = View.VISIBLE
    private var tabVisibilityBeforeSearch = View.VISIBLE
    private var pageMenuVisibilityBeforeSearch = View.VISIBLE

    /** "Ẩn" nghĩa là thu gọn: ô địa chỉ co nhỏ, hai nút tròn mờ đi. */
    var barHidden = false
        private set

    /** Trạng thái đích của thanh dưới/vệt mờ: khác visibility vì lúc đang ẩn dần view vẫn VISIBLE. */
    var barPresent = true
        private set
    private var bottomFadePresent = true

    /** Thanh địa chỉ gọn: [‹]  tên miền  [⋯]. */
    fun createToolbar() {
        pillProgress = PillProgress(accent, 2.5f * host.density)
        // Cùng kiểu với nút ba chấm: khung bo góc + BlurView gắn sau khi blurTarget được khởi tạo.
        backBtn = glassToolbarButton(
            GlassSystem.Preset.TOOLBAR_BUTTON, Icons.ARROW_BACK, 13, "Quay lại"
        )
        backBtn.alpha = 0.3f
        backBtn.setOnClickListener { host.goBack() }
        AnimationSystem.press(backBtn, Constants.PRESS_SCALE_BTN)

        // Nút ba chấm dùng cùng bộ render kính blur thật với OrbMenu.
        // BlurView được gắn sau khi blurTarget được khởi tạo bên dưới.
        menuBtn = glassToolbarButton(
            GlassSystem.Preset.ORB_BUTTON, Icons.MORE_HORIZ, 12, "Mở menu"
        )
        menuBtn.setOnClickListener { host.toggleMenu() }
        AnimationSystem.press(menuBtn, Constants.PRESS_SCALE_BTN)

        // Nút menu trang thay chỗ nút tải lại; tải lại nằm trong menu trang và kéo-để-làm-mới.
        pageMenuBtn = ImageView(activity)
        pageMenuBtn.setImageDrawable(object : PathIcon(Icons.PAGE_MENU, host.foreground) {
            override fun setAdaptiveForegroundColor(color: Int) {
                super.setAdaptiveForegroundColor(color)
                if (pillInk == color) return
                pillInk = color
                onPillInkChanged?.invoke(color)
            }
        })
        pageMenuBtn.setPadding(dp(6), dp(6), dp(6), dp(6))
        pageMenuBtn.contentDescription = "Menu trang"
        pageMenuBtn.setOnClickListener { host.togglePageMenu() }
        AnimationSystem.press(pageMenuBtn, Constants.PRESS_SCALE_SMALL)
        // === Nút Multi-tab (đối xứng với pageMenuBtn) ===
        tabBtn = ImageView(activity)
        tabBtn.setImageDrawable(PathIcon(Icons.TABS, host.foreground))
        tabBtn.contentDescription = "Thẻ"
        tabBtn.setPadding(dp(6), dp(6), dp(6), dp(6))
        tabBtn.setOnClickListener { host.openTabSwitcher() }
        AnimationSystem.press(tabBtn, Constants.PRESS_SCALE_SMALL)

        urlBar = AddressEditText(activity)
        urlBar.ellipsize = TextUtils.TruncateAt.END
        urlBar.hint = "Tìm kiếm hoặc nhập địa chỉ"
        urlBar.setTextColor(host.foreground)
        urlBar.setHintTextColor(Color.GRAY)
        urlBar.textSize = Constants.ADDRESS_TEXT_SIZE_SP
        urlBar.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        urlBar.gravity = Gravity.CENTER
        urlBar.minHeight = 0
        urlBar.minimumHeight = 0
        urlBar.setPadding(0, 0, 0, 0)
        urlBar.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        urlBar.setSingleLine()
        urlBar.showSoftInputOnFocus = true
        urlBar.imeOptions = EditorInfo.IME_ACTION_GO
        urlBar.setBackgroundColor(Color.TRANSPARENT)
        urlBar.setOnFocusChangeListener { _, hasFocus ->
            host.onAddressFocusChanged(hasFocus)
            if (hasFocus) {
                setBarHidden(false)
                setSearchMode(true)
                urlBar.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                urlBar.ellipsize = null
                val address = host.currentUrl
                setUrlText(address)
                updateClearQueryVisibility()
                urlBar.post {
                    if (urlBar.hasFocus() && TextUtils.equals(urlBar.text, address)) {
                        urlBar.selectAddressFromStart()
                    }
                    if (urlBar.hasFocus()) showAddressKeyboard()
                }
                updateBarVisibility()
            } else {
                host.dismissAddressMenu()
                setSearchMode(false)
                urlBar.ellipsize = TextUtils.TruncateAt.END
                urlBar.gravity = Gravity.CENTER
                host.hideSuggestions()
                showDomain()
                if (dockEdge.isSide) closeSideAddress()
                updateBarVisibility()
            }
        }
        // Giống Safari: lần chạm đầu vào ô nhập chỉ bôi xanh địa chỉ; chạm lại vào địa chỉ đang bôi xanh
        // thì hiện menu Sao chép / Dán / Dán và đi. (EditText chưa có focus thì chạm đầu chỉ lấy focus, không gọi onClick.)
        var tapRawX = 0f
        var tapHadFocus = false
        var tapHadIme = false
        urlBar.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                tapRawX = e.rawX
                tapHadFocus = urlBar.hasFocus()
                tapHadIme = addressKeyboardVisible()
            }
            false
        }
        urlBar.setOnClickListener {
            if (urlBar.hasFocus()) {
                if (!tapHadFocus || !tapHadIme || !addressKeyboardVisible()) {
                    showAddressKeyboard()
                } else {
                    showAddressMenu(tapRawX)
                }
            }
        }
        // Giữ lâu: cùng menu kính (thay menu chọn chữ mặc định). Chưa ở chế độ nhập thì vào chế độ nhập trước,
        // đợi viên thuốc và bàn phím yên vị rồi mới bung menu để menu đứng đúng chỗ.
        urlBar.setOnLongClickListener {
            if (urlBar.hasFocus()) {
                showAddressMenu(tapRawX)
            } else {
                urlBar.requestFocus()
                urlBar.postDelayed({ if (urlBar.hasFocus()) showAddressMenu(tapRawX) }, 380L)
            }
            true
        }
        urlBar.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                host.load(v.text.toString())
                leaveEdit()
                true
            } else false
        }
        urlBar.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (programmatic) return
                // Nội dung đổi (xoá, gõ, dán): menu đang mở thành lỗi thời (nhãn / bản sao chép cũ) nên đóng ngay.
                host.dismissAddressMenu()
                updateClearQueryVisibility()
                if (!urlBar.hasFocus()) return
                host.scheduleSuggest(s?.toString() ?: "")
            }
        })

        searchIcon = ImageView(activity).apply {
            setImageDrawable(PathIcon(Icons.SEARCH, host.foreground))
            setPadding(dp(5), dp(5), dp(5), dp(5))
            contentDescription = "Tìm kiếm"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        clearQueryBtn = ImageView(activity).apply {
            setImageDrawable(PathIcon(Icons.CLOSE, host.foreground))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Xóa nội dung tìm kiếm"
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener {
                host.dismissAddressMenu()
                setUrlText("")
                updateClearQueryVisibility()
                host.hideSuggestions()
                urlBar.requestFocus()
                showAddressKeyboard()
            }
        }

        cancelSearchBtn = glassToolbarButton(
            GlassSystem.Preset.TOOLBAR_BUTTON, Icons.CLOSE, 12, "Thoát tìm kiếm"
        ).apply {
            visibility = View.GONE
            setOnClickListener {
                setUrlText("")
                host.hideSuggestions()
                leaveEdit()
            }
            AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
        }

        // The content stays in a LinearLayout; a BlurView sits behind it in a wrapper.
        // This is the first migrated surface. Other glass surfaces remain on the old
        // drawable helper until they can be converted and visually checked one by one.
        urlPillFrame = FrameLayout(activity)
        addressPull = ElasticPull.observer(urlPillFrame, canStart = { event ->
            val bounds = android.graphics.Rect()
            // Leave cursor placement and selection-handle drags in partially selected input alone.
            val fullSelection = urlBar.length() > 0 &&
                minOf(urlBar.selectionStart, urlBar.selectionEnd) == 0 &&
                maxOf(urlBar.selectionStart, urlBar.selectionEnd) == urlBar.length()
            val touchSurface = if (urlBar.hasFocus()) urlBar else urlPillFrame
            !host.isMenuOpen && urlPillFrame.isShown &&
                (!urlBar.hasFocus() || fullSelection) &&
                touchSurface.getGlobalVisibleRect(bounds) && bounds.contains(event.rawX.toInt(), event.rawY.toInt())
        }, onMotion = { host.syncBlur(350L) })
        urlPill = LinearLayout(activity)
        urlPill.orientation = LinearLayout.HORIZONTAL
        urlPill.gravity = Gravity.CENTER_VERTICAL
        urlPill.background = ColorDrawable(Color.TRANSPARENT)
        urlPill.setPadding(dp(8), 0, dp(8), 0)
        urlPill.overlay.add(pillProgress)
        urlPill.addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
            v.pivotX = (r - l) / 2f
            v.pivotY = (b - t).toFloat()
            pillProgress.setBounds(0, 0, r - l, b - t)
        }
        urlPill.setOnClickListener { setBarHidden(false) }
        urlPill.addView(tabBtn, LinearLayout.LayoutParams(dp(34), dp(34)))
        urlPill.addView(searchIcon, LinearLayout.LayoutParams(dp(30), dp(30)))
        urlPill.addView(urlBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        urlPill.addView(clearQueryBtn, LinearLayout.LayoutParams(dp(30), dp(30)))
        urlPill.addView(pageMenuBtn, LinearLayout.LayoutParams(dp(34), dp(34)))

        // Thanh dưới: chế độ thường có Back / Pill / Menu; Search Mode chuyển thành Pill / Cancel.
        bar = object : LinearLayout(activity) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
                (!dockEdge.isSide || !addressClosing) && super.dispatchTouchEvent(ev)
        }
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.clipChildren = false
        bar.addView(backBtn, LinearLayout.LayoutParams(dp(bottomBarHeightDp), dp(bottomBarHeightDp)))
        val pillLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        pillLp.setMargins(dp(8), 0, dp(8), 0)
        urlPillFrame.addView(urlPill, FrameLayout.LayoutParams(-1, -1))
        bar.addView(urlPillFrame, pillLp)
        bar.addView(menuBtn, LinearLayout.LayoutParams(dp(bottomBarHeightDp), dp(bottomBarHeightDp)))
        bar.addView(cancelSearchBtn, LinearLayout.LayoutParams(dp(bottomBarHeightDp), dp(bottomBarHeightDp)))
    }

    val liveRailCover = LiveRailCover { rail.invalidate() }

    private var bottomPillFusion: BottomPillFusion? = null
    internal var bottomFusionOwnedCompact = false
        private set

    fun attachBottomFusion(toolbarHost: FrameLayout, orbProvider: () -> FrameLayout?) {
        val sampler = GlassSystem.createRailFusionBlurView(activity, host.blurTarget, host.density).apply {
            visibility = View.INVISIBLE
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        toolbarHost.addView(sampler, 0, FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM))
        bottomPillFusion = BottomPillFusion(bar, urlPillFrame, urlBar, menuBtn, sampler, host.density, orbProvider)
    }

    val isBottomFusionRunning: Boolean
        get() = bottomPillFusion?.isRunning == true

    fun releaseMenuWithFusion(onSettled: () -> Unit): Boolean {
        if (dockEdge.isSide || barHidden || searchMode) return false
        return bottomPillFusion?.releaseFromMenu(onSettled) == true
    }

    fun absorbMenuWithFusion(onSettled: () -> Unit): Boolean {
        if (dockEdge.isSide || barHidden || searchMode) return false
        return bottomPillFusion?.absorbForMenu(onSettled) == true
    }

    fun cancelBottomFusion() {
        bottomPillFusion?.cancel(resetProgress = true)
    }

    fun attachSideDock(root: FrameLayout) {
        val fusionGlass = GlassSystem.createRailFusionBlurView(activity, host.blurTarget, host.density).apply {
            visibility = View.INVISIBLE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(fusionGlass, FrameLayout.LayoutParams(0, 0))
        sideSearchButton = glassToolbarButton(
            GlassSystem.Preset.TOOLBAR_BUTTON, Icons.SEARCH, 13, "Tìm kiếm hoặc nhập địa chỉ",
            blockTouch = { reachMoving }
        ) { sideSearchButton.isEnabled && sideSearchButton.alpha > .05f }.apply {
            visibility = View.GONE
            setOnClickListener { if (!reachMoving) openSideAddress() }
            AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
        }
        addGlassLayer(sideSearchButton, GlassSystem.Preset.TOOLBAR_BUTTON)
        root.addView(sideSearchButton, FrameLayout.LayoutParams(0, 0))

        rail = object : FrameLayout(activity) {
            override fun draw(canvas: android.graphics.Canvas) {
                val save = canvas.save()
                liveRailCover.clip(canvas, this)
                super.draw(canvas)
                canvas.restoreToCount(save)
            }

            override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
                (reachMoving && railInteractive) || (railAcceptsInput && super.dispatchTouchEvent(ev))
        }.apply {
            val radius = dp(DockLayout.TOUCH_DP / 2)
            background = roundedDrawable(radius.toFloat(), Color.TRANSPARENT)
            clipToOutline = true
            visibility = View.GONE
        }
        addGlassLayer(rail, GlassSystem.Preset.TOOLBAR_BUTTON, liveAffine = false)
        railGlass = rail.getChildAt(0) as LiquidGlassBlurView
        railFusion = RailFusionRenderer(fusionGlass, sideSearchButton, sideSearchButton.getChildAt(0) as LiquidGlassBlurView,
            rail, railGlass, padding = dp(14))
        railColumn = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        orbSlot = FrameLayout(activity)
        railScroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(railColumn, FrameLayout.LayoutParams(-1, -2))
        }
        rail.addView(railScroll, FrameLayout.LayoutParams(-1, -1))
        root.addView(rail, FrameLayout.LayoutParams(0, 0))
    }

    fun setSideRailMenuInputBlocked(blocked: Boolean) {
        if (sideMenuBlocksRailInput == blocked) return
        sideMenuBlocksRailInput = blocked
        updateRailInput()
        if (blocked) rail.findFocus()?.clearFocus()
    }

    fun setDockEdge(edge: DockEdge) {
        if (edge == dockEdge) return
        val wasSide = dockEdge.isSide
        val rememberedRail = addressRailReturn.saved
        cancelSideAddress(keepEditor = urlBar.hasFocus())
        snapRail(show = false)
        dockEdge = edge
        barHidden = wasSide && edge.isSide && rememberedRail == false
        if (wasSide != edge.isSide) {
            bottomPillFusion?.cancel(resetProgress = true)
            searchAnim?.cancel()
            searchAnim = null
            AnimationSystem.cancel(bar)
            bar.alpha = 1f
            bar.translationY = 0f
            for (view in listOf(backBtn, menuBtn, tabBtn, pageMenuBtn, urlBar, urlPillFrame, cancelSearchBtn)) {
                AnimationSystem.cancel(view)
                view.translationX = 0f
                view.translationY = 0f
                view.scaleX = 1f
                view.scaleY = 1f
                view.alpha = 1f
            }

            fun move(view: View, parent: LinearLayout, params: LinearLayout.LayoutParams, index: Int = -1) {
                (view.parent as? ViewGroup)?.removeView(view)
                parent.addView(view, index, params)
            }
            val pillParams = urlPillFrame.layoutParams as LinearLayout.LayoutParams
            val touch = dp(DockLayout.TOUCH_DP)
            if (edge.isSide) {
                tabGlassCovers.forEach { it.clear() }
                if (!searchMode) backVisibilityBeforeSearch = backBtn.visibility
                sideRailButtons.forEach { move(it, railColumn, LinearLayout.LayoutParams(-1, touch)) }
                move(cancelSearchBtn, urlPill, LinearLayout.LayoutParams(touch, -1))
                pillParams.setMargins(0, 0, 0, 0)
                menuBtn.getChildAt(0)?.visibility = View.GONE
                cancelSearchBtn.getChildAt(0)?.visibility = View.GONE
                backBtn.visibility = View.GONE
            } else {
                move(tabBtn, urlPill, LinearLayout.LayoutParams(dp(34), dp(34)), 0)
                move(pageMenuBtn, urlPill, LinearLayout.LayoutParams(dp(34), dp(34)))
                move(menuBtn, bar, LinearLayout.LayoutParams(dp(bottomBarHeightDp), dp(bottomBarHeightDp)))
                move(cancelSearchBtn, bar, LinearLayout.LayoutParams(dp(bottomBarHeightDp), dp(bottomBarHeightDp)))
                pillParams.setMargins(dp(8), 0, dp(8), 0)
                menuBtn.getChildAt(0)?.visibility = View.VISIBLE
                cancelSearchBtn.getChildAt(0)?.visibility = View.VISIBLE
            }
            val iconPadding = dp(if (edge.isSide) 13 else 6)
            tabBtn.setPadding(iconPadding, iconPadding, iconPadding, iconPadding)
            pageMenuBtn.setPadding(iconPadding, iconPadding, iconPadding, iconPadding)
            urlPillFrame.layoutParams = pillParams
        }
        backBtn.isClickable = !edge.isSide
        for (view in listOf(menuBtn, tabBtn, pageMenuBtn)) view.isClickable = true
        searchMode = urlBar.hasFocus()
        if (edge.isSide) {
            setSideSearchContent()
            resetSideAddressForLayout()
            updateRail(animate = false)
        } else {
            rail.visibility = View.GONE
            sideSearchButton.visibility = View.GONE
            searchProgress = if (searchMode) 1f else 0f
            finishSearchMode(searchMode)
            bar.visibility = if (barPresent) View.VISIBLE else View.INVISIBLE
            bottomFadePresent = host.imeBottom == 0 || host.isAddressImeSession || urlBar.hasFocus() || host.isFindBarShown
            host.bottomFade.visibility = if (bottomFadePresent) View.VISIBLE else View.INVISIBLE
            host.bottomFade.alpha = if (bottomFadePresent) 1f else 0f
        }
        updateClearQueryVisibility()
    }

    fun updateSideDock(position: DockLayout.Side, touch: Int, railGap: Int) {
        fun place(view: View, height: Int, bottom: Int): Boolean {
            val lp = view.layoutParams as FrameLayout.LayoutParams
            if (lp.width == touch && lp.height == height && lp.leftMargin == position.x &&
                lp.bottomMargin == bottom && lp.gravity == (Gravity.LEFT or Gravity.BOTTOM)) return false
            lp.width = touch
            lp.height = height
            lp.gravity = Gravity.LEFT or Gravity.BOTTOM
            lp.leftMargin = position.x
            lp.bottomMargin = bottom
            view.layoutParams = lp
            return true
        }
        val searchMoved = place(sideSearchButton, touch, position.bottom)
        val railMoved = place(rail, position.railHeight, position.bottom + touch + railGap)
        railFusion.layout(position, touch, railGap)
        if (searchMoved || railMoved) {
            if (reachMoving && !committingReach) cancelReachMove()
            updateRail(animate = false)
        }
    }

    fun resetSideRailForLayout(reveal: Boolean) {
        if (!dockEdge.isSide) return
        if (reveal) {
            barHidden = DockLayout.railHidden(barHidden, requested = false,
                autoHide = host.autoHideBar, blocked = !host.canChangeRailOnScroll)
        }
        updateRail(animate = false)
    }

    fun syncSideVisibility(chromeVisible: Boolean, suppressRail: Boolean) {
        if (!dockEdge.isSide) return
        val changed = sideChromeVisible != chromeVisible || railSuppressed != suppressRail
        sideChromeVisible = chromeVisible
        railSuppressed = suppressRail
        if (!chromeVisible && hasSideAddressHandoff) {
            cancelSideAddress()
            if (urlBar.hasFocus()) leaveEdit()
        }
        sideSearchButton.visibility = if (chromeVisible) View.VISIBLE else View.GONE
        sideSearchButton.isEnabled = !addressOpen && !host.isFindBarShown
        updateSideSearchAccessibility()
        bar.visibility = if (chromeVisible && isSideAddressShowing) View.VISIBLE else View.INVISIBLE
        if (chromeVisible && !suppressRail && !isSideAddressShowing && addressRailReturn.saved != null) {
            restoreSideRailAfterAddress()
            return
        }
        if (!reachMoving && (changed || !barHidden && rail.visibility != View.VISIBLE && chromeVisible && !suppressRail)) {
            updateRail(animate = false)
        }
    }

    private fun updateRail(animate: Boolean, onFinished: (() -> Unit)? = null) {
        val available = sideChromeVisible && !railSuppressed
        val show = available && !reachFold && !barHidden && addressRailReturn.saved == null
        if (!available || !animate || !ValueAnimator.areAnimatorsEnabled()) {
            snapRail(show)
            onFinished?.invoke()
            return
        }
        val origin = LiquidMotionEngine.boundsOnScreen(sideSearchButton)
        if (origin == null || rail.height < origin.height() || rail.width < origin.width()) {
            snapRail(show)
            onFinished?.invoke()
            return
        }
        val transition = railMorph.animateTo(show) ?: run { onFinished?.invoke(); return }
        val diagnosticRail = RotationDiagnostics.railStart(show)
        presentRail(visible = true, interactive = false)

        fun openRail(onEnd: (() -> Unit)? = null) = LiquidMotionEngine.open(
            rail,
            origin = null,
            originRect = origin,
            endCornerRadiusPx = dp(DockLayout.TOUCH_DP / 2).toFloat(),
            onEnd = onEnd,
            glass = railGlass,
            springSpec = AnimationSystem.MENU_MORPH,
            // The scroll viewport is a direct child and carries all the rows, including Orb.
            contentViews = { listOf(railScroll) },
            contentStart = .5f,
            contentSpan = .5f,
            popScale = 1f,
            popTowardTarget = 0f,
            popDelayMs = 0L,
            hideVirtualSeed = true,
            surfaceEffect = railFusion
        )
        fun settle() {
            if (!railMorph.settle(transition)) return
            RotationDiagnostics.railSettled(diagnosticRail, show)
            presentRail(visible = show, interactive = show)
            if (show && ValueAnimator.areAnimatorsEnabled()) {
                // The morph contour stops at the final size. Continue with a small spring stretch.
                rail.pivotY = rail.height * .5f
                railStretch = true
                AnimationSystem.spring(rail, DynamicAnimation.SCALE_Y, 1f, AnimationSystem.SETTLE, velocity = .5f) { railStretch = false }
            } else {
                resetRailStretch()
            }
            onFinished?.invoke()
        }
        if (show) {
            if (!openRail(::settle)) { snapRail(show = true); onFinished?.invoke() }
        } else {
            if (LiquidMotionEngine.popCenterOnScreen(rail) == null) {
                // A rail shown by layout has no session yet. Seed the open endpoint before closing.
                if (!openRail()) {
                    snapRail(show = false)
                    onFinished?.invoke()
                    return
                }
                LiquidMotionEngine.finish(rail)
            }
            LiquidMotionEngine.close(rail, AnimationSystem.MENU_MORPH_CLOSE, ::settle)
        }
    }

    private fun snapRail(show: Boolean) {
        railMorph.snapTo(show)
        LiquidMotionEngine.cancel(rail)
        RotationDiagnostics.railSnap(show)
        resetRailStretch()
        presentRail(visible = show, interactive = show)
    }

    private fun resetRailStretch() {
        railStretch = false
        AnimationSystem.cancel(rail, DynamicAnimation.SCALE_Y)
        rail.scaleY = 1f
    }

    private fun presentRail(visible: Boolean, interactive: Boolean) {
        railInteractive = interactive
        updateRailInput()
        rail.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    private fun updateSideSearchAccessibility() {
        sideSearchButton.importantForAccessibility = if (sideSearchButton.isEnabled && !addressClosing && !reachMoving)
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private val railAcceptsInput: Boolean get() = railInteractive && !sideMenuBlocksRailInput && !reachMoving

    private fun updateRailInput() {
        rail.importantForAccessibility = if (railAcceptsInput) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        rail.descendantFocusability = if (railAcceptsInput) ViewGroup.FOCUS_BEFORE_DESCENDANTS
            else ViewGroup.FOCUS_BLOCK_DESCENDANTS
    }

    private fun setSideSearchContent() {
        setWidth(searchIcon, dp(30))
        setWidth(clearQueryBtn, dp(30))
        searchIcon.visibility = View.VISIBLE
        searchIcon.alpha = 1f
        cancelSearchBtn.visibility = View.VISIBLE
        cancelSearchBtn.alpha = 1f
        for (view in listOf(menuBtn, tabBtn, pageMenuBtn)) {
            view.visibility = View.VISIBLE
            view.alpha = 1f
        }
    }

    private fun openSideAddress() {
        if (!dockEdge.isSide || addressOpen || !sideChromeVisible) return
        val reversing = addressClosing
        addressClosing = false
        addressRailReturn.remember(!barHidden)
        railRestoreLayout?.removeListener()
        railRestoreLayout = null
        addressOpen = true
        setSideSearchContent()
        bar.visibility = View.VISIBLE
        host.syncOrbMenuVisibility()
        host.syncBlur(750)
        if (reversing && LiquidMotionEngine.expandFromSource(urlPillFrame, AnimationSystem.MENU_MORPH) {
                if (addressOpen && dockEdge.isSide) urlBar.requestFocus()
            }) return
        morphSideAddress(animate = true)
    }

    fun resetSideAddressForLayout() {
        if (!dockEdge.isSide) return
        val editing = urlBar.hasFocus() && sideChromeVisible
        val restoreRail = addressRailReturn.saved ?: !barHidden
        cancelSideAddress(keepEditor = editing)
        if (!editing) return
        addressRailReturn.remember(restoreRail)
        addressOpen = true
        bar.visibility = View.VISIBLE
        morphSideAddress(animate = false)
    }

    private fun morphSideAddress(animate: Boolean) {
        urlPillFrame.alpha = 0f
        addressLayout = OneShotPreDrawListener.add(bar) {
            addressLayout = null
            if (!addressOpen || !dockEdge.isSide) return@add
            fun focus() {
                if (animate && addressOpen && dockEdge.isSide) urlBar.requestFocus()
            }
            urlPillFrame.alpha = 1f
            val started = LiquidMotionEngine.open(urlPillFrame, origin = sideSearchButton,
                endCornerRadiusPx = dp(GlassSystem.Preset.ADDRESS_BAR.radiusDp).toFloat(),
                glass = urlPillFrame.getChildAt(0), contentViews = { listOf(urlPill) },
                preset = LiquidMotionEngine.Preset.CAPSULE, onEnd = ::focus, followLayout = true,
                finishWhenSourceLands = true)
            if (!started) focus()
            if (!animate) {
                LiquidMotionEngine.finish(urlPillFrame)
                sideSearchButton.alpha = 0f
            }
        }
    }

    private fun closeSideAddress() {
        if (!addressOpen) return
        addressOpen = false
        addressClosing = true
        addressLayout?.removeListener()
        addressLayout = null
        host.syncBlur(600)
        host.syncOrbMenuVisibility()
        LiquidMotionEngine.close(urlPillFrame) {
            if (!addressClosing) return@close
            addressClosing = false
            urlPillFrame.alpha = 1f
            sideSearchButton.alpha = 1f
            bar.visibility = View.INVISIBLE
            host.syncOrbMenuVisibility()
        }
    }

    private fun restoreSideRailAfterAddress() {
        if (railRestoreLayout != null) return
        // Inset delivery can precede the final layout. Seed fusion from the laid-out dock.
        railRestoreLayout = OneShotPreDrawListener.add(rail) {
            railRestoreLayout = null
            val ready = dockEdge.isSide && sideChromeVisible && !railSuppressed && !isSideAddressShowing
            if (!ready) return@add
            if (rail.isLayoutRequested || sideSearchButton.isLayoutRequested) {
                restoreSideRailAfterAddress()
                return@add
            }
            val restore = addressRailReturn.takeWhenReady(ready = true) ?: return@add
            barHidden = !restore
            updateRail(animate = restore)
        }
    }

    fun cancelSideAddress(keepEditor: Boolean = false) {
        if (!dockEdge.isSide) return
        addressOpen = false
        addressClosing = false
        addressLayout?.removeListener()
        addressLayout = null
        railRestoreLayout?.removeListener()
        railRestoreLayout = null
        addressRailReturn.clear()
        LiquidMotionEngine.cancel(urlPillFrame)
        urlPillFrame.alpha = 1f
        sideSearchButton.alpha = 1f
        if (!keepEditor) bar.visibility = View.INVISIBLE
    }

    fun dispose() {
        cancelReachMove()
        cancelSideAddress()
        searchAnim?.cancel()
        if (::rail.isInitialized) snapRail(show = false)
    }

    private var searchProgress = 0f
    private var searchAnim: AnimationSystem.FloatSpringHandle? = null

    private fun sat(x: Float) = x.coerceIn(0f, 1f)

    private fun setWidth(v: View, px: Int) {
        val lp = v.layoutParams ?: return
        val w = px.coerceAtLeast(0)
        if (lp.width != w) {
            lp.width = w
            v.layoutParams = lp
        }
    }

    /**
     * Vẽ thanh dưới ở tiến độ [p] (0 = thường, 1 = tìm kiếm). Mọi thay đổi bố cục (Back / ba chấm / Hủy,
     * tab / menu trang / kính lúp trong viên thuốc) chạy theo MỘT giá trị spring nên viên thuốc giãn mượt,
     * không còn nhảy vị trí theo kiểu GONE/VISIBLE tức thì.
     */
    private fun applySearchProgress(p0: Float) {
        searchProgress = p0
        val p = sat(p0)
        val h = dp(bottomBarHeightDp)
        val fadeOut = 1f - sat(p * 2.5f)
        val fadeIn = sat((p - 0.3f) / 0.7f)

        setWidth(backBtn, (h * (1f - p)).toInt())
        if (backVisibilityBeforeSearch == View.VISIBLE) backBtn.alpha = backAlpha() * fadeOut
        setWidth(menuBtn, (h * (1f - p)).toInt())
        menuBtn.alpha = fadeOut
        setWidth(cancelSearchBtn, (h * p).toInt())
        cancelSearchBtn.alpha = fadeIn

        setWidth(tabBtn, (dp(34) * (1f - p)).toInt())
        tabBtn.alpha = fadeOut
        setWidth(pageMenuBtn, (dp(34) * (1f - p)).toInt())
        pageMenuBtn.alpha = fadeOut
        setWidth(searchIcon, (dp(30) * p).toInt())
        searchIcon.alpha = fadeIn
        setWidth(clearQueryBtn, (dp(30) * p).toInt())
    }

    /** Trạng thái cuối của chuyển động: đặt visibility/kích thước thật, giống hệt bố cục trước đây. */
    private fun finishSearchMode(active: Boolean) {
        val h = dp(bottomBarHeightDp)
        setWidth(backBtn, h); setWidth(menuBtn, h); setWidth(cancelSearchBtn, h)
        setWidth(tabBtn, dp(34)); setWidth(pageMenuBtn, dp(34))
        setWidth(searchIcon, dp(30)); setWidth(clearQueryBtn, dp(30))
        if (active) {
            backBtn.visibility = View.GONE
            menuBtn.visibility = View.GONE; menuBtn.alpha = 0f
            tabBtn.visibility = View.GONE; tabBtn.alpha = 0f
            pageMenuBtn.visibility = View.GONE; pageMenuBtn.alpha = 0f
            searchIcon.visibility = View.VISIBLE; searchIcon.alpha = 1f
            cancelSearchBtn.visibility = View.VISIBLE; cancelSearchBtn.alpha = 1f
        } else {
            backBtn.visibility = backVisibilityBeforeSearch
            backBtn.alpha = backAlpha()
            menuBtn.visibility = View.VISIBLE; menuBtn.alpha = 1f
            tabBtn.visibility = View.VISIBLE; tabBtn.alpha = 1f
            pageMenuBtn.visibility = View.VISIBLE; pageMenuBtn.alpha = 1f
            searchIcon.visibility = View.GONE
            cancelSearchBtn.visibility = View.GONE
        }
    }

    /** Chuyển toolbar sang bố cục nhập liệu riêng, không thay đổi các controller tìm kiếm hiện có. */
    private fun setSearchMode(active: Boolean) {
        if (!::cancelSearchBtn.isInitialized || searchMode == active) return
        searchMode = active
        if (dockEdge.isSide) {
            setSideSearchContent()
            updateClearQueryVisibility()
            return
        }
        if (active) {
            // Ghi nhớ visibility thực tế (OrbMenu có thể đã thay nút Back từ trước).
            backVisibilityBeforeSearch = backBtn.visibility
            menuVisibilityBeforeSearch = menuBtn.visibility
            tabVisibilityBeforeSearch = tabBtn.visibility
            pageMenuVisibilityBeforeSearch = pageMenuBtn.visibility
        }
        host.syncBlur(900)
        bottomPillFusion?.cancel(resetProgress = true)
        searchAnim?.cancel()
        searchAnim = null
        listOf(backBtn, menuBtn, cancelSearchBtn, tabBtn, pageMenuBtn, searchIcon).forEach { AnimationSystem.cancel(it) }

        // Mọi nút cần thấy trong lúc chuyển động đều VISIBLE (chiếm chỗ theo chiều rộng đang chạy).
        if (backVisibilityBeforeSearch != View.GONE) backBtn.visibility = backVisibilityBeforeSearch
        listOf(menuBtn, cancelSearchBtn, tabBtn, pageMenuBtn, searchIcon).forEach { it.visibility = View.VISIBLE }
        applySearchProgress(searchProgress)

        updateClearQueryVisibility()
        host.syncOrbMenuVisibility()
        host.pushBottomReserve()

        searchAnim = AnimationSystem.springFloat(
            from = searchProgress,
            to = if (active) 1f else 0f,
            spec = if (active) AnimationSystem.MENU_MORPH else AnimationSystem.MENU_MORPH_CLOSE,
            minimumVisibleChange = 0.002f,
            onUpdate = { applySearchProgress(it) },
            onEnd = { canceled, _, _ ->
                if (!canceled) {
                    searchProgress = if (active) 1f else 0f
                    finishSearchMode(active)
                    host.pushBottomReserve()
                }
            }
        )
    }

    private fun swapView(view: View, show: Boolean) {
        AnimationSystem.cancel(view)
        if (show) {
            view.visibility = View.VISIBLE
            view.alpha = 0f
            AnimationSystem.fade(view, 1f, AnimationSystem.QUICK)
        } else {
            AnimationSystem.fade(view, 0f, AnimationSystem.QUICK) {
                if (view.alpha < 0.05f) view.visibility = View.GONE
            }
        }
    }
    private fun updateClearQueryVisibility() {
        if (!::clearQueryBtn.isInitialized) return
        val show = searchMode && urlBar.text.isNotEmpty()
        val on = clearQueryBtn.visibility == View.VISIBLE && clearQueryBtn.alpha > 0.5f
        if (show != on) swapView(clearQueryBtn, show)
    }

    /** Nút tròn của thanh dưới: khung bo góc trong suốt + icon; lớp kính gắn sau bằng [addGlassLayer]. */
    private fun glassToolbarButton(
        preset: GlassSystem.Preset,
        iconPath: String,
        iconPaddingDp: Int,
        description: String,
        blockTouch: () -> Boolean = { false },
        acceptsTouch: () -> Boolean = { true }
    ): FrameLayout = object : FrameLayout(activity) {
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
            blockTouch() || (acceptsTouch() && super.dispatchTouchEvent(ev))
    }.apply {
        isClickable = true
        isFocusable = true
        clipChildren = true
        clipToPadding = true
        background = roundedDrawable(preset.radiusDp * host.density, Color.TRANSPARENT)
        clipToOutline = true
        contentDescription = description
        addView(
            ImageView(context).apply {
                setImageDrawable(PathIcon(iconPath, host.foreground))
                setPadding(dp(iconPaddingDp), dp(iconPaddingDp), dp(iconPaddingDp), dp(iconPaddingDp))
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(-1, -1)
        )
    }

    private var tabGlassCovers: List<TabGlassCover> = emptyList()

    fun setTabGlassFallback(dark: Boolean?) {
        // Trong thanh dọc xoay ngang (side dock), thanh rail chung sở hữu lớp kính sau menuBtn;
        // đặt TabGlassCover lên menuBtn sẽ vẽ đè một vòng tròn đặc không bao giờ được reveal vì bar dưới đang ẩn.
        if (dark == null || dockEdge.isSide) {
            tabGlassCovers.forEach { it.clear() }
            return
        }
        if (tabGlassCovers.isEmpty()) {
            val radius = GlassSystem.Preset.ADDRESS_BAR.radiusDp * host.density
            tabGlassCovers = listOf(backBtn, urlPillFrame, menuBtn).mapNotNull { frame ->
                val glass = frame.getChildAt(0) as? LiquidGlassBlurView ?: return@mapNotNull null
                TabGlassCover(tabGlassFade, frame, glass, radius)
            }
        }
        tabGlassCovers.forEach { it.hold(dark) }
    }

    fun revealTabGlass(dark: Boolean) {
        if (dockEdge.isSide) {
            tabGlassCovers.forEach { it.clear() }
            return
        }
        tabGlassCovers.forEach { it.reveal(dark) }
    }

    /** Nút Hủy của chế độ tìm kiếm dùng cùng lớp kính blur như Back / ba chấm. */
    fun addSearchGlassLayers() = addGlassLayer(cancelSearchBtn, GlassSystem.Preset.TOOLBAR_BUTTON)

    /** Đặt lớp kính mờ (BlurView) xuống dưới cùng của một nút; chỉ gọi được sau khi blurTarget đã tạo. */
    fun addGlassLayer(
        button: FrameLayout,
        preset: GlassSystem.Preset,
        liveAffine: Boolean = true,
        seabedGlass: Boolean = true
    ) {
        button.addView(
            GlassSystem.createBlurView(activity, host.blurTarget, preset, host.density, host.isNight,
                liveAffine = liveAffine, seabedGlass = seabedGlass).apply {
                isClickable = false
                isFocusable = false
            },
            0,
            FrameLayout.LayoutParams(-1, -1)
        )
    }

    // "Ẩn" nghĩa là thu gọn: ô địa chỉ co nhỏ, hai nút tròn mờ đi; chạm hoặc vuốt lên để mở lại
    fun setBarHidden(hide: Boolean) {
        if (reachMoving) return
        if (dockEdge.isSide) {
            val blocked = addressRailReturn.saved != null || !host.canChangeRailOnScroll
            val hidden = DockLayout.railHidden(barHidden, hide, host.autoHideBar, blocked)
            if (hidden != barHidden) {
                barHidden = hidden
                updateRail(animate = true)
            }
            return
        }
        if (hide && searchMode) return
        if (hide && !host.autoHideBar) return
        if (hide == barHidden) return
        barHidden = hide
        AnimationSystem.scaleTo(
            urlPillFrame, if (hide) 0.58f else 1f, if (hide) 0.62f else 1f
        )
        AnimationSystem.scaleTo(urlBar, if (hide) 1.2f else 1f)
        backBtn.isClickable = !hide
        menuBtn.isClickable = !hide
        pageMenuBtn.isClickable = !hide
        tabBtn.isClickable = !hide
        AnimationSystem.fade(backBtn, if (hide) 0f else backAlpha(), AnimationSystem.SETTLE)
        AnimationSystem.scaleTo(backBtn, if (hide) 0.5f else 1f)
        host.syncOrbMenuVisibility()
        // Menu trigger cũng co về Pill; nếu bảng menu đang mở thì chính MenuController morph cả thẻ.
        if (!host.isMenuOpen) animateMenuButtonCompact(hide)
        AnimationSystem.fade(pageMenuBtn, if (hide) 0f else 1f, AnimationSystem.SETTLE)
        AnimationSystem.fade(tabBtn, if (hide) 0f else 1f, AnimationSystem.SETTLE)
        AnimationSystem.fade(host.bottomFade, if (hide) 0.35f else 1f, AnimationSystem.SETTLE)
        host.pushBottomReserve()
    }

    fun revealDockAfterNavigation() {
        cancelReachMove()
        if (!dockEdge.isSide) {
            setBarHidden(false)
        } else if (addressRailReturn.saved == null && barHidden && (railSuppressed || host.canChangeRailOnScroll)) {
            barHidden = false
            updateRail(animate = true)
        }
    }

    /** Co nút ba chấm vào tâm Pill bằng đúng spring preset dùng cho morph của menu. */
    private fun animateMenuButtonCompact(compact: Boolean) {
        if (!::menuBtn.isInitialized || !::urlPillFrame.isInitialized) return
        if (compact) {
            val buttonLoc = IntArray(2)
            val pillLoc = IntArray(2)
            val buttonTx = menuBtn.translationX
            val buttonTy = menuBtn.translationY
            val buttonSx = menuBtn.scaleX
            val buttonSy = menuBtn.scaleY
            val pillTx = urlPillFrame.translationX
            val pillTy = urlPillFrame.translationY
            val pillSx = urlPillFrame.scaleX
            val pillSy = urlPillFrame.scaleY
            menuBtn.translationX = 0f
            menuBtn.translationY = 0f
            menuBtn.scaleX = 1f
            menuBtn.scaleY = 1f
            urlPillFrame.translationX = 0f
            urlPillFrame.translationY = 0f
            urlPillFrame.scaleX = 1f
            urlPillFrame.scaleY = 1f
            menuBtn.getLocationInWindow(buttonLoc)
            urlPillFrame.getLocationInWindow(pillLoc)
            menuBtn.translationX = buttonTx
            menuBtn.translationY = buttonTy
            menuBtn.scaleX = buttonSx
            menuBtn.scaleY = buttonSy
            urlPillFrame.translationX = pillTx
            urlPillFrame.translationY = pillTy
            urlPillFrame.scaleX = pillSx
            urlPillFrame.scaleY = pillSy
            val targetX = pillLoc[0] + urlPillFrame.width / 2f - buttonLoc[0] - menuBtn.width / 2f
            val targetY = pillLoc[1] + urlPillFrame.height / 2f - buttonLoc[1] - menuBtn.height / 2f
            AnimationSystem.spring(menuBtn, DynamicAnimation.TRANSLATION_X, targetX, AnimationSystem.MENU_MORPH_CLOSE)
            AnimationSystem.spring(menuBtn, DynamicAnimation.TRANSLATION_Y, targetY, AnimationSystem.MENU_MORPH_CLOSE)
            AnimationSystem.scaleTo(menuBtn, AnimationSystem.COLLAPSE_SCALE, spec = AnimationSystem.MENU_MORPH_CLOSE)
            AnimationSystem.fade(menuBtn, 0f, AnimationSystem.MENU_MORPH_CLOSE)
        } else {
            AnimationSystem.spring(menuBtn, DynamicAnimation.TRANSLATION_X, 0f, AnimationSystem.MENU_MORPH)
            AnimationSystem.spring(menuBtn, DynamicAnimation.TRANSLATION_Y, 0f, AnimationSystem.MENU_MORPH)
            AnimationSystem.scaleTo(menuBtn, 1f, 1f, AnimationSystem.MENU_MORPH)
            AnimationSystem.fade(menuBtn, 1f, AnimationSystem.QUICK)
        }
    }

    // Ẩn thanh địa chỉ khi đang gõ trong ô nhập của trang (tránh che nội dung), hoặc khi đang tìm trong trang.
    fun updateBarVisibility() {
        val findOn = host.isFindBarShown
        val pageTyping = host.imeBottom > 0 && !host.isAddressImeSession && !urlBar.hasFocus() && !findOn
        val showBar = !(findOn || pageTyping)
        if (dockEdge.isSide) {
            barPresent = showBar
            host.bottomFade.visibility = View.GONE
            host.syncOrbMenuVisibility()
            host.pushBottomReserve()
            return
        }
        val showFade = !pageTyping
        // Chỉ chạy animation khi trạng thái thật sự đổi (hàm này được gọi lại mỗi lần insets thay đổi).
        if (showBar != barPresent) {
            barPresent = showBar
            if (showBar) AnimationSystem.appear(bar, dp(16).toFloat())
            else AnimationSystem.disappear(bar, dp(16).toFloat())
        }
        if (showFade != bottomFadePresent) {
            bottomFadePresent = showFade
            if (showFade) AnimationSystem.appear(host.bottomFade, fromScale = 1f, toAlpha = if (barHidden) 0.35f else 1f)
            else AnimationSystem.disappear(host.bottomFade, toScale = 1f)
        }
        host.syncOrbMenuVisibility()
        host.pushBottomReserve()
    }

    fun setUrlText(text: String) {
        programmatic = true
        urlBar.setText(text)
        programmatic = false
        updateClearQueryVisibility()
    }

    fun showDomain() {
        // Trang chủ Summit: để trống thanh địa chỉ thay vì hiện host nội bộ.
        if (HomePage.isHome(host.currentUrl)) {
            setUrlText("")
            return
        }
        val domain = try {
            Uri.parse(host.currentUrl).host
        } catch (e: Exception) {
            null
        }
        setUrlText(domain?.removePrefix("www.") ?: "")
    }

    private fun addressKeyboardVisible(): Boolean =
        ViewCompat.getRootWindowInsets(urlBar)?.isVisible(WindowInsetsCompat.Type.ime())
            ?: (host.imeBottom > 0)

    private fun showAddressKeyboard() {
        if (!urlBar.hasFocus() || !urlBar.isAttachedToWindow) return
        WindowCompat.getInsetsController(activity.window, urlBar).show(WindowInsetsCompat.Type.ime())
    }

    private fun showAddressMenu(rawX: Float) {
        if (!urlBar.hasFocus()) return
        val text = urlBar.text.toString()
        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        // Chỉ hỏi loại dữ liệu (không đọc nội dung) để Android không báo "đã dán từ clipboard" lúc mở menu.
        val hasClipText = clipboard.hasPrimaryClip() &&
            clipboard.primaryClipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true
        fun clipText(): String =
            clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()

        val actions = buildList {
            if (text.isNotBlank()) add(ContextMenuController.Action("Sao chép", Icons.COPY) { host.copyText(text) })
            if (hasClipText) {
                add(ContextMenuController.Action("Dán", Icons.PASTE) {
                    val pasted = clipText()
                    if (pasted.isNotEmpty()) {
                        urlBar.setText(pasted)
                        urlBar.setSelection(pasted.length)
                    }
                })
                add(ContextMenuController.Action("Dán và đi", Icons.SEARCH) {
                    val pasted = clipText().trim()
                    if (pasted.isNotEmpty()) {
                        host.load(pasted)
                        leaveEdit()
                    }
                })
            }
        }
        if (actions.isEmpty()) return
        host.showAddressMenu(urlPillFrame, rawX, actions)
        // Giữ địa chỉ bôi xanh (lần chạm thứ hai mặc định đặt con trỏ và bỏ bôi xanh).
        urlBar.post { if (urlBar.hasFocus() && text == urlBar.text.toString()) urlBar.selectAll() }
    }

    fun leaveEdit() {
        host.dismissAddressMenu()
        host.rootView.requestFocus()
        if (dockEdge.isSide) closeSideAddress()
        WindowCompat.getInsetsController(activity.window, urlBar).hide(WindowInsetsCompat.Type.ime())
    }

    fun updateNav() {
        backBtn.alpha = if (barHidden) 0f else backAlpha()
    }

    private fun backAlpha(): Float = if (host.canNavigateBack()) 1f else 0.3f
}
