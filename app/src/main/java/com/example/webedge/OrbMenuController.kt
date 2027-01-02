package com.example.webedge

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.dynamicanimation.animation.DynamicAnimation
import kotlin.math.roundToInt
import eightbitlab.com.blurview.BlurTarget

@SuppressLint("ClickableViewAccessibility")
class OrbMenuController internal constructor(
    private val rootLayout: FrameLayout,
    private val blurTarget: BlurTarget,
    private val d: Float,
    private val isNight: Boolean,
    private val BOTTOM_BAR_HEIGHT_DP: Int,
    private val onBack: () -> Unit,
    private val onForward: () -> Unit,
    private val onHome: () -> Unit,
    private val onLiveMediaAction: (LiveEvent, LiveMediaAction) -> Unit,
    private val onOpenLive: (LiveEvent) -> Unit,
    private val liveRailCover: LiveRailCover,
    private val dockEdge: () -> DockEdge = { DockEdge.BOTTOM },
    private val dockInsets: () -> DockLayout.Insets = { DockLayout.Insets(0, 0, 0, 0) },
    tabGlassFade: TabGlassFade = TabGlassFade(),
    private val pillBaseColor: Int? = null,
    private val onAssistant: () -> Unit = {}
) {
    private val iconColor = pillBaseColor ?: if (isNight) android.graphics.Color.WHITE else android.graphics.Color.rgb(28, 28, 32)
    private val navigationIcons = ArrayList<PathIcon>(4)

    internal fun applyPillInk(color: Int) {
        glyph.setAdaptiveForegroundColor(color)
        for (icon in navigationIcons) icon.setAdaptiveForegroundColor(color)
    }

    /** Biểu tượng giữa orb: vòng nhẫn, hoặc icon của sự kiện đang chạy (xem [LiveEventHub]). */
    private val glyph = OrbGlyphDrawable(iconColor)
    private val liveListener: () -> Unit = {
        val card = liveCard?.takeUnless { liveCardClosing }
        val events = card?.let { LiveEventHub.visible() }
        val top = if (events == null) LiveEventHub.top() else events.firstOrNull()
        glyph.setLive(top?.kind, top?.progress)
        val description = if (top?.kind == LiveKind.READER_AUDIO) {
            "Mở điều hướng nhanh. Giữ để điều khiển bài đọc"
        } else {
            "Mở điều hướng nhanh"
        }
        if (mainBtn.contentDescription != description) mainBtn.contentDescription = description
        if (card != null && events != null && !card.refresh(events)) dismissLiveCard(immediate = true)
    }

    private var toolbarAvailable = true
    private var temporarilyHidden = false
    private var isExpanded = false
    private var liveCard: LiveActivityCard? = null
    private var liveCardClosing = false
    private var liveHeightSpring: AnimationSystem.FloatSpringHandle? = null
    // Cùng kỹ thuật của PageMenu: ép BlurTarget và BlurView cập nhật mỗi frame
    // trong lúc vỏ kính morph, không chụp lại chính thẻ (tránh đệ quy blur).
    private var liveBlurSync: GlassSystem.BlurSync? = null
    // Khi ấn giữ đã được nhận, ACTION_UP không được chạy PRESS_RELEASE đè lên
    // MENU_POP đang điều khiển cùng scaleX/scaleY của nút nguồn.
    private var liveHoldConsumed = false
    /** Back gesture must dismiss this overlay before navigating the WebView. */
    val isLiveCardShowing: Boolean get() = liveCard != null
    private var isCompacted = false
    private var restoringFromCompact = false
    private var compactedMain = false
    private var anchorView: View? = null
    private var dockSlot: FrameLayout? = null
    val isOpen: Boolean get() = isExpanded || liveCard != null
    private var preDrawListener: ViewTreeObserver.OnPreDrawListener? = null
    private val anchorLocation = IntArray(2)
    private val rootLocation = IntArray(2)

    // Use the active theme rather than hard-coding the study's test lights.
    private val orbAccent = rootLayout.context.obtainStyledAttributes(
        intArrayOf(android.R.attr.colorAccent)
    ).let { colors ->
        try { colors.getColor(0, android.graphics.Color.TRANSPARENT) }
        finally { colors.recycle() }
    }

    private fun createGlass(preset: GlassSystem.Preset): LiquidGlassBlurView =
        (GlassSystem.createBlurView(rootLayout.context, blurTarget, preset, d, isNight,
            liveAffine = true, seabedGlass = true) as LiquidGlassBlurView).apply {
            enableOrbWater(orbAccent)
        }

    private fun createIcon(path: String?, ring: Boolean = false): ImageView =
        ImageView(rootLayout.context).apply {
            // Local sampling controls the glass only. Keep the pill's ink on
            // the ring, live glyph and navigation icons through dock changes.
            if (pillBaseColor != null) GlassSystem.preserveForegroundPalette(this)
            setImageDrawable(if (ring) glyph else PathIcon(path ?: "", iconColor).also { navigationIcons.add(it) })
            scaleType = ImageView.ScaleType.FIT_CENTER
            // 36dp button - 2 × 7dp = 22dp glyph, matching PageMenu.
            setPadding(dp(7), dp(7), dp(7), dp(7))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    private val mainGlass = createGlass(GlassSystem.Preset.ORB_BUTTON)
    private val pullMotion = OrbPullMotion()
    private val pullCenter = FloatArray(2)
    private var backdropSampler: PillBackdropSampler? = null
    private var backdropOwner: WebView? = null
    private var backdropFrameExposed = false
    private var fallbackDark = false
    private var sampledDark: Boolean? = null

    private val mainBtn = FrameLayout(rootLayout.context).apply {
        isClickable = true
        isFocusable = true
        clipChildren = true
        clipToPadding = true
        contentDescription = "Mở điều hướng nhanh"
        addView(mainGlass, FrameLayout.LayoutParams(-1, -1))
        addView(
            createIcon(null, ring = true).apply { setPadding(dp(10), dp(10), dp(10), dp(10)) },
            FrameLayout.LayoutParams(-1, -1)
        )
        elevation = dp(3).toFloat()
    }

    private val tabGlassCover = TabGlassCover(tabGlassFade, mainBtn, mainGlass, GlassSystem.Preset.ORB_BUTTON.radiusDp * d)
    private val subBtns = mutableListOf<FrameLayout>()

    /**
     * Tấm chắn trong suốt phủ toàn màn hình CHỈ khi các nút con đang bung: chặn mọi tương tác với trang / thanh dưới
     * (không cuộn, không bấm link, không vuốt thu nhỏ viên thuốc) và thu orb về ngay khi chạm ra ngoài. Nằm ngay dưới
     * orb nên orb và các nút con vẫn bấm được.
     */
    private val scrim = View(rootLayout.context).apply {
        isClickable = true
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        elevation = dp(2).toFloat() // trên mọi thứ có elevation thấp, vẫn dưới orb (3dp)
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                if (liveCard != null) dismissLiveCard() else collapse()
            }
            true
        }
    }

    private fun showScrim() {
        if (scrim.parent != null) return
        val anchor = if (dockSlot == null) mainBtn else subBtns.firstOrNull() ?: mainBtn
        val index = rootLayout.indexOfChild(anchor).coerceAtLeast(0)
        rootLayout.addView(scrim, index, FrameLayout.LayoutParams(-1, -1))
    }

    private fun hideScrim() {
        // Gỡ sau một nhịp: collapse() có thể được gọi ngay trong lúc scrim đang xử lý chính cú chạm của nó.
        rootLayout.post {
            if (!isExpanded && liveCard == null && !liveCardClosing && scrim.parent === rootLayout) {
                rootLayout.removeView(scrim)
            }
        }
    }

    init {
        rootLayout.addView(
            mainBtn,
            FrameLayout.LayoutParams(dp(BOTTOM_BAR_HEIGHT_DP), dp(BOTTOM_BAR_HEIGHT_DP)).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = dp(16)
                topMargin = dp(16)
            }
        )
        mainBtn.setOnClickListener { toggle() }
        // Giữ đúng phản hồi nảy của các nút kính khác, nhưng chuyển quyền scale cho
        // LiquidMotionEngine khi long-press mở Live Activity.
        ElasticPull.bind(mainBtn, standalone = true, canPull = { !liveHoldConsumed }) { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    liveHoldConsumed = false
                    AnimationSystem.unclipParents(v)
                    AnimationSystem.pressDown(v, AnimationSystem.GLASS_PRESS_SCALE)
                }
                MotionEvent.ACTION_UP -> {
                    if (!liveHoldConsumed) {
                        // Cùng mức nhấn tối thiểu của AnimationSystem.attachGlassPress.
                        val mid = 1f + (AnimationSystem.GLASS_PRESS_SCALE - 1f) * 0.7f
                        if (kotlin.math.abs(v.scaleX - 1f) < kotlin.math.abs(mid - 1f)) {
                            v.scaleX = mid
                            v.scaleY = mid
                        }
                        AnimationSystem.pressUp(v)
                        if (ev.x >= 0f && ev.x <= v.width && ev.y >= 0f && ev.y <= v.height) {
                            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        }
                    }
                    liveHoldConsumed = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (!liveHoldConsumed) AnimationSystem.pressUp(v)
                    liveHoldConsumed = false
                }
            }
        }
        mainBtn.setOnLongClickListener {
            if (!isAvailable()) return@setOnLongClickListener false
            val events = LiveEventHub.visible()
            if (events.isNotEmpty()) {
                liveHoldConsumed = true
                // Huỷ spring nhấn trước khi nút thực sự nảy ra. Không reset alpha,
                // translation vì LiquidMotionEngine sẽ quản lý các thuộc tính đó.
                AnimationSystem.cancel(mainBtn)
                mainBtn.scaleX = 1f
                mainBtn.scaleY = 1f
                showLiveCard(events)
            }
            true
        }
        LiveEventHub.addListener(liveListener)
        liveListener()

        val icons = listOf(Icons.ARROW_BACK, Icons.ARROW_FORWARD, Icons.HOME, Icons.ASSISTANT)
        val labels = listOf("Quay lại", "Tiến tới", "Trang chủ", "Trợ lý AI")
        val actions = listOf(onBack, onForward, onHome, onAssistant)

        for (i in icons.indices) {
            val btn = FrameLayout(rootLayout.context).apply {
                isClickable = true
                isFocusable = true
                contentDescription = labels[i]
                clipChildren = true
                clipToPadding = true
                addView(createGlass(GlassSystem.Preset.ORB_SUB_BUTTON), FrameLayout.LayoutParams(-1, -1))
                addView(createIcon(icons[i]), FrameLayout.LayoutParams(-1, -1))
                setOnClickListener {
                    if (isAvailable()) {
                        actions[i]()
                        collapse()
                    }
                }
                AnimationSystem.attachGlassPress(this)
                visibility = View.GONE
                scaleX = 0f
                scaleY = 0f
                alpha = 0f
                elevation = dp(3).toFloat()
            }
            rootLayout.addView(
                btn,
                FrameLayout.LayoutParams(dp(Constants.ORB_SUB_BUTTON_DP), dp(Constants.ORB_SUB_BUTTON_DP)).apply {
                    gravity = Gravity.TOP or Gravity.START
                    leftMargin = dp(16) + subButtonInset()
                    topMargin = dp(16) + subButtonInset()
                }
            )
            subBtns.add(btn)
        }
        applyAvailability()
    }

    /** Tự bật thẻ thông báo từ Orb khi tác vụ chạy ngầm có kết quả (VD: có danh sách web hoặc đã follow xong). */
    internal fun presentLiveEvent(key: String) {
        if (!isAvailable() || isExpanded || liveCard != null || liveCardClosing) return
        val visible = LiveEventHub.visible()
        val match = visible.firstOrNull { it.key == key } ?: return
        val ordered = listOf(match) + visible.filter { it.key != key }
        AnimationSystem.cancel(mainBtn)
        mainBtn.scaleX = 1f
        mainBtn.scaleY = 1f
        showLiveCard(ordered)
    }

    /** Long press opens the card; normal click still toggles Back / Forward / Home / Assistant. */
    private fun showLiveCard(events: List<LiveEvent>) {
        if (!isAvailable()) return
        if (liveCard != null) {
            if (!liveCardClosing) dismissLiveCard()
            return
        }
        if (rootLayout.width <= 0 || rootLayout.height <= 0) return
        if (isExpanded) collapse()

        val card = LiveActivityCard(rootLayout.context, blurTarget, d, isNight, onLiveMediaAction) { event ->
            // Detach before opening a sheet/Reader so the old glass is never sampled by a new overlay.
            dismissLiveCard(immediate = true)
            onOpenLive(event)
        }
        if (!card.refresh(events)) return
        val edge = dockEdge()
        val insets = dockInsets()
        val margin = dp(12)
        val safeLeft = margin + if (edge.isSide) insets.left else 0
        val safeRight = rootLayout.width - margin - if (edge.isSide) insets.right else 0
        val safeTop = margin + if (edge.isSide) insets.top else 0
        val safeBottom = rootLayout.height - margin - if (edge.isSide) insets.bottom else 0
        val maxHeight = (safeBottom - safeTop).coerceAtLeast(1)
        val rootWindow = IntArray(2)
        val orbWindow = IntArray(2)
        rootLayout.getLocationInWindow(rootWindow)
        mainBtn.getLocationInWindow(orbWindow)
        // Neo như PageMenu: nút gốc nằm trong dấu chân của thẻ, cùng một bề mặt
        // lớn lên tại chỗ, không phải thẻ nằm giữa màn hình rồi "bay" từ Orb tới.
        // PageMenu neo mép phải/đáy theo nút trong pill; Orb ở bên trái nên neo
        // mép trái/đáy của Live Activity theo chính nút Orb.
        val anchorLeft = orbWindow[0] - rootWindow[0]
        val anchorRight = anchorLeft + mainBtn.width
        val width = minOf(dp(420), (safeRight - safeLeft).coerceAtLeast(1))
        val height = card.preferredHeightPx
        val visibleHeight = if (edge.isSide) minOf(height, maxHeight) else height
        val left = (when (edge) {
            DockEdge.RIGHT -> anchorRight - width
            DockEdge.LEFT -> anchorLeft
            DockEdge.BOTTOM -> anchorLeft - dp(2)
        }).coerceIn(safeLeft, (safeRight - width).coerceAtLeast(safeLeft))
        val anchorBottom = orbWindow[1] - rootWindow[1] + mainBtn.height + dp(2)
        fun topFor(heightPx: Int): Int =
            (anchorBottom - heightPx).coerceIn(safeTop, (safeBottom - heightPx).coerceAtLeast(safeTop))
        fun resize() {
            val start = card.layoutParams.height
            val target = if (edge.isSide) minOf(card.preferredHeightPx, maxHeight) else card.preferredHeightPx
            liveHeightSpring?.cancel()
            if (start == target) return
            fun applyHeight(heightPx: Int) {
                val params = card.layoutParams as FrameLayout.LayoutParams
                if (params.height == heightPx) return
                params.height = heightPx
                params.topMargin = topFor(heightPx)
                card.layoutParams = params
            }
            liveBlurSync?.hold(450L)
            liveHeightSpring = AnimationSystem.springFloat(start.toFloat(), target.toFloat(),
                onUpdate = { applyHeight(it.roundToInt().coerceIn(minOf(start, target), maxOf(start, target))) },
                onEnd = { canceled, _, _ -> if (!canceled) applyHeight(target) }
            )
        }
        card.elevation = dp(5).toFloat()
        // Warm the blur at final layout size; only the origin morph owns visible geometry.
        card.alpha = 0.001f
        card.scaleX = 1f
        card.scaleY = 1f
        card.openingDownloadInput = false
        card.acceptsInput = false
        liveCard = card
        if (edge.isSide) liveRailCover.bind(card)
        liveBlurSync = GlassSystem.BlurSync(blurTarget, card.glassView)
        rootLayout.addView(card, FrameLayout.LayoutParams(width, visibleHeight).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            leftMargin = left
            topMargin = topFor(visibleHeight)
        })
        showScrim()
        applyAvailability()
        liveBlurSync?.hold(1000L)
        // Khớp PageMenu: đợi pre-draw của chính BlurView, thêm hai vsync để ảnh
        // mờ kịp xuất hiện rồi mới cho nút pop -> vỏ kính morph -> nội dung hiện.
        var animationStarted = false
        fun finishOpening() {
            if (liveCard !== card || liveCardClosing) return
            card.openingDownloadInput = false
            card.acceptsInput = true
            card.onHeightChanged = ::resize
            resize()
        }
        fun startCardMorph() {
            if (animationStarted || liveCard !== card || liveCardClosing) return
            if (!isAvailable()) {
                dismissLiveCard(immediate = true)
                return
            }
            if (!card.isAttachedToWindow || card.width <= 0 || card.height <= 0) return
            animationStarted = true
            card.openingDownloadInput = true
            val started = LiquidMotionEngine.open(
                view = card,
                origin = mainBtn,
                endCornerRadiusPx = dp(LiveActivityCard.MAX_RADIUS_DP).toFloat(),
                onEnd = ::finishOpening,
                // Reveal proportional content only after the capsule has opened far enough.

                glass = card.glassView,
                surfaceEffect = if (edge.isSide) liveRailCover else null,
                contentViews = { card.contentViews },
                contentStart = 0.38f,
                contentSpan = 0.42f,
                stableCapsule = true,
                springSpec = AnimationSystem.MENU_OPEN,
                // Dùng đúng preset nảy của menu ba chấm: nút pop trước, thẻ morph sau.
                popScale = Constants.MENU_POP_SCALE,
                popTowardTarget = Constants.MENU_POP_TOWARD,
                popDelayMs = Constants.MENU_POP_DELAY_MS
            )
            if (!started) {
                // Cùng đường dự phòng của PageMenu nếu màn hình chưa có origin hợp lệ.
                card.pivotX = 0f
                card.pivotY = card.height.toFloat()
                AnimationSystem.enter(card, spec = AnimationSystem.MENU_MORPH)
                finishOpening()
            }
            liveBlurSync?.hold(850L)
        }
        // PageMenu đợi pre-draw của BlurView, không phải của FrameLayout bên ngoài.
        val glass = card.glassView
        val observer = glass.viewTreeObserver
        if (observer.isAlive) {
            observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (glass.viewTreeObserver.isAlive) {
                        glass.viewTreeObserver.removeOnPreDrawListener(this)
                    }
                    val choreographer = android.view.Choreographer.getInstance()
                    choreographer.postFrameCallback {
                        choreographer.postFrameCallback { startCardMorph() }
                    }
                    return true
                }
            })
        }
        // Như PageMenu: fallback duy nhất nếu thiết bị bỏ qua pre-draw.
        card.postDelayed({ startCardMorph() }, 200L)
    }

    /** Keep one owner for the scrim and always release the source view's morph state. */
    private fun dismissLiveCard(immediate: Boolean = false) {
        val card = liveCard ?: return
        if (liveCardClosing && !immediate) return
        if (immediate || !card.isAttachedToWindow) {
            detachLiveCard(card)
            return
        }
        liveCardClosing = true
        card.openingDownloadInput = false
        card.acceptsInput = false
        card.cancelGesture()
        liveHeightSpring?.cancel()
        liveHeightSpring = null
        // PageMenu dùng cùng nhịp blur 600ms lúc thu về nút gốc.
        liveBlurSync?.hold(600L)
        LiquidMotionEngine.close(card, AnimationSystem.MENU_MORPH_CLOSE) {
            detachLiveCard(card)
        }
    }

    private fun detachLiveCard(card: LiveActivityCard) {
        if (liveCard !== card) return
        card.openingDownloadInput = false
        card.acceptsInput = false
        card.onHeightChanged = null
        liveHeightSpring?.cancel()
        liveHeightSpring = null
        liveBlurSync = null
        LiquidMotionEngine.cancel(card)
        AnimationSystem.cancel(card)
        if (card.parent === rootLayout) rootLayout.removeView(card)
        liveRailCover.bind(null)
        liveCard = null
        liveCardClosing = false
        hideScrim()
        applyAvailability()
    }

    internal fun cancelLiveCardGesture() {
        liveCard?.cancelGesture()
    }

    /** Returns true if Back was consumed by the Live Activity overlay. */
    fun closeLiveCard(immediate: Boolean = false): Boolean {
        if (liveCard == null) return false
        dismissLiveCard(immediate)
        return true
    }

    fun alignWith(backBtn: View) {
        anchorView?.viewTreeObserver?.let { oldObserver ->
            preDrawListener?.let { if (oldObserver.isAlive) oldObserver.removeOnPreDrawListener(it) }
        }
        anchorView = backBtn
        updatePosition()
        val listener = ViewTreeObserver.OnPreDrawListener {
            updatePosition()
            updateWater()
            true
        }
        preDrawListener = listener
        backBtn.viewTreeObserver.addOnPreDrawListener(listener)
    }

    private fun updateWater() {
        val tone = GlassSystem.currentPageBackground()
        for (button in subBtns) {
            (button.getChildAt(0) as? LiquidGlassBlurView)?.updateOrbWater(tone, 0f, 0f)
        }
        if (dockSlot != null || !mainBtn.isShown || mainBtn.alpha <= 0f ||
            !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            pullMotion.reset()
        } else {
            val cx = mainBtn.width * .5f
            val cy = mainBtn.height * .5f
            pullCenter[0] = cx
            pullCenter[1] = cy
            LiveAffineCoordinates.mapPull(mainBtn, pullCenter)
            pullMotion.sample(android.view.animation.AnimationUtils.currentAnimationTimeMillis(),
                (pullCenter[0] - cx) / d, (pullCenter[1] - cy) / d)
        }
        mainGlass.updateOrbWater(tone, pullMotion.x * d, pullMotion.y * d)
        if (pullMotion.settling) mainBtn.postInvalidateOnAnimation()
    }

    internal fun bindTabBackdrop(window: Window, source: (WebView) -> View?, trace: ((String) -> Unit)?) {
        backdropSampler = PillBackdropSampler(
            window = window,
            toolbar = rootLayout,
            pill = mainBtn,
            activePage = {
                backdropOwner?.takeIf { dockSlot == null && backdropFrameExposed && isAvailable() && !isOpen }
                    ?.let(source)
            },
            pillIsAbsorbed = { false },
            menuCard = { null },
            onBackdropTrace = trace,
            needsInitialTone = { sampledDark == null },
            // The orb itself can be detached and reattached around MenuTabs.
            drawHost = rootLayout,
            onToneChanged = { dark ->
                if (sampledDark != dark) {
                    sampledDark = dark
                    updateTabBackdrop()
                }
            }
        )
    }

    internal fun beginTabBackdrop(owner: WebView, dark: Boolean) {
        backdropOwner = owner
        fallbackDark = dark
        backdropFrameExposed = false
        sampledDark = null
        backdropSampler?.reset()
        updateTabBackdrop()
    }

    internal fun onTabFrameExposed(owner: WebView) {
        if (backdropOwner !== owner) return
        backdropFrameExposed = true
        backdropSampler?.reset()
    }

    internal fun pauseBackdropSampling() {
        backdropSampler?.pause()
    }

    private fun updateTabBackdrop() {
        // In the side dock, the rail still owns the glass behind the orb.
        val ownsBackdrop = dockSlot == null && backdropOwner != null
        val sample = sampledDark.takeIf { ownsBackdrop }
        GlassSystem.setOrbBackdropTone(mainGlass, sample)
        when {
            !ownsBackdrop -> tabGlassCover.clear()
            sample == null -> tabGlassCover.hold(fallbackDark)
            else -> tabGlassCover.reveal(sample, keepTone = true)
        }
    }

    fun setDockSlot(slot: FrameLayout?) {
        if (slot === dockSlot) return
        dismissForRotation()
        tabGlassCover.clear()
        dockSlot = slot
        (mainBtn.parent as? ViewGroup)?.removeView(mainBtn)
        sampledDark = null
        backdropSampler?.reset()
        mainGlass.visibility = if (slot == null) View.VISIBLE else View.GONE
        updateTabBackdrop()
        if (slot == null) {
            val index = subBtns.firstOrNull()?.let(rootLayout::indexOfChild) ?: -1
            rootLayout.addView(mainBtn, index, FrameLayout.LayoutParams(dp(BOTTOM_BAR_HEIGHT_DP), dp(BOTTOM_BAR_HEIGHT_DP)))
        } else slot.addView(mainBtn, FrameLayout.LayoutParams(-1, -1))
        applyAvailability()
        updatePosition()
    }

    fun handleBack(): Boolean {
        if (closeLiveCard()) return true
        if (!isExpanded) return false
        collapse()
        return true
    }

    /** Sync visibility with the real toolbar state (including auto-hide). */
    fun setToolbarAvailable(available: Boolean) {
        if (toolbarAvailable == available) {
            applyAvailability()
            return
        }
        toolbarAvailable = available
        if (!available) collapseImmediately()
        applyAvailability()
        updatePosition()
    }

    /** Trả về tâm (toạ độ màn hình) của viên thuốc khi menu ba chấm mở (orb thu vào đó); null thì chỉ mờ đi như cũ. */
    var absorbTarget: (() -> android.graphics.PointF?)? = null
    private var isAbsorbed = false

    private fun absorbInto(target: android.graphics.PointF, onDone: () -> Unit) {
        val loc = IntArray(2)
        mainBtn.getLocationOnScreen(loc)
        // Đoạn 1: orb thu hẳn vào tâm viên thuốc.
        val dx = target.x - (loc[0] + mainBtn.width / 2f)
        val dy = target.y - (loc[1] + mainBtn.height / 2f)
        isAbsorbed = true
        AnimationSystem.spring(mainBtn, DynamicAnimation.TRANSLATION_X, dx, AnimationSystem.MENU_MORPH)
        AnimationSystem.spring(mainBtn, DynamicAnimation.TRANSLATION_Y, dy, AnimationSystem.MENU_MORPH)
        AnimationSystem.scaleTo(mainBtn, Constants.ABSORB_SCALE, Constants.ABSORB_SCALE, AnimationSystem.MENU_MORPH)
        AnimationSystem.fade(mainBtn, 0f, AnimationSystem.MENU_MORPH) { onDone() }
    }

    /** Gỡ các nút khi FindBar, bàn phím hoặc menu khác chiếm vùng tương tác. */
    fun setTemporarilyHidden(hidden: Boolean, handledByFusion: Boolean = false) {
        val was = temporarilyHidden
        if (dockSlot != null) {
            temporarilyHidden = hidden
            if (hidden && !was) collapseImmediately()
            applyAvailability()
            return
        }
        val wasCompactBefore = isCompacted
        temporarilyHidden = hidden
        if (hidden) {
            // Đã ẩn hẳn và gỡ khỏi root từ lần gọi trước: không làm lại.
            if (was && mainBtn.parent == null) return
            // Đang bị hút vào menu: để animation chạy tiếp, đừng reset giữa chừng.
            if (was && isAbsorbed) return
            collapseImmediately()
            mainBtn.isClickable = false
            mainBtn.isEnabled = false
            mainBtn.isFocusable = false
            // Detaching guarantees the menu cannot overlay FindBar or intercept touches.
            // Nút chính mờ đi trước rồi mới gỡ; nếu trong lúc đó được hiện lại thì việc gỡ bị bỏ qua.
            val detach = {
                if (temporarilyHidden) {
                    mainBtn.alpha = 0f
                    mainBtn.visibility = View.GONE
                    (mainBtn.parent as? ViewGroup)?.removeView(mainBtn)
                    subBtns.forEach { btn -> (btn.parent as? ViewGroup)?.removeView(btn) }
                }
            }
            if (handledByFusion && mainBtn.parent != null && mainBtn.visibility == View.VISIBLE && mainBtn.alpha > 0f) {
                // BottomPillFusion đang kéo Orb chui vào viên thuốc; giữ mainBtn trên root tới khi finishFusionAbsorb().
                isAbsorbed = true
                return
            }
            if (mainBtn.parent != null && mainBtn.visibility == View.VISIBLE && mainBtn.alpha > 0f) {
                val target = if (wasCompactBefore) null else absorbTarget?.invoke()
                if (target != null) {
                    // Menu nở ra hút orb vào: co lại, trôi về tâm thẻ và mờ dần.
                    absorbInto(target) { detach() }
                } else {
                    AnimationSystem.fade(mainBtn, 0f, AnimationSystem.DISMISS) { detach() }
                }
            } else {
                detach()
            }
        } else {
            val wasDetached = mainBtn.parent == null
            if (wasDetached) {
                rootLayout.addView(mainBtn, mainBtn.layoutParams ?: FrameLayout.LayoutParams(
                    dp(BOTTOM_BAR_HEIGHT_DP), dp(BOTTOM_BAR_HEIGHT_DP)
                ).apply { gravity = Gravity.TOP or Gravity.START; leftMargin = dp(16); topMargin = dp(16) })
                mainBtn.alpha = 0f
            }
            subBtns.forEach { btn ->
                if (btn.parent == null) {
                    val params = btn.layoutParams ?: FrameLayout.LayoutParams(dp(Constants.ORB_SUB_BUTTON_DP), dp(Constants.ORB_SUB_BUTTON_DP)).apply {
                        gravity = Gravity.TOP or Gravity.START
                        leftMargin = dp(16) + subButtonInset()
                        topMargin = dp(16) + subButtonInset()
                    }
                    rootLayout.addView(btn, params)
                }
            }
            applyAvailability()
            updatePosition()
            val wasAbsorbed = isAbsorbed
            isAbsorbed = false
            if (handledByFusion) {
                // BottomPillFusion đang giữ toàn bộ nhịp tách Orb từ viên thuốc, không chạy spring/fade tranh chấp.
                return
            }
            if (wasAbsorbed && mainBtn.visibility == View.VISIBLE) {
                // Menu thu về: orb nảy ra từ trạng thái đã bị hút về đúng chỗ cũ.
                AnimationSystem.spring(mainBtn, DynamicAnimation.TRANSLATION_X, 0f, AnimationSystem.MENU_POP_BACK)
                AnimationSystem.spring(mainBtn, DynamicAnimation.TRANSLATION_Y, 0f, AnimationSystem.MENU_POP_BACK)
                AnimationSystem.scaleTo(mainBtn, 1f, 1f, AnimationSystem.MENU_POP_BACK)
                AnimationSystem.fade(mainBtn, 1f, AnimationSystem.QUICK)
            } else if (mainBtn.visibility == View.VISIBLE) {
                AnimationSystem.fade(mainBtn, 1f, AnimationSystem.SETTLE)
            } else {
                mainBtn.alpha = 1f
            }
        }
    }

    /** Gỡ Orb khỏi root sau khi BottomPillFusion hút xong vào viên thuốc khi mở menu. */
    fun finishFusionAbsorb() {
        if (!temporarilyHidden || dockSlot != null) return
        mainBtn.alpha = 0f
        mainBtn.visibility = View.GONE
        (mainBtn.parent as? ViewGroup)?.removeView(mainBtn)
        subBtns.forEach { btn -> (btn.parent as? ViewGroup)?.removeView(btn) }
    }

    private fun isAvailable(): Boolean = toolbarAvailable && !temporarilyHidden && !isCompacted && !restoringFromCompact

    private fun applyAvailability() {
        // Compact chỉ làm các nút thu về Pill; chúng vẫn ở trong root để có thể spring bung ngược ra.
        val visible = toolbarAvailable && !temporarilyHidden
        val interactive = visible && !isCompacted && !restoringFromCompact
        mainBtn.visibility = if (visible) View.VISIBLE else View.GONE
        // A morphing card owns all touch input until it is fully detached.
        val canUseOrb = interactive && liveCard == null
        mainBtn.isClickable = canUseOrb
        mainBtn.isEnabled = canUseOrb
        mainBtn.isFocusable = canUseOrb
        if (!visible) {
            hideSubButtons()
        } else {
            subBtns.forEach {
                it.isClickable = interactive && isExpanded
                it.isEnabled = interactive && isExpanded
            }
        }
    }

    internal val orbButton: FrameLayout get() = mainBtn

    /**
     * Đóng các nút con rồi thu Orb vào tâm URL Pill khi toolbar compact.
     */
    fun setToolbarCompact(compact: Boolean, pillAnchor: View, handledByFusion: Boolean = false) {
        if (compact == isCompacted) return
        if (temporarilyHidden || !toolbarAvailable) return
        if (compact) {
            dismissLiveCard(immediate = true)
            collapse()
            isCompacted = true
            restoringFromCompact = false
            hideSubButtons()
            compactedMain = mainBtn.visibility == View.VISIBLE
            if (compactedMain && !handledByFusion) {
                val (x, y) = translationAtPill(pillAnchor)
                AnimationSystem.spring(mainBtn, DynamicAnimation.TRANSLATION_X, x, AnimationSystem.MENU_MORPH_CLOSE)
                AnimationSystem.spring(mainBtn, DynamicAnimation.TRANSLATION_Y, y, AnimationSystem.MENU_MORPH_CLOSE)
                AnimationSystem.scaleTo(mainBtn, AnimationSystem.COLLAPSE_SCALE, spec = AnimationSystem.MENU_MORPH_CLOSE)
                AnimationSystem.fade(mainBtn, 0f, AnimationSystem.MENU_MORPH_CLOSE)
            }
        } else {
            isCompacted = false
            if (!compactedMain) {
                restoringFromCompact = false
                applyAvailability()
                return
            }
            if (handledByFusion) {
                restoringFromCompact = false
                compactedMain = false
                if (mainBtn.parent != null) mainBtn.visibility = View.VISIBLE
                applyAvailability()
                return
            }
            restoringFromCompact = true
            if (mainBtn.parent != null) {
                mainBtn.visibility = View.VISIBLE
                AnimationSystem.spring(mainBtn, DynamicAnimation.TRANSLATION_X, 0f, AnimationSystem.MENU_MORPH)
                AnimationSystem.spring(mainBtn, DynamicAnimation.TRANSLATION_Y, 0f, AnimationSystem.MENU_MORPH)
                AnimationSystem.spring(mainBtn, DynamicAnimation.SCALE_X, 1f, AnimationSystem.MENU_MORPH)
                AnimationSystem.fade(mainBtn, 1f, AnimationSystem.QUICK)
            }
            // Chỉ xoá vị trí gốc sau khi spring của nút chính đã thực sự về đích.
            AnimationSystem.spring(mainBtn, DynamicAnimation.SCALE_Y, 1f, AnimationSystem.MENU_MORPH) {
                if (!isCompacted) {
                    restoringFromCompact = false
                    compactedMain = false
                    applyAvailability()
                }
            }
        }
        applyAvailability()
    }

    /** Tính độ dịch từ vị trí bố cục của Orb tới tâm Pill trong khi spring có thể đang chạy. */
    private fun translationAtPill(pillAnchor: View): Pair<Float, Float> {
        val view = mainBtn
        val oldX = view.translationX
        val oldY = view.translationY
        val oldSx = view.scaleX
        val oldSy = view.scaleY
        val pillX = pillAnchor.translationX
        val pillY = pillAnchor.translationY
        val pillSx = pillAnchor.scaleX
        val pillSy = pillAnchor.scaleY
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        pillAnchor.translationX = 0f
        pillAnchor.translationY = 0f
        pillAnchor.scaleX = 1f
        pillAnchor.scaleY = 1f
        val viewLoc = IntArray(2)
        val pillLoc = IntArray(2)
        view.getLocationInWindow(viewLoc)
        pillAnchor.getLocationInWindow(pillLoc)
        view.translationX = oldX
        view.translationY = oldY
        view.scaleX = oldSx
        view.scaleY = oldSy
        pillAnchor.translationX = pillX
        pillAnchor.translationY = pillY
        pillAnchor.scaleX = pillSx
        pillAnchor.scaleY = pillSy
        val targetX = pillLoc[0] + pillAnchor.width / 2f
        val targetY = pillLoc[1] + pillAnchor.height / 2f
        val layoutX = viewLoc[0] + view.width / 2f
        val layoutY = viewLoc[1] + view.height / 2f
        return (targetX - layoutX) to (targetY - layoutY)
    }

    private fun subButtonInset(): Int = (dp(BOTTOM_BAR_HEIGHT_DP) - dp(Constants.ORB_SUB_BUTTON_DP)) / 2

    private fun updatePosition() {
        val anchor = anchorView ?: return
        if (anchor.width <= 0) return

        anchor.getLocationInWindow(anchorLocation)
        rootLayout.getLocationInWindow(rootLocation)
        val x = anchorLocation[0] - rootLocation[0]
        val y = anchorLocation[1] - rootLocation[1]

        if (dockSlot == null) positionButton(mainBtn, x, y)
        val inset = if (dockSlot == null) subButtonInset() else (anchor.width - dp(Constants.ORB_SUB_BUTTON_DP)) / 2
        subBtns.forEach { positionButton(it, x + inset, y + inset) }
    }

    private fun positionButton(button: View, x: Int, y: Int) {
        val params = button.layoutParams as FrameLayout.LayoutParams
        val gravity = Gravity.TOP or Gravity.LEFT
        if (params.leftMargin == x && params.topMargin == y && params.gravity == gravity) return
        params.leftMargin = x
        params.topMargin = y
        params.gravity = gravity
        button.layoutParams = params
    }

    fun dismissForRotation() {
        pullMotion.reset()
        mainGlass.updateOrbWater(GlassSystem.currentPageBackground(), 0f, 0f)
        isAbsorbed = false
        collapseImmediately()
        applyAvailability()
    }

    fun toggle() {
        if (!isAvailable() || liveCard != null) return
        if (isExpanded) collapse() else expand()
    }

    private val collapseCatch = Runnable {
        if (isExpanded || !isAvailable() || isAbsorbed || isCompacted || liveCard != null) return@Runnable
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return@Runnable
        // Nếu người dùng bấm trực tiếp vào nút chính thì chính cú nhả tay (PRESS_RELEASE) đã đang nảy rồi.
        if (mainBtn.scaleX > 1.06f) return@Runnable
        val spec = AnimationSystem.PRESS_RELEASE
        AnimationSystem.spring(mainBtn, DynamicAnimation.SCALE_X, 1f, spec, velocity = 3.8f)
        AnimationSystem.spring(mainBtn, DynamicAnimation.SCALE_Y, 1f, spec, velocity = 3.8f)
    }

    private fun expand() {
        if (!isAvailable()) return
        mainBtn.removeCallbacks(collapseCatch)
        isExpanded = true
        showScrim()
        AnimationSystem.spring(mainBtn, DynamicAnimation.ROTATION, 45f, AnimationSystem.SETTLE)

        val radius = dp(Constants.ORB_EXPAND_RADIUS_DP).toFloat()
        val edge = dockEdge()
        updatePosition()
        val button = subBtns.first().layoutParams as FrameLayout.LayoutParams
        val half = dp(Constants.ORB_SUB_BUTTON_DP) / 2f
        val insets = dockInsets()
        val safe = DockLayout.Box(insets.left, insets.top,
            rootLayout.width - insets.right, rootLayout.height - insets.bottom)
        val offsets = OrbFanLayout.offsets(edge, radius, button.leftMargin + half, button.topMargin + half,
            safe, half + dp(4), count = subBtns.size)
        for (i in subBtns.indices) {
            val (dx, dy) = offsets[i]
            val btn = subBtns[i]
            AnimationSystem.cancel(btn)
            btn.visibility = View.VISIBLE
            btn.isClickable = true
            btn.isEnabled = true
            btn.alpha = 0f
            btn.scaleX = 0f
            btn.scaleY = 0f
            // Mỗi nút con hơi chậm hơn nút trước, xoay quanh mốc 0.50s chuẩn iOS 26.
            val spec = AnimationSystem.SpringSpec(0.46f + i * 0.02f, AnimationSystem.MENU_OPEN.dampingRatio)
            AnimationSystem.spring(btn, DynamicAnimation.TRANSLATION_X, dx, spec)
            AnimationSystem.spring(btn, DynamicAnimation.TRANSLATION_Y, dy, spec)
            AnimationSystem.scaleTo(btn, 1f, 1f, spec)
            AnimationSystem.fade(btn, 1f, AnimationSystem.QUICK)
        }
    }

    private fun collapse() {
        if (!isExpanded) return
        isExpanded = false
        hideScrim()
        mainBtn.removeCallbacks(collapseCatch)
        AnimationSystem.spring(mainBtn, DynamicAnimation.ROTATION, 0f, AnimationSystem.SETTLE)
        for (i in subBtns.indices) {
            val btn = subBtns[i]
            btn.isClickable = false
            btn.isEnabled = false
            AnimationSystem.cancel(btn)
            val spec = AnimationSystem.SpringSpec(0.42f + (subBtns.lastIndex - i) * 0.02f, AnimationSystem.DISMISS.dampingRatio)
            AnimationSystem.spring(btn, DynamicAnimation.TRANSLATION_X, 0f, spec)
            AnimationSystem.spring(btn, DynamicAnimation.TRANSLATION_Y, 0f, spec)
            AnimationSystem.scaleTo(btn, 0f, 0f, spec)
            AnimationSystem.fade(btn, 0f, AnimationSystem.DISMISS) {
                if (!isExpanded) btn.visibility = View.GONE
            }
        }
        mainBtn.postDelayed(collapseCatch, 55L)
    }

    private fun collapseImmediately() {
        mainBtn.removeCallbacks(collapseCatch)
        dismissLiveCard(immediate = true)
        isExpanded = false
        hideScrim()
        isCompacted = false
        restoringFromCompact = false
        compactedMain = false
        AnimationSystem.cancel(mainBtn)
        mainBtn.rotation = 0f
        mainBtn.alpha = 1f
        mainBtn.scaleX = 1f
        mainBtn.scaleY = 1f
        mainBtn.translationX = 0f
        mainBtn.translationY = 0f
        hideSubButtons()
    }

    private fun hideSubButtons() {
        subBtns.forEach { btn ->
            AnimationSystem.cancel(btn)
            btn.visibility = View.GONE
            btn.isClickable = false
            btn.isEnabled = false
            btn.alpha = 0f
            btn.scaleX = 0f
            btn.scaleY = 0f
            btn.translationX = 0f
            btn.translationY = 0f
        }
    }

    fun destroy() {
        mainBtn.removeCallbacks(collapseCatch)
        backdropSampler?.destroy()
        backdropSampler = null
        backdropOwner = null
        GlassSystem.setOrbBackdropTone(mainGlass, null)
        tabGlassCover.clear()
        dismissLiveCard(immediate = true)
        LiveEventHub.removeListener(liveListener)
        glyph.release()
        anchorView?.viewTreeObserver?.let { observer ->
            preDrawListener?.let { if (observer.isAlive) observer.removeOnPreDrawListener(it) }
        }
        preDrawListener = null
        anchorView = null
        isExpanded = false
        if (scrim.parent === rootLayout) rootLayout.removeView(scrim)
        AnimationSystem.cancel(mainBtn)
        mainBtn.setOnClickListener(null)
        mainBtn.setOnLongClickListener(null)
        subBtns.forEach {
            AnimationSystem.cancel(it)
            it.setOnClickListener(null)
            rootLayout.removeView(it)
        }
        (mainBtn.parent as? ViewGroup)?.removeView(mainBtn)
        subBtns.clear()
    }
}

