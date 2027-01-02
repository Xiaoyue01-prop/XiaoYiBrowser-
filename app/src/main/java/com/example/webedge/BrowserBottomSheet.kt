package com.example.webedge

import android.app.Activity
import android.app.Dialog
import androidx.activity.ComponentDialog
import androidx.activity.addCallback
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ColorDrawable
import android.view.ViewTreeObserver
import eightbitlab.com.blurview.SummitBackdrop
import android.view.ActionMode
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import eightbitlab.com.blurview.BlurTarget

/** Khung sheet lớn dùng chung cho các công cụ trong menu, đồng bộ với sheet popup của website. */
class BrowserBottomSheet(
    private val activity: Activity,
    private val density: Float,
    private val isNight: () -> Boolean,
    private val foreground: Int,
    private val accent: Int,
    private val secureContent: Boolean = false,
    // Only explicitly opted-in protected destinations may sample an ordinary browser source.
    private val allowSecureDestinationGlass: Boolean = false
) {
    private var dialog: Dialog? = null
    private var sheetView: View? = null
    private var scrimView: View? = null
    private var closing = false
    private var glassDialog: GlassDialogController? = null
    private var selectionPill: SelectionPillController? = null
    private var choices: SheetChoiceNavigation? = null
    private var releaseNow: (() -> Unit)? = null

    val isShowing: Boolean get() = dialog?.isShowing == true

    /** Các phần của sheet mà bên ngoài được phép gắn thêm view vào. */
    class Chrome(
        val sheet: FrameLayout,
        val header: FrameLayout,
        val titleView: TextView,
        val closeButton: View,
        val blurTarget: BlurTarget
    )


    /**
     * Hộp thoại xác nhận bằng kính mờ của Summit, nằm ngay trong cửa sổ của sheet
     * (AlertDialog của hệ thống là cửa sổ riêng, đặt trên sheet trông lệch tông).
     */
    fun confirm(
        title: String,
        message: String,
        positive: String,
        negative: String = "Hủy",
        onConfirm: () -> Unit
    ) {
        glassDialog?.show(title, message, positive, negative) { ok, _ -> if (ok) onConfirm() }
    }

    fun styledDialog(title: String, message: String, positive: String, negative: String? = "Hủy",
                     detail: String? = null, destructive: Boolean = false, secure: Boolean = false, onConfirm: () -> Unit) {
        glassDialog?.showStyled(title, message, positive, negative, detail = detail,
            destructive = destructive, secure = secure) { if (it) onConfirm() }
    }

    /** Use Summit's own glass prompt, with the sheet window owning IME focus. */
    internal fun prompt(title: String, message: String, initial: String,
                        neutral: String? = null, onNeutral: (() -> Unit)? = null,
                        onConfirm: (String) -> Unit) {
        glassDialog?.show(title, message, "Lưu", "Hủy", defaultInput = initial,
            neutral = neutral, onNeutral = onNeutral) { ok, value ->
            if (ok && value != null) onConfirm(value)
        }
    }

    internal fun showForm(anchor: View, heading: String, form: View): Boolean =
        choices?.showForm(anchor, heading, form) == true

    fun chooseMenu(anchor: View, title: String, labels: List<String>, selectedIndex: Int, onChoice: (Int) -> Unit) {
        choices?.showMenu(anchor, title, labels, selectedIndex, onChoice)
    }

    fun choosePage(title: String, labels: List<String>, selectedIndex: Int, onChoice: (Int) -> Unit) {
        choices?.pushChoices(title, labels, selectedIndex, onChoice)
    }

    @Suppress("ClickableViewAccessibility")
    fun show(
        title: String,
        content: View,
        onDismiss: () -> Unit = {},
        onPageToneChanged: ((Int?) -> Unit)? = null,
        /** Cho phép thêm nút vào tiêu đề / nổi trên sheet (vd. viên ba chấm bên phải, nút xóa kính ở góc dưới). */
        onChromeReady: ((Chrome) -> Unit)? = null,
        /** Optional subtitle uses the existing header; other sheets remain unchanged. */
        subtitle: String? = null,
        /** Optional bottom action row belonging to content; follows the visible sheet bottom. */
        pinnedFooter: View? = null,
        /** Chạm nút X hoặc bấm Back: trả true nếu đã tự xử lý (vd. thoát chế độ chọn) thì sheet không đóng. */
        onCloseRequest: (() -> Boolean)? = null
    ) {
        if (activity.isFinishing || activity.isDestroyed || !BrowserLockPolicy.allowBrowserWindow(activity)) return
        dismiss(immediate = true)

        // Native menu sheets follow the app's light/dark theme, not the underlying webpage tone.
        val night = GlassSystem.appDarkTheme
        GlassSystem.freezeSheetTone(this, night)
        val textColor = GlassSystem.pagePrimaryText(Color.WHITE)
        val grabberColor = GlassSystem.pageSheetGrabberColor()

        val primaryScroll = (content as? ViewGroup)?.getChildAt(0)
            ?.takeIf { it is ScrollView || it is ListView } as? ViewGroup
        val floating = FloatingSheetFrame(activity, ::dp)
        floating.pinFooter(pinnedFooter)
        pinnedFooter?.setBackgroundColor(GlassSystem.pageSurfaceColor())

        // The controls sample a separate content target. The sheet's own rounded outline clips
        // the overflowing content at the bottom edge; no bottom fade is applied.
        val contentTarget = BlurTarget(activity).apply {
            setWillNotDraw(false)
        }

        // Cửa sổ của sheet: BlurTarget chứa lớp tối + sheet; hộp thoại kính và Selection Pill nằm cạnh nó để blur lấy đúng nền.
        var sheetSelection: SelectionPillController? = null
        val windowRoot = object : FrameLayout(activity) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                sheetSelection?.observeTouch(ev)
                return super.dispatchTouchEvent(ev)
            }

            override fun startActionModeForChild(
                originalView: View,
                callback: ActionMode.Callback,
                type: Int
            ): ActionMode? {
                if (type != ActionMode.TYPE_FLOATING) {
                    return super.startActionModeForChild(originalView, callback, type)
                }
                val wrapped = sheetSelection?.wrap(originalView, callback)
                    ?: return super.startActionModeForChild(originalView, callback, type)
                return super.startActionModeForChild(originalView, wrapped, type)?.also { mode ->
                    runCatching { mode.hide(2000L) }
                }
            }
        }.apply { isForceDarkAllowed = false }
        val blurTarget = BlurTarget(activity)
        windowRoot.addView(blurTarget, FrameLayout.LayoutParams(-1, -1))
        val root: FrameLayout = blurTarget
        val scrim = View(activity).apply {
            setBackgroundColor(Color.argb(110, 0, 0, 0))
            alpha = 0f
            setOnClickListener { animateClose() }
        }
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        val surface = floating.surface.apply {
            background = GradientDrawable().apply { setColor(GlassSystem.pageSurfaceColor()) }
        }
        val sheet = FrameLayout(activity).apply {
            isClickable = true
        }
        root.addView(floating)

        // The sheet owns its own local glass layer. Header controls still sample only contentTarget.
        // Never point the new glass at the dialog's blurTarget (which contains the sheet).
        val browser = activity as? MainActivity
        val tint = ColorDrawable(Color.TRANSPARENT)
        var source: BlurTarget? = null
        var surfaceGlass: LiquidGlassBlurView? = null
        floating.setContent(sheet)

        // Header remains on its own layer and keeps the original top fade.
        // Chỉ dùng header đặc dự phòng nếu nội dung không có vùng cuộn chính (ScrollView/ListView).
        val headerPx = dp(8) + dp(5) + dp(56)
        val fadeExtraPx = (GlassSystem.TOP_FADE_EXTRA_DP * density).toInt()
        val dragZone = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            if (primaryScroll == null) setBackgroundColor(GlassSystem.pageSurfaceColor())
        }
        val grabber = View(activity).apply {
            background = roundedDrawable(dp(3).toFloat(), grabberColor)
        }
        dragZone.addView(
            grabber,
            LinearLayout.LayoutParams(dp(36), dp(5)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
            }
        )

        val header = FrameLayout(activity)
        val useLiveChrome = onChromeReady != null || primaryScroll != null
        val closeButton: View = if (useLiveChrome) {
            GlassSystem.createGlassIconButton(
                activity, contentTarget, PathIcon(Icons.CLOSE, textColor), density, night, "Đóng"
            ).apply {
                setOnClickListener { if (onCloseRequest?.invoke() != true) animateClose() }
            }
        } else {
            ImageView(activity).apply {
                setImageDrawable(PathIcon(Icons.CLOSE, textColor))
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = GlassSystem.sheetControlBackground(density)
                contentDescription = "Đóng"
                setOnClickListener { if (onCloseRequest?.invoke() != true) animateClose() }
            }
        }
        AnimationSystem.press(closeButton, Constants.PRESS_SCALE_BTN)
        header.addView(
            closeButton,
            FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER_VERTICAL or Gravity.START).apply {
                marginStart = dp(16)
            }
        )
        fun headerText(color: Int? = GlassSystem.currentPageBackground()): CharSequence {
            if (subtitle.isNullOrBlank()) return title
            val text = android.text.SpannableString("$title\n$subtitle")
            val start = title.length + 1
            val flags = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            text.setSpan(android.text.style.RelativeSizeSpan(.72f), start, text.length, flags)
            text.setSpan(android.text.style.TypefaceSpan(SummitFonts.regular(activity)), start, text.length, flags)
            text.setSpan(android.text.style.ForegroundColorSpan(GlassSystem.pageSecondaryText(color)), start, text.length, flags)
            return text
        }
        val titleView = TextView(activity).apply {
            text = headerText()
            textSize = if (subtitle.isNullOrBlank()) 17f else 19f
            typeface = SummitFonts.bold(activity)
            GlassSystem.setGlassTextPalette(this)
            gravity = Gravity.CENTER
            maxLines = if (subtitle.isNullOrBlank()) 1 else 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        header.addView(
            titleView,
            FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
                marginStart = dp(72)
                marginEnd = dp(72)
            }
        )
        dragZone.addView(header, LinearLayout.LayoutParams(-1, dp(56)))

        // Khi nghỉ, nội dung nằm sau header và gradient màu (69 + 16dp).
        // Padding ở ScrollView (không phải margin của sheet) sẽ cuộn đi cùng nội dung.
        (content.parent as? ViewGroup)?.removeView(content)
        val contentLp = FrameLayout.LayoutParams(-1, -1).apply {
            // Pinned controls use a real measured body between the header and
            // footer. Non-pinned pages retain the existing full-size underlay.
            if (primaryScroll == null || pinnedFooter != null) topMargin = headerPx
        }
        primaryScroll?.let { scroll ->
            val headerOverlapPx = if (pinnedFooter != null) 0 else headerPx
            scroll.setPadding(
                scroll.paddingLeft, scroll.paddingTop + content.paddingTop + headerOverlapPx + fadeExtraPx,
                scroll.paddingRight, scroll.paddingBottom
            )
            content.setPadding(content.paddingLeft, 0, content.paddingRight, content.paddingBottom)
            // The sheet body clips against the safe edge in window space. A second clip
            // on the scrolling view can move with its canvas and cut the rows off early.
            scroll.clipToPadding = false
        }
        if (useLiveChrome) {
            contentTarget.addView(content, FrameLayout.LayoutParams(-1, -1))
            sheet.addView(contentTarget, contentLp)
        } else {
            sheet.addView(content, contentLp)
        }
        val topFade = if (primaryScroll != null) {
            GlassSystem.createTopFade(activity, night, GlassSystem.pageSurfaceColor()).also {
                sheet.addView(it, FrameLayout.LayoutParams(-1, headerPx + fadeExtraPx, Gravity.TOP))
            }
        } else null
        sheet.addView(dragZone, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val navigation = SheetChoiceNavigation(activity, density, windowRoot, blurTarget, sheet,
            if (useLiveChrome) contentTarget else content, header, titleView, closeButton, headerPx)
        onChromeReady?.invoke(Chrome(sheet, header, titleView, closeButton, contentTarget))

        // Keep the page's bottom padding inside its last child so it can scroll with the content.
        // The floating frame reserves navigation space separately from this page padding.
        val lastChild = (content as? ViewGroup)?.let { g -> g.getChildAt(g.childCount - 1) }
        if (lastChild != null) {
            lastChild.setPadding(lastChild.paddingLeft, lastChild.paddingTop, lastChild.paddingRight,
                lastChild.paddingBottom + content.paddingBottom)
            content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, 0)
            (lastChild as? ViewGroup)?.clipToPadding = false
        }

        val detents = BrowserSheetMotion.SheetDetents(floating, scrim, ::dp) { closing }
        detents.scroll = primaryScroll
        BrowserSheetMotion.bindDragZone(dragZone, surface, scrim, detents, ::animateClose)

        ViewCompat.setOnApplyWindowInsetsListener(windowRoot) { _, insets ->
            detents.onInsets(insets)
            insets
        }

        val dlg = ComponentDialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        dlg.onBackPressedDispatcher.addCallback(dlg) {
            val gd = glassDialog
            if (gd != null && gd.isShowing) gd.cancelCurrent()
            else if (!navigation.handleBack() && onCloseRequest?.invoke() != true) animateClose()
        }
        dlg.setContentView(windowRoot)
        SummitFonts.install(windowRoot)
        dlg.window?.let { window ->
            BrowserSheetMotion.configureWindow(window, windowRoot, night)
            if (secureContent) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            // No global compositor blur: the region outside the sheet remains sharp.
            window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        }
        var glassActive = false
        var disposedGlass = false
        var secureModalActive = false
        var attachPending = false
        var failedSource: BlurTarget? = null
        val canUseGlass = browser != null && (!secureContent || allowSecureDestinationGlass)
        val debugBackdrop = (activity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        var lastReportedGlass: Boolean? = null

        fun refreshSheetSurface(color: Int? = GlassSystem.currentPageBackground()) {
            val surfaceColor = GlassSystem.pageSurfaceColor(color)
            (surface.background as? GradientDrawable)?.setColor(surfaceColor)
            // Preserve the V3 local graphite material rather than altering global optics.
            tint.color = (surfaceColor and 0x00ffffff) or 0xA6000000.toInt()
        }
        fun refreshChromeSurface(color: Int? = GlassSystem.currentPageBackground()) {
            val fill = if (glassActive) Color.TRANSPARENT else GlassSystem.pageSurfaceColor(color)
            pinnedFooter?.setBackgroundColor(fill)
            if (primaryScroll == null) dragZone.setBackgroundColor(fill)
            // Preserve the content fade, but do not mask the entire glass header.
            topFade?.alpha = if (!glassActive) 1f else if (pinnedFooter != null) .45f else .72f
            navigation.setBackdropGlassActive(glassActive)
        }
        fun eligibleSource(): BlurTarget? {
            val window = dlg.window ?: return null
            val secureFlag = WindowManager.LayoutParams.FLAG_SECURE
            val destinationSecure = (window.attributes.flags and secureFlag) != 0
            // Secure is a destination protection, not permission to sample a secure source.
            val destinationAllowed = if (secureContent)
                allowSecureDestinationGlass && destinationSecure else !destinationSecure
            if (disposedGlass || !canUseGlass || secureModalActive || !destinationAllowed ||
                (activity.window.attributes.flags and secureFlag) != 0 ||
                !BrowserLockPolicy.allowBrowserWindow(activity)) return null
            return browser?.visibleToolSheetBackdropTarget()?.takeIf { target ->
                target.width > 0 && target.height > 0 && target.isHardwareAccelerated &&
                    SummitBackdrop.displayList(target).hasDisplayList()
            }
        }
        fun setGlassActive(allowed: Boolean) {
            // Diagnostics report eligibility only, not proof of GPU composition.
            if (debugBackdrop && lastReportedGlass != allowed) {
                lastReportedGlass = allowed
                android.util.Log.d("SummitSheetGlass", if (allowed)
                    "local backdrop eligible; tint=65%; blurDp=10"
                else "opaque fallback: source or window not eligible")
            }
            if (allowed == glassActive) return
            glassActive = allowed
            surfaceGlass?.let { glass ->
                glass.setBlurEnabled(allowed)
                glass.visibility = if (allowed) View.VISIBLE else View.INVISIBLE
            }
            refreshChromeSurface()
        }
        fun detachSurfaceGlass() {
            setGlassActive(false)
            surfaceGlass?.let { glass ->
                glass.setBlurEnabled(false)
                glass.visibility = View.INVISIBLE
                surface.removeView(glass)
            }
            surfaceGlass = null
            source = null
        }
        fun updateSurfaceGlass() {
            if (disposedGlass) return
            val target = eligibleSource()
            if (target == null || target !== source) {
                // Disable stale display lists before drawing another frame.
                if (surfaceGlass != null) detachSurfaceGlass()
                else setGlassActive(false)
                if (target == null || attachPending || target === failedSource) return
                // A missing source at show() is not permanent. Install only after the
                // source is ready, outside pre-draw; use a single posted attach, not polling.
                attachPending = true
                windowRoot.post {
                    attachPending = false
                    if (disposedGlass || eligibleSource() !== target || surfaceGlass != null) return@post
                    val glass = LiquidGlassBlurView(activity, density,
                        dp(FloatingSheetFrame.CORNER_RADIUS_DP).toFloat()).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        isClickable = false
                        isFocusable = false
                        visibility = View.INVISIBLE
                        foreground = tint
                    }
                    try {
                        glass.setupWith(target, 1f, false)
                        glass.configureLocalBackdropBlur(10f)
                        glass.setMaterialTint(Color.TRANSPARENT)
                        glass.setBlurEnabled(false)
                        // Always below the sheet content, including on delayed attachment.
                        surface.addView(glass, 0, FrameLayout.LayoutParams(-1, -1))
                        source = target
                        surfaceGlass = glass
                        failedSource = null
                        windowRoot.postInvalidateOnAnimation()
                    } catch (_: RuntimeException) {
                        glass.setBlurEnabled(false)
                        if (glass.parent === surface) surface.removeView(glass)
                        failedSource = target
                        if (debugBackdrop) android.util.Log.d("SummitSheetGlass", "opaque fallback: local glass unavailable")
                    }
                }
                return
            }
            val glass = surfaceGlass ?: return
            setGlassActive(glass.isAttachedToWindow && glass.isHardwareAccelerated &&
                glass.width > 0 && glass.height > 0)
        }
        // Revalidate before every dialog draw. No PixelCopy or per-frame bitmap.
        val sheetGlassPreDraw = ViewTreeObserver.OnPreDrawListener {
            updateSurfaceGlass()
            true
        }
        // Observe Activity draws, even when the WebView wasn't ready at sheet creation.
        // This does not sample the decor, trigger its draws, or install a timer.
        val sourceDraw = ViewTreeObserver.OnDrawListener {
            if (!disposedGlass && windowRoot.isShown && windowRoot.windowVisibility == View.VISIBLE) {
                if (glassActive) surfaceGlass?.postInvalidateOnAnimation()
                else if (!attachPending && eligibleSource()?.let { it !== failedSource } == true)
                    windowRoot.postInvalidateOnAnimation()
            }
        }
        var sourceObserver: ViewTreeObserver? = null
        var dialogObserver: ViewTreeObserver? = null
        fun releaseSurfaceGlass() {
            disposedGlass = true
            sourceObserver?.takeIf { it.isAlive }?.removeOnDrawListener(sourceDraw)
            dialogObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(sheetGlassPreDraw)
            sourceObserver = null
            dialogObserver = null
            detachSurfaceGlass()
            failedSource = null
        }
        var secureOwnedByDialog = false
        val gd = GlassDialogController(
            activity = activity,
            root = windowRoot,
            blurTarget = blurTarget,
            d = density,
            isNight = isNight,
            fg = foreground,
            accent = accent,
            inputWindow = { dlg.window ?: activity.window },
            onSecureChanged = { secure ->
                secureModalActive = secure
                val flag = WindowManager.LayoutParams.FLAG_SECURE
                dlg.window?.let { window ->
                    if (secure && (window.attributes.flags and flag) == 0) {
                        window.addFlags(flag)
                        secureOwnedByDialog = true
                    } else if (!secure && secureOwnedByDialog) {
                        if (!secureContent && BrowserLockPolicy.allowBrowserWindow(activity)) window.clearFlags(flag)
                        secureOwnedByDialog = false
                    }
                    refreshSheetSurface()
                    updateSurfaceGlass()
                }
            }
        )
        val selection = SelectionPillController(
            activity = activity,
            root = { windowRoot },
            blurTarget = { blurTarget },
            density = density,
            liveAffine = true,
            surfaceWindow = { dlg.window },
            allowed = { candidate ->
                !closing && dialog === dlg && candidate.isShown &&
                    BrowserLockPolicy.allowBrowserWindow(activity)
            },
            translate = { value, language -> dismiss(); browser?.handleSheetSelectionTranslate(value, language) },
            openCurrency = { value -> dismiss(); browser?.handleSheetSelectionCurrency(value) },
            openUnit = { value -> dismiss(); browser?.handleSheetSelectionUnit(value) },
            openCalculation = { value -> dismiss(); browser?.handleSheetSelectionCalculation(value) },
            openCalendar = { value -> dismiss(); browser?.handleSheetSelectionCalendar(value) },
            openMaps = { value -> dismiss(); browser?.handleSheetSelectionMaps(value) },
            openNotes = { value -> dismiss(); browser?.handleSheetSelectionNotes(value) },
            search = { value -> dismiss(); browser?.handleSheetSelectionSearch(value) },
            message = { msg -> browser?.handleSheetSelectionMessage(msg) }
        )
        sheetSelection = selection
        var released = false
        val release = {
            if (!released) {
                released = true
                selection.close()
                releaseSurfaceGlass()
                GlassSystem.removePageToneObserver(windowRoot)
                GlassSystem.unbindForegroundRoot(windowRoot)
                GlassSystem.releaseSheetTone(this)
                // Hủy hộp thoại CỦA SHEET NÀY, không đọc field chung (có thể đã là sheet mới).
                gd.cancelAll()
                navigation.dispose()
                if (dialog === dlg) {
                    choices = null
                    glassDialog = null
                    selectionPill = null
                    dialog = null
                    sheetView = null
                    scrimView = null
                    closing = false
                    releaseNow = null
                }
                onDismiss()
            }
        }
        dlg.setOnDismissListener {
            (activity as? BiometricBrowserActivity)?.unregisterBrowserWindow(dlg)
            release()
        }
        choices = navigation
        glassDialog = gd
        selectionPill = selection
        releaseNow = release
        dialog = dlg
        sheetView = surface
        scrimView = scrim
        closing = false
        (activity as? BiometricBrowserActivity)?.registerBrowserWindow(dlg) { dismiss(immediate = true) }
        dlg.show()
        if (!released && canUseGlass) {
            dialogObserver = windowRoot.viewTreeObserver.also { it.addOnPreDrawListener(sheetGlassPreDraw) }
            sourceObserver = activity.window.decorView.viewTreeObserver.also { it.addOnDrawListener(sourceDraw) }
        }
        refreshSheetSurface()
        updateSurfaceGlass()
        GlassSystem.bindForegroundRoot(windowRoot)
        GlassSystem.observePageTone(windowRoot) { color ->
            if (closing) return@observePageTone
            val dark = GlassSystem.isDarkPage(color)
            refreshSheetSurface(color)
            updateSurfaceGlass()
            refreshChromeSurface(color)
            if (primaryScroll != null) {
                topFade?.background = GlassSystem.topFadeGradient(dark, GlassSystem.pageSurfaceColor(color))
            }
            (grabber.background as? GradientDrawable)?.setColor(GlassSystem.pageSheetGrabberColor(color))
            dlg.window?.let { BrowserSheetMotion.configureWindow(it, windowRoot, dark) }
            if (!navigation.hasPage && !subtitle.isNullOrBlank()) titleView.text = headerText(color)
            onPageToneChanged?.invoke(color)
            surface.invalidate()
        }
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        windowRoot.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        primaryScroll?.let { scroll ->
            scroll.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
            val resumeBlur = Runnable {
                if (!disposedGlass && !closing && glassActive) surfaceGlass?.setBlurAutoUpdate(true)
            }
            scroll.setOnScrollChangeListener { _, _, _, _, _ ->
                if (glassActive) {
                    surfaceGlass?.setBlurAutoUpdate(false)
                    scroll.removeCallbacks(resumeBlur)
                    scroll.postDelayed(resumeBlur, 140L)
                }
            }
        }
        // Dialog decor đôi khi chỉ phát insets sau show(); yêu cầu dispatch lại để
        // sheet nhận đúng vùng status/navigation bar và bàn phím trên mọi phiên bản Android.
        ViewCompat.requestApplyInsets(windowRoot)
        root.post {
            if (closing || dialog !== dlg) return@post
            ViewCompat.requestApplyInsets(windowRoot)
            detents.show()
        }
    }

    private fun animateClose(velocity: Float = 0f) {
        val dlg = dialog ?: return
        if (closing) return
        closing = true
        selectionPill?.close()
        // Keep the sliding sheet at its current palette while immediately restoring the
        // underlying webpage toolbar so it never flashes mismatched text colors.
        (dlg.window?.decorView as? ViewGroup)?.let { GlassSystem.preserveForegroundPalette(it) }
        GlassSystem.releaseSheetTone(this, animate = false)
        BrowserSheetMotion.close(dlg, sheetView, scrimView, ::dp, velocity)
    }

    fun dismiss(immediate: Boolean = false) {
        val dlg = dialog ?: return
        if (immediate) {
            val release = releaseNow
            // Dọn NGAY, trước khi show() dựng sheet mới; listener được post sẽ thành no-op.
            (activity as? BiometricBrowserActivity)?.unregisterBrowserWindow(dlg)
            dlg.dismiss()
            release?.invoke()
        } else animateClose()
    }

    private companion object {
    }
}
