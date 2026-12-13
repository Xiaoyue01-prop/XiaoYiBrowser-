package com.example.webedge

import android.app.Activity
import android.app.Dialog
import androidx.activity.ComponentDialog
import androidx.activity.addCallback
import android.graphics.Outline
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ColorDrawable
import android.view.ViewTreeObserver
import eightbitlab.com.blurview.SummitBackdrop
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import eightbitlab.com.blurview.BlurTarget

/** Khung sheet lớn dùng chung cho các công cụ trong menu, đồng bộ với sheet popup của website. */
class BrowserBottomSheet(
    private val activity: Activity,
    private val density: Float,
    private val isNight: () -> Boolean,
    private val foreground: Int,
    private val accent: Int,
    private val secureContent: Boolean = false
) {
    private var dialog: Dialog? = null
    private var sheetView: View? = null
    private var scrimView: View? = null
    private var closing = false
    private var glassDialog: GlassDialogController? = null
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
        /** Chạm nút X hoặc bấm Back: trả true nếu đã tự xử lý (vd. thoát chế độ chọn) thì sheet không đóng. */
        onCloseRequest: (() -> Boolean)? = null
    ) {
        if (activity.isFinishing || activity.isDestroyed || !BrowserLockPolicy.allowBrowserWindow(activity)) return
        dismiss(immediate = true)

        // Native sheet surfaces follow the active webpage palette, not Android's system theme.
        val night = GlassSystem.isDarkPage()
        val textColor = GlassSystem.pagePrimaryText(Color.WHITE)
        val grabberColor = GlassSystem.pageSheetGrabberColor()

        // Nội dung cuộn là target riêng, nằm cạnh header để nút kính không tự lấy mẫu chính nó.
        val contentTarget = BlurTarget(activity)

        // Cửa sổ của sheet: BlurTarget chứa lớp tối + sheet; hộp thoại kính nằm cạnh nó để blur lấy đúng nền.
        val windowRoot = FrameLayout(activity).apply { isForceDarkAllowed = false }
        val blurTarget = BlurTarget(activity)
        windowRoot.addView(blurTarget, FrameLayout.LayoutParams(-1, -1))
        val root: FrameLayout = blurTarget
        val scrim = View(activity).apply {
            setBackgroundColor(Color.argb(110, 0, 0, 0))
            alpha = 0f
            setOnClickListener { animateClose() }
        }
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        val corner = dp(36)
        val sheet = FrameLayout(activity).apply {
            background = GradientDrawable().apply { setColor(GlassSystem.pageSurfaceColor()) }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height + corner, corner.toFloat())
                }
            }
            clipToOutline = true
            isClickable = true
            translationY = activity.resources.displayMetrics.heightPixels.toFloat()
        }
        val sheetLp = FrameLayout.LayoutParams(-1, -1)
        root.addView(sheet, sheetLp)

        // The sheet owns its own local glass layer. Header controls still sample only contentTarget.
        // Never point the new glass at the dialog's blurTarget (which contains the sheet).
        val browser = activity as? MainActivity
        val source = if (!secureContent) browser?.toolSheetBackdropTarget() else null
        val tint = ColorDrawable(Color.TRANSPARENT)
        val surfaceGlass = source?.let { target ->
            LiquidGlassBlurView(activity, density, corner.toFloat()).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                isClickable = false
                isFocusable = false
                visibility = View.INVISIBLE
                // The view has an opaque graphite fallback underneath it. Only this child
                // samples the Activity's WebView target, not the entire dialog window.
                foreground = tint
                setupWith(target, 1f, false)
                configureLocalBackdropBlur(10f)
                setMaterialTint(Color.TRANSPARENT)
                setBlurEnabled(false)
            }.also { sheet.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        }

        // Header remains on its own layer and keeps the original top fade.
        // Chỉ dùng header đặc dự phòng nếu nội dung không có vùng cuộn chính (ScrollView/ListView).
        val primaryScroll = (content as? ViewGroup)?.getChildAt(0)
            ?.takeIf { it is ScrollView || it is ListView } as? ViewGroup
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
            text.setSpan(android.text.style.TypefaceSpan(android.graphics.Typeface.DEFAULT), start, text.length, flags)
            text.setSpan(android.text.style.ForegroundColorSpan(GlassSystem.pageSecondaryText(color)), start, text.length, flags)
            return text
        }
        val titleView = TextView(activity).apply {
            text = headerText()
            textSize = if (subtitle.isNullOrBlank()) 17f else 19f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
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
            if (primaryScroll == null) topMargin = headerPx
        }
        primaryScroll?.let { scroll ->
            scroll.setPadding(
                scroll.paddingLeft, scroll.paddingTop + content.paddingTop + headerPx + fadeExtraPx,
                scroll.paddingRight, scroll.paddingBottom
            )
            content.setPadding(content.paddingLeft, 0, content.paddingRight, content.paddingBottom)
            scroll.clipToPadding = false
            // Keep the original scroll clipping, without a shader on the content.
            scroll.addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
                val w = right - left
                val h = bottom - top
                if (w > 0 && h > 0) v.clipBounds = Rect(0, 0, w, h)
            }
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

        // Nội dung phải tràn tới sát đáy màn hình (xuyên qua thanh điều hướng) như popup website:
        // bỏ khoảng đệm đáy của trang, chuyển nó xuống phần tử cuối (thường là ScrollView) để
        // nội dung cuộn xuyên đáy thay vì bị cắt thành một dải trắng phía trên thanh điều hướng.
        val lastChild = (content as? ViewGroup)?.let { g -> g.getChildAt(g.childCount - 1) }
        val pageBottomPad = content.paddingBottom
        val lastBasePad = lastChild?.paddingBottom ?: 0
        if (lastChild != null) {
            content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, 0)
            (lastChild as? ViewGroup)?.clipToPadding = false
        }

        val detents = BrowserSheetMotion.SheetDetents(sheet, scrim, ::dp)
        BrowserSheetMotion.bindDragZone(dragZone, sheet, scrim, detents, ::animateClose)

        ViewCompat.setOnApplyWindowInsetsListener(windowRoot) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            // Đồng bộ chính xác với PopupWindowController (PopupWindowController.kt):
            // scrim phủ toàn cửa sổ, sheet bắt đầu ngay dưới status bar một khoảng
            // nhỏ, còn phần đáy kéo xuyên qua navigation bar như popup Summit.
            BrowserSheetMotion.applyCenteredSafeMargins(sheetLp, bars, dp(BrowserSheetMotion.TOP_MARGIN_DP))
            sheet.layoutParams = sheetLp
            // Chỉ nhường vùng bàn phím; không đẩy nội dung lên khỏi navigation bar.
            detents.onInsets(ime.bottom)
            navigation.onInsets(bars.bottom, ime.bottom)
            // ime.bottom đã gồm thanh điều hướng khi bàn phím mở; khi đóng thì dùng bars.bottom.
            lastChild?.let {
                it.setPadding(
                    it.paddingLeft, it.paddingTop, it.paddingRight,
                    lastBasePad + pageBottomPad + if (ime.bottom > 0) 0 else bars.bottom
                )
            }
            insets
        }

        val dlg = ComponentDialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        dlg.onBackPressedDispatcher.addCallback(dlg) {
            val gd = glassDialog
            if (gd != null && gd.isShowing) gd.cancelCurrent()
            else if (!navigation.handleBack() && onCloseRequest?.invoke() != true) animateClose()
        }
        dlg.setContentView(windowRoot)
        dlg.window?.let { window ->
            BrowserSheetMotion.configureWindow(window, windowRoot, night)
            if (secureContent) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            // No global compositor blur: the region outside the sheet remains sharp.
            window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        }
        var glassActive = false
        var disposedGlass = false
        val debugBackdrop = (activity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        var lastReportedGlass: Boolean? = null
        if (debugBackdrop && surfaceGlass == null) {
            android.util.Log.d("SummitSheetGlass", "opaque fallback: no permitted browser source")
        }
        fun refreshSheetSurface(color: Int? = GlassSystem.currentPageBackground()) {
            val surface = GlassSystem.pageSurfaceColor(color)
            (sheet.background as? GradientDrawable)?.setColor(surface)
            // Fixed local graphite tint, independent of the global optical tint animation.
            tint.color = (surface and 0x00ffffff) or 0xA6000000.toInt()
        }
        fun updateSurfaceGlass() {
            val glass = surfaceGlass ?: return
            val window = dlg.window
            val secureFlag = WindowManager.LayoutParams.FLAG_SECURE
            val allowed = !disposedGlass && !secureContent && window != null &&
                (window.attributes.flags and secureFlag) == 0 &&
                (activity.window.attributes.flags and secureFlag) == 0 &&
                BrowserLockPolicy.allowBrowserWindow(activity) &&
                source != null && browser?.toolSheetBackdropTarget() === source &&
                source.width > 0 && source.height > 0 && source.isHardwareAccelerated &&
                glass.isAttachedToWindow && glass.isHardwareAccelerated &&
                SummitBackdrop.displayList(source).hasDisplayList()
            // This records eligibility, not proof that the GPU rendered the source pixels.
            // No URLs or page content in diagnostics; only on initial state or a transition.
            if (debugBackdrop && lastReportedGlass != allowed) {
                lastReportedGlass = allowed
                android.util.Log.d("SummitSheetGlass", if (allowed)
                    "local backdrop eligible; tint=65%; blurDp=10"
                else "opaque fallback: source or window not eligible")
            }
            if (allowed != glassActive) {
                glassActive = allowed
                glass.setBlurEnabled(allowed)
                glass.visibility = if (allowed) View.VISIBLE else View.INVISIBLE
            }
        }
        // BlurView registers the screen origins at pre-draw, so the source stays fixed
        // when the sheet is moved between detents. No PixelCopy or per-frame bitmap.
        val sheetGlassPreDraw = ViewTreeObserver.OnPreDrawListener {
            updateSurfaceGlass()
            true
        }
        // Invalidate the dialog glass when the underlying Activity actually draws.
        // No polling timer, and never ask the source to redraw from this callback.
        val sourceDraw = ViewTreeObserver.OnDrawListener {
            if (!disposedGlass && windowRoot.isShown && windowRoot.windowVisibility == View.VISIBLE) {
                if (glassActive) surfaceGlass?.postInvalidateOnAnimation()
                else if (browser?.toolSheetBackdropTarget() === source) windowRoot.postInvalidateOnAnimation()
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
            surfaceGlass?.setBlurEnabled(false)
            surfaceGlass?.visibility = View.INVISIBLE
            surfaceGlass?.let { sheet.removeView(it) }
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
            onSecureChanged = { secure ->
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
        var released = false
        val release = {
            if (!released) {
                released = true
                releaseSurfaceGlass()
                GlassSystem.removePageToneObserver(windowRoot)
                GlassSystem.unbindForegroundRoot(windowRoot)
                // Hủy hộp thoại CỦA SHEET NÀY, không đọc field chung (có thể đã là sheet mới).
                gd.cancelAll()
                navigation.dispose()
                if (dialog === dlg) {
                    choices = null
                    glassDialog = null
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
        releaseNow = release
        dialog = dlg
        sheetView = sheet
        scrimView = scrim
        closing = false
        (activity as? BiometricBrowserActivity)?.registerBrowserWindow(dlg) { dismiss(immediate = true) }
        dlg.show()
        if (!released && surfaceGlass != null && source != null) {
            dialogObserver = windowRoot.viewTreeObserver.also { it.addOnPreDrawListener(sheetGlassPreDraw) }
            sourceObserver = source.viewTreeObserver.also { it.addOnDrawListener(sourceDraw) }
        }
        GlassSystem.bindForegroundRoot(windowRoot)
        GlassSystem.observePageTone(windowRoot) { color ->
            val dark = GlassSystem.isDarkPage(color)
            refreshSheetSurface(color)
            updateSurfaceGlass()
            if (primaryScroll == null) {
                dragZone.setBackgroundColor(GlassSystem.pageSurfaceColor(color))
            } else {
                topFade?.background = GlassSystem.topFadeGradient(dark, GlassSystem.pageSurfaceColor(color))
            }
            (grabber.background as? GradientDrawable)?.setColor(GlassSystem.pageSheetGrabberColor(color))
            dlg.window?.let { BrowserSheetMotion.configureWindow(it, windowRoot, dark) }
            if (!navigation.hasPage && !subtitle.isNullOrBlank()) titleView.text = headerText(color)
            onPageToneChanged?.invoke(color)
            sheet.invalidate()
        }
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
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