/** Acceleration response in dp. Only ElasticPull moves this optical field. */
private class OrbPullMotion {
    private class Axis {
        var last = 0f
        var speed = 0f
        var displacement = 0f
        var velocity = 0f

        fun reset(value: Float) {
            last = value
            speed = 0f
            displacement = 0f
            velocity = 0f
        }

        fun advance(value: Float, dt: Float, decay: Float, cosine: Float, sineOverFreq: Float) {
            val next = (value - last) / dt
            velocity -= .16f * (next - speed)
            last = value
            speed = next
            // Exact damped free response following the change in host velocity.
            val previous = displacement
            displacement = decay * (previous * cosine + (velocity + DAMPING * previous) * sineOverFreq)
            velocity = decay * (velocity * cosine - (DAMPING * velocity + W * W * previous) * sineOverFreq)
        }

        fun atRest() = speed == 0f && kotlin.math.abs(displacement) < .001f && kotlin.math.abs(velocity) < .04f
    }

    private val horizontal = Axis()
    private val vertical = Axis()
    private var time = -1L
    var x = 0f
        private set
    var y = 0f
        private set
    var settling = false
        private set

    fun reset() {
        horizontal.reset(0f)
        vertical.reset(0f)
        time = -1L
        x = 0f
        y = 0f
        settling = false
    }

