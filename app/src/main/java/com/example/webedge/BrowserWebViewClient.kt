package com.example.webedge

import android.graphics.Bitmap
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.WeakHashMap

/** Những gì [BrowserWebViewClient] cần từ Activity. */
internal interface BrowserWebViewHost {
    fun isMounted(view: WebView): Boolean
    val requestPreferences: WebRequestPreferences
    val visitHistory: BrowserVisitHistory
    val tabs: WebViewTabState
    val isDestroyed: Boolean
    fun startActivePage(view: WebView, url: String)
    fun updateActivePageHistory(url: String)
    fun onActiveWebViewCommitVisible(view: WebView) {}
    fun onActiveDocumentAvailable(view: WebView, url: String, finished: Boolean) {}
    fun onActiveMainFrameError(view: WebView) {}
    fun revealActivePage(view: WebView)
    fun finishActivePage(url: String)
    val isUrlBarFocused: Boolean
    val webDarkMode: Boolean
    fun toast(msg: String)
    /** Áp cỡ chữ đã lưu của website sắp tải cho [view] (cỡ chữ theo tên miền). */
    fun applyTextZoom(view: WebView, url: String)
    fun forgetPageBackground(view: WebView)
    /** Bỏ nền trang đang áp lên cửa sổ (khi điều hướng hoặc renderer chết). */
    /** [url] là trang sắp tải: trang chủ ở chế độ tối giữ tông tối thay vì rơi về tông sáng. */
    fun clearWindowPageBackground(url: String?)
    fun showDomain()
    fun setBarHidden(hide: Boolean)
    fun updateNav()
    fun adaptiveStart(view: WebView, url: String)
    fun adaptiveHistory(view: WebView, url: String)
    fun adaptiveReady(view: WebView, url: String, reveal: () -> Unit)
    fun adaptiveForget(view: WebView)
    fun updateTabDescription()
    fun recreateActiveTab(tabId: Long)
    /** Trang chính vừa tải xong: xem có nên gợi ý Chế độ đọc không. */
    fun checkReaderHint(view: WebView, url: String)
    fun canCaptureEchoHistory(): Boolean
    fun onListeningNavigation(view: WebView, url: String) {}
    fun onListeningPageReady(view: WebView, url: String): Boolean = false
    /** Bắt đầu điều hướng trang chính: gỡ banner gợi ý Chế độ đọc của trang cũ. */
    fun dismissReaderHint()
}

/** Dispatches navigation and transport prompts through the protected Activity. */
internal interface BrowserNavigationHost {
    fun handleSpecialUrl(url: String, view: WebView, hasGesture: Boolean): Boolean
    fun preparePageNavigation(view: WebView, url: String, isRedirect: Boolean): String?
    fun applyDesktopViewportFallback(view: WebView, url: String)
    /** Bản https của một trang http không mở được: hỏi người dùng có muốn mở bằng http không. */
    fun confirmHttpFallback(view: WebView, httpUrl: String)
    /** Máy chủ yêu cầu HTTP Auth: hỏi tên người dùng và mật khẩu, rồi trả lời [handler] đúng một lần. */
    fun requestHttpAuth(view: WebView, handler: HttpAuthHandler, host: String?, realm: String?)
}

/** Optional notifications to the active tab's navigation fade. */
internal interface WebNavigationFadeEvents {
    fun onRequest(view: WebView, url: String, eligibleLink: Boolean, redirect: Boolean)
    fun onHandled(view: WebView)
    fun onError(view: WebView, url: String)
}

