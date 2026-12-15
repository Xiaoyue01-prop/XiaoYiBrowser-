package com.example.webedge

import android.annotation.SuppressLint
import android.webkit.WebSettings
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/** The interactive surfaces share settings; their clients and WebView profiles remain separate. */
internal enum class WebViewProfile {
    MAIN_BROWSER,
    OVERLAY_BROWSER,
    POPUP,
    BACKGROUND_CHECKER;

    val interactive: Boolean get() = this != BACKGROUND_CHECKER
}

@SuppressLint("SetJavaScriptEnabled")
internal fun WebSettings.applySummitProfile(profile: WebViewProfile) {
    javaScriptEnabled = true
    domStorageEnabled = true
    setSupportMultipleWindows(profile.interactive)
    javaScriptCanOpenWindowsAutomatically = profile.interactive
    mediaPlaybackRequiresUserGesture = !profile.interactive
    allowFileAccess = false
    allowContentAccess = false
    safeBrowsingEnabled = true
    if (!profile.interactive) {
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        blockNetworkImage = true
        cacheMode = WebSettings.LOAD_DEFAULT
        return
    }

    databaseEnabled = true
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
