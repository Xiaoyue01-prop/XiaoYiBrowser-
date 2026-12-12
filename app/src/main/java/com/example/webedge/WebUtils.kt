package com.example.webedge

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import java.util.Locale

// Tiện ích dùng chung cho WebView: cấu hình mặc định, user agent và mở link ngoài app.

/** Cấu hình chung cho mọi WebView của app (tab chính và cửa sổ popup đăng nhập). */
@SuppressLint("SetJavaScriptEnabled")
fun WebSettings.applyBrowserDefaults() {
    javaScriptEnabled = true
    domStorageEnabled = true
    databaseEnabled = true
    setSupportMultipleWindows(true)
    javaScriptCanOpenWindowsAutomatically = true
    mediaPlaybackRequiresUserGesture = false
    // Luôn dùng viewport meta của trang; đây là cấu hình quan trọng cho responsive layout.
    useWideViewPort = true
    loadWithOverviewMode = false
    loadsImagesAutomatically = true
    blockNetworkImage = false
    // Cho phép pinch-to-zoom nhưng không hiện nút zoom nổi kiểu Android cũ.
    setSupportZoom(true)
    builtInZoomControls = true
    displayZoomControls = false
    // Giữ bảo vệ Chromium bật rõ ràng cho mọi tab, kể cả popup đăng nhập.
    allowFileAccess = false
    allowContentAccess = false
    safeBrowsingEnabled = true
    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

    // Never algorithmically darken website content. Pages without their own dark stylesheet
    // keep the author's default canvas (normally white); Summit adapts native overlays separately.
    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
        runCatching { WebSettingsCompat.setAlgorithmicDarkeningAllowed(this, false) }
    }

    // Summit renders its own glass context menu. Explicitly disable the WebView
    // provider's built-in hyperlink menu so it cannot appear underneath/replace it.
    if (WebViewFeature.isFeatureSupported(WebViewFeature.HYPERLINK_CONTEXT_MENU_ITEMS)) {
        runCatching {
            WebSettingsCompat.setHyperlinkContextMenuItems(
                this,
                WebSettingsCompat.HYPERLINK_CONTEXT_MENU_DISABLED
            )
        }
    }
}

/**
 * Context để dựng WebView. WebView lấy prefers-color-scheme từ isLightTheme của context lúc tạo, nên chế độ tối
 * dùng theme tối chỉ cho WebView; darkening thuật toán vẫn tắt ở [applyBrowserDefaults].
 */
fun Activity.webViewContext(dark: Boolean): android.content.Context =
    if (dark) android.view.ContextThemeWrapper(this, R.style.WebDarkTheme) else this

private val WV_MARKER = Regex(""";\s*wv""", RegexOption.IGNORE_CASE)
private val VERSION_4_0 = Regex("""\s*Version/4\.0""", RegexOption.IGNORE_CASE)
private val MOBILE_SAFARI = Regex("""\bSafari/""", RegexOption.IGNORE_CASE)

/** UA mobile "giống Chrome": bỏ dấu hiệu WebView (wv, Version/4.0) để trang không phục vụ bản hạn chế. */
fun cleanMobileUserAgent(raw: String): String {
    val ua = raw.replace(WV_MARKER, "").replace(VERSION_4_0, "")
    if (!ua.contains("Android", ignoreCase = true) || ua.contains(" Mobile ", ignoreCase = true)) return ua
    return MOBILE_SAFARI.find(ua)?.let { ua.replaceRange(it.range, "Mobile ${it.value}") } ?: ua
}

/**
 * Tạo UA desktop từ phiên bản Chromium thực tế của WebView.
 * Không dùng cách xóa Android khỏi UA mobile vì dấu hiệu nền tảng còn sót có thể
 * khiến website vẫn trả về giao diện mobile.
 */
fun desktopUserAgent(mobileUa: String): String {
    // Ưu tiên phiên bản Chromium thật trong UA của WebView; nếu provider rút gọn UA,
    // lấy versionName của WebView provider thay vì đóng đinh một phiên bản Chrome cũ.
    val chromeVersion = Regex("""(?:Chrome|CriOS)/([0-9.]+)""", RegexOption.IGNORE_CASE)
        .find(mobileUa)
        ?.groupValues
        ?.getOrNull(1)
        ?.takeIf { it.isNotBlank() }
        ?: WebView.getCurrentWebViewPackage()
            ?.versionName
            ?.let { Regex("""^\d+(?:\.\d+){1,3}""").find(it)?.value }
        ?: "0.0.0.0"

    return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion Safari/537.36"
}

// Các scheme do WebView tự xử lý, không chuyển sang app khác. Tạo một lần thay vì mỗi lần mở link.
private val INTERNAL_URL_SCHEMES = setOf("http", "https", "about", "javascript", "data", "blob", "file")

internal fun isExternalUrlScheme(scheme: String?): Boolean =
    scheme != null && scheme.lowercase(Locale.ROOT) !in INTERNAL_URL_SCHEMES

// Shared by all WebView clients (called on the UI thread); no queued toasts.
private const val EXTERNAL_URL_TOAST_INTERVAL_MS = 2_000L
private var lastExternalUrlToastAt: Long? = null