/** WebViewClient dùng chung cho mọi tab của trình duyệt. */
internal class BrowserWebViewClient(
    private val host: BrowserWebViewHost,
    private val navigation: BrowserNavigationHost,
    private val fadeEvents: WebNavigationFadeEvents? = null
) : WebViewClient() {

    /** Lần tải lỗi gần nhất của mỗi WebView: để các onPageFinished sau lỗi không ghi lịch sử. */
    private class FailedLoad(val url: String, val at: Long)
    private val failedLoads = WeakHashMap<WebView, FailedLoad>()

    private class EchoLoad(val url: String, val deletionVersion: Long) {
        var failed = false
        var visit: Entry? = null
        var requested: Entry? = null
    }

    private val echoLoads = WeakHashMap<WebView, EchoLoad>()
    private val visibleDocuments = WeakHashMap<WebView, String>()

    /** Chromium has a frame for this document even if subresources are still loading. */
    fun hasVisibleDocument(view: WebView): Boolean {
        val committedUrl = visibleDocuments[view] ?: return false
        return view.url == committedUrl
    }

    /** Chặn quảng cáo bật toàn cục và chưa bị tắt cho site của [url]. */
    private fun adBlockActiveFor(url: String?): Boolean {
        if (!host.requestPreferences.adBlockEnabled) return false
        val site = AdBlocker.siteKey(url) ?: return true
        return !host.requestPreferences.isAdBlockDisabledFor(site)
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame && isExternalUrlScheme(request.url.scheme)) return true
        var target = request.url.toString()
        if (navigation.handleSpecialUrl(target, view, request.isForMainFrame && request.hasGesture())) {
            if (request.isForMainFrame && host.isMounted(view)) {
                fadeEvents?.onHandled(view)
            }
            return true
        }
        if (!request.isForMainFrame) return false
        var rewritten = false
        // Chỉ GET: POST/form không được tải lại bằng loadUrl mà không mất dữ liệu.
        if (request.method.equals("GET", ignoreCase = true)) {
            if (host.requestPreferences.linkProtectionEnabled) {
                LinkTrackingProtection.strip(target, view.url)?.let { cleaned ->
                    target = cleaned
                    rewritten = true
                }
            }
            HttpsFirst.upgrade(view, target)?.let { secure ->
                target = secure
                rewritten = true
            }
            navigation.preparePageNavigation(view, target, request.isRedirect)?.let {
                target = it
                rewritten = true
            }
        }
        if (fadeEvents != null && !host.isDestroyed && host.isMounted(view) &&
            !host.tabs.isPrivateMode && host.tabs.tabPrivacy(view) == false) {
            val eligible = !request.isRedirect && request.hasGesture() &&
                request.method.equals("GET", ignoreCase = true) && hasVisibleDocument(view) && isLinkHit(view)
            fadeEvents.onRequest(view, target, eligible, request.isRedirect)
        }
        if (rewritten) {
            view.loadUrl(target)
            return true
        }
        return false
    }

    private fun isLinkHit(view: WebView): Boolean = when (view.hitTestResult?.type) {
        WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> true
        else -> false
    }

    @Deprecated("Deprecated in Java")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
        navigation.handleSpecialUrl(url, view, false)

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (!request.isForMainFrame || host.isDestroyed) return
        if (PrivacyTrial.AVAILABLE) PrivacyTrial.forget(view)
        TrackerBlocker.forget(view)
        if (ThumbnailReuseTrial.ENABLED) ThumbnailReuseSignals.invalidateDocument(view)
        val failedUrl = request.url.toString()
        if (host.isMounted(view)) fadeEvents?.onError(view, failedUrl)
        val description = error.description?.toString()
        if (PageErrors.isIgnorable(error.errorCode, description)) return
        if (host.isMounted(view)) host.onActiveMainFrameError(view)
        echoLoads[view]?.takeIf { it.url == failedUrl }?.failed = true
        if (error.errorCode == ERROR_UNSUPPORTED_SCHEME) {
            // Liên kết kiểu lạ (không có app mở): giữ nguyên trang đang xem.
            if (host.isMounted(view)) host.toast("Không mở được liên kết này")
            return
        }
        if (host.isMounted(view) && error.errorCode != ERROR_HOST_LOOKUP &&
            error.errorCode != ERROR_FAILED_SSL_HANDSHAKE) {
            HttpsFirst.fallbackFor(view, failedUrl)?.let { httpUrl ->
                navigation.confirmHttpFallback(view, httpUrl)
                return
            }
        }
        failedLoads[view] = FailedLoad(failedUrl, System.currentTimeMillis())
        val info = PageErrors.describe(error.errorCode, description, PageErrors.isOffline(view.context))
        val html = PageErrors.html(failedUrl, info, description)
        val base = PageErrors.baseUrlFor(failedUrl)
        // Nạp sau khi callback trả về: nạp ngay trong onReceivedError dễ bị lượt tải lỗi ghi đè.
        view.post {
            if (!host.isDestroyed) view.loadDataWithBaseURL(base, html, "text/html", "utf-8", base)
        }
        if (host.isMounted(view)) AnimationSystem.fade(view, 1f, AnimationSystem.SETTLE)
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        if (ThumbnailReuseTrial.ENABLED) ThumbnailReuseSignals.invalidateDocument(view)
        echoLoads[view]?.takeIf { it.url == error.url }?.failed = true
        if (!host.isDestroyed && host.isMounted(view)) fadeEvents?.onError(view, error.url)
        handler.cancel()
    }

    override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, authHost: String?, realm: String?) {
        echoLoads[view]?.failed = true
        if (host.isDestroyed || !host.isMounted(view)) {
            handler.cancel()
            return
        }
        navigation.requestHttpAuth(view, handler, authHost, realm)
    }

    /** Trang vừa tải xong là trang lỗi (hoặc lượt tải lỗi ngay trước đó): không đưa vào lịch sử. */
    fun isErrorPage(view: WebView, url: String): Boolean {
        if (view.title == PageErrors.TITLE) return true
        val failed = failedLoads[view] ?: return false
        return failed.url == url && System.currentTimeMillis() - failed.at < PageErrors.HISTORY_SKIP_MS
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        if (request.isForMainFrame && response.statusCode >= 400) {
            if (ThumbnailReuseTrial.ENABLED) ThumbnailReuseSignals.invalidateDocument(view)
            val url = request.url.toString()
            echoLoads[view]?.takeIf { it.url == url }?.failed = true
            if (!host.isDestroyed && host.isMounted(view)) {
                fadeEvents?.onError(view, url)
                host.toast("Máy chủ trả về lỗi HTTP ${response.statusCode}")
            }
        }
    }

    override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
        super.onScaleChanged(view, oldScale, newScale)
        if (ThumbnailReuseTrial.ENABLED) ThumbnailReuseSignals.onScaleChanged(view, newScale)
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (ThumbnailReuseTrial.ENABLED) ThumbnailReuseSignals.invalidateDocument(view)
        visibleDocuments.remove(view)
        echoLoads.remove(view)
        if (EchoHistorySearch.canCapture(url, host.tabs.tabPrivacy(view))) {
            echoLoads[view] = EchoLoad(url, host.visitHistory.echoDeletionVersion)
        }
        if (PrivacyTrial.AVAILABLE) PrivacyTrial.forget(view)
        TrackerBlocker.forget(view)
        host.onListeningNavigation(view, url)
        // Trang chủ: nền tối ngay khi bắt đầu tải (hết nháy trắng); trang khác: về nền mặc định.
        view.setBackgroundColor(
            if (host.webDarkMode && HomePage.isHome(url)) 0xFF141416.toInt() else android.graphics.Color.WHITE
        )
        YouTubeAdBlocker.onMainFrameNavigation(view, url)
        AdBlocker.onMainFrameNavigation(view, url)
        host.tabs.updateForWebView(view, url, view.title ?: url)
        // Sự kiện gắn với trang cũ của tab này (vd. tiến độ Reader) mất khi sang trang khác.
        host.tabs.tabId(view)?.let { LiveEventHub.onNavigation(it, url) }
        host.applyTextZoom(view, url)
        // A navigation must not reuse the previous document's background tone.
        host.forgetPageBackground(view)
        host.adaptiveStart(view, url)
        if (host.isMounted(view)) host.clearWindowPageBackground(url)
        if (!host.isMounted(view)) return
        host.dismissReaderHint()
        host.startActivePage(view, url)
        if (!host.isUrlBarFocused) host.showDomain()
        host.setBarHidden(false)
        host.updateNav()
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        if (echoLoads[view]?.url != url) echoLoads.remove(view)
        host.adaptiveHistory(view, url)
        YouTubeAdBlocker.onMainFrameNavigation(view, url)
        AdBlocker.onMainFrameNavigation(view, url)
        host.tabs.updateForWebView(view, url, view.title ?: url)
        if (!host.isMounted(view)) return
        host.updateActivePageHistory(url)
        if (!host.isUrlBarFocused) host.showDomain()
        host.updateNav()
    }

    override fun onPageCommitVisible(view: WebView, url: String) {
        if (!host.isDestroyed && !isErrorPage(view, url) && view.url == url) {
            visibleDocuments[view] = url
            val isPrivate = host.tabs.tabPrivacy(view) != false
            if (PrivacyTrial.AVAILABLE) {
                if (!isPrivate) PrivacyTrial.commit(view, url)
                else PrivacyTrial.forget(view)
            } else {
                TrackerBlocker.commit(view, url, isPrivate)
            }
        }
        if (!host.isDestroyed && host.isMounted(view)) {
            host.onActiveWebViewCommitVisible(view)
            host.onActiveDocumentAvailable(view, url, finished = false)
        }
        navigation.applyDesktopViewportFallback(view, url)
        if (adBlockActiveFor(url)) view.evaluateJavascript(AdBlocker.HIDE_CSS, null)
        YouTubeAdBlocker.sync(view, url, host.requestPreferences.youtubeAdBlockEnabled)
        view.evaluateJavascript(MEDIA_JS, null)
        revealWhenReady(view, url)
    }

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        // Trang chủ Summit nằm trong assets: phục vụ tại chỗ, không đi qua bộ chặn quảng cáo.
        HomePage.intercept(view.context, request)?.let { return it }
        val trialHandles = PrivacyTrial.AVAILABLE && PrivacyTrial.handlesTrackers(view)
        val trackerHandles = !PrivacyTrial.AVAILABLE &&
            host.requestPreferences.linkProtectionEnabled && TrackerBlocker.handlesTrackers(view)
        val adsOnly = trialHandles || trackerHandles ||
            (!PrivacyTrial.AVAILABLE && !host.requestPreferences.linkProtectionEnabled)
        if (host.requestPreferences.adBlockEnabled && AdBlocker.shouldBlock(request, view, host.requestPreferences::isAdBlockDisabledFor, adsOnly)) {
            YouTubeAdBlocker.recordGlobalBlockIfRelevant(request, view)
            return AdBlocker.createEmptyResponse()
        }
        if (host.requestPreferences.youtubeAdBlockEnabled && YouTubeAdBlocker.shouldBlock(request, view)) {
            return AdBlocker.createEmptyResponse()
        }
        if (PrivacyTrial.AVAILABLE) {
            if (PrivacyTrial.block(view, request, host.requestPreferences)) {
                return AdBlocker.createEmptyResponse()
            }
        } else if (TrackerBlocker.shouldBlock(view, request, host.requestPreferences)) {
            return AdBlocker.createEmptyResponse()
        }
        return super.shouldInterceptRequest(view, request)
    }

    override fun onPageFinished(view: WebView, url: String) {
        HttpsFirst.onLoaded(view, url)
        host.tabs.updateForWebView(view, url, view.title ?: url, documentBoundary = false)
        // Private pages never enter the persisted browsing history.
        if (host.tabs.tabPrivacy(view) == false && !isErrorPage(view, url)) {
            val entry = host.visitHistory.addHistory(view.title ?: "", url)
            echoLoads[view]?.takeIf { it.url == url }?.visit = entry
        }
        if (adBlockActiveFor(url)) view.evaluateJavascript(AdBlocker.HIDE_CSS, null)
        YouTubeAdBlocker.sync(view, url, host.requestPreferences.youtubeAdBlockEnabled)
        view.evaluateJavascript(MEDIA_JS, null)
        revealWhenReady(view, url)
        if (!host.isMounted(view)) return
        if (!host.isDestroyed) host.onActiveDocumentAvailable(view, url, finished = true)
        captureEchoHistory(view)
        host.finishActivePage(url)
        host.updateTabDescription()
        if (isErrorPage(view, url) || !host.onListeningPageReady(view, url)) host.checkReaderHint(view, url)
    }

    private fun revealWhenReady(view: WebView, url: String) {
        host.adaptiveReady(view, url) {
            if (host.isMounted(view) && !host.isDestroyed) host.revealActivePage(view)
        }
    }

    fun captureEchoHistory(view: WebView) {
        val load = echoLoads[view] ?: return
        val entry = load.visit ?: return
        if (load.requested === entry || !canCapture(view, load, entry)) return
        load.requested = entry
        view.evaluateJavascript(ReaderModeController.HISTORY_EXTRACTION_SCRIPT) { raw ->
            if (!canCapture(view, load, entry)) {
                if (load.requested === entry) load.requested = null
                return@evaluateJavascript
            }
            val text = ReaderModeController.parseHistoryText(raw, load.url) ?: return@evaluateJavascript
            host.visitHistory.indexHistoryArticle(entry, text)
        }
    }

    private fun canCapture(view: WebView, load: EchoLoad, entry: Entry): Boolean =
        !host.isDestroyed && host.isMounted(view) && host.canCaptureEchoHistory() &&
            view.isShown && view.windowVisibility == View.VISIBLE && view.url == load.url &&
            !host.tabs.isPrivateMode && host.tabs.tabPrivacy(view) == false &&
            echoLoads[view] === load && load.visit === entry && !load.failed &&
            load.deletionVersion == host.visitHistory.echoDeletionVersion && host.visitHistory.hasEchoVisit(entry)

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        if (ThumbnailReuseTrial.ENABLED) ThumbnailReuseSignals.invalidateDocument(view)
        visibleDocuments.remove(view)
        echoLoads.remove(view)
        YouTubeAdBlocker.forget(view)
        AdBlocker.forget(view)
        host.adaptiveForget(view)
        host.forgetPageBackground(view)
        if (host.isMounted(view)) host.clearWindowPageBackground(null)
        val activeRecovery = host.tabs.releaseRenderer(view)
        (view.parent as? ViewGroup)?.removeView(view)
        runCatching { view.destroy() }
        // Android có thể thu hồi renderer của tab nền; tạo lại tab đó khi người dùng quay về.
        if (!host.isDestroyed) activeRecovery?.invoke()?.let(host::recreateActiveTab)
        return true
    }
}
