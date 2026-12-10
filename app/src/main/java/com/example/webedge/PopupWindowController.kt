package com.example.webedge

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import androidx.activity.ComponentDialog
import androidx.activity.addCallback
import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Message
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import eightbitlab.com.blurview.BlurTarget


/**
 * Cửa sổ popup của trang (window.open, đăng nhập bằng cửa sổ phụ): một WebView trong sheet bo góc kiểu iOS thay cho
 * hộp thoại chữ nhật mặc định của Android. Sheet có tay nắm, nút ✕ tròn, tiêu đề ở giữa (tên trang, tự cập nhật),
 * trượt lên bằng spring, kéo tay nắm/thanh tiêu đề xuống để đóng, chạm vùng tối phía trên để đóng.
 * Vẫn là một Dialog riêng (cửa sổ riêng) nên hộp thoại JS của hệ thống và bàn phím hoạt động như trước.
 * Cho phép thêm một popup con do người dùng thao tác; không mở chuỗi cửa sổ không giới hạn.
 */
/** Tay nắm (13dp) + thanh tiêu đề (56dp). */

class PopupWindowController(
    private val activity: Activity,
    private val mainWebView: () -> WebView,
    private val chromeClient: (source: WebView) -> WebChromeClient,
    private val openExternal: (String, WebView, Boolean) -> Boolean,
    private val toast: (String) -> Unit,
    /** Context dựng WebView popup; theo chế độ tối của web để popup đăng nhập cùng tông với tab. */
    private val webViewContext: () -> android.content.Context = { activity },
    /** Theo giao diện của app; null thì theo chế độ tối của hệ thống. */
    private val isNight: (() -> Boolean)? = null,
    /** Applies the source tab's profile before the popup WebView is configured or navigated. */
    private val configureWebViewForSource: (popup: WebView, source: WebView) -> Unit = { popup, _ ->
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(popup, true)
        }
    },
    private val attachDownloads: (WebView, String?, () -> DownloadPromptController?) -> Unit,
    private val allowNested: Boolean = true
) {
    var webView: WebView? = null
        private set
    private var dialog: Dialog? = null
    private var sheet: View? = null
    private var scrim: View? = null
    private var closing = false
    private var downloadPrompt: DownloadPromptController? = null
    private var closeAfterDownloadPrompt = false
    private var child: PopupWindowController? = null

    val isShowing: Boolean get() = dialog?.isShowing == true || child?.isShowing == true

    fun owns(view: WebView): Boolean = webView === view || child?.owns(view) == true

    fun closeWindow(view: WebView): Boolean {
        if (webView === view) {
            // A download-only window may call window.close() immediately after requesting the file.
            // Keep its confirmation visible; explicit user dismissal still cancels it.
            if (!closing && child?.isShowing != true && downloadPrompt?.hasPending() == true) {
                closeAfterDownloadPrompt = true
                return true
            }
            child?.close(immediate = true)
            animateClose()
            return true
        }
        return child?.closeWindow(view) == true
    }

    fun dismissDownloadPrompts() {
        child?.dismissDownloadPrompts()
        downloadPrompt?.dismissAll()
        if (closeAfterDownloadPrompt) animateClose()
    }

    @SuppressLint("ClickableViewAccessibility")
    fun create(resultMsg: Message?, sourceView: WebView? = null, isUserGesture: Boolean = false): Boolean {
        if (!isUserGesture) return false
        if (activity.isFinishing || activity.isDestroyed || closing || !BrowserLockPolicy.allowBrowserWindow(activity)) return false
        if (webView != null) {
            // Keep the opener alive for window.opener, redirects and authentication callbacks.
            // Only a user-initiated request from the visible parent may open one child window.
            if (!allowNested || sourceView !== webView || child?.webView != null) return false
            val nested = child ?: PopupWindowController(
                activity, mainWebView, chromeClient, openExternal, toast,
                webViewContext, isNight, configureWebViewForSource, attachDownloads,
                allowNested = false
            ).also { child = it }
            return nested.create(resultMsg, sourceView, isUserGesture)
        }
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
        val source = sourceView ?: mainWebView()
        val openerUrl = source.url
        val popup = WebView(webViewContext())
        // Profile must be selected before reading settings, attaching clients or navigating.
        configureWebViewForSource(popup, source)
        val mainSettings = source.settings
        popup.settings.applyBrowserDefaults()
        popup.settings.apply {
            useWideViewPort = mainSettings.useWideViewPort
            loadWithOverviewMode = mainSettings.loadWithOverviewMode
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                runCatching { WebSettingsCompat.setUserAgentMetadata(this, WebSettingsCompat.getUserAgentMetadata(mainSettings)) }
            }
            userAgentString = mainSettings.userAgentString
        }
        popup.webChromeClient = chromeClient(source)

        // --- Màu theo giao diện ---
        // Popup sheet is an opaque native surface; choose its palette from the active webpage,
        // not from Android UI_MODE. GlassSystem will keep it synchronized while the popup is open.
        val night = GlassSystem.isDarkPage()
        val sheetColor = GlassSystem.pageSurfaceColor()
        val textColor = GlassSystem.pagePrimaryText()
        val grabberColor = GlassSystem.pageSheetGrabberColor()
        val buttonColor = GlassSystem.pageSheetButtonColor()

        // --- Khung: lớp tối + sheet ---
        val root = FrameLayout(activity)
        // Banner and its blur target must be siblings in this Dialog, never in the Activity behind it.
        val blurTarget = BlurTarget(activity)
        root.addView(blurTarget, FrameLayout.LayoutParams(-1, -1))
        val scrimView = View(activity).apply {
            setBackgroundColor(GlassSystem.pageScrimColor())
            alpha = 0f
            setOnClickListener { animateClose() }
        }
        blurTarget.addView(scrimView, FrameLayout.LayoutParams(-1, -1))

        val corner = dp(36)
        val sheetView = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = ColorDrawable(sheetColor)
            // Chỉ bo hai góc trên: đáy được kéo dài ra ngoài khung nên góc dưới không bị bo.
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height + corner, corner.toFloat())
                }
            }
            clipToOutline = true
            isClickable = true
            // Xuất phát dưới màn hình; spring kéo lên sau khi hộp thoại hiện.
            translationY = activity.resources.displayMetrics.heightPixels.toFloat()
        }
        val sheetLp = FrameLayout.LayoutParams(-1, -1)
        blurTarget.addView(sheetView, sheetLp)

        // --- Tay nắm + thanh tiêu đề (vùng kéo để đóng) ---
        val dragZone = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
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
        val closeBtn = ImageView(activity).apply {
            setImageDrawable(PathIcon(Icons.CLOSE, textColor))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = ovalDrawable(buttonColor)
            contentDescription = "Đóng"
            setOnClickListener { animateClose() }
        }
        AnimationSystem.press(closeBtn, Constants.PRESS_SCALE_BTN)
        header.addView(
            closeBtn,
            FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER_VERTICAL or Gravity.START).apply {
                marginStart = dp(16)
            }
        )
        val titleView = TextView(activity).apply {
            text = "Cửa sổ mới"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        header.addView(
            titleView,
            FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
                marginStart = dp(72)
                marginEnd = dp(72)
            }
        )
        dragZone.addView(header, LinearLayout.LayoutParams(-1, dp(56)))
        // Trang phủ kín sheet và nằm DƯỚI tiêu đề trong suốt, để phần trang sát mép tiêu đề mờ dần như header menu Tab.
        // Dùng FrameLayout chồng lớp (LinearLayout bỏ qua margin âm nên trang bị hụt đúng bằng chiều cao tiêu đề ở đáy).
        val headerPx = dp(BrowserSheetMotion.HEADER_HEIGHT_DP)
        val pageHost = FrameLayout(activity)
        pageHost.addView(popup, FrameLayout.LayoutParams(-1, -1))
        pageHost.addView(dragZone, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        sheetView.addView(pageHost, LinearLayout.LayoutParams(-1, -1))
        GlassSystem.installTopFade(popup, headerPx, 0, activity.resources.displayMetrics.density, night)

        // Đẩy nội dung trang xuống dưới tiêu đề lúc nghỉ (WebView không có padding nội dung):
        // thêm padding-top cho <html>, quy đổi dp -> px CSS theo tỉ lệ viewport hiện tại.
        val widthDp = (activity.resources.displayMetrics.widthPixels / activity.resources.displayMetrics.density).toInt()
        val headerDp = BrowserSheetMotion.HEADER_HEIGHT_DP
        fun injectHeaderSpace(view: WebView) {
            view.evaluateJavascript(
                "(function(){var p=Math.round($headerDp*window.innerWidth/$widthDp);" +
                    "var s=document.getElementById('summit-hdr');" +
                    "if(!s){s=document.createElement('style');s.id='summit-hdr';(document.head||document.documentElement).appendChild(s);}" +
                    "s.textContent='html{padding-top:'+p+'px !important;box-sizing:border-box !important;}';})();",
                null
            )
        }

        // Tên trang trên thanh tiêu đề: tiêu đề nếu có, không thì tên miền.
        fun updateTitle(view: WebView, url: String?) {
            val pageTitle = view.title?.takeIf { it.isNotBlank() && it != url }
            val host = runCatching { Uri.parse(url).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() }
            titleView.text = pageTitle ?: host ?: "Cửa sổ mới"
        }
        popup.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                updateTitle(view, url)
                injectHeaderSpace(view)
            }

            override fun onPageCommitVisible(view: WebView, url: String) = injectHeaderSpace(view)

            override fun onPageFinished(view: WebView, url: String) {
                updateTitle(view, url)
                injectHeaderSpace(view)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame && isExternalUrlScheme(request.url.scheme)) return true
                return openExternal(request.url.toString(), view, request.isForMainFrame && request.hasGesture())
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                openExternal(url, view, false)

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) toast("Không tải được cửa sổ đăng nhập (${error.errorCode})")
            }
        }

        // --- Kéo xuống để đóng ---
        val detents = BrowserSheetMotion.SheetDetents(sheetView, scrimView, ::dp)
        BrowserSheetMotion.bindDragZone(dragZone, sheetView, scrimView, detents, ::animateClose)

        // --- Cửa sổ: trong suốt, toàn màn hình, tự lo vùng thanh hệ thống và bàn phím ---
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            sheetLp.topMargin = bars.top + dp(BrowserSheetMotion.TOP_MARGIN_DP)
            sheetLp.leftMargin = bars.left
            sheetLp.rightMargin = bars.right
            sheetView.layoutParams = sheetLp
            // Edge-to-edge: trang tràn xuống sát đáy, chỉ nhường chỗ khi bàn phím hiện (ime.bottom đã gồm cả thanh điều hướng).
            detents.onInsets(ime.bottom)
            insets
        }
        val dlg = ComponentDialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        dlg.onBackPressedDispatcher.addCallback(dlg) {
            if (popup.canGoBack()) popup.goBack() else animateClose()
        }
        dlg.setContentView(root)
        val localPrompt = DownloadPromptController(
            activity = activity,
            root = root,
            blurTarget = blurTarget,
            density = activity.resources.displayMetrics.density,
            isNight = { GlassSystem.isDarkPage() },
            foregroundColor = textColor,
            accentColor = Theme.ACCENT_BLUE,
            topInset = { 0 },
            onQueueDrained = {
                if (dialog === dlg && closeAfterDownloadPrompt) animateClose()
            }
        )
        downloadPrompt = localPrompt
        attachDownloads(popup, openerUrl) {
            localPrompt.takeIf { webView === popup && dialog === dlg && dlg.isShowing && !closing }
        }
        dlg.window?.let { BrowserSheetMotion.configureWindow(it, root, night) }
        dlg.setOnDismissListener {
            (activity as? BiometricBrowserActivity)?.unregisterBrowserWindow(dlg)
            localPrompt.dismissAll()
            GlassSystem.removePageToneObserver(root)
            GlassSystem.unbindForegroundRoot(root)
            if (dialog === dlg) {
                child?.close(immediate = true)
                releasePopup()
                dialog = null; sheet = null; scrim = null; closing = false
            }
        }
        webView = popup
        dialog = dlg
        sheet = sheetView
        scrim = scrimView
        closing = false
        (activity as? BiometricBrowserActivity)?.registerBrowserWindow(dlg) { close(immediate = true) }
        dlg.show()
        GlassSystem.bindForegroundRoot(root)
        GlassSystem.observePageTone(root) { color ->
            val dark = GlassSystem.isDarkPage(color)
            val foregroundColor = GlassSystem.pagePrimaryText(color)
            sheetView.background = ColorDrawable(GlassSystem.pageSurfaceColor(color))
            titleView.setTextColor(foregroundColor)
            closeBtn.setImageDrawable(PathIcon(Icons.CLOSE, foregroundColor))
            closeBtn.background = ovalDrawable(GlassSystem.pageSheetButtonColor(color))
            (grabber.background as? GradientDrawable)?.setColor(GlassSystem.pageSheetGrabberColor(color))
            dlg.window?.let { BrowserSheetMotion.configureWindow(it, root, dark) }
            sheetView.invalidate()
        }
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        // Dialog decor có thể phát insets sau show; đồng bộ cùng sheet công cụ.
        ViewCompat.requestApplyInsets(root)
        root.post {
            if (closing) return@post
            ViewCompat.requestApplyInsets(root)
            detents.show()
        }
        transport.webView = popup
        resultMsg?.sendToTarget()
        return true
    }

    /** Sheet trượt xuống và lớp tối mờ đi rồi mới đóng hộp thoại. [velocity]: vận tốc kéo xuống (px/giây) để nối mạch với tay. */
    private fun animateClose(velocity: Float = 0f) {
        val dlg = dialog ?: return
        if (closing) return
        closing = true
        closeAfterDownloadPrompt = false
        webView?.setDownloadListener(null)
        child?.close(immediate = true)
        downloadPrompt?.dismissAll()
        BrowserSheetMotion.close(dlg, sheet, scrim, ::dp, velocity)
    }

    /** [immediate] = true: đóng ngay không animation (khi Activity đang bị huỷ). */
    /** Hủy WebView popup NGAY. Idempotent: dùng cho cả dismiss listener lẫn close(immediate). */
    private fun releasePopup() {
        val popup = webView ?: return
        webView = null
        closeAfterDownloadPrompt = false
        downloadPrompt?.dismissAll()
        downloadPrompt = null
        popup.setDownloadListener(null)
        runCatching { popup.stopLoading() }
        (popup.parent as? ViewGroup)?.removeView(popup)
        popup.webChromeClient = WebChromeClient()
        popup.webViewClient = WebViewClient()
        runCatching { popup.destroy() }
    }

    /** [immediate] = true: đóng ngay không animation (khi Activity đang bị huỷ). */
    fun close(immediate: Boolean = false) {
        if (!immediate) {
            if (child?.isShowing == true) child?.close() else animateClose()
            return
        }
        child?.close(immediate = true)
        child = null
        val dlg = dialog
        // Dialog.dismiss() post OnDismissListener qua Handler -> chạy SAU hàm này.
        // Nếu để listener hủy WebView thì PrivateProfileManager.endSession() sẽ xóa profile
        // khi vẫn còn WebView sống trên đó -> deleteProfile fail, cookie riêng tư nằm lại trên đĩa.
        releasePopup()
        dialog = null; sheet = null; scrim = null; closing = false
        dlg?.let { (activity as? BiometricBrowserActivity)?.unregisterBrowserWindow(it); it.dismiss() }
    }

}