private fun showExternalUrlToast(message: String, showToast: (String) -> Unit) {
    val now = SystemClock.elapsedRealtime()
    val last = lastExternalUrlToastAt
    if (last != null && now - last < EXTERNAL_URL_TOAST_INTERVAL_MS) return
    lastExternalUrlToastAt = now
    showToast(message)
}

/**
 * Link không phải web (intent:, tel:, mailto:, scheme của app khác) thì mở bằng app tương ứng.
 * Trả true nếu đã xử lý (WebView không tải link này nữa), false nếu để WebView tự tải.
 */
fun Activity.openExternalUrl(url: String, fallbackView: WebView, hasGesture: Boolean, showToast: (String) -> Unit): Boolean {
    val uri = try { Uri.parse(url) } catch (_: Exception) { return false }
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
    if (scheme in INTERNAL_URL_SCHEMES) return false
    val toast: (String) -> Unit = { message -> showExternalUrlToast(message, showToast) }
    if (!hasGesture) {
        toast("Hãy chạm vào liên kết để mở ứng dụng bên ngoài")
        return true
    }

    val intent = try {
        if (scheme == "intent") Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
        else Intent(Intent.ACTION_VIEW, uri)
    } catch (_: Exception) {
        toast("Không thể mở liên kết bên ngoài"); return true
    }
    // intent: không được nhắm thẳng vào component của app khác, kể cả qua selector.
    intent.component = null
    intent.selector = null
    intent.addCategory(Intent.CATEGORY_BROWSABLE)

    val fallback = intent.getStringExtra("browser_fallback_url")?.takeIf {
        val s = runCatching { Uri.parse(it).scheme }.getOrNull()
        s.equals("https", ignoreCase = true) || s.equals("http", ignoreCase = true)
    }

    // KHÔNG dùng resolveActivity: từ API 30 nó bị lọc theo package visibility nên gần như luôn null.
    // startActivity thì hệ thống phân giải không bị lọc: cứ thử rồi bắt ActivityNotFoundException.
    return try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        if (!fallback.isNullOrBlank()) fallbackView.loadUrl(fallback)
        else toast("Không tìm thấy ứng dụng để mở liên kết này")
        true
    } catch (_: SecurityException) {
        toast("Không được phép mở liên kết này"); true
    } catch (_: Exception) {
        toast("Không thể mở liên kết bên ngoài"); true
    }
}

/**
 * WebView của tab: báo khi trang đang ở đỉnh mà cử chỉ kéo xuống không ai trong trang xử lý
 * (khung cuộn con, preventDefault, touch-action, trình phát video...). Chromium chỉ phát overscroll sau khi cả chuỗi cuộn
 * của trang đã từ chối cử chỉ, nên đây là tín hiệu đáng tin hơn việc đoán bằng JS để quyết định kéo-để-tải-lại.
 */
class SummitWebView(context: android.content.Context) : WebView(context) {
    var onTopOverscroll: (() -> Unit)? = null
    internal var selectionPill: SelectionPillController? = null
    internal var gripTouchObserver: ((SummitWebView, android.view.MotionEvent) -> Unit)? = null
    internal var gripScrollObserver: ((SummitWebView) -> Unit)? = null
    internal var onGripSelection: (() -> Unit)? = null

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        val observer = gripTouchObserver ?: return super.dispatchTouchEvent(event)
        val completing = event.actionMasked == android.view.MotionEvent.ACTION_UP
        if (!completing) observer(this, event)
        val handled = super.dispatchTouchEvent(event)
        if (completing) observer(this, event)
        return handled
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (l != oldl || t != oldt) gripScrollObserver?.invoke(this)
    }

    override fun startActionMode(callback: android.view.ActionMode.Callback, type: Int): android.view.ActionMode? {
        if (type == android.view.ActionMode.TYPE_FLOATING) onGripSelection?.invoke()
        val controller = selectionPill
        if (type != android.view.ActionMode.TYPE_FLOATING || controller == null) {
            return super.startActionMode(callback, type)
        }
        return controller.startWebActionMode(this, callback) { wrapped ->
            super.startActionMode(wrapped, type)
        }
    }
    internal var beforePageNavigation: ((String) -> String?)? = null

    override fun loadUrl(url: String) {
        super.loadUrl(beforePageNavigation?.invoke(url) ?: url)
    }

    override fun goBack() {
        val history = copyBackForwardList()
        if (history.currentIndex > 0) history.getItemAtIndex(history.currentIndex - 1)?.url?.let {
            beforePageNavigation?.invoke(it)
        }
        super.goBack()
    }

    override fun goForward() {
        val history = copyBackForwardList()
        if (history.currentIndex + 1 < history.size) history.getItemAtIndex(history.currentIndex + 1)?.url?.let {
            beforePageNavigation?.invoke(it)
        }
        super.goForward()
    }

    override fun overScrollBy(
        deltaX: Int, deltaY: Int, scrollX: Int, scrollY: Int,
        scrollRangeX: Int, scrollRangeY: Int, maxOverScrollX: Int, maxOverScrollY: Int,
        isTouchEvent: Boolean
    ): Boolean {
        if (deltaY < 0 && scrollY <= 0) onTopOverscroll?.invoke()
        return super.overScrollBy(
            deltaX, deltaY, scrollX, scrollY, scrollRangeX, scrollRangeY,
            maxOverScrollX, maxOverScrollY, isTouchEvent
        )
    }
}