    fun sample(now: Long, dx: Float, dy: Float) {
        val elapsed = now - time
        if (elapsed == 0L) return
        if (time < 0L || elapsed !in 1L..80L ||
            kotlin.math.hypot(dx - horizontal.last, dy - vertical.last) > 24f) {
            reset()
            horizontal.reset(dx)
            vertical.reset(dy)
            time = now
            return
        }
        time = now
        if (!settling && dx == horizontal.last && dy == vertical.last) return
        val dt = elapsed * .001f
        val decay = kotlin.math.exp(-DAMPING * dt)
        val cosine = kotlin.math.cos(FREQ * dt)
        val sine = kotlin.math.sin(FREQ * dt) / FREQ
        horizontal.advance(dx, dt, decay, cosine, sine)
        vertical.advance(dy, dt, decay, cosine, sine)
        settling = !horizontal.atRest() || !vertical.atRest()
        if (!settling) {
            horizontal.reset(dx)
            vertical.reset(dy)
            x = 0f
            y = 0f
            return
        }
        val length = kotlin.math.hypot(horizontal.displacement, vertical.displacement)
        val scale = LIMIT * kotlin.math.tanh(length / LIMIT) / length.coerceAtLeast(.000001f)
        x = horizontal.displacement * scale
        y = vertical.displacement * scale
    }

    private companion object {
        const val W = 40.840705f // 2π × 6.5 Hz
        const val DAMPING = .78f * W
        val FREQ = kotlin.math.sqrt(W * W - DAMPING * DAMPING)
        const val LIMIT = .28f
    }
}
