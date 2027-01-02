package com.example.webedge
import android.view.MotionEvent


import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.res.Configuration
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.WebStorage
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsAnimationCompat
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import java.util.Locale
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch


private const val FIND_CLUSTER_DP = 3 * CLUSTER_BUTTON_DP + 8

class MainActivity : BiometricBrowserActivity(), BrowserJavascriptBridgeHost {

    private lateinit var store: Store
    // A single foreground decision per stop/start cycle; never a background timer.
    private var homeAfterIdlePending = false
    private var explicitStartupRequest = false
    private val homeIdlePrefs by lazy { getSharedPreferences("home_idle", MODE_PRIVATE) }

    private fun skipIdleHomeForIntent(request: Intent) {
        if (request.action != Intent.ACTION_MAIN || isNotifyReleaseOpen(request)) {
            explicitStartupRequest = true
            homeAfterIdlePending = false
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun maybeOpenHomeAfterIdle() {
        if (!homeAfterIdlePending || !browserStarted || !::web.isInitialized || isLockUiActive()) return
        homeAfterIdlePending = false
        if (explicitStartupRequest || deferredBrowserOpen.hasPending || isFinishing || isDestroyed ||
            tabManager.isPrivateMode || !overlaysIdle() || ReaderSpeechService.status != null ||
            WebMediaHub.player.isPlaying) return
        val active = tabManager.getActive() ?: return
        fun isHomeTab(tab: TabManager.Tab): Boolean {
            val url = tab.webView?.url?.takeIf { it.isNotBlank() } ?: tab.url
            return url.isBlank() || url == store.homeUrl || HomePage.isHome(url)
        }
        if (isHomeTab(active)) return
        val existing = tabManager.getCurrentTabs().firstOrNull { isHomeTab(it) }
        if (!ThumbnailReuseTrial.ENABLED) captureActiveTab()
        if (existing != null) activateTab(existing) else createBrowserTab()
    }
    private lateinit var firstRunPermissions: FirstRunPermissions
    private lateinit var pipController: PictureInPictureController
    private val webMedia = WebMediaController(this)
    private val mediaScriptRunner = MediaScriptRunner(this)

    private class MediaScriptRunner(activity: MainActivity) : (String) -> Unit {
        private val owner = java.lang.ref.WeakReference(activity)

        override fun invoke(script: String) {
            owner.get()?.runOnUiThread {
                if (WebMediaHub.jsRunner === this) owner.get()?.evaluateMediaScript(script)
            }
        }
    }

    private fun evaluateMediaScript(script: String) {
        if (!isActivityDestroyed && ::web.isInitialized) web.evaluateJavascript(script, null)
    }
    private var pullRefresh: PullToRefreshController? = null
    private lateinit var pageTransition: PageTransitionController
    private var webNavigationFade: WebNavigationFade? = null
    private lateinit var tabSwipe: TabSwipeController
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private lateinit var fullscreenContainer: FrameLayout
    private var fullscreenVideoController: BrowserFullscreenController? = null
    private lateinit var webPermissions: WebPermissionController
    private lateinit var blurTarget: BlurTarget
    private var browserChoiceMenu: AnchoredChoiceMenu? = null
    private lateinit var addressMenuBackdrop: BlurTarget
    private var screenTranslate: ScreenTranslateController? = null
    private var pageTranslate: PageTranslateController? = null
    private val urlPillFrame: FrameLayout get() = toolbar.urlPillFrame
    private lateinit var urlPillBlur: BlurView
    private var pillBackdropSampler: PillBackdropSampler? = null
    private lateinit var tabPresentation: TabPagePresentation
    private var tabGlassWaiting = false
    private lateinit var ambientBottom: AmbientBottomView
    private var legacyBottomFade: android.graphics.drawable.Drawable? = null
    private val adaptiveViewport by lazy { AdaptiveViewportController(this) { owner ->
        if (!isActivityDestroyed && ::web.isInitialized && owner === web && ::ambientBottom.isInitialized) {
            applyAdaptiveLayout()
            if (toolbar.isCreated) pageEdge.injectInsets()
        }
    } }

    private fun adaptiveBottomReserve(): Int = if (!dockEdge.isSide && ::web.isInitialized && ::ambientBottom.isInitialized &&
        toolbar.isCreated && adaptiveViewport.isAdaptive(web) && barPresent && !isFullscreenVideoShowing() &&
        addressIme.pageBottom == 0 && readerModeController?.isActive != true && !isInPictureInPictureMode) {
        // Keep a stable boundary above the expanded toolbar, including clearance for its controls.
        insetBottom + dp(BOTTOM_BAR_HEIGHT_DP) + dp(10) + dp(Constants.WEB_TOOLBAR_GAP_DP)
    } else 0

    private fun applyAdaptiveLayout() {
        if (!::ambientBottom.isInitialized || !::web.isInitialized) return
        val lp = web.layoutParams as? FrameLayout.LayoutParams ?: return
        val reserve = adaptiveBottomReserve()
        val visible = reserve > 0
        val top = if (!dockEdge.isSide && (visible || !store.edgeMode)) insetTop else 0
        val bottom = maxOf(addressIme.pageBottom, reserve)
        updatePageBackdrop()
        // Size the layout viewport itself so fixed elements, viewport units and scroll snap share its bounds.
        if (lp.topMargin != top || lp.bottomMargin != bottom) {
            lp.topMargin = top
            lp.bottomMargin = bottom
            web.layoutParams = lp
        }
        val wasVisible = ambientBottom.visibility == View.VISIBLE
        if (wasVisible != visible) {
            pillBackdropSampler?.reset()
            if (!visible && !holdsMenuTabsChrome(web)) GlassSystem.setPillBackdropTone(null)
        }
        val ambientLp = ambientBottom.layoutParams as FrameLayout.LayoutParams
        if (ambientLp.height != reserve) { ambientLp.height = reserve; ambientBottom.layoutParams = ambientLp }
        ambientBottom.visibility = if (visible) View.VISIBLE else View.GONE
        if (wasVisible != visible) {
            topFadeController.update()
            // Báo WebView đọc lại inset (giá trị 0 khi adaptive, nguyên bản khi thoát).
            if (::blurTarget.isInitialized) ViewCompat.requestApplyInsets(blurTarget)
        }
        if (visible) {
            val dark = pageBackgrounds[web]?.color?.let { GlassSystem.isDarkPage(it) } ?: store.webDarkMode
            ambientBottom.setTone(dark)
            if (!holdsMenuTabsChrome(web) && !tabGlassWaiting) GlassSystem.setPillBackdropTone(dark)
        }
        // Disable the old shadow over the solid adaptive region, not the existing toolbar animations.
        if (::bottomFade.isInitialized) {
            val desired = if (visible) null else legacyBottomFade
            if (bottomFade.background !== desired) bottomFade.background = desired
        }
    }

    private fun updateBottomReserve() {
        val wasAdaptive = ::ambientBottom.isInitialized && ambientBottom.visibility == View.VISIBLE
        applyAdaptiveLayout()
        val isAdaptive = ::ambientBottom.isInitialized && ambientBottom.visibility == View.VISIBLE
        if (wasAdaptive != isAdaptive) pageEdge.injectInsets() else pageEdge.pushBottomReserve()
    }
    private val urlBar: EditText get() = toolbar.urlBar
    private val bar: LinearLayout get() = toolbar.bar
    private val backBtn: FrameLayout get() = toolbar.backBtn
    private val menuBtn: FrameLayout get() = toolbar.menuBtn
    private val tabBtn: ImageView get() = toolbar.tabBtn
    private var browserTabs: BrowserTabSession? = null
    private val tabManager: TabManager get() = requireNotNull(browserTabs).tabs
    /** Cỡ chữ theo website; tab riêng tư chỉ giữ trong bộ nhớ. */
    private val textZoom: TextZoomController by lazy {
        TextZoomController(store) { view -> tabManager.getForWebView(view)?.isPrivate == true }
    }
    private lateinit var privateProfileManager: PrivateProfileManager
    private lateinit var tabWebViewLifecycle: TabWebViewLifecycleController
    private val tabPersistence: TabPersistenceController get() = requireNotNull(browserTabs).persistence
    private lateinit var tabOperations: TabOperationsController
    private val pillProgress: PillProgress get() = toolbar.pillProgress
    private lateinit var bottomFade: View
    private lateinit var suggestBox: LinearLayout
    private lateinit var suggestionSurface: FrameLayout
    private var readerModeController: ReaderModeController? = null
    private data class ListeningOpen(val item: ListeningSpaceStore.Item, val owner: WebView, val deadline: Long, val originRect: android.graphics.RectF?)
    private val listeningOpenTimeoutMs = 30_000L
    private val expireListeningOpen = Runnable {
        val pending = listeningOpen ?: return@Runnable
        listeningOpen = null
        if (!isActivityDestroyed && pending.owner === web && hasWindowFocus()) toast("Mở Chế độ đọc để nghe tiếp")
    }
    private var listeningOpen: ListeningOpen? = null
        set(value) {
            if (field === value) return
            handler.removeCallbacks(expireListeningOpen)
            field = value
            if (value != null) handler.postDelayed(expireListeningOpen, listeningOpenTimeoutMs)
        }
    private var readerStatusWasVisible = true
    private var readerBarWasHidden = false

    private var d = 1f
    private var isNight = false
    private var fg = Color.BLACK
    private var sub = Color.GRAY
    private val accent = Theme.ACCENT_BLUE
    private val BOTTOM_BAR_HEIGHT_DP = Constants.BOTTOM_BAR_HEIGHT_DP

    private var insetTop = 0
    private var insetBottom = 0
    private var insetLeft = 0
    private var insetRight = 0
    private val zeroInsets = DockLayout.Insets(0, 0, 0, 0)
    private var deliveredDockFrame = DockLayout.ControlFrame(zeroInsets, zeroInsets, zeroInsets, emptyList())
    private var currentDockFrame = deliveredDockFrame
    private var dockEdge = DockEdge.BOTTOM

    private fun dockInsets() = DockLayout.Insets(insetLeft, insetTop, insetRight, insetBottom)
    private fun dockControlInsets() = currentDockFrame.controls
    private val cutoutBounds get() = currentDockFrame.cutouts

    private fun localCutouts(rects: List<android.graphics.Rect>, screen: Boolean): List<DockLayout.Box> {
        if (rects.isEmpty()) return emptyList()
        val origin = IntArray(2)
        if (screen) root.getLocationOnScreen(origin) else root.getLocationInWindow(origin)
        return rects.map { DockLayout.Box(it.left - origin[0], it.top - origin[1],
            it.right - origin[0], it.bottom - origin[1]) }
    }

    private fun readDockFrame(window: WindowInsetsCompat): DockLayout.ControlFrame {
        fun read(type: Int) = window.getInsets(type).let { DockLayout.Insets(it.left, it.top, it.right, it.bottom) }
        val bars = read(WindowInsetsCompat.Type.systemBars())
        val safe = read(WindowInsetsCompat.Type.displayCutout())
        return DockLayout.ControlFrame(bars.copy(top = maxOf(bars.top, safe.top),
            bottom = maxOf(bars.bottom, safe.bottom)), read(WindowInsetsCompat.Type.tappableElement()),
            read(WindowInsetsCompat.Type.systemGestures()), localCutouts(window.displayCutout?.boundingRects.orEmpty(), false))
    }

    private fun refreshDockFrame(reason: String) {
        val live = ViewCompat.getRootWindowInsets(root)?.let(::readDockFrame)
        currentDockFrame = DockLayout.controlFrame(deliveredDockFrame, live)
        if (rotationDiagnostics.isRecording && dockEdge.isSide) {
            val display = root.display
            val holes = display?.let { localCutouts(it.cutout?.boundingRects.orEmpty(), true) }
            val x = sidePosition(if (findBarController.ownsToolbar) 0 else addressIme.currentBottom).x
            val maxX = root.width - dp(DockLayout.TOUCH_DP) - dockControlInsets().right
            val detail = "source=$reason edge=$dockEdge saved=$deliveredDockFrame root=$live " +
                "rotation=${display?.rotation} windowCutout=${currentDockFrame.cutouts} displayCutout=$holes x=$x maxX=$maxX searchLeft=${toolbar.sideSearchButton.left} railLeft=${toolbar.sideRailView.left}"
            rotationDiagnostics.mark("DOCK_INSETS", detail)
            if (live != null && live != deliveredDockFrame || holes != null && holes != (live ?: deliveredDockFrame).cutouts)
                rotationDiagnostics.mark("DOCK_INSETS_MISMATCH", detail)
        }
    }

    private var dockRecheck: androidx.core.view.OneShotPreDrawListener? = null
    private fun recheckDockAfterLayout(requestInsets: Boolean = true) {
        if (requestInsets) ViewCompat.requestApplyInsets(root)
        if (dockRecheck != null) return
        dockRecheck = androidx.core.view.OneShotPreDrawListener.add(root) {
            dockRecheck = null
            if (dockEdge.isSide) {
                val previous = currentDockFrame
                refreshDockFrame("preDraw")
                if (previous != currentDockFrame) applyInsets()
            }
        }
    }

    private fun sidePosition(ime: Int, edge: DockEdge = dockEdge): DockLayout.Side {
        val metrics = resources.displayMetrics
        return DockLayout.side(edge, root.width.takeIf { it > 0 } ?: metrics.widthPixels,
            root.height.takeIf { it > 0 } ?: metrics.heightPixels, dockControlInsets(), ime,
            dp(DockLayout.TOUCH_DP), dp(DockLayout.SIDE_GAP_DP), dp(DockLayout.RAIL_GAP_DP),
            toolbar.sideRailRows, cutoutBounds)
    }

    private fun sideDockInsets(edge: DockEdge = dockEdge): DockLayout.Insets {
        val insets = dockInsets()
        return if (edge.isSide && !isFullscreenVideoShowing() && !isInPictureInPictureMode &&
            readerModeController?.isActive != true) {
            val width = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            DockLayout.sideReserve(edge, insets, sidePosition(0, edge), width,
                dp(DockLayout.TOUCH_DP), dp(DockLayout.SIDE_GAP_DP))
        } else insets
    }
    private val addressIme = AddressImeMotion()
    private var layoutOrientation = Configuration.ORIENTATION_UNDEFINED
    private var layoutRotation: Int? = null
    private val rotationDiagnostics = RotationDiagnostics(this)
    private var gripResumed = false
    private var gripBackActive = false
    private val smartGripDelegate = lazy(LazyThreadSafetyMode.NONE) {
        SmartGripController(applicationContext, configuredGripDock(), ::gripSource, ::gripContext, ::gripUiIdle,
            ::gripUiBlock, { if (readerModeController?.isActive == true) readerModeController?.gripMoving == true else toolbar.dockMotionBusy },
            ::moveGripDock, { toolbar.cancelReachMove(); readerModeController?.cancelGripMove() },
            { toolbar.reachMoving || readerModeController?.gripMoving == true })
    }
    private val smartGrip by smartGripDelegate
    private var exportingGripReport = false

    private fun configuredGripDock(): GripSide =
        if (store.effectiveLandscapeDock == LandscapeDockPreference.LEFT) GripSide.LEFT else GripSide.RIGHT

    private fun gripWeb(): SummitWebView? =
        if (::web.isInitialized && !tabManager.isPrivateMode) web as? SummitWebView else null

    private fun gripSource(): View? = if (readerModeController?.isActive == true) {
        if (isActiveTabPrivate()) null else readerModeController?.gripSource
    } else gripWeb()

    private fun gripContext(): GripContext {
        val rotation = when (root.display?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        readerModeController?.takeIf { it.isActive }?.let { return GripContext(rotation, it.gripSide, reader = true) }
        val dock = when (dockEdge) {
            DockEdge.LEFT -> GripSide.LEFT
            DockEdge.RIGHT -> GripSide.RIGHT
            DockEdge.BOTTOM -> GripSide.UNKNOWN
        }
        return GripContext(rotation, dock)
    }

    private var gripReadout: android.widget.TextView? = null
    private val updateGripReadout = object : Runnable {
        override fun run() {
            val label = gripReadout ?: return
            val reading = if (gripResumed && smartGrip.isRecording && gripWeb() != null) smartGrip.liveReading() else null
            if (reading == null) {
                root.removeView(label)
                gripReadout = null
                return
            }
            label.visibility = if (!overlaysIdle() || !hasWindowFocus() || isLockUiActive()) View.GONE else View.VISIBLE
            label.translationY = (insetTop + dp(4)).toFloat()
            if (label.text != reading) label.text = reading
            handler.postDelayed(this, 250)
        }
    }

    private fun syncGripReadout() {
        handler.removeCallbacks(updateGripReadout)
        if (gripReadout == null && smartGripDelegate.isInitialized() && smartGrip.isRecording &&
            smartGrip.liveReading() != null && gripResumed && gripWeb() != null) {
            val label = android.widget.TextView(this).apply {
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(0xcc202020.toInt())
                setPadding(dp(8), dp(3), dp(8), dp(3))
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            root.addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            gripReadout = label
        }
        updateGripReadout.run()
    }

    private fun syncAutomaticGrip() {
        if (!::menu.isInitialized || !::root.isInitialized) return
        val enabled = gripResumed && store.landscapeDockPreference == LandscapeDockPreference.AUTO &&
            (dockEdge.isSide || readerModeController?.isActive == true) && gripSource() != null
        if (enabled || smartGripDelegate.isInitialized()) smartGrip.setAutomatic(enabled)
        syncGripReadout()
    }

    private fun gripUiIdle() = gripUiBlock() == null

    private fun gripUiBlock(): String? = when {
        !gripResumed || !hasWindowFocus() || isLockUiActive() || gripSource()?.isShown != true -> "WINDOW"
        imeBottom > 0 || addressIme.currentBottom > 0 || urlBar.hasFocus() -> "IME"
        findBarController.ownsToolbar -> "FIND"
        readerModeController?.isActive == true -> if (gripBackActive ||
            readerModeController?.gripUiReady != true || menu.isOpen || menu.hasClosingMenu ||
            menu.isTranslationBannerShowing || (::glassDialog.isInitialized && glassDialog.isShowing)) "READER_UI" else null
        isFullscreenVideoShowing() || isInPictureInPictureMode -> "VIDEO"
        tabSwitcherController.isShowing -> "TABS"
        !overlaysIdle() || menu.hasClosingMenu || orbController?.isOpen == true ||
            orbController?.isLiveCardShowing == true || contextMenuController?.isShowing == true -> "MENU"
        gripBackActive || selectionPill.hasActiveSession || screenTranslate?.isActive == true ||
            pullRefresh?.isInteractionActive == true || tabSwipe.isRunning || pageTransition.isRunning -> "PAGE_UI"
        else -> null
    }

    private fun moveGripDock(side: GripSide) {
        readerModeController?.takeIf { it.isActive }?.let { reader ->
            if (store.landscapeDockPreference == LandscapeDockPreference.AUTO && smartGrip.canCommit(side)) {
                reader.moveGrip(side, { gripUiIdle() && store.landscapeDockPreference == LandscapeDockPreference.AUTO }) {
                    store.rememberGripSide(side)
                    smartGrip.committed()
                }
            }
            return
        }
        val edge = if (side == GripSide.LEFT) DockEdge.LEFT else DockEdge.RIGHT
        val target = sidePosition(0, edge).x
        toolbar.moveReach(edge, target, allowed = {
            store.landscapeDockPreference == LandscapeDockPreference.AUTO && smartGrip.canCommit(side) &&
                target == sidePosition(0, edge).x
        }, uiAvailable = ::gripUiIdle, canFinish = smartGrip::canFinishMove, phase = { rotationDiagnostics.mark("REACH_$it", "edge=$edge") }) {
            dockEdge = edge
            refreshDockFrame("smartGrip")
            store.rememberGripSide(side)
            smartGrip.committed()
            orbController?.alignWith(toolbar.orbSlot)
            pillBackdropSampler?.reset()
            applyInsets()
            ViewCompat.requestApplyInsets(blurTarget)
        }
    }

    private fun markGripUiOwned() {
        if (smartGripDelegate.isInitialized()) smartGrip.markUiOwned()
    }
    private val dockDisplayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (!isActivityDestroyed && root.display?.displayId == displayId) {
                rotationDiagnostics.displayChanged()
                if (dismissRotatedSurfaces()) recheckDockAfterLayout()
            }
        }
    }
    // Keep the system's delivered inset for existing consumers; the toolbar uses the animated one.
    private val imeBottom: Int get() = addressIme.targetBottom

    private val barHidden: Boolean get() = toolbar.barHidden
    private val barPresent: Boolean get() = toolbar.barPresent
    private var pageBg = Color.WHITE
    private var currentUrl = ""

    // Màu dải thanh trạng thái và màu nền trang được lưu độc lập theo từng WebView.
    private class PageBackgroundState(val color: Int?)
    private val pageBackgrounds = java.util.WeakHashMap<WebView, PageBackgroundState>()
    private var orbController: OrbMenuController? = null
    private lateinit var suggestionController: SuggestionController
    private var isActivityDestroyed = false
    private var firstFrameCommitted = false
    private val activeThumbnailScope = ThumbnailRequestScope()
    private var activeThumbnailRequest: ThumbnailLoadHandle<Bitmap>? = null
    private var fullscreenTouchAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var downloadPromptController: DownloadPromptController? = null

    private val downloads = DownloadController(this) { toast(it) }
    private val popup: PopupWindowController = PopupWindowController(
        activity = this,
        mainWebView = { web },
        webViewContext = { webViewContext(store.webDarkMode) },
        chromeClient = { sourceWebView ->
            val sourceIsPrivate = privateProfileManager.isPrivateProfile(sourceWebView)
            createChromeClient(null) { sourceIsPrivate }
        },
        openExternal = { url, view, hasGesture ->
            openExternalUrl(url, view, hasGesture) { message ->
                // The popup is a separate dialog window above the Activity's toast banner.
                if (!menuTabsVisible()) {
                    android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        },
        toast = { toast(it) },
        isNight = { GlassSystem.isDarkPage() },
        configureWebViewForSource = { popupWebView, sourceWebView ->
            privateProfileManager.applyProfileFromSource(popupWebView, sourceWebView)
        },
        attachDownloads = { popupWebView, openerUrl, prompt ->
            downloads.attach(
                popupWebView,
                cookieHeader = { url -> privateProfileManager.cookieHeaderForProfile(popupWebView, url) },
                prompt = prompt,
                openerUrl = openerUrl
            )
        },
        openerPrompt = { downloadPromptController },
        dockEdge = { dockEdge }
    )

    private val menuTabsPanel = if (MenuTabsTrace.ENABLED) MenuTabsPanel(this) {
        browserTabs?.tabs?.let { !it.isPrivateMode && ::web.isInitialized && it.getForWebView(web)?.isPrivate == false } == true
    } else null

    private val fileLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val uris = WebChromeClient.FileChooserParams.parseResult(res.resultCode, res.data)
        pendingFileCallback?.onReceiveValue(uris)
        pendingFileCallback = null
    }

    // Trạng thái media của tab đang xem: đẩy sang MediaSession và cập nhật cửa sổ PiP.
    private fun onWebMediaState(info: WebMediaInfo) {
        webMedia.onPageState(info)
        syncMediaLiveEvent(info)
        if (info.active) {
            lastVideoAspect = info.aspect
            pipController.setVideoInfo(info.videoWidth, info.videoHeight, info.title, info.artist)
        }
    }

    private var mediaLiveKey: String? = null

    /**
     * Trang đang có MediaSession (video/nhạc) thì orb hiện icon phát; hết media thì gỡ, orb chạy ngược về vòng nhẫn.
     * Gắn với tab và trang đang xem: sang trang khác hoặc đóng tab là tự mất (LiveEventHub lo).
     */
    private fun syncMediaLiveEvent(info: WebMediaInfo) {
        if (!::web.isInitialized || browserTabs == null) return
        val tab = tabManager.getForWebView(web) ?: return
        val key = "media:${tab.id}"
        if (!info.active) {
            mediaLiveKey?.let { LiveEventHub.remove(it) }
            mediaLiveKey = null
            return
        }
        val pageUrl = web.url ?: tab.url
        // Có hình (videoWidth/Height > 0) là video; không có hình là nhạc/podcast.
        val kind = if (info.videoWidth > 0 && info.videoHeight > 0) LiveKind.VIDEO else LiveKind.MUSIC
        // Chuyển sang media của tab khác: gỡ sự kiện cũ.
        mediaLiveKey?.takeIf { it != key }?.let(LiveEventHub::remove)
        mediaLiveKey = key
        LiveEventHub.post(
            LiveEvent(
                key = key,
                kind = kind,
                title = info.title.ifBlank { tab.title.ifBlank { pageUrl } },
                subtitle = info.artist,
                paused = !info.playing,
                tabId = tab.id,
                pageKey = LiveEventHub.pageKeyOf(pageUrl),
                media = LiveMediaState(info.sessionKey, info.positionMs, info.durationMs, info.seekable)
            )
        )
    }

    private fun hasRecentFullscreenTouch(maxAgeMs: Long = 2_500L): Boolean {
        val age = SystemClock.elapsedRealtime() - fullscreenTouchAt
        return fullscreenTouchAt != 0L && age in 0..maxAgeMs
    }

    override fun isBridgeHostDestroyed(): Boolean = isActivityDestroyed || isLockUiActive()

    override fun onBridgeTopColor(owner: WebView, color: Int?) {
        if (holdsMenuTabsChrome(owner) && !hasMenuTabsDocumentColors(owner)) return
        topFadeController.recordColor(owner, color)
        if (owner === web && !holdsMenuTabsChrome(owner)) topFadeController.applyColor(color)
    }

    override fun onBridgePageBackground(owner: WebView, color: Int?) {
        if (holdsMenuTabsChrome(owner) && !hasMenuTabsDocumentColors(owner)) return
        pageBackgrounds[owner] = PageBackgroundState(color)
        if (owner === web && !isActivityDestroyed) {
            if (!holdsMenuTabsChrome(owner)) {
                GlassSystem.setPageBackground(color, window.decorView)
                menuTabsTrace?.mark("toolbar_material_update source=bridge")
                if (MenuTabsTrace.ENABLED) chromeTrace?.snapshot("page_bridge")
                topFadeController.refreshPalette()
            }
            if (::ambientBottom.isInitialized && ambientBottom.visibility == View.VISIBLE) applyAdaptiveLayout()
            else if (dockEdge.isSide) updatePageBackdrop()
        }
    }

    override fun onBridgeMediaState(owner: WebView, info: WebMediaInfo) {
        if (owner === web && !isActivityDestroyed) onWebMediaState(info)
    }

    override fun onBridgePipRequest(owner: WebView): Boolean {
        if (owner !== web || isActivityDestroyed || !hasWindowFocus() || deferBrowserAction()) return false
        val gestureFromWeb = contextMenuController?.consumeRecentBridgeGesture(owner) == true
        // Khi video đã tách thành custom fullscreen view, ACTION_DOWN không còn đi qua WebView;
        // Activity vẫn ghi nhận input vật lý, còn shim yêu cầu transient user activation trong frame.
        val gestureFromFullscreen = fullscreenVideoController?.isShowing == true && hasRecentFullscreenTouch()
        if (!gestureFromWeb && !gestureFromFullscreen) return false
        val controller = fullscreenVideoController ?: return false
        fullscreenTouchAt = 0L
        controller.armPendingPip()
        return true
    }

    override fun onBridgeLongPress(owner: WebView, linkUrl: String, imageUrl: String): Boolean {
        if (owner !== web || isActivityDestroyed || !hasWindowFocus() || deferBrowserAction()) return false
        return contextMenuController?.showFromDom(owner, linkUrl, imageUrl) == true
    }

    override fun onBridgePullGuard(owner: WebView, blocked: Boolean) {
        if (owner === web && !isActivityDestroyed) pullRefresh?.setPageHandlesTouch(blocked)
    }

    override fun onBridgeHaptic(owner: WebView, kind: Int) {
        if (owner !== web || isActivityDestroyed || !HomePage.isHome(owner.url)) return
        owner.performHapticFeedback(
            when (kind) {
                0 -> HapticFeedbackConstants.GESTURE_START
                1 -> HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                else -> HapticFeedbackConstants.GESTURE_END
            }
        )
    }

    private fun isFullscreenVideoShowing(): Boolean = fullscreenVideoController?.isShowing == true

    // Báo trang gửi lại trạng thái media (sau khi đổi tab hoặc trang vừa nạp xong).
    private fun requestMediaState(view: WebView) {
        view.evaluateJavascript(MEDIA_JS, null)
        view.evaluateJavascript("window.__summitMedia&&window.__summitMedia.report()", null)
    }

    private fun handleSpecialUrl(url: String, view: WebView, hasGesture: Boolean): Boolean =
        openExternalUrl(url, view, hasGesture, ::toast)

    private fun exitFullscreenView() {
        fullscreenVideoController?.hide()
    }


    private fun isActiveRegularWebView(view: WebView): Boolean =
        ::web.isInitialized && web === view && !tabManager.isPrivateMode && tabManager.getForWebView(view)?.isPrivate == false

    private fun canHoldPageForNavigation(view: WebView): Boolean =
        isActiveRegularWebView(view) && !isActivityDestroyed && !isLockUiActive() &&
            (window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) == 0 &&
            !isFullscreenVideoShowing() && !isInPictureInPictureMode && readerModeController?.isActive != true &&
            screenTranslate?.isActive != true && !pageTransition.isRunning && !tabSwipe.isRunning &&
            !holdsMenuTabsChrome(view) && (client.hasVisibleDocument(view) || tabPresentation.canCapture(view))

    private fun holdPageForNavigation(view: WebView, url: String?, kind: WebNavigationFade.Kind) {
        if (url != null && canHoldPageForNavigation(view)) webNavigationFade?.begin(view, url, kind)
        else webNavigationFade?.cancel(view)
    }

    private val webClientHost: BrowserWebViewHost = object : BrowserWebViewHost {
        override fun isMounted(view: WebView): Boolean = this@MainActivity::web.isInitialized && web === view
        override val requestPreferences: WebRequestPreferences get() = store.webRequestPreferences
        override val visitHistory: BrowserVisitHistory get() = store.browserVisitHistory
        override val tabs: WebViewTabState get() = requireNotNull(browserTabs)
        override val isDestroyed: Boolean get() = isActivityDestroyed
        override fun startActivePage(view: WebView, url: String) {
            webNavigationFade?.started(view, url)
            if (DeveloperTools.ENABLED && ::blurTarget.isInitialized) DeveloperTools.resetBlur(blurTarget)
            // Compare against the committed item while the new URL is still pending.
            if (!isActiveRegularWebView(view) && view.copyBackForwardList().currentItem?.url != url) {
                pageTransition.remember(view)
            }
            webMedia.reset()
            currentUrl = url
            menuTabsTrace?.mark("toolbar_model source=page_start")
            if (webNavigationFade?.holds(view) != true && !pageTransition.isRunning && !holdsMenuTabsChrome(view)) {
                AnimationSystem.fade(view, 0.6f, AnimationSystem.QUICK)
            }
        }
        override fun updateActivePageHistory(url: String) {
            if (DeveloperTools.ENABLED && ::blurTarget.isInitialized) DeveloperTools.resetBlur(blurTarget)
            pageTransition.onHistoryChanged()
            if (::tabPresentation.isInitialized) {
                val checkRestore = webNavigationFade?.historyEntryAvailable(web, url) == true
                tabPresentation.locationChanged(web, url, checkRestore)
            }
            currentUrl = url
            menuTabsTrace?.mark("toolbar_model source=history")
        }
        override fun onActiveWebViewCommitVisible(view: WebView) {
            if (MenuTabsTrace.ENABLED) chromeTrace?.mark("webview_page_commit_visible")
            if (holdsMenuTabsChrome(view) && client.hasVisibleDocument(view)) {
                // The bridge may already have sent a report for the loading surface.
                // Ask again on the committed document even if its CSS colors did not change.
                view.evaluateJavascript("window.__edgeForceTop?.();window.__edgePageBgRun?.()", null)
            }
        }
        override fun onActiveDocumentAvailable(view: WebView, url: String, finished: Boolean) {
            if (!finished) webNavigationFade?.committed(view, url)
            if (::tabPresentation.isInitialized) tabPresentation.documentAvailable(view, url, finished)
        }
        override fun onActiveMainFrameError(view: WebView) {
            if (::tabPresentation.isInitialized) tabPresentation.failed(view)
        }
        override fun revealActivePage(view: WebView) {
            pageEdge.injectInsets()
            if (webNavigationFade?.holds(view) != true && !holdsMenuTabsChrome(view)) {
                AnimationSystem.fade(view, 1f, AnimationSystem.SETTLE)
            }
            menuTabsTrace?.mark("webview_reveal_requested")
            if (MenuTabsTrace.ENABLED) pendingLoadTrace = null
            pageTransition.onPageReady()
            tabSwipe.onPageReady()
        }
        override fun finishActivePage(url: String) {
            pullRefresh?.finish()
            currentUrl = url
            menuTabsTrace?.mark("toolbar_model source=page_finish")
        }
        override val isUrlBarFocused: Boolean
            get() = urlBar.hasFocus().also { focused ->
                if (focused) menuTabsTrace?.mark("toolbar_address_skipped reason=focus")
            }
        override fun toast(msg: String) = this@MainActivity.toast(msg)
        override fun applyTextZoom(view: WebView, url: String) = textZoom.apply(view, url)
        override val webDarkMode: Boolean get() = store.webDarkMode
        override fun forgetPageBackground(view: WebView) {
            pageBackgrounds.remove(view)
            topFadeController.forgetColor(view)
            if (::tabPresentation.isInitialized) tabPresentation.documentStarted(view)
            contextMenuController?.invalidateBridgeGesture(view)
            if (this@MainActivity::web.isInitialized && view === web) {
                screenTranslate?.stop()
                pageTranslate?.stop()
                if (this@MainActivity::menu.isInitialized) menu.dismissTranslationBanner()
                contextMenuController?.closeVisual()
                contextMenuController?.dismiss(false)
                fullscreenTouchAt = 0L
                webPermissions.cancelAll()
            }
        }
        override fun clearWindowPageBackground(url: String?) {
            pillBackdropSampler?.reset()
            if (!holdsMenuTabsChrome(web)) {
                GlassSystem.setPageBackground(initialPageTone(url), window.decorView, resetPillSample = true)
                menuTabsTrace?.mark("toolbar_material_update source=page_start resetPill=true")
                if (MenuTabsTrace.ENABLED) chromeTrace?.snapshot("page_start")
            }
            if (this@MainActivity::ambientBottom.isInitialized) applyAdaptiveLayout()
        }
        override fun showDomain() = this@MainActivity.showDomain()
        override fun setBarHidden(hide: Boolean) {
            if (dockEdge.isSide && !hide && readerModeController?.isActive != true) toolbar.revealDockAfterNavigation()
            else this@MainActivity.setBarHidden(hide)
        }
        override fun updateNav() = this@MainActivity.updateNav()
        override fun adaptiveStart(view: WebView, url: String) {
            selectionSmooth.end(view)
            adaptiveViewport.start(view, url)
            if (this@MainActivity::ambientBottom.isInitialized && this@MainActivity::web.isInitialized && view === web) {
                applyAdaptiveLayout()
            }
        }
        override fun adaptiveHistory(view: WebView, url: String) = adaptiveViewport.history(view, url)
        override fun adaptiveReady(view: WebView, url: String, reveal: () -> Unit) = adaptiveViewport.ready(view, url, reveal)
        override fun adaptiveForget(view: WebView) {
            webNavigationFade?.cancel(view)
            adaptiveViewport.forget(view)
        }
        override fun updateTabDescription() = this@MainActivity.updateTabDescription()
        override fun recreateActiveTab(tabId: Long) {
            tabManager.getActive()?.takeIf { it.id == tabId }?.let(::activateTab)
        }
        override fun onListeningNavigation(view: WebView, url: String) {
            listeningOpen?.let { pending ->
                if (pending.owner === view && ListeningSpaceStore.normalized(url) != ListeningSpaceStore.normalized(pending.item.url)) listeningOpen = null
            }
        }
        override fun onListeningPageReady(view: WebView, url: String): Boolean {
            val pending = listeningOpen ?: return false
            if (pending.owner !== view) return false
            listeningOpen = null
            if (view !== web || !canOpenListeningSpace() || !hasWindowFocus() || urlBar.hasFocus() ||
                android.os.SystemClock.elapsedRealtime() > pending.deadline ||
                ListeningSpaceStore.normalized(url) != ListeningSpaceStore.normalized(pending.item.url)) return false
            openReader(null, pending.item, pending.originRect)
            return true
        }
        override fun canCaptureEchoHistory(): Boolean = !isLockUiActive()
        override fun checkReaderHint(view: WebView, url: String) {
            if (HomePage.isHome(url)) return
            if (!store.readerHintEnabled || readerModeController?.isActive == true || urlBar.hasFocus()) return
            val isPrivate = tabManager.getForWebView(view)?.isPrivate == true
            readerSuggestion.check(view, url, isPrivate) { view === web && !isActivityDestroyed }
        }
        override fun dismissReaderHint() {
            readerSuggestion.onNavigation()
        }
    }

    private val browserNavigation = object : BrowserNavigationHost {
        override fun handleSpecialUrl(url: String, view: WebView, hasGesture: Boolean): Boolean =
            this@MainActivity.handleSpecialUrl(url, view, hasGesture)
        override fun preparePageNavigation(view: WebView, url: String, isRedirect: Boolean): String? =
            tabConfigurator.prepareNavigation(view, url, isRedirect)
        override fun applyDesktopViewportFallback(view: WebView, url: String) =
            tabConfigurator.applyViewportFallback(view, url)
        override fun confirmHttpFallback(view: WebView, httpUrl: String) {
            val hostName = runCatching { Uri.parse(httpUrl).host }.getOrNull() ?: httpUrl
            this@MainActivity.glassDialog.show(
                title = "Trang không hỗ trợ HTTPS",
                message = "$hostName không mở được bằng kết nối bảo mật. Nếu mở bằng HTTP, nội dung không được mã hóa: người khác trên cùng mạng có thể xem hoặc sửa trang này.",
                positive = "Mở bằng HTTP",
                negative = "Hủy"
            ) { ok, _ ->
                if (ok && !isActivityDestroyed) {
                    HttpsFirst.allowHttp(httpUrl)
                    runCatching { view.loadUrl(httpUrl) }
                }
            }
        }
        override fun requestHttpAuth(view: WebView, handler: HttpAuthHandler, host: String?, realm: String?) =
            PageErrors.promptHttpAuth(
                this@MainActivity.glassDialog, handler, host, realm,
                insecure = view.url?.startsWith("http://", ignoreCase = true) == true
            )
    }

    private val chromeHost: BrowserChromeHost = object : BrowserChromeHost {
        override val web: WebView get() = this@MainActivity.web
        override val popup: PopupWindowController get() = this@MainActivity.popup
        override val glassDialog: GlassDialogController get() = this@MainActivity.glassDialog
        override val webPermissions: WebPermissionController get() = this@MainActivity.webPermissions
        override val fullscreenVideo: BrowserFullscreenController? get() = fullscreenVideoController
        override val isDestroyed: Boolean get() = isActivityDestroyed
        override fun runOnUi(block: () -> Unit) { runOnUiThread { block() } }
        override fun setPageProgress(progress: Float) { pillProgress.progress = progress }
        override fun chooseFile(
            callback: ValueCallback<Array<Uri>>,
            params: WebChromeClient.FileChooserParams
        ): Boolean {
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = callback
            return try {
                fileLauncher.launch(params.createIntent())
                true
            } catch (e: Exception) {
                pendingFileCallback = null
                false
            }
        }
    }

    private val webNavigationFadeEvents = object : WebNavigationFadeEvents {
        override fun onRequest(view: WebView, url: String, eligibleLink: Boolean, redirect: Boolean) {
            val canCapture = eligibleLink && canHoldPageForNavigation(view) && overlaysIdle() &&
                contextMenuController?.isShowing != true
            webNavigationFade?.onRequest(view, url, canCapture, redirect)
        }
        override fun onHandled(view: WebView) {
            webNavigationFade?.cancel(view)
        }
        override fun onError(view: WebView, url: String) {
            webNavigationFade?.failed(view, url)
        }
    }

    private val client: BrowserWebViewClient = BrowserWebViewClient(webClientHost, browserNavigation, webNavigationFadeEvents)

    /** Tạo ChromeClient gắn với profile của WebView nguồn, kể cả popup đăng nhập. */
    private fun createChromeClient(owner: WebView?, isPrivateSource: () -> Boolean): WebChromeClient =
        BrowserChromeClient(chromeHost, owner, isPrivateSource)

    // ---------------- Tiện ích giao diện ----------------


    // ---------------- Hiệu ứng ----------------

    // Nút kính (scale <= 0.9) phồng lên khi nhấn, hàng danh sách/thẻ co lại; cả hai nhả ra nảy.
    private fun press(v: View, scale: Float) = AnimationSystem.press(v, scale)

    private lateinit var menu: MenuController
    private val selectionSmoothProviderMajor by lazy {
        WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toIntOrNull() ?: 0
    }
    private val selectionSmooth by lazy(LazyThreadSafetyMode.NONE) {
        SelectionSmoothViewport(
            allow = { view ->
                ::web.isInitialized && view === web && view.isShown && !isActivityDestroyed &&
                    toolbar.isCreated && !isLockUiActive() && !isFullscreenVideoShowing() &&
                    !isInPictureInPictureMode && !addressIme.addressSession && addressIme.pageBottom == 0 &&
                    readerModeController?.isActive != true && !(::menu.isInitialized && menu.isOpen)
            },
            insetsChanged = { if (::blurTarget.isInitialized) ViewCompat.requestApplyInsets(blurTarget) }
        )
    }
    private val selectionPill by lazy(LazyThreadSafetyMode.NONE) {
        SelectionPillController(
            activity = this, root = { root }, blurTarget = { blurTarget }, density = d,
            liveAffine = true,
            allowed = { candidate ->
                ::root.isInitialized && ::blurTarget.isInitialized && ::web.isInitialized &&
                    candidate === web && candidate.isShown && !isActivityDestroyed && !isLockUiActive() &&
                    !isFullscreenVideoShowing() && !(::menu.isInitialized && menu.isOpen) &&
                    !urlBar.hasFocus() && readerModeController?.isActive != true
            },
            translate = { value, language -> if (::menu.isInitialized) menu.showSelectedTranslation(value, language) },
            openCurrency = { value -> if (::menu.isInitialized) menu.showSelectedCurrency(value) },
            openUnit = { value -> if (::menu.isInitialized) menu.showSelectedUnit(value) },
            openCalculation = { value -> if (::menu.isInitialized) menu.showSelectedCalculation(value) },
            openCalendar = { value -> if (::menu.isInitialized) menu.showSelectedCalendar(value) },
            openMaps = { value -> if (::menu.isInitialized) menu.showSelectedMaps(value) },
            openNotes = { value -> if (::menu.isInitialized) menu.showSelectedNotes(value) },
            search = { value -> openLinkInNewTab(UrlUtils.searchBase(store.searchEngine) + android.net.Uri.encode(value)) },
            message = ::toast,
            onWebSelection = { owner, started ->
                if (started) selectionSmooth.start(owner) else selectionSmooth.end(owner)
            }
        )
    }
    internal fun handleSheetSelectionTranslate(value: String, language: String?) {
        if (::menu.isInitialized) menu.showSelectedTranslation(value, language)
    }
    internal fun handleSheetSelectionSearch(value: String) {
        openLinkInNewTab(UrlUtils.searchBase(store.searchEngine) + android.net.Uri.encode(value))
    }
    internal fun handleSheetSelectionMessage(msg: String) = toast(msg)
    internal fun handleSheetSelectionCurrency(value: String) { if (::menu.isInitialized) menu.showSelectedCurrency(value) }
    internal fun handleSheetSelectionUnit(value: String) { if (::menu.isInitialized) menu.showSelectedUnit(value) }
    internal fun handleSheetSelectionCalculation(value: String) { if (::menu.isInitialized) menu.showSelectedCalculation(value) }
    internal fun handleSheetSelectionCalendar(value: String) { if (::menu.isInitialized) menu.showSelectedCalendar(value) }
    internal fun handleSheetSelectionMaps(value: String) { if (::menu.isInitialized) menu.showSelectedMaps(value) }
    internal fun handleSheetSelectionNotes(value: String) { if (::menu.isInitialized) menu.showSelectedNotes(value) }
    private var contextMenuController: ContextMenuController? = null
    private lateinit var glassDialog: GlassDialogController

    // Cầu nối cho MenuController: đọc giá trị mới nhất của Activity mỗi lần cần.
    private val menuHost = object : MenuHost {
        override val web: WebView get() = this@MainActivity.web
        override val currentUrl: String get() = this@MainActivity.currentUrl
        override val insetTop: Int get() = this@MainActivity.insetTop
        override val insetBottom: Int get() = this@MainActivity.insetBottom
        override val insetLeft: Int get() = this@MainActivity.insetLeft
        override val insetRight: Int get() = this@MainActivity.insetRight
        override val imeBottom: Int get() = this@MainActivity.imeBottom
        override val dockEdge: DockEdge get() = this@MainActivity.dockEdge
        override val sideMenuInsets: DockLayout.Insets get() = dockControlInsets()
        override val sideMenuCutouts: List<DockLayout.Box> get() = cutoutBounds
        override fun setSideRailMenuInputBlocked(blocked: Boolean) = toolbar.setSideRailMenuInputBlocked(blocked)
        override fun onLandscapeDockChanged(): Boolean {
            syncAutomaticGrip()
            if (!updateDockEdge()) return false
            applyInsets()
            return true
        }

        override val isPrivateMode: Boolean get() = tabManager.isPrivateMode
        override val activeWebViewPrivate: Boolean? get() = tabManager.getForWebView(web)?.isPrivate
        override val regularActiveWebView: WebView?
            get() = tabManager.getActive()?.takeUnless { it.isPrivate }?.webView

        override fun clearAllWebsiteData() {
            store.clearHistory()
            tabManager.getAll().mapNotNull { it.webView }.distinct().forEach { tabWeb ->
                runCatching { tabWeb.clearHistory() }
                runCatching { tabWeb.clearCache(true) }
            }
            ReaderSpeechResume.clear(this@MainActivity)
            // Normal data uses the default profile; private data is cleared through the
            // temporary profile even if its WebViews have already been evicted.
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            privateProfileManager.clearSessionData()
        }

        override fun toast(msg: String) = this@MainActivity.toast(msg)
        override fun load(input: String) = this@MainActivity.load(input)
        override fun openFind(source: android.graphics.RectF?) = findBarController.open(null,
            // Bung ra từ viên thuốc địa chỉ như khi chạm vào thanh tìm kiếm.
            source ?: if (toolbar.isCreated && urlPillFrame.isShown) LiquidMotionEngine.boundsOnScreen(urlPillFrame) else null)
        override fun isDesktopMode() = this@MainActivity.isDesktopMode()
        override fun toggleDesktopMode() = this@MainActivity.toggleDesktopMode()
        override fun setWebDarkMode(enabled: Boolean) = this@MainActivity.rebuildWebViewsForDarkMode()
        override fun openInNewTab(url: String) = this@MainActivity.openLinkInNewTab(url)
        override fun textZoomPercent(): Int = textZoom.percentFor(web, currentUrl.ifBlank { web.url })
        override fun stepTextZoom(delta: Int): Int = textZoom.step(web, currentUrl.ifBlank { web.url }, delta)
        override fun resetTextZoom(): Int = textZoom.reset(web, currentUrl.ifBlank { web.url })
    }

    private val menuDiagnostics = object : MenuDiagnostics {
        override fun rotationRecording(): Boolean = rotationDiagnostics.isRecording
        override fun rotationSummary(): String = rotationDiagnostics.snapshot().summary()
        override fun rotationHasReport(): Boolean = rotationDiagnostics.snapshot().events.isNotEmpty()
        override fun startRotationRecording(): Boolean {
            if (!::root.isInitialized || isLockUiActive() || !rotationDiagnostics.start(root)) return false
            recheckDockAfterLayout()
            return true
        }
        override fun stopRotationRecording() = rotationDiagnostics.stop()
        override fun copyRotationReport() {
            if (rotationDiagnostics.isRecording || isLockUiActive()) return
            val snapshot = rotationDiagnostics.snapshot()
            if (snapshot.events.isEmpty()) return
            // Bound synchronous work and Binder payload. Always retain the full report for export.
            val text = if (snapshot.events.size <= 400) snapshot.report() else null
            val full = text != null && text.length <= 100_000
            val clipboardText = if (full) requireNotNull(text) else snapshot.summary() +
                "\n\nBáo cáo đầy đủ quá dài để sao chép. Dùng Xuất TXT."
            val copied = runCatching {
                val clipboard = getSystemService(android.content.ClipboardManager::class.java)
                    ?: error("Clipboard unavailable")
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Summit Rotation", clipboardText))
            }.isSuccess
            toast(if (!copied) "Không thể sao chép" else if (full) "Đã sao chép báo cáo" else "Đã sao chép tóm tắt; dùng Xuất TXT để lấy toàn bộ")
        }
        override fun exportRotationReport() {
            if (rotationDiagnostics.isRecording || isLockUiActive()) return
            val snapshot = rotationDiagnostics.snapshot()
            if (snapshot.events.isEmpty()) return
            lifecycleScope.launch {
                val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { RotationReportExport.save(applicationContext, snapshot.report()) }
                }
                toast(result.fold({ "Đã lưu Downloads/$it" }, { "Không xuất được báo cáo; có thể thử sao chép" }))
            }
        }

        override fun gripLiveReading() = smartGrip.liveReading()
        override fun gripStatus(): SmartGripController.Status = smartGrip.status()
        override fun gripFixedDock(): GripSide = configuredGripDock()
        override fun setGripCondition(condition: GripCondition) = smartGrip.setCondition(condition)
        override fun startGripRecording(new: Boolean): Boolean =
            !isLockUiActive() && readerModeController?.isActive != true && gripWeb() != null && smartGrip.start(new).also { if (it) syncGripReadout() }
        override fun stopGripRecording() { smartGrip.stop(); syncGripReadout() }

        override fun exportGripReport() {
            if (exportingGripReport || smartGrip.isRecording || isLockUiActive() || smartGrip.status().samples == 0) return
            val snapshot = smartGrip.snapshot()
            exportingGripReport = true
            lifecycleScope.launch {
                try {
                    val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { RotationReportExport.save(applicationContext, snapshot.report(), "SmartGrip") }
                    }
                    toast(result.fold({ "Đã lưu Downloads/$it" }, { "Không xuất được báo cáo Smart Grip" }))
                } finally {
                    exportingGripReport = false
                }
            }
        }
    }

    private fun createMenuBrowserTools(density: Float, foreground: Int) = BrowserToolsController(
        activity = this,
        store = store,
        webView = { web },
        allWebViews = { tabManager.getAll().mapNotNull { it.webView } },
        currentUrl = { currentUrl },
        cookieManager = { privateProfileManager.cookieManagerFor(web, tabManager.getForWebView(web)?.isPrivate == true) },
        webStorage = { privateProfileManager.webStorageFor(web, tabManager.getForWebView(web)?.isPrivate == true) },
        isPrivateMode = { tabManager.isPrivateMode || tabManager.getForWebView(web)?.isPrivate != false },
        density = density,
        isNight = { store.webDarkMode },
        foreground = foreground,
        accent = accent,
        toast = ::toast
    )

    private val toaster: ToastController = ToastController(
        context = this,
        root = { root },
        blurTarget = {
            val menuTarget = if (::tabSwitcherController.isInitialized) tabSwitcherController.samplingTarget else null
            menuTarget?.takeIf { it.isAttachedToWindow } ?: blurTarget
        },
        foreground = { fg },
        density = { d },
        isNight = { GlassSystem.isDarkPage() },
        topInset = { insetTop },
        occupiedTop = { downloadPromptController?.occupiedHeight() ?: 0 },
        dockEdge = { dockEdge }
    )

    private fun menuTabsVisible() = ::tabSwitcherController.isInitialized && tabSwitcherController.isShowing

    private fun toast(msg: String) {
        // Only the single and batch tab-close actions may present their own undo banners.
        if (menuTabsVisible()) return
        toaster.show(msg)
    }

    /** Toast "Đã đóng tab · Hoàn tác", cùng vị trí (đầu màn hình) với các toast khác. */
    private fun showUndoClosedTab(entry: Entry) {
        toaster.show(
            msg = "Đã đóng tab",
            actionLabel = "Hoàn tác",
            onAction = {
                if (::tabSwitcherController.isInitialized && tabSwitcherController.isShowing) tabSwitcherController.close()
                reopenClosedTab(entry)
            }
        )
    }

    /** Mở lại một tab đã đóng (từ Hoàn tác hoặc danh sách giữ lâu nút +) và bỏ nó khỏi danh sách. */
    private fun reopenClosedTab(entry: Entry) {
        store.removeClosedTab(entry.url)
        tabOperations.openInForeground(entry.url, entry.title, entry.desktop)
    }

    // lazy vì Store chỉ có sau onCreate.
    private val readerSuggestion: ReaderSuggestionController by lazy {
        ReaderSuggestionController(
            context = this,
            store = store,
            root = { root },
            blurTarget = { blurTarget },
            foreground = { fg },
            accent = accent,
            density = { d },
            isNight = { GlassSystem.isDarkPage() },
            bottomInset = { maxOf(insetBottom, imeBottom) },
            bottomBarHeightDp = BOTTOM_BAR_HEIGHT_DP,
            dockEdge = { dockEdge },
            onOpen = { origin -> openReader(origin) }
        )
    }

    private val findBarController: FindBarController = FindBarController(
        activity = this,
        web = { web },
        root = { root },
        foreground = { fg },
        muted = { sub },
        accent = accent,
        hideOrbTemporarily = { orbController?.setTemporarilyHidden(true) },
        onVisibilityChanged = { updateBarVisibility() }
    )

    private val topFadeController: TopFadeController = TopFadeController(
        activity = this,
        root = { root },
        isEdgeMode = { store.edgeMode && adaptiveBottomReserve() == 0 },
        insetTop = { insetTop },
        pageBackground = {
            if (::web.isInitialized) pageBackgrounds[web]?.color ?: initialPageTone(web.url) ?: pageBg
            else pageBg
        },
        isNight = { GlassSystem.isDarkPageCanvas() },
        pageToneForTab = { tab ->
            tab?.webView?.let { pageBackgrounds[it]?.color }
                ?: initialPageTone(tab?.url?.ifBlank { store.homeUrl } ?: store.homeUrl)
        }
    ).also { fade ->
        fade.holdsChrome = { ::web.isInitialized && holdsMenuTabsChrome(web) }
        fade.statusBarLightOverride = {
            if (::tabSwitcherController.isInitialized) tabSwitcherController.frozenStatusBarLight else null
        }
        if (MenuTabsTrace.ENABLED) fade.onTraceUpdate = { chromeTrace?.snapshot("top_fade_update") }
    }

    private val pageEdge: PageEdgeController = PageEdgeController(
        context = this,
        host = object : PageEdgeHost {
            override val density: Float get() = d
            override val insetTop: Int get() = this@MainActivity.insetTop
            override val dockEdge: DockEdge get() = this@MainActivity.dockEdge
            override fun homeSideLayout(): Triple<Float, Float, Float>? {
                if (!dockEdge.isSide || d <= 0f || !toolbar.isCreated) return null
                fun pads(edge: DockEdge): Pair<Float, Float> {
                    val safe = sideDockInsets(edge)
                    return maxOf(28f, safe.left / d) to maxOf(28f, safe.right / d)
                }
                val left = pads(DockEdge.LEFT)
                val right = pads(DockEdge.RIGHT)
                val current = if (dockEdge == DockEdge.LEFT) left else right
                // Both destinations share the same content width, even with an asymmetric cutout.
                return Triple(current.first, current.second,
                    maxOf(left.first + left.second, right.first + right.second))
            }
            override val insetBottom: Int get() = this@MainActivity.insetBottom
            override val imeBottom: Int get() = addressIme.pageBottom
            override val barHidden: Boolean get() = this@MainActivity.barHidden
            override val barPresent: Boolean get() = this@MainActivity.barPresent
            override val isEdgeMode: Boolean get() = store.edgeMode
            override val isAdaptiveViewport: Boolean get() = adaptiveBottomReserve() > 0
            override val isDestroyed: Boolean get() = isActivityDestroyed
            override val isFullscreenVideoShowing: Boolean get() = this@MainActivity.isFullscreenVideoShowing()
            override val hasBar: Boolean get() = toolbar.isCreated
            override val web: WebView?
                get() = if (this@MainActivity::web.isInitialized) this@MainActivity.web else null
            override val pillFrame: View?
                get() = if (toolbar.isCreated) urlPillFrame else null
        },
        bottomBarHeightDp = BOTTOM_BAR_HEIGHT_DP
    )

    private val toolbarBlurSync by lazy { GlassSystem.BlurSync(blurTarget, urlPillBlur) }

    private val toolbarHost: ToolbarHost = object : ToolbarHost {
        override fun canNavigateBack(): Boolean = web.canGoBack()
        override val autoHideBar: Boolean get() = store.autoHideBar
        override val isNight: Boolean get() = this@MainActivity.isNight
        override val density: Float get() = d
        override val foreground: Int get() = fg
        override val imeBottom: Int get() = this@MainActivity.imeBottom
        override val isAddressImeSession: Boolean get() = addressIme.addressSession
        override fun onAddressFocusChanged(focused: Boolean) {
            val previous = addressIme.addressSession
            addressIme.focusChanged(focused)
            if (previous != addressIme.addressSession && this@MainActivity::blurTarget.isInitialized) {
                ViewCompat.requestApplyInsets(blurTarget)
            }
        }
        override val currentUrl: String get() = this@MainActivity.currentUrl
        override val blurTarget: BlurTarget get() = this@MainActivity.blurTarget
        override val rootView: View get() = root
        override val bottomFade: View get() = this@MainActivity.bottomFade
        override val canChangeRailOnScroll: Boolean
            get() = hasWindowFocus() && !isLockUiActive() && imeBottom == 0 &&
                addressIme.currentBottom == 0 && overlaysIdle() &&
                !toolbar.isSideAddressShowing && orbController?.isOpen != true &&
                contextMenuController?.isShowing != true && (!this@MainActivity::menu.isInitialized || !menu.hasClosingMenu)
        override val isMenuOpen: Boolean
            get() = this@MainActivity::menu.isInitialized && menu.isOpen
        override val isFindBarShown: Boolean get() = findBarController.ownsToolbar
        override fun goBack() = goBackAnimated()
        override fun toggleMenu() = menu.toggle()
        override fun togglePageMenu() = menu.toggle(MenuController.Kind.PAGE)
        override fun openTabSwitcher() = this@MainActivity.openTabSwitcher()
        override fun load(input: String) = this@MainActivity.load(input, fromAddress = true)
        override fun scheduleSuggest(query: String) = this@MainActivity.scheduleSuggest(query)
        override fun hideSuggestions() = this@MainActivity.hideSuggestions()
        override fun syncOrbMenuVisibility() = this@MainActivity.syncOrbMenuVisibility()
        override fun pushBottomReserve() = updateBottomReserve()
        override fun syncBlur(durationMs: Long) = toolbarBlurSync.hold(durationMs)
        override fun copyText(value: String) {
            val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Summit", value))
            this@MainActivity.toast("Đã sao chép")
        }
        override fun showAddressMenu(anchor: View, rawX: Float, actions: List<ContextMenuController.Action>) {
            // Only the floating edit menu samples the composite web + suggestions layer.
            contextMenuController?.showAboveView(anchor, rawX, actions, addressMenuBackdrop)
        }
        override fun dismissAddressMenu() { contextMenuController?.dismiss() }
    }

    private val tabGlassFade = TabGlassFade()
    private val toolbar: ToolbarController = ToolbarController(
        activity = this,
        host = toolbarHost,
        bottomBarHeightDp = BOTTOM_BAR_HEIGHT_DP,
        accent = accent,
        tabGlassFade = tabGlassFade
    )

    private fun setBarHidden(hide: Boolean) {
        // WebView gốc vẫn tồn tại bên dưới Reader; không để cuộn nền làm đổi trạng thái browser chrome.
        if (readerModeController?.isActive == true) return
        toolbar.setBarHidden(hide)
    }
    private fun updateBarVisibility() = toolbar.updateBarVisibility()

    // A cold load can report toolbar state after the preview times out. Keep only
    // the run ID and timing until the first reveal or the next activation.
    private var pendingLoadTrace: MenuTabsTrace? = null
    private var chromeTrace: MenuTabsChromeTrace? = null

    private fun closeChromeTrace() {
        chromeTrace?.close()
        chromeTrace = null
    }
    private val menuTabsTrace: MenuTabsTrace?
        get() = if (MenuTabsTrace.ENABLED && ::tabSwitcherController.isInitialized &&
            browserTabs?.tabs?.isPrivateMode == false) {
            tabSwitcherController.activatingTrace ?: pendingLoadTrace
        } else null

    private fun updateNav() {
        toolbar.updateNav()
        menuTabsTrace?.mark("toolbar_nav_applied hidden=${toolbar.barHidden}")
    }

    private fun showDomain() {
        toolbar.showDomain()
        menuTabsTrace?.mark("toolbar_address_applied")
    }
    private fun leaveEdit() = toolbar.leaveEdit()
    private fun setUrlText(text: String) = toolbar.setUrlText(text)

    // ---------------- onCreate ----------------

    @SuppressLint("SetJavaScriptEnabled")
    override fun onResume() {
        if (DeveloperTools.ENABLED && ::blurTarget.isInitialized) DeveloperTools.resetBlur(blurTarget)
        super.onResume()
        updateThumbnailReuseForeground(true)
        organizerTouchDown = false
        organizerLastInteractionAt = SystemClock.uptimeMillis()
        gripResumed = true
        syncAutomaticGrip()
        if (::menu.isInitialized) menu.resumeOrganizer()
        try { NotifyBackground.schedule(this) }
        catch (e: Exception) { android.util.Log.e("SummitNotifyBackground", "resume scheduling failed", e) }
        catch (e: LinkageError) { android.util.Log.e("SummitNotifyBackground", "resume scheduling failed", e) }
        if (::pipController.isInitialized) pipController.trace("onResume")
        requestHighRefreshRate()
        if (isLockUiActive()) return
        if (firstFrameCommitted) DownloadLiveUpdate.reconcile(this)
        if (::web.isInitialized) {
            val currentWeb = web
            currentWeb.post { client.captureEchoHistory(currentWeb) }
        }
        if (readerModeController?.isActive == true) {
            WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.statusBars())
        } else {
            fullscreenVideoController?.reapplyImmersiveIfShowing()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        updateThumbnailReuseForeground(hasFocus)
        organizerTouchDown = false
        organizerLastInteractionAt = SystemClock.uptimeMillis()
        if (!hasFocus) {
            toolbar.cancelReachMove()
            readerModeController?.cancelGripMove()
            markGripUiOwned()
            readerModeController?.closeSelection()
            screenTranslate?.stop()
            if (::menu.isInitialized) menu.dismissTranslationBanner()
        }
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isLockUiActive()) {
            syncAutomaticGrip()
            if (readerModeController?.isActive == true) {
                WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.statusBars())
            } else {
                fullscreenVideoController?.reapplyImmersiveIfShowing()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        invalidateThumbnailReuseDisplay()
        webNavigationFade?.cancel()
        if (DeveloperTools.ENABLED && ::blurTarget.isInitialized) DeveloperTools.resetBlur(blurTarget)
        rotationDiagnostics.mark("CONFIG_ENTER", "newConfig=${newConfig.orientation} swDp=${newConfig.screenWidthDp} shDp=${newConfig.screenHeightDp}")
        super.onConfigurationChanged(newConfig)
        updateSecureRecentsAppearance(BrowserLockPolicy.enabled(this))
        if (!::root.isInitialized) return
        dismissRotatedSurfaces()
        updateDockEdge()
        updateEditorImeOptions()
        recheckDockAfterLayout()
        applyInsets()
        rotationDiagnostics.mark("CONFIG_EXIT", "newConfig=${newConfig.orientation}")
        rotationDiagnostics.requestFrameSample("config")
        if (!isLockUiActive()) {
            if (readerModeController?.isActive == true) {
                WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.statusBars())
            } else {
                fullscreenVideoController?.reapplyImmersiveIfShowing()
            }
        }
    }

    private fun dismissRotatedSurfaces(): Boolean {
        val orientation = resources.configuration.orientation
        val rotation = root.display?.rotation
        val changed = orientation != layoutOrientation ||
            (rotation != null && layoutRotation != null && rotation != layoutRotation)
        layoutOrientation = orientation
        if (rotation != null) layoutRotation = rotation
        if (!changed) return false
        if (smartGripDelegate.isInitialized()) smartGrip.contextChanged(rotation = true)
        rotationDiagnostics.mark("DISMISS_ENTER")

        browserChoiceMenu?.dismiss()
        readerModeController?.dismissMenusForRotation()
        menu.dismissTranslationBanner()
        menu.close(immediate = true)
        contextMenuController?.dismiss(animate = false)
        contextMenuController?.closeVisual()
        selectionPill.close()
        suggestionController.hide(immediate = true)
        tabSwitcherController.dismissForRotation()
        dismissBrowserWindowsForRotation()
        pageTransition.cancelNow()
        tabSwipe.cancelNow()
        val wasSideEditing = toolbar.hasSideAddressHandoff
        if (dockEdge.isSide) toolbar.resetSideAddressForLayout()
        readerSuggestion.dismiss(animate = false)
        orbController?.dismissForRotation()
        pillBackdropSampler?.reset()
        val revealDock = !isLockUiActive() && readerModeController?.isActive != true &&
            !isFullscreenVideoShowing() && !isInPictureInPictureMode
        if (dockEdge.isSide) {
            toolbar.resetSideRailForLayout(reveal = revealDock && !wasSideEditing)
        } else if (revealDock) {
            setBarHidden(false)
        }
        rotationDiagnostics.mark("DISMISS_EXIT")
        return true
    }

    private fun updateDockEdge(): Boolean {
        val edge = DockLayout.edge(resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
            store.effectiveLandscapeDock)
        if (edge == dockEdge) return false
        browserChoiceMenu?.dismiss()
        menu.close(immediate = true)
        orbController?.dismissForRotation()
        dockEdge = edge
        if (smartGripDelegate.isInitialized()) smartGrip.contextChanged(rotation = false)
        rotationDiagnostics.mark("DOCK_EDGE", "edge=$edge")
        if (edge.isSide) recheckDockAfterLayout()
        toolbar.setDockEdge(edge)
        syncAutomaticGrip()
        orbController?.setDockSlot(if (edge.isSide) toolbar.orbSlot else null)
        orbController?.alignWith(if (edge.isSide) toolbar.orbSlot else backBtn)
        pillBackdropSampler?.reset()
        ViewCompat.requestApplyInsets(blurTarget)
        return true
    }

    private fun updatePageBackdrop() {
        val fallback = if (store.webDarkMode) 0xFF141416.toInt() else pageBg
        val color = if (dockEdge.isSide) pageBackgrounds[web]?.color ?: initialPageTone(web.url) ?: pageBg
            else fallback
        if ((root.background as? ColorDrawable)?.color != color) root.setBackgroundColor(color)
    }

    private fun updateEditorImeOptions() {
        val inlineFlags = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        for (editor in listOf(urlBar, findBarController.input)) {
            val existing = editor.imeOptions
            val updated = if (landscape) existing or inlineFlags else existing and inlineFlags.inv()
            if (updated != existing) {
                editor.imeOptions = updated
                if (editor.hasFocus()) getSystemService(InputMethodManager::class.java)?.restartInput(editor)
            }
        }
    }

    /** Xin chế độ màn hình có tần số quét cao nhất (cùng độ phân giải) để animation chạy 120Hz thay vì 60Hz. */
    private fun requestHighRefreshRate() {
        runCatching {
            // Đặt lại window.attributes mỗi lần resume làm cửa sổ layout lại; đang PiP hoặc đang xem video
            // toàn màn hình thì dễ làm surface video bị tạo lại giữa chừng (màn hình đen khi quay lại từ PiP).
            if (isInPictureInPictureMode) return
            val disp = display ?: return
            val cur = disp.mode
            val best = disp.supportedModes
                .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
            val attrs = window.attributes
            if (attrs.preferredDisplayModeId == best.modeId && attrs.preferredRefreshRate == best.refreshRate) {
                window.decorView.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                return
            }
            attrs.preferredDisplayModeId = best.modeId
            attrs.preferredRefreshRate = best.refreshRate
            window.attributes = attrs
            window.decorView.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        skipIdleHomeForIntent(intent)
        // Match the app's own theme for notification launches without changing the
        // global starting-window theme or constructing Store before the lock gate.
        if ((isNotifyReleaseOpen(intent) || (DeveloperTools.ENABLED && intent.action == NotifyMeLiveUpdateProbe.ACTION_OPEN)) &&
            !BrowserLockPolicy.enabled(this)) {
            val dark = getSharedPreferences("edge", MODE_PRIVATE).getBoolean("web_dark_mode", false)
            window.setBackgroundDrawable(ColorDrawable(if (dark) 0xFF141416.toInt() else Color.WHITE))
        }
        NotifyMeLiveUpdateProbe.handleOpen(this, intent)
        // Offer onboarding only on a fresh launch before Store initialization, respecting the app lock.
        if (intent.action == Intent.ACTION_MAIN && !BrowserLockPolicy.enabled(this) && WelcomeActivity.shouldOffer(this)) {
            startActivity(Intent(this, WelcomeActivity::class.java))
            finish()
            return
        }
        startProtectedBrowser {
            browserStartupTrace("Summit browser bootstrap") {
                initializeBrowser(if (BrowserLockPolicy.enabled(this)) null else savedInstanceState)
            }
        }
    }

    private fun initializeBrowser(savedInstanceState: Bundle?) {
        lifecycleScope.launch { AdaptiveSecurity.migrateExisting(applicationContext) }
        enableEdgeToEdge()
        pipController = PictureInPictureController(this, ::toast)
        WebMediaHub.bindRunner(mediaScriptRunner)

        store = browserStartupTrace("Summit open Store") { Store.get(this) }
        GlassSystem.setAppDarkTheme(store.webDarkMode)
        // Nền khởi động theo "Chế độ tối" của app, tránh nháy trắng trước khi trang chủ vẽ xong.
        window.setBackgroundDrawable(ColorDrawable(if (store.webDarkMode) 0xFF141416.toInt() else Color.WHITE))
        firstRunPermissions = FirstRunPermissions(this, store)
        privateProfileManager = PrivateProfileManager()
        // Dọn các profile riêng tư bị bỏ lại nếu Android kill process trước khi onDestroy chạy.
        privateProfileManager.purgeOrphanedSessions()
        webPermissions = WebPermissionController(
            activity = this,
            store = store,
            dialog = { glassDialog },
            isActivityDestroyed = { isActivityDestroyed || isLockUiActive() },
            isPopupShowing = { popup.isShowing }
        )
        browserStartupTrace("Summit filter initialization") {
            AdBlocker.init(this)
            if (!PrivacyTrial.AVAILABLE && store.linkProtectionEnabled) TrackerBlocker.preload(this)
        }
        val session = BrowserTabSession(handler, store) { LiveEventHub.removeForTab(it) }
        browserTabs = session
        browserStartupTrace("Summit restore tab session") {
            session.restore {
                // Invalidate the recording before any mode-change cleanup or late callbacks.
                if (MenuTabsTrace.ENABLED && tabManager.isPrivateMode) {
                    closeChromeTrace()
                    MenuTabsTrace.stop()
                }
                tabPersistence.scheduleSave()
                updateTabDescription()
            }
        }
        tabWebViewLifecycle = TabWebViewLifecycleController(
            createWebView = { tab ->
                SummitWebView(webViewContext(store.webDarkMode)).also { view ->
                    view.selectionPill = selectionPill
                    if (!tab.isPrivate) {
                        view.onReloadRequested = {
                            holdPageForNavigation(view, view.url, WebNavigationFade.Kind.RELOAD)
                        }
                        view.gripTouchObserver = { owner, event ->
                            if (smartGripDelegate.isInitialized()) smartGrip.observe(owner, event)
                        }
                        view.gripScrollObserver = { owner ->
                            if (::web.isInitialized && owner === web) organizerLastInteractionAt = SystemClock.uptimeMillis()
                            if (smartGripDelegate.isInitialized()) smartGrip.observeScroll(owner)
                        }
                        view.onGripSelection = ::markGripUiOwned
                        view.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                            if (smartGripDelegate.isInitialized() &&
                                (l != oldL || t != oldT || r != oldR || b != oldB)) smartGrip.layoutChanged(view)
                        }
                    }
                    if (store.webDarkMode && HomePage.isHome(tab.url.ifBlank { store.homeUrl })) {
                        view.setBackgroundColor(0xFF141416.toInt())
                    }
                    view.onTopOverscroll = {
                        if (::web.isInitialized && view === web) pullRefresh?.onWebTopOverscroll()
                    }
                }
            },
            prepareWebView = privateProfileManager::applyProfile,
            configureWebView = tabConfigurator::configure,
            beforeDestroy = { view ->
                webNavigationFade?.cancel(view)
                adaptiveViewport.forget(view)
                AdBlocker.forget(view)
                YouTubeAdBlocker.forget(view)
                contextMenuController?.invalidateBridgeGesture(view)
                if (::pageTransition.isInitialized) pageTransition.forget(view)
            }
        )
        tabOperations = TabOperationsController(
            tabManager = tabManager,
            captureActiveTab = { captureActiveTab(withThumbnail = !ThumbnailReuseTrial.ENABLED) },
            activateTab = ::activateTab,
            destroyWebView = tabWebViewLifecycle::destroy,
            currentWebView = { if (::web.isInitialized) web else null },
            showMessage = ::toast,
            onPrivateSessionEnded = {
                // Popup đăng nhập cũng phải rời profile trước khi xóa profile riêng tư.
                popup.close(immediate = true)
                downloadPromptController?.dismissAll()
                privateProfileManager.endSession()
            },
            rememberClosedTab = { title, url, desktop -> store.addClosedTab(title, url, desktop) },
            showUndoClosed = ::showUndoClosedTab
        )
        d = resources.displayMetrics.density
        // Giao diện ứng dụng giữ nền tảng sáng; các native overlay tự thích nghi theo màu nền thực của trang web.
        isNight = false
        fg = Color.rgb(18, 18, 20)
        sub = Color.rgb(82, 82, 88)
        pageBg = Color.WHITE

        browserStartupTrace("Summit root and controllers") {
            createFades()
            toolbar.createToolbar()
            createSuggestBox()
            findBarController.createBar()
            createRootAndGlass()
            createControllers()
            installWindowHandlers()
            syncAutomaticGrip()
        }
        browserStartupTrace("Summit initial navigation") { loadStartPage(savedInstanceState) }
        requestHighRefreshRate()
        // R4.3 trial: defer site-permissions vault preload until after tab restore and the first
        // UI frame have committed so it does not contend with ProtectedRecords KeyMint unwrap.
        val preloadSitePermissions = Runnable {
            if (!isActivityDestroyed) {
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    browserStartupTrace("Summit preload site permissions") { store.sitePermissions.entries() }
                }
            }
        }
        val afterFirstFrame = Runnable {
            if (!isActivityDestroyed) {
                firstFrameCommitted = true
                if (!isLockUiActive()) DownloadLiveUpdate.reconcile(this)
                requestActiveTabThumbnail()
            }
            preloadSitePermissions.run()
        }
        androidx.core.view.OneShotPreDrawListener.add(root) {
            val observer = root.viewTreeObserver
            if (root.isHardwareAccelerated && observer.isAlive) {
                observer.registerFrameCommitCallback(afterFirstFrame)
            } else {
                root.post(afterFirstFrame)
            }
        }
    }

    /** Dải mờ dần dưới thanh trạng thái và trên thanh địa chỉ. */
    private fun createFades() {
        // Lớp mờ dần dưới thanh trạng thái (khi trang không có thanh menu cố định)
        // Status-bar fade follows the active webpage tone, not Android's system theme.
        topFadeController.create()

        val botStart = Color.argb(if (isNight) 90 else 40, 0, 0, 0)
        val botEnd = Color.argb(0, 0, 0, 0)
        bottomFade = View(this)
        legacyBottomFade = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(botStart, botEnd))
        bottomFade.background = legacyBottomFade

    }




    /** Danh sách gợi ý tìm kiếm (hiện phía trên thanh địa chỉ). */
    private fun createSuggestBox() {
        suggestBox = LinearLayout(this)
        suggestBox.orientation = LinearLayout.VERTICAL
        // Real Liquid Glass is rendered by a BlurView behind the suggestion rows.
        // Keep the content container transparent so it does not cover the blur.
        suggestBox.background = ColorDrawable(Color.TRANSPARENT)
        suggestBox.setPadding(0, dp(6), 0, dp(6))
    }

    /** Gốc giao diện: WebView của tab đầu, BlurTarget và các lớp kính nằm trên nó. */
    private fun createRootAndGlass() {
        // --- WebView của tab đầu tiên; các tab mới có WebView riêng ---
        val initialTab = tabManager.getActive() ?: tabManager.addNew()
        web = tabWebViewLifecycle.obtain(initialTab)

        root = FrameLayout(this)
        // Nền dự phòng khi nhập trong website; tìm kiếm từ thanh địa chỉ giữ nguyên viewport.
        root.setBackgroundColor(if (store.webDarkMode) 0xFF141416.toInt() else pageBg)
        root.isFocusable = true
        root.isFocusableInTouchMode = true

        // Inner target: web only. Outer target: the lower chrome and Suggestions,
        // but NEVER the address context menu which samples this outer target.
        addressMenuBackdrop = BlurTarget(this)
        root.addView(addressMenuBackdrop, FrameLayout.LayoutParams(-1, -1))
        blurTarget = DeveloperTools.browserTarget(this)
        ambientBottom = AmbientBottomView(this).apply { visibility = View.GONE; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        blurTarget.addView(ambientBottom, FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM))
        blurTarget.addView(web, FrameLayout.LayoutParams(-1, -1))
        // Trang adaptive nằm gọn giữa status bar và viên thuốc nên không chồng lên thanh hệ thống:
        // báo cho WebView inset trên/dưới bằng 0, nếu không trang tự thêm đệm safe-area (dock dày hơn).
        ViewCompat.setOnApplyWindowInsetsListener(blurTarget) { _, insets ->
            val adaptive = adaptiveBottomReserve() > 0
            if (dockEdge.isSide) {
                val side = pageEdge.sideWindowInsets(insets, sideDockInsets(), addressIme.addressSession)
                selectionSmooth.apply(web, side, insetBottom, adaptive,
                    addressIme.addressSession, selectionSmoothProviderMajor)
            } else if (!adaptive && !addressIme.addressSession) {
                selectionSmooth.apply(web, insets, insetBottom,
                    adaptive, addressIme.addressSession, selectionSmoothProviderMajor)
            } else {
                val builder = WindowInsetsCompat.Builder(insets)
                if (adaptive) {
                    val types = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                    val cur = insets.getInsets(types)
                    builder.setInsets(types, androidx.core.graphics.Insets.of(cur.left, 0, cur.right, 0))
                }
                // Address search is browser chrome, not a webpage editor. Do not pass its IME
                // inset to Chromium (which can also shrink its own visual viewport).
                if (addressIme.addressSession) {
                    builder.setInsets(WindowInsetsCompat.Type.ime(), androidx.core.graphics.Insets.NONE)
                    builder.setVisible(WindowInsetsCompat.Type.ime(), false)
                }
                builder.build()
            }
        }
        addressMenuBackdrop.addView(blurTarget, FrameLayout.LayoutParams(-1, -1))
        webNavigationFade = WebNavigationFade(addressMenuBackdrop, blurTarget, handler) { pageBg }
        val loadingSurface = TabLoadingSurface(this)
        addressMenuBackdrop.addView(loadingSurface, FrameLayout.LayoutParams(-1, -1))
        tabPresentation = TabPagePresentation(
            handler = handler,
            isCurrent = { target ->
                !isActivityDestroyed && web === target && tabManager.getActive()?.webView === target
            },
            overlayIsOpen = { ::tabSwitcherController.isInitialized && tabSwitcherController.isShowing },
            showSurface = { surface, retry -> loadingSurface.show(surface, store.webDarkMode, retry) },
            onPagePresented = ::onTabPagePresented,
            onExposedFrame = { target ->
                pillBackdropSampler?.reset()
                orbController?.onTabFrameExposed(target)
                if (tabGlassWaiting && ambientBottom.isShown) {
                    val dark = pageBackgrounds[target]?.color?.let { GlassSystem.isDarkPage(it) } ?: store.webDarkMode
                    finishTabGlassSample(dark)
                }
                target.postInvalidateOnAnimation()
            }
        )
        // Lớp chuyển trang nằm trong blurTarget, ngay trên/dưới WebView, để kính mờ lấy đúng nền khi trang đang trượt.
        pageTransition = PageTransitionController(blurTarget) { pageBg }
        // Trang chủ ở chế độ tối: nền dự phòng (khi chưa có ảnh chụp) là màu tối, không phải trắng.
        pageTransition.baseColorForUrl = { url ->
            if (store.webDarkMode && HomePage.isHome(url)) 0xFF141416.toInt() else null
        }
        // Vuốt ngang viên thuốc để đổi tab (tab cuối vuốt tiếp thì mở tab mới), như Safari.
        tabSwipe = TabSwipeController(
            host = blurTarget,
            pill = urlPillFrame,
            pillContent = urlBar,
            density = d,
            tabManager = tabManager,
            webProvider = { if (::web.isInitialized) web else null },
            pageBg = { pageBg },
            canStart = { !selectionPill.hasActiveSession && tabSwipeAvailable() },
            strip = topFadeController.swipeStrip,
            onSwitch = { tab ->
                // Thumbnail đã chụp lúc bắt đầu vuốt (trang nằm yên, đang hiện đủ). Lúc này WebView vừa bị
                // trượt ra ngoài màn hình nên Chromium chỉ còn vẽ sẵn một phần: chụp bây giờ sẽ ra ảnh trắng nửa màn.
                captureActiveTab(withThumbnail = false)
                if (tab == null) createBrowserTab() else activateTab(tab)
            }
        )

        // Chỉ báo kéo-để-tải-lại bằng kính mờ; thêm ngay trên trang, dưới mọi lớp giao diện khác.
        pullRefresh = PullToRefreshController(
            context = this,
            host = addressMenuBackdrop,
            blurTarget = blurTarget,
            density = d,
            isNight = isNight,
            iconColor = fg,
            webProvider = { if (::web.isInitialized) web else null },
            canStart = {
                !selectionPill.hasActiveSession && !isFullscreenVideoShowing() && !isInPictureInPictureMode &&
                    !urlBar.hasFocus() && !toolbar.isSideAddressShowing &&
                    !(::tabSwitcherController.isInitialized && tabSwitcherController.isShowing) &&
                    !(::menu.isInitialized && menu.isOpen)
            },
            onRefresh = { web.reload() },
            onGestureClaimed = ::markGripUiOwned
        )

        // Nền kính của hai nút tròn lấy blur từ cùng BlurTarget như thanh địa chỉ/Orb.
        toolbar.addGlassLayer(menuBtn, GlassSystem.Preset.ORB_BUTTON, seabedGlass = true)
        toolbar.addGlassLayer(backBtn, GlassSystem.Preset.TOOLBAR_BUTTON)
        toolbar.addSearchGlassLayers()

        urlPillBlur = GlassSystem.createBlurView(
            this, blurTarget, GlassSystem.Preset.ADDRESS_BAR, d, isNight, seabedGlass = true
        )
        urlPillFrame.addView(urlPillBlur, 0, FrameLayout.LayoutParams(-1, -1))
        addressMenuBackdrop.addView(topFadeController.view, FrameLayout.LayoutParams(-1, 0, Gravity.TOP))
        addressMenuBackdrop.addView(bottomFade, FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM))
        suggestionSurface = FrameLayout(this).apply {
            visibility = View.GONE
            addView(GlassSystem.createBlurView(this@MainActivity, blurTarget, GlassSystem.Preset.SUGGESTIONS, d, isNight),
                FrameLayout.LayoutParams(-1,-1))
            val scroll = ScrollView(this@MainActivity).apply {
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(suggestBox, FrameLayout.LayoutParams(-1, -2))
            }
            addView(scroll, FrameLayout.LayoutParams(-1, -2))
        }
        addressMenuBackdrop.addView(suggestionSurface, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        GlassSystem.bindGlassForegroundHost(suggestBox)
        // ElasticPull can move the pill beyond the bar's layout bounds. Give only
        // the toolbar room to draw, keeping root clipping for other overlays.
        val toolbarHost = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            addView(bar, FrameLayout.LayoutParams(-1, dp(BOTTOM_BAR_HEIGHT_DP), Gravity.BOTTOM))
        }
        root.addView(toolbarHost, FrameLayout.LayoutParams(-1, -1))
        toolbar.attachBottomFusion(toolbarHost) { orbController?.orbButton }
        toolbar.attachSideDock(root)
        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            isClickable = true
        }
        root.addView(fullscreenContainer, FrameLayout.LayoutParams(-1, -1))
        root.addView(
            findBarController.createContainer(blurTarget, d, isNight),
            FrameLayout.LayoutParams(-1, dp(46), Gravity.BOTTOM)
        )
        root.addView(
            findBarController.createCluster(blurTarget, d, isNight),
            FrameLayout.LayoutParams(dp(FIND_CLUSTER_DP), dp(46), Gravity.BOTTOM or Gravity.LEFT)
        )
        setContentView(root)
        pillBackdropSampler = PillBackdropSampler(
            window = window,
            toolbar = bar,
            pill = urlPillFrame,
            activePage = {
                web.takeIf {
                    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                        (!dockEdge.isSide || toolbar.isSideAddressShowing) &&
                        !isLockUiActive() && !isFullscreenVideoShowing() && !isInPictureInPictureMode &&
                        readerModeController?.isActive != true && !findBarController.isShown &&
                        contextMenuController?.isShowing != true && orbController?.isLiveCardShowing != true &&
                        !(::glassDialog.isInitialized && glassDialog.isShowing) &&
                        !(::tabSwitcherController.isInitialized && tabSwitcherController.isShowing) &&
                        tabPresentation.canSample(it) && !pageTransition.isRunning && !tabSwipe.isRunning && it.parent === blurTarget
                }?.takeUnless { ambientBottom.visibility == View.VISIBLE }
            },
            pillIsAbsorbed = { ::menu.isInitialized && menu.isOpen && !menu.isPageMenu },
            menuCard = { if (::menu.isInitialized) menu.openCard else null },
            onBackdropTrace = if (MenuTabsTrace.ENABLED) { state -> chromeTrace?.sample(state) } else null,
            needsInitialTone = { tabGlassWaiting },
            onToneChanged = { dark ->
                if (tabGlassWaiting) finishTabGlassSample(dark) else GlassSystem.setPillBackdropTone(dark)
                if (MenuTabsTrace.ENABLED) chromeTrace?.snapshot("pill_sample")
            }
        )
        // Xin gộp quyền ở lần mở đầu tiên, đợi UI vẽ xong rồi mới hiện hộp thoại hệ thống.
        root.post {
            if (!isLockUiActive()) firstRunPermissions.requestIfFirstRun()
            if (ProtectedRecords.failed) toast("Không đọc được dữ liệu bảo mật. Summit tạm dừng lưu; không xóa dữ liệu ứng dụng.")
        }
    }

    /** Các controller dùng chung BlurTarget (tải xuống, menu, hộp thoại, tab, Orb). */
    // Tỉ lệ khung hình video đang phát (rộng/cao), 0 = chưa biết
    private var lastVideoAspect = 0f

    private fun createControllers() {
        browserChoiceMenu = AnchoredChoiceMenu(root, blurTarget, d)
        fullscreenVideoController = BrowserFullscreenController(
            activity = this,
            container = fullscreenContainer,
            pipController = pipController,
            onBottomReserveChanged = ::updateBottomReserve,
            onOrbTemporarilyHidden = { hidden ->
                if (dockEdge.isSide) syncOrbMenuVisibility() else orbController?.setTemporarilyHidden(hidden)
            },
            onOrbVisibilitySync = ::syncOrbMenuVisibility,
            isHostDestroyed = { isActivityDestroyed },
            isLandscapeVideo = { lastVideoAspect == 0f || lastVideoAspect > 1f }
        )
        suggestionController = SuggestionController(
            activity = this,
            scope = lifecycleScope,
            input = urlBar,
            container = suggestBox,
            surface = suggestionSurface,
            searchPill = urlPillFrame,
            searchEngine = { store.searchEngine },
            repository = SuggestionRepository(),
            mutedColor = sub,
            onOpenSuggestion = { value -> load(value, fromAddress = true); leaveEdit() }
        )
        downloadPromptController = DownloadPromptController(
            activity = this,
            root = root,
            blurTarget = blurTarget,
            density = d,
            isNight = { GlassSystem.isDarkPage() },
            foregroundColor = fg,
            accentColor = accent,
            topInset = { insetTop },
            dockEdge = { dockEdge }
        )
        readerModeController = ReaderModeController(
            activity = this,
            root = root,
            density = d,
            topInset = { insetTop },
            bottomInset = { insetBottom },
            leftInset = { insetLeft },
            rightInset = { insetRight },
            dockEdge = { dockEdge },
            toast = { msg -> toast(msg) },
            askText = { title, message, current, onResult ->
                // glassDialog được tạo sau Reader, chỉ dùng khi người dùng bấm nên đã sẵn sàng.
                glassDialog.show(title, message, "Lưu", "Hủy", current) { ok, input ->
                    onResult(if (ok) input else null)
                }
            },
            autoHide = { store.autoHideBar },
            onVisibilityChanged = ::onReaderVisibilityChanged,
            speechAllowed = { !isActiveTabPrivate() && !BrowserLockPolicy.enabled(this) && !isLockUiActive() &&
                (window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) == 0 },
            selectionAllowed = { !isActivityDestroyed && !isLockUiActive() && !isFullscreenVideoShowing() },
            translateSelection = { value, language -> if (::menu.isInitialized) menu.showSelectedTranslation(value, language) },
            currencySelection = { value -> if (::menu.isInitialized) menu.showSelectedCurrency(value) },
            unitSelection = { value -> if (::menu.isInitialized) menu.showSelectedUnit(value) },
            calculationSelection = { value -> if (::menu.isInitialized) menu.showSelectedCalculation(value) },
            calendarSelection = { value -> if (::menu.isInitialized) menu.showSelectedCalendar(value) },
            mapsSelection = { value -> if (::menu.isInitialized) menu.showSelectedMaps(value) },
            notesSelection = { value -> if (::menu.isInitialized) menu.showSelectedNotes(value) },
            searchSelection = { value ->
                readerModeController?.exit(immediate = true)
                openLinkInNewTab(UrlUtils.searchBase(store.searchEngine) + android.net.Uri.encode(value))
            },
            onExited = ::onReaderExited,
            initialGripSide = ::configuredGripDock,
            onGripTouch = { view, event -> if (smartGripDelegate.isInitialized()) smartGrip.observe(view, event) },
            onGripScroll = { view -> if (smartGripDelegate.isInitialized()) smartGrip.observeScroll(view) },
            onGripLayout = { view -> if (smartGripDelegate.isInitialized()) smartGrip.layoutChanged(view) }
        )
        val menuDensity = d
        val menuForeground = fg
        menu = MenuController(
            activity = this,
            root = root,
            blurTarget = blurTarget,
            store = store,
            host = menuHost,
            diagnostics = menuDiagnostics,
            menuTabsPanel = menuTabsPanel,
            createBrowserTools = { createMenuBrowserTools(menuDensity, menuForeground) },
            createOrganizer = { SmartOrganizerController(this, tabManager, accent, ::toast,
                ::canAutoShowOrganizer, tabManager::syncGroupToActive) },
            onOrganizerApplied = tabManager::syncGroupToActive,
            d = menuDensity,
            isNight = { GlassSystem.isDarkPage() },
            fg = fg,
            accent = accent,
            onVisibilityChanged = { syncOrbMenuVisibility() },
            onOpenReader = ::requestReaderMode,
            onOpenListeningSpace = ::showListeningSpace,
            onScreenTranslate = ::requestScreenTranslate,
            onPageTranslate = ::requestPageTranslate,
            isPageTranslated = { pageTranslate?.isActive == true },
            onAbsorbWithFusion = ::absorbMenuWithFusion,
            onReleaseAbsorbedWithFusion = ::releaseMenuAbsorbedWithFusion,
            onCancelFusion = { toolbar.cancelBottomFusion() },
            dialogs = { glassDialog }
        )
        val pageActions = PageActions(
            activity = this,
            web = { web },
            tabManager = { tabManager },
            privateProfileManager = { privateProfileManager },
            downloads = downloads,
            toast = ::toast
        )
        contextMenuController = ContextMenuController(
            activity = this,
            root = root,
            blurTarget = blurTarget,
            density = d,
            isNight = { GlassSystem.isDarkPage() },
            foreground = fg,
            onOpenLink = ::openLinkInNewTab,
            onCopy = pageActions::copy,
            onShare = pageActions::share,
            onDownloadImage = pageActions::downloadImage,
            onOpenLinkInBackground = ::openLinkInBackgroundTab,
            onFind = { findBarController.open(origin = null) },
            isCurrentWebView = { candidate -> ::web.isInitialized && candidate === web &&
                !isActivityDestroyed && !isLockUiActive() },
            isPrivateWebView = { candidate -> tabManager.getForWebView(candidate)?.isPrivate != false },
            dialogs = { glassDialog },
            selectionActive = { selectionPill.hasActiveSession },
            onPageLongPress = { view ->
                if (smartGripDelegate.isInitialized()) smartGrip.markLongPress(view)
            }
        )
        if (::web.isInitialized) contextMenuController?.attach(web)
        glassDialog = GlassDialogController(
            activity = this,
            root = root,
            blurTarget = blurTarget,
            overlayTarget = { if (::tabSwitcherController.isInitialized) tabSwitcherController.samplingTarget else null },
            d = d,
            isNight = { GlassSystem.isDarkPage() },
            fg = fg,
            accent = accent
        )
        tabSwitcherController = TabSwitcherController(
            activity = this,
            tabManager = tabManager,
            store = store,
            hostRoot = root,
            isNight = { store.webDarkMode },
            accentColor = accent,
            captureActiveTab = { captureActiveTabForGrid() },
            onActivateTab = ::activateTab,
            onCloseTab = ::closeBrowserTab,
            onCreateTab = ::createBrowserTab,
            shortUrl = UrlUtils::shortUrl,
            onOverlayOpened = {
                toaster.clear()
                orbController?.setTemporarilyHidden(true)
            },
            onOverlayClosed = {
                if (isActivityDestroyed) {
                    toaster.clear()
                } else {
                    toaster.rebindBackdrop()
                    root.post {
                        if (!isActivityDestroyed && !menuTabsVisible()) {
                            topFadeController.refreshPalette()
                            tabPresentation.overlayClosed()
                        }
                    }
                }
                syncOrbMenuVisibility()
            },
            onModeChange = ::switchTabMode,
            onReopenClosedTab = ::reopenClosedTab,
            onCloseTabs = ::closeBrowserTabs,
            dialogs = glassDialog,
            toast = { message -> toast(message) }
        )
        menu.originView = menuBtn
        menu.pageOriginView = toolbar.pageMenuBtn
        menu.sideRailView = toolbar.sideRailView
        menu.coverView = urlPillFrame
        setupOrbMenu()
        LiveSenseStore(this).restorePins()
    }

    /** Lắng nghe insets hệ thống và nút Back. */
    private fun installWindowHandlers() {
        layoutOrientation = resources.configuration.orientation
        layoutRotation = root.display?.rotation
        updateDockEdge()
        updateEditorImeOptions()
        getSystemService(DisplayManager::class.java)?.registerDisplayListener(dockDisplayListener, handler)
        root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                invalidateThumbnailReuseDisplay()
                if (smartGripDelegate.isInitialized()) gripWeb()?.let(smartGrip::layoutChanged)
                rotationDiagnostics.mark("ROOT_LAYOUT_ENTER", "oldW=${oldRight - oldLeft} oldH=${oldBottom - oldTop} newW=${right - left} newH=${bottom - top}")
                toolbar.cancelReachMove()
                toolbar.resetSideRailForLayout(reveal = false)
                if (dockEdge.isSide) recheckDockAfterLayout()
                layoutDock(addressIme.currentBottom)
                rotationDiagnostics.mark("ROOT_LAYOUT_EXIT")
                rotationDiagnostics.requestFrameSample("layout")
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            insetTop = bars.top
            insetBottom = bars.bottom
            insetLeft = bars.left
            insetRight = bars.right
            deliveredDockFrame = readDockFrame(insets)
            dismissRotatedSurfaces()
            updateDockEdge()
            refreshDockFrame("dispatch")
            if (dockEdge.isSide) recheckDockAfterLayout(requestInsets = false)
            addressIme.dispatch(insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            applyInsets()
            handleDockImeHide()
            insets
        }
        ViewCompat.setWindowInsetsAnimationCallback(root, object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_STOP) {
            private val imeAnimations = mutableSetOf<WindowInsetsAnimationCompat>()
            override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                if ((animation.typeMask and WindowInsetsCompat.Type.ime()) == 0) return
                imeAnimations.add(animation)
                // onPrepare runs before onApplyWindowInsets delivers the animation's end state.
                addressIme.prepare()
            }
            override fun onProgress(insets: WindowInsetsCompat, runningAnimations: MutableList<WindowInsetsAnimationCompat>): WindowInsetsCompat {
                if (imeAnimations.isEmpty() || runningAnimations.none {
                    (it.typeMask and WindowInsetsCompat.Type.ime()) != 0
                }) return insets
                val current = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                if (current != addressIme.currentBottom) {
                    addressIme.progress(current)
                    applyImeOnly(current)
                    handleDockImeHide()
                }
                return insets
            }
            override fun onEnd(animation: WindowInsetsAnimationCompat) {
                if (!imeAnimations.remove(animation) || imeAnimations.isNotEmpty()) return
                val previous = addressIme.addressSession
                val fresh = ViewCompat.getRootWindowInsets(root)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom
                addressIme.end(fresh ?: addressIme.targetBottom)
                applyInsets()
                handleDockImeHide()
                if (previous != addressIme.addressSession) ViewCompat.requestApplyInsets(blurTarget)
            }
        })
        // If focus transfers straight from the address field to a page/find editor, restore
        // normal resize even if the IME stays open and there is no new animation callback.
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, next ->
            if (addressIme.addressSession && !urlBar.hasFocus() &&
                (next === web || (findBarController.hasInput && next === findBarController.input))) {
                addressIme.transferToOtherEditor()
                applyInsets()
                ViewCompat.requestApplyInsets(blurTarget)
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            // Cử chỉ Back của hệ thống (vuốt từ cạnh trái/phải): trang trượt theo ngón tay như Safari.
            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                webNavigationFade?.cancel()
                gripBackActive = true
                toolbar.cancelReachMove()
                markGripUiOwned()
                if (screenTranslate?.isActive == true || orbController?.isLiveCardShowing == true ||
                    dockEdge.isSide && orbController?.isOpen == true || readerModeController?.isActive == true) return
                if (!isActiveRegularWebView(web) && pageSwipeAvailable()) {
                    val sign = if (backEvent.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                    pageTransition.beginSwipe(web, sign)
                }
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                if (screenTranslate?.isActive != true && orbController?.isLiveCardShowing != true && readerModeController?.isActive != true) pageTransition.updateSwipe(backEvent.progress)
            }

            override fun handleOnBackCancelled() {
                gripBackActive = false
                pageTransition.cancelSwipe()
            }

            override fun handleOnBackPressed() {
                webNavigationFade?.cancel()
                gripBackActive = false
                if (!glassDialog.isShowing && browserChoiceMenu?.handleBack() == true) return
                if (::menu.isInitialized && menu.dismissTranslationBanner(animate = true)) return
                if (screenTranslate?.stop() == true) return
                if (orbController?.closeLiveCard() == true) return
                if (dockEdge.isSide && orbController?.handleBack() == true) return
                if (readerModeController?.handleBack() == true) return
                if (glassDialog.isShowing) glassDialog.cancelCurrent()
                else if (::tabSwitcherController.isInitialized && tabSwitcherController.isShowing) tabSwitcherController.close()
                else if (isFullscreenVideoShowing()) exitFullscreenView()
                else if (popup.isShowing) popup.close()
                else if (contextMenuController?.isShowing == true) contextMenuController?.dismiss()
                else if (menu.isOpen) menu.handleBack()
                else if (findBarController.ownsToolbar) closeFind()
                else if (urlBar.hasFocus() || toolbar.isSideAddressShowing) leaveEdit()
                else if (web.canGoBack()) goBackAnimated()
                else finish()
            }
        })
    }

    private fun handleDockImeHide() {
        if (!addressIme.takeHideSignal()) return
        if (findBarController.isShown && findBarController.input.hasFocus()) closeFind()
        else if (dockEdge.isSide && urlBar.hasFocus()) leaveEdit()
    }

    /** Vuốt cạnh được phép chuyển trang: không có lớp nào khác (hộp thoại, menu, toàn màn hình...) đang giành nút Back. */
    private fun pageSwipeAvailable(): Boolean =
        ::pageTransition.isInitialized && ::tabSwipe.isInitialized && web.canGoBack() && !tabSwipe.isRunning &&
        contextMenuController?.isShowing != true &&
            overlaysIdle()

    /** Vuốt viên thuốc để đổi tab: thanh đang hiện, không gõ địa chỉ và không có chuyển trang nào đang chạy. */
    private fun tabSwipeAvailable(): Boolean =
        !dockEdge.isSide && ::pageTransition.isInitialized && !pageTransition.isRunning && !barHidden && overlaysIdle()

    // Prevent an automatic Organizer proposal from interrupting a gesture, fling, or another UI.
    private var organizerTouchDown = false
    private var organizerLastInteractionAt = 0L

    private fun canAutoShowOrganizer(): Boolean =
        browserStarted && !isActivityDestroyed && !isFinishing && gripResumed &&
            ::web.isInitialized && ::menu.isInitialized && toolbar.isCreated &&
            ::tabSwitcherController.isInitialized && ::tabSwipe.isInitialized && ::pageTransition.isInitialized &&
            !tabManager.isPrivateMode && tabManager.getForWebView(web)?.isPrivate == false &&
            !organizerTouchDown && SystemClock.uptimeMillis() - organizerLastInteractionAt >= 2_000L &&
            readerModeController?.isActive != true && !hasOpenBrowserWindows() &&
            gripUiBlock() == null && !holdsMenuTabsChrome(web) && webNavigationFade?.holds(web) != true

    private fun overlaysIdle(): Boolean =
        readerModeController?.isActive != true &&
            !isFullscreenVideoShowing() && !isInPictureInPictureMode &&
            browserChoiceMenu?.isShowing != true && !toolbar.isSideAddressShowing &&
            !(::glassDialog.isInitialized && glassDialog.isShowing) && !popup.isShowing &&
            !(::menu.isInitialized && (menu.isOpen || menu.isTranslationBannerShowing)) && !findBarController.ownsToolbar && !urlBar.hasFocus() &&
            !(::tabSwitcherController.isInitialized && tabSwitcherController.isShowing)

    private fun requestPageTranslate() {
        if (pageTranslate?.isActive == true) { pageTranslate?.stop(); toast("Đã khôi phục trang gốc"); return }
        if (tabManager.isPrivateMode || tabManager.getForWebView(web)?.isPrivate != false || isLockUiActive() ||
            (window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) != 0) {
            toast("Không thể dịch trang trong chế độ bảo vệ hoặc tab riêng tư."); return
        }
        if (HomePage.isHome(web.url) || web.url?.let { it.startsWith("https://") || it.startsWith("http://") } != true) {
            toast("Hãy mở một trang web để dịch."); return
        }
        screenTranslate?.stop()
        val controller = pageTranslate ?: PageTranslateController(
            activity = this, webProvider = { web },
            allowed = { !isLockUiActive() && !tabManager.isPrivateMode && tabManager.getForWebView(web)?.isPrivate == false &&
                (window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) == 0 },
            dialogs = { glassDialog }, toast = ::toast
        ).also { pageTranslate = it }
        controller.start(web)
    }

    private fun requestScreenTranslate(source: android.graphics.RectF?) {
        pageTranslate?.stop()
        if (tabManager.isPrivateMode || tabManager.getForWebView(web)?.isPrivate != false ||
            (window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) != 0 || isLockUiActive()) {
            toast("Không thể dịch màn hình trong chế độ bảo vệ hoặc tab riêng tư.")
            return
        }
        if (HomePage.isHome(web.url) || web.url?.let { it.startsWith("https://") || it.startsWith("http://") } != true) {
            toast("Hãy mở một trang web để dịch màn hình.")
            return
        }
        val target = web
        val url = web.url
        val onChoice: (Int) -> Unit = choice@{ index ->
            if (web !== target || web.url != url || isLockUiActive()) return@choice
            val controller = screenTranslate ?: ScreenTranslateController(
                activity = this, root = root, webProvider = { web },
                captureBounds = {
                    val loc = IntArray(2); root.getLocationInWindow(loc)
                    val safe = sideDockInsets()
                    val bottomReserve = if (!dockEdge.isSide && barPresent) {
                        dp(BOTTOM_BAR_HEIGHT_DP) + dp(10) + dp(Constants.WEB_TOOLBAR_GAP_DP)
                    } else 0
                    android.graphics.Rect(loc[0] + safe.left, loc[1] + safe.top,
                        loc[0] + root.width - safe.right, loc[1] + root.height - safe.bottom - bottomReserve)
                },
                allowed = {
                    !isLockUiActive() && overlaysIdle() && contextMenuController?.isShowing != true && orbController?.isLiveCardShowing != true &&
                        !pageTransition.isRunning && !tabSwipe.isRunning && imeBottom == 0 &&
                        !tabManager.isPrivateMode && tabManager.getForWebView(web)?.isPrivate == false
                }, dialogs = { glassDialog }, toast = ::toast
            ).also { screenTranslate = it }
            controller.start(target, index)
        }
        val heading = "Live Translate sang tiếng Việt"
        val labels = ScreenTranslateController.scripts
        if (source != null && browserChoiceMenu?.showFromBanner(source, heading, labels, onChoice) == true) return
        // Compact fallback if the original banner location is no longer usable.
        val anchors = if (dockEdge.isSide) listOf(toolbar.pageMenuBtn, menuBtn, toolbar.sideSearchButton)
            else listOf(toolbar.pageMenuBtn, urlPillFrame, menuBtn)
        if (anchors.none { it.alpha >= .5f && browserChoiceMenu?.show(it, heading, labels, 0, onChoice) == true }) {
            glassDialog.choose(heading, labels, 0, onChoice)
        }
    }

    private fun goBackAnimated() = navigateHistory(-1)

    private fun goForwardAnimated() = navigateHistory(1)

    private fun navigateHistory(offset: Int) {
        webNavigationFade?.cancel()
        val back = offset < 0
        val canNavigate = if (back) web.canGoBack() else web.canGoForward()
        if (!canNavigate) return
        if (isActiveRegularWebView(web)) {
            val history = web.copyBackForwardList()
            val index = history.currentIndex + offset
            val url = if (index in 0 until history.size) history.getItemAtIndex(index)?.url else null
            holdPageForNavigation(web, url, WebNavigationFade.Kind.HISTORY)
        } else if (if (back) pageTransition.back(web) else pageTransition.forward(web)) {
            return
        }
        if (back) web.goBack() else web.goForward()
    }

    /** Nạp trang đầu: link từ app khác, tab đã lưu hoặc trạng thái WebView được khôi phục. */
    private fun loadStartPage(savedInstanceState: Bundle?) {
        // A notification tap is a new navigation even when Android restores an Activity.
        // A rejected/consumed OPEN must never fall through to generic ACTION_VIEW handling.
        if (isNotifyReleaseOpen(intent) && handleNotifyReleaseOpen(intent)) return
        val active = tabManager.getActive() ?: return
        val outsideLink = if (savedInstanceState == null) incomingLink(intent) else null
        if (outsideLink == null) beginTabPresentation(active, web, null)
        if (savedInstanceState == null) {
            val activeTab = tabManager.getActive()
            val savedUrl = activeTab?.url.orEmpty()
            val startUrl = savedUrl.ifBlank { store.homeUrl }
            currentUrl = startUrl
            // Mở từ app khác (Summit là trình duyệt mặc định): mở link ở tab mới, khỏi tải trang chủ rồi bỏ.
            if (outsideLink != null) openLinkInNewTab(outsideLink) else web.loadUrl(startUrl)
        } else {
            // Never restore WebView history from an Activity bundle into a private session.
            val isPrivateTab = tabManager.getForWebView(web)?.isPrivate == true
            val restored = if (isPrivateTab) null else runCatching { web.restoreState(savedInstanceState) }.getOrNull()
            if (restored == null) {
                val activeTab = tabManager.getActive()
                val startUrl = activeTab?.url?.ifBlank { store.homeUrl } ?: store.homeUrl
                currentUrl = startUrl
                web.loadUrl(startUrl)
            } else {
                currentUrl = web.url ?: store.homeUrl
                tabManager.updateActive(currentUrl, web.title ?: currentUrl)
            }
        }
    }

    // ---------------- Insets / thanh trạng thái ----------------

    private fun applyInsets() {
        layoutDock(addressIme.currentBottom)
        positionBottomFade(addressIme.currentBottom)
        updateBarVisibility()
        topFadeController.update()
        if (::menu.isInitialized) menu.relayout()
        readerModeController?.updateInsets()
        pageEdge.injectInsets()
    }

    private fun layoutDock(currentIme: Int) {
        val metrics = resources.displayMetrics
        val width = root.width.takeIf { it > 0 } ?: metrics.widthPixels
        val height = root.height.takeIf { it > 0 } ?: metrics.heightPixels
        val insets = dockInsets()
        fun move(view: View, left: Int, right: Int, bottom: Int, top: Int = 0,
                 viewWidth: Int = -1, viewHeight: Int = view.layoutParams.height) {
            val lp = view.layoutParams as FrameLayout.LayoutParams
            if (lp.leftMargin == left && lp.rightMargin == right && lp.bottomMargin == bottom &&
                lp.topMargin == top && lp.width == viewWidth && lp.height == viewHeight) return
            lp.gravity = Gravity.LEFT or Gravity.BOTTOM
            lp.setMargins(left, top, right, bottom)
            lp.width = viewWidth
            lp.height = viewHeight
            view.layoutParams = lp
        }
        if (dockEdge.isSide) {
            val touch = dp(DockLayout.TOUCH_DP)
            val gap = dp(DockLayout.SIDE_GAP_DP)
            val railGap = dp(DockLayout.RAIL_GAP_DP)
            val position = sidePosition(currentIme)
            toolbar.updateSideDock(if (findBarController.ownsToolbar) sidePosition(0) else position, touch, railGap)
            val safeLeft = insetLeft + gap
            val safeRight = width - insetRight - gap
            val anchorLeft = position.x - gap
            val anchorRight = position.x + touch + gap
            val available = DockLayout.inwardSpace(dockEdge, anchorLeft, anchorRight, safeLeft, safeRight)
            val panelWidth = available.coerceIn(1, dp(540))
            val panelLeft = DockLayout.inwardLeft(dockEdge, anchorLeft, anchorRight, panelWidth)
                .coerceAtLeast(safeLeft)
            move(bar, panelLeft, insetRight, position.bottom, viewWidth = panelWidth, viewHeight = touch)
            val clusterW = dp(FIND_CLUSTER_DP)
            val findGap = dp(8)
            val inputW = (panelWidth - clusterW - findGap).coerceAtLeast(1)
            move(findBarController.container, panelLeft, insetRight, position.bottom,
                viewWidth = inputW, viewHeight = touch)
            move(findBarController.cluster, panelLeft + inputW + findGap, insetRight, position.bottom,
                viewWidth = clusterW, viewHeight = touch)
            move(suggestionSurface, panelLeft, insetRight, position.bottom + touch + dp(8), insetTop + dp(8),
                viewWidth = panelWidth)
        } else {
            val thickness = dp(BOTTOM_BAR_HEIGHT_DP)
            val dock = DockLayout.bottom(height, insets, currentIme, thickness, dp(14), dp(10))
            move(bar, dock.left, dock.right, dock.bottom, viewHeight = thickness)
            val clusterW = dp(FIND_CLUSTER_DP)
            val findGap = dp(8)
            move(findBarController.container, insetLeft + dp(16), insetRight + dp(16) + clusterW + findGap, dock.bottom,
                viewHeight = dp(46))
            move(findBarController.cluster, width - insetRight - dp(16) - clusterW, insetRight + dp(16), dock.bottom,
                viewWidth = clusterW, viewHeight = dp(46))
            move(suggestionSurface, insetLeft + dp(16), insetRight + dp(16),
                dock.bottom + thickness + dp(8), insetTop + dp(8))
        }
    }

    /** Keep the same gradient footprint and move it with the address toolbar, rather than
     * stretching it over the keyboard's final height before the keyboard actually arrives. */
    private fun positionBottomFade(currentIme: Int) {
        val lp = bottomFade.layoutParams as FrameLayout.LayoutParams
        val height = (if (addressIme.addressSession) insetBottom else maxOf(insetBottom, imeBottom)) +
            dp(BOTTOM_BAR_HEIGHT_DP + 40)
        val margin = if (addressIme.addressSession) maxOf(0, currentIme - insetBottom) else 0
        if (lp.height != height || lp.bottomMargin != margin) {
            lp.height = height
            lp.bottomMargin = margin
            bottomFade.layoutParams = lp
        }
    }

    /** Move the chrome with the actual IME frame; don't resize the WebView or inject JS here. */
    private fun applyImeOnly(currentIme: Int) {
        layoutDock(currentIme)
        if (addressIme.addressSession) positionBottomFade(currentIme)
    }

    private fun syncOrbMenuVisibility() {
        if (dockEdge.isSide) {
            val visible = readerModeController?.isActive != true && !isFullscreenVideoShowing() &&
                !isInPictureInPictureMode
            val suppress = imeBottom > 0 || addressIme.currentBottom > 0 ||
                findBarController.ownsToolbar || toolbar.isSideAddressShowing
            toolbar.syncSideVisibility(visible, suppress)
            orbController?.setToolbarAvailable(visible)
            orbController?.setTemporarilyHidden(suppress || !visible)
            if (::menu.isInitialized) menu.setToolbarCompact(false, urlPillFrame)
            return
        }
        if (readerModeController?.isActive == true) {
            orbController?.setToolbarAvailable(false)
            orbController?.setTemporarilyHidden(true)
            return
        }
        if (!findBarController.hasContainer || !toolbar.isCreated) return
        val findOn = findBarController.ownsToolbar
        val pageTyping = imeBottom > 0 && !addressIme.addressSession && !urlBar.hasFocus() && !findOn
        val inFullscreen = isFullscreenVideoShowing()
        // Auto-hide là trạng thái compact, không phải toolbar bị gỡ khỏi giao diện.
        val toolbarAvailable = barPresent && !inFullscreen
        val menuOpen = ::menu.isInitialized && menu.isOpen
        // Chỉ menu ba chấm hút orb vào viên thuốc nên chỉ nó làm orb ẩn; menu trang bung từ nút trong viên thuốc
        // và không đè lên orb, orb vẫn ở nguyên chỗ.
        val mainMenuOpen = menuOpen && !menu.isPageMenu
        val temporarilyHidden = findOn || pageTyping || inFullscreen || mainMenuOpen || urlBar.hasFocus()
        // Không thu orb vào viên thuốc (compact) lúc bất kỳ menu nào đang mở, như trước đây.
        val compact = barHidden && toolbarAvailable && !temporarilyHidden && !menuOpen

        orbController?.setToolbarAvailable(toolbarAvailable)
        orbController?.setTemporarilyHidden(
            temporarilyHidden,
            handledByFusion = toolbar.isBottomFusionRunning
        )
        if (toolbar.isCreated) {
            orbController?.setToolbarCompact(compact, urlPillFrame, handledByFusion = toolbar.bottomFusionOwnedCompact)
            if (::menu.isInitialized) menu.setToolbarCompact(compact, urlPillFrame)
        }
    }

    private fun absorbMenuWithFusion(onSettled: () -> Unit): Boolean {
        if (dockEdge.isSide || !toolbar.isCreated || barHidden || urlBar.hasFocus() || findBarController.ownsToolbar) {
            return false
        }
        orbController?.setTemporarilyHidden(true, handledByFusion = true)
        val started = toolbar.absorbMenuWithFusion {
            orbController?.finishFusionAbsorb()
            onSettled()
        }
        if (!started) {
            syncOrbMenuVisibility()
        }
        return started
    }

    private fun releaseMenuAbsorbedWithFusion(onSettled: () -> Unit): Boolean {
        if (dockEdge.isSide || !toolbar.isCreated || barHidden || urlBar.hasFocus() || findBarController.ownsToolbar) {
            return false
        }
        val canShowOrb = barPresent && !isFullscreenVideoShowing() && readerModeController?.isActive != true
        if (canShowOrb) {
            orbController?.setToolbarAvailable(true)
            orbController?.setTemporarilyHidden(false, handledByFusion = true)
        }
        val started = toolbar.releaseMenuWithFusion {
            onSettled()
        }
        if (!started && canShowOrb) {
            syncOrbMenuVisibility()
        }
        return started
    }






    // ---------------- Thanh địa chỉ ----------------




    // ---------------- Gợi ý tìm kiếm ----------------
    private fun scheduleSuggest(q: String) {
        if (::suggestionController.isInitialized) suggestionController.schedule(q)
    }

    private fun hideSuggestions() {
        if (::suggestionController.isInitialized) suggestionController.hide()
    }

    // ---------------- Tìm trong trang ----------------

    private fun closeFind() = findBarController.close()

    // ---------------- Tải trang ----------------

    private val summitActionsDelegate = lazy(LazyThreadSafetyMode.NONE) {
        ActionDispatcher(
            executor = BrowserActionExecutor(
                tabs = { browserTabs },
                operations = { tabOperations },
                isAvailable = {
                    browserStarted && !isActivityDestroyed && !isLockUiActive() && ::web.isInitialized &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                        tabManager.getForWebView(web) === tabManager.getActive()
                },
                readPage = { web.url?.let { BrowserActionExecutor.Page(it, web.title) } },
                searchEngine = { store.searchEngine },
                ensureBookmark = { title, url -> store.ensureBookmark(title, url) },
                navigate = { loadNetworkUrl(it) },
                openReader = { openReader(null) },
                followContent = { menu.showNotifyForActivePage() }
            ),
            executionContext = kotlinx.coroutines.Dispatchers.Main.immediate,
            audit = { event -> android.util.Log.i("SummitAction", "${event.source} ${event.kind} ${event.failure ?: "ACCEPTED"}") }
        )
    }
    internal val summitActions by summitActionsDelegate

    private fun toUrl(input: String): String = UrlUtils.toUrl(input, store.searchEngine)

    private fun load(input: String, fromAddress: Boolean = false) {
        if (input.isBlank()) {
            listeningOpen = null
            return
        }
        loadNetworkUrl(toUrl(input), fromAddress)
    }

    private fun loadNetworkUrl(url: String, fromAddress: Boolean = false) {
        listeningOpen = null
        val target = HttpsFirst.upgrade(web, url) ?: url
        val addressWeb = web as? SummitWebView
        if (fromAddress && addressWeb != null) {
            addressWeb.loadPreparedUrl(target) {
                holdPageForNavigation(addressWeb, it, WebNavigationFade.Kind.ADDRESS)
            }
        } else {
            webNavigationFade?.cancel()
            web.loadUrl(target)
        }
    }

    private val tabConfigHost: TabWebViewConfigHost = object : TabWebViewConfigHost {
        override val web: WebView get() = this@MainActivity.web
        override val tabManager: TabManager get() = this@MainActivity.tabManager
        override val youtubeAdBlockEnabled: Boolean get() = store.youtubeAdBlockEnabled
        override val webViewClient: WebViewClient get() = client
        override val privateProfileManager: PrivateProfileManager get() = this@MainActivity.privateProfileManager
        override val bridgeHost: BrowserJavascriptBridgeHost get() = this@MainActivity
        override val downloads: DownloadController get() = this@MainActivity.downloads
        override val downloadPrompt: DownloadPromptController? get() = downloadPromptController
        override val contextMenu: ContextMenuController? get() = contextMenuController
        override val glassDialog: GlassDialogController get() = this@MainActivity.glassDialog
        override val isUrlBarFocused: Boolean get() = urlBar.hasFocus()
        override fun createChromeClient(owner: WebView?, isPrivateSource: () -> Boolean): WebChromeClient =
            this@MainActivity.createChromeClient(owner, isPrivateSource)
        override fun setBarHidden(hide: Boolean) = this@MainActivity.setBarHidden(hide)
        override fun setFindCount(text: String) = findBarController.setCount(text)
        override fun toast(msg: String) = this@MainActivity.toast(msg)
    }

    private val tabConfigurator: TabWebViewConfigurator = TabWebViewConfigurator(tabConfigHost)

    private fun isDesktopMode(): Boolean = tabConfigurator.isDesktopMode()

    private fun toggleDesktopMode() = tabConfigurator.toggleDesktopMode()





    /**
     * Tông kính tạm thời cho trang CHƯA báo màu nền. Trang chủ ở chế độ tối có nền cố định #141416,
     * nên dùng luôn màu đó; nếu trả null thì app rơi về tông sáng rồi mới đảo lại tối khi trang báo màu
     * (bảng Tab/menu bị nháy sáng khi mở tab mới).
     */
    private fun initialPageTone(url: String?): Int? =
        if (store.webDarkMode && HomePage.isHome(url)) 0xFF141416.toInt() else null

    private fun captureActiveTab(withThumbnail: Boolean = true) {
        if (::web.isInitialized) tabPersistence.captureActiveTab(web, withThumbnail, canCaptureTabContent())
    }

    private fun cancelActiveThumbnailRequest() {
        activeThumbnailScope.cancel(activeThumbnailRequest)
        activeThumbnailRequest = null
    }

    private fun requestActiveTabThumbnail() {
        cancelActiveThumbnailRequest()
        if (isActivityDestroyed || !browserStarted || !firstFrameCommitted ||
            activeThumbnailScope.isClosed) return
        val active = tabManager.getActive() ?: return
        if (active.isPrivate || active.thumbnail != null || active.thumbnailVersion <= 0L) return
        activeThumbnailRequest = activeThumbnailScope.track(
            store.requestThumbnailLoad(tabManager, active, ThumbnailLoadPriority.ACTIVE)
        )
    }

    private fun captureActiveTabForGrid() {
        if (::web.isInitialized) {
            tabPersistence.captureActiveTabForGrid(web, canCaptureTabContent(), store.webDarkMode)
        }
    }

    private fun updateThumbnailReuseForeground(foreground: Boolean) {
        if (ThumbnailReuseTrial.ENABLED) browserTabs?.tabs?.setForeground(foreground)
    }

    private fun invalidateThumbnailReuseDisplay() {
        if (ThumbnailReuseTrial.ENABLED) browserTabs?.tabs?.invalidateAllThumbnailReuseDisplay()
    }

    private fun canCaptureTabContent(): Boolean =
        (!::tabPresentation.isInitialized || tabPresentation.canCapture(web)) &&
            web.url?.let { !client.isErrorPage(web, it) } == true

    private fun holdsMenuTabsChrome(view: WebView): Boolean =
        ::tabPresentation.isInitialized && tabPresentation.waitsForPage(view)

    private fun hasMenuTabsDocumentColors(view: WebView): Boolean = client.hasVisibleDocument(view)

    private fun beginTabPresentation(tab: TabManager.Tab, target: WebView, trace: MenuTabsTrace?) {
        orbController?.beginTabBackdrop(target, store.webDarkMode)
        tabGlassWaiting = true
        toolbar.setTabGlassFallback(store.webDarkMode)
        pillBackdropSampler?.reset()
        tabPresentation.select(target, tab.readingPosition, trace) {
            target.stopLoading()
            load(tab.url.ifBlank { store.homeUrl })
        }
        if (client.hasVisibleDocument(target)) {
            target.url?.let { tabPresentation.documentAvailable(target, it, finished = false) }
        }
    }

    private fun finishTabGlassSample(dark: Boolean) {
        GlassSystem.setPillBackdropTone(dark, animate = false)
        toolbar.revealTabGlass(dark)
        tabGlassWaiting = false
    }

    private fun onTabPagePresented(target: WebView) {
        if (isActivityDestroyed || target !== web) return
        webNavigationFade?.presented(target)
        val canvas = pageBackgrounds[target]?.color ?: initialPageTone(target.url)
        GlassSystem.setPageBackground(canvas, window.decorView, resetPillSample = true)
        topFadeController.solidTop = topFadeController.recordedColor(target)
        topFadeController.refreshPalette()
        if (canvas == null) target.evaluateJavascript("window.__edgeForceTop?.();window.__edgePageBgRun?.()", null)
        if (MenuTabsTrace.ENABLED) chromeTrace?.snapshot("page_presented")
    }

    private fun activateTab(tab: TabManager.Tab) {
        val trace = if (MenuTabsTrace.ENABLED && !tab.isPrivate && ::tabSwitcherController.isInitialized)
            tabSwitcherController.activatingTrace else null
        trace?.mark("activate_begin")
        if (DeveloperTools.ENABLED && ::blurTarget.isInitialized) DeveloperTools.resetBlur(blurTarget)
        if (!tabManager.owns(tab)) return
        if (MenuTabsTrace.ENABLED) {
            pendingLoadTrace = null
            closeChromeTrace()
            if (trace != null && !tabManager.isPrivateMode && tabManager.getActive()?.isPrivate == false) {
                chromeTrace = MenuTabsChromeTrace(
                    trace, urlPillFrame, topFadeController.view,
                    coverAlpha = { if (tabPresentation.hasSurface) 1f else null },
                    isCurrent = { candidate ->
                        !isActivityDestroyed && !isLockUiActive() && ::web.isInitialized &&
                            candidate === web && !tabManager.isPrivateMode &&
                            tabManager.getActive() === tab && tab.webView === candidate
                    }
                ).also {
                    it.observeBottomPills(backBtn, urlBar, menuBtn)
                    it.snapshot("before_activate")
                }
            }
        }
        if (smartGripDelegate.isInitialized()) {
            smartGrip.resetReach()
            if (tab.isPrivate) smartGrip.stop(GripBoundary.PRIVATE_TAB)
            else smartGrip.cancelPageGesture()
        }
        screenTranslate?.stop()
        pageTranslate?.stop()
        if (::menu.isInitialized) menu.dismissTranslationBanner()
        browserChoiceMenu?.dismiss()
        contextMenuController?.closeVisual()
        contextMenuController?.dismiss(false)
        webNavigationFade?.cancel()
        if (::pageTransition.isInitialized) pageTransition.cancelNow()
        val previous = if (::web.isInitialized) web else null
        if (previous != null && tab.webView !== previous) {
            selectionPill.close()
            // Update only the outgoing tab, before detaching it and before the close
            // animation starts. Swipe already captured while fully visible.
            if (ThumbnailReuseTrial.ENABLED && (!::tabSwipe.isInitialized || !tabSwipe.isRunning) &&
                tabManager.getForWebView(previous) != null) {
                captureActiveTab()
            }
        }
        trace?.mark("attach_begin existing=${tab.webView != null}")
        val target = tabWebViewLifecycle.attach(tab, blurTarget, previous)
        trace?.mark("attach_end attached=${target.isAttachedToWindow} replaced=${previous !== target}")
        if (previous !== target) {
            orbController?.cancelLiveCardGesture()
            listeningOpen = null
            webPermissions.cancelAll()
            previous?.let { contextMenuController?.invalidateBridgeGesture(it) }
            fullscreenTouchAt = 0L
            pillBackdropSampler?.reset()
            web = target
            // Media của tab cũ không còn điều khiển được; tab mới tự báo lại trạng thái của nó.
            webMedia.reset()
            requestMediaState(target)
        }
        tabManager.switchTo(tab.id)
        trace?.mark("tab_selected")
        if (MenuTabsTrace.ENABLED) {
            if (target is SummitWebView) chromeTrace?.attach(target) else closeChromeTrace()
        }
        if (previous !== target) {
            if (tabSwipe.isRunning) {
                orbController?.beginTabBackdrop(target, store.webDarkMode)
                toolbar.setTabGlassFallback(null)
                tabGlassWaiting = false
                tabPresentation.select(target, tab.readingPosition, trace, coverCold = false) {
                    target.reload()
                }
            } else {
                beginTabPresentation(tab, target, trace)
            }
        }
        LiveEventHub.setActiveTab(tab.id)
        // Nội dung riêng tư không được nằm lại trên notification/lock screen.
        if (tab.isPrivate) {
            if (::menu.isInitialized) menu.dismissEchoHistory()
            ReaderLiveUpdate.cancel(this)
            ReaderSpeechService.stop(this)
        }
        // Prevent address/find text from a private session entering Android's saved view hierarchy.
        if (toolbar.isCreated) {
            urlBar.isSaveEnabled = !tab.isPrivate
            urlBar.importantForAutofill = if (tab.isPrivate) {
                View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            } else {
                View.IMPORTANT_FOR_AUTOFILL_AUTO
            }
        }
        if (findBarController.hasInput) {
            findBarController.input.isSaveEnabled = !tab.isPrivate
            findBarController.input.importantForAutofill = if (tab.isPrivate) {
                View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            } else {
                View.IMPORTANT_FOR_AUTOFILL_AUTO
            }
        }
        // Keep Top Fade on its existing page palette until a cold page is presented.
        if (holdsMenuTabsChrome(target)) {
            if (!hasMenuTabsDocumentColors(target)) {
                topFadeController.forgetColor(target)
                pageBackgrounds.remove(target)
            }
        } else {
            GlassSystem.setPageBackground(
                pageBackgrounds[target]?.color ?: initialPageTone(target.url ?: tab.url.ifBlank { store.homeUrl }),
                window.decorView,
                resetPillSample = previous !== target
            )
            topFadeController.solidTop = topFadeController.recordedColor(target)
            topFadeController.refreshPalette()
            trace?.mark("toolbar_material_update source=activate resetPill=${previous !== target}")
            if (MenuTabsTrace.ENABLED) chromeTrace?.snapshot("activate_palette")
        }
        target.post {
            if (web === target) target.evaluateJavascript("window.__edgeForceTop&&window.__edgeForceTop()", null)
        }
        currentUrl = target.url ?: tab.url
        trace?.mark("toolbar_model source=activate")
        textZoom.apply(target, currentUrl)
        target.post { YouTubeAdBlocker.sync(target, target.url ?: tab.url, store.youtubeAdBlockEnabled) }
        target.alpha = 1f
        val loadingProgress = target.progress
        pillProgress.progress = if (holdsMenuTabsChrome(target) && loadingProgress in 1..99) loadingProgress / 100f else 0f
        applyInsets()
        if (target.url.isNullOrBlank()) {
            if (MenuTabsTrace.ENABLED) pendingLoadTrace = trace
            trace?.mark("toolbar_deferred reason=load")
            load(tab.url.ifBlank { store.homeUrl })
        } else {
            if (target.progress >= 100) target.post {
                if (web === target) {
                    pageEdge.injectInsets()
                    client.captureEchoHistory(target)
                }
            }
            if (!urlBar.hasFocus()) showDomain()
            else trace?.mark("toolbar_address_skipped reason=focus")
            updateNav()
        }
        updateTabDescription()
        trimBackgroundTabs()
        syncAutomaticGrip()
        requestActiveTabThumbnail()
        trace?.mark("activate_end")
    }

    /**
     * WebView chỉ đọc theme tối lúc được tạo, nên đổi chế độ tối phải dựng lại WebView: tab nền được giải phóng
     * (mở lại sẽ tải từ URL cũ), tab đang xem được dựng lại ngay và tải lại trang hiện tại.
     */
    private fun rebuildWebViewsForDarkMode() {
        GlassSystem.setAppDarkTheme(store.webDarkMode)
        if (!::web.isInitialized) return
        invalidateThumbnailReuseDisplay()
        val active = tabManager.getActive() ?: return
        val darkBg = if (store.webDarkMode) 0xFF141416.toInt() else Color.WHITE
        root.setBackgroundColor(darkBg)
        window.setBackgroundDrawable(ColorDrawable(darkBg))
        captureActiveTab()
        val old = tabManager.getAll().mapNotNull { tab ->
            val view = tab.webView ?: return@mapNotNull null
            tab.url = view.url ?: tab.url
            tab.title = view.title ?: tab.title
            tab.webView = null
            view
        }.distinct()
        activateTab(active)
        old.forEach { tabWebViewLifecycle.destroy(it) }
    }

    private fun createBrowserTab() {
        tabOperations.createNewTab()
    }

    /** Switches MenuTabs between independent tab groups without losing either group's selected tab. */
    private fun switchTabMode(usePrivate: Boolean): Boolean {
        if (usePrivate && !privateProfileManager.isSupported) {
            toast("Android System WebView hiện tại chưa hỗ trợ Private Profile. Hãy cập nhật Android System WebView rồi thử lại.")
            return false
        }
        cancelActiveThumbnailRequest()
        val previousMode = tabManager.isPrivateMode
        captureActiveTab(withThumbnail = !ThumbnailReuseTrial.ENABLED)
        // The address bar and find field are Activity views, not part of a tab profile.
        // Clear any typed private query before switching back to a persistable normal mode.
        if (urlBar.hasFocus()) leaveEdit()
        if (findBarController.isShown) closeFind()
        hideSuggestions()
        setUrlText("")
        val target = tabManager.switchMode(usePrivate) ?: return false
        return try {
            activateTab(target)
            true
        } catch (error: Exception) {
            // Fail closed: never leave the UI in a mode that could not obtain its isolated profile.
            target.webView?.let { view ->
                target.webView = null
                tabWebViewLifecycle.destroy(view)
            }
            if (usePrivate) {
                tabManager.close(target.id)
                if (tabManager.privateCount() == 0) privateProfileManager.endSession()
            }
            val rollback = if (tabManager.isPrivateMode != previousMode) {
                tabManager.switchMode(previousMode)
            } else tabManager.getActive()
            rollback?.let { runCatching { activateTab(it) } }
            toast("Không thể mở chế độ riêng tư với Android System WebView hiện tại.")
            false
        }
    }

    /** Link http/https do app khác gửi tới (bấm link trong Telegram, Messages...). */
    private fun incomingLink(source: Intent?): String? {
        val received = source ?: return null
        if (received.action != Intent.ACTION_VIEW) return null
        val scheme = received.data?.scheme?.lowercase(Locale.ROOT)
        return if (scheme == "http" || scheme == "https") received.dataString else null
    }

    private fun openLinkInNewTab(url: String) {
        tabOperations.openInForeground(url)
    }

    // Mở liên kết ở tab nền: tab đang xem tiếp tục giữ nguyên.
    private fun openLinkInBackgroundTab(url: String) {
        tabOperations.openInBackground(url)
    }

    private fun isNotifyReleaseOpen(request: Intent): Boolean =
        request.action == NotifyReleaseActions.OPEN ||
            request.getBooleanExtra(NotifyReleaseActions.EXTRA_OPEN_RELEASE, false)

    // A validated release may be waiting behind the lock even before the browser is initialized.
    private val deferredBrowserOpen = DeferredBrowserOpen()

    /** True only when a new tab was actually opened. Consume even rejected intents so a
     * duplicate delivery or Activity restore cannot replay them or clear a valid queued link. */
    private fun handleNotifyReleaseOpen(request: Intent): Boolean {
        val direct = request.action == NotifyReleaseActions.OPEN
        val account = if (direct) request.data?.pathSegments?.firstOrNull() else null
        val link = try {
            if (direct) {
                if (NotifyReleaseActions.authorizeDirectOpen(this, request)) {
                    NotifyReleaseActions.run(this, request, open = true)
                } else null
            } else {
                // An old relay already ran the inbox action and forwards an ACTION_VIEW URL.
                incomingLink(request)
            }
        } finally {
            NotifyReleaseActions.clearOpenIntent(request)
        } ?: return false
        if (!browserStarted || deferBrowserAction()) {
            deferredBrowserOpen.replace(link, account)
            return false
        }
        deferredBrowserOpen.take()
        openLinkInNewTab(link)
        return true
    }

    // launchMode=singleTask: link mới tới khi app đang chạy sẽ vào đây thay vì mở thêm một cửa sổ.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        skipIdleHomeForIntent(intent)
        NotifyMeLiveUpdateProbe.handleOpen(this, intent)
        setIntent(intent)
        if (isNotifyReleaseOpen(intent)) {
            handleNotifyReleaseOpen(intent)
            return
        }
        if (!browserStarted) return // initializeBrowser consumes the most recent ordinary Intent.
        val link = incomingLink(intent) ?: return
        if (deferBrowserAction()) {
            deferredBrowserOpen.replace(link)
            return
        }
        openLinkInNewTab(link)
    }

    override fun unlockVisualWebView(): WebView? = if (::web.isInitialized) web else null

    /** Tab dựng sớm sau màn khóa không được tự phát tiếng/video trước khi người dùng thấy trang. */
    private fun setLockedAutoplayGuard(on: Boolean) {
        if (browserTabs == null) return
        tabManager.getAll().forEach { it.webView?.settings?.mediaPlaybackRequiresUserGesture = on }
    }

    override fun onBrowserStartedWhileLocked() {
        rotationDiagnostics.stop("browser_locked")
        screenTranslate?.stop()
        pageTranslate?.stop()
        if (::menu.isInitialized) menu.dismissTranslationBanner()
        setLockedAutoplayGuard(true)
    }

    override fun onBrowserUnlocked() {
        if (::menu.isInitialized) root.post {
            if (::menu.isInitialized && !isLockUiActive() && !isDestroyed &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                menu.resumeOrganizer()
            }
        }
        setLockedAutoplayGuard(false)
        if (::firstRunPermissions.isInitialized) root.post {
            if (!isLockUiActive() && !isFinishing && !isDestroyed) firstRunPermissions.requestIfFirstRun()
        }
        val request = deferredBrowserOpen.take()
        if (request != null) homeAfterIdlePending = false
        if (browserStarted) request?.urlForAccount { AuthManager.account(this) }?.let(::openLinkInNewTab)
        maybeOpenHomeAfterIdle()
    }

    private var secureRecentsAppearanceApplied = false

    /** Only task-preview metadata, never the live WebView or its system-bar appearance.
     * Keep all fallback snapshot regions opaque and identical so Android need not
     * draw a contrasting status/navigation bar over the privacy placeholder.
     * The OEM launcher still has final control over Recents rendering.
     */
    private fun updateSecureRecentsAppearance(secure: Boolean) {
        if (!secure && !secureRecentsAppearanceApplied) return
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        runCatching {
            val builder = ActivityManager.TaskDescription.Builder()
                .setLabel(applicationInfo.loadLabel(packageManager).toString())
                .setIcon(R.mipmap.ic_launcher)
            if (secure) {
                val color = if (night) 0xFF141418.toInt() else Color.WHITE
                builder.setBackgroundColor(color)
                    .setStatusBarColor(color)
                    .setNavigationBarColor(color)
            } else {
                // Restore theme-derived fallback colors after disabling the lock.
                // An opaque fallback avoids leaving the previous secure color in task metadata.
                val attrs = theme.obtainStyledAttributes(intArrayOf(
                    android.R.attr.colorBackground,
                    android.R.attr.statusBarColor,
                    android.R.attr.navigationBarColor
                ))
                try {
                    val background = attrs.getColor(0, Color.WHITE) or 0xFF000000.toInt()
                    fun bar(index: Int): Int = attrs.getColor(index, background).let {
                        if (Color.alpha(it) == 0) background else it
                    }
                    builder.setBackgroundColor(background)
                        .setStatusBarColor(bar(1))
                        .setNavigationBarColor(bar(2))
                } finally {
                    attrs.recycle()
                }
            }
            setTaskDescription(builder.build())
            secureRecentsAppearanceApplied = secure
        }
        // Cosmetic only: failure must never weaken FLAG_SECURE or the lock gate.
    }

    override fun onBrowserLockPolicyChanged(enabled: Boolean) {
        if (enabled) webNavigationFade?.cancel()
        screenTranslate?.stop()
        pageTranslate?.stop()
        if (::menu.isInitialized) menu.dismissTranslationBanner()
        browserChoiceMenu?.dismiss()
        updateSecureRecentsAppearance(enabled)
        if (enabled && ::pipController.isInitialized) pipController.setAutoEnter(false)
        if (enabled) {
            ReaderLiveUpdate.cancel(this)
            ReaderSpeechService.stop(this)
        }
    }

    private fun closeBrowserTab(tab: TabManager.Tab) {
        if (tabManager.getActive() === tab) cancelActiveThumbnailRequest()
        tabOperations.closeTab(tab)
    }

    /** Đóng nhiều tab từ chế độ chọn của MenuTabs; một toast "Hoàn tác" chung mở lại tất cả. */
    private fun closeBrowserTabs(tabs: List<TabManager.Tab>) {
        if (tabs.any { tabManager.getActive() === it }) cancelActiveThumbnailRequest()
        val entries = tabOperations.closeTabs(tabs)
        if (entries.isEmpty()) return
        toaster.show(
            msg = "Đã đóng ${tabs.size} tab",
            actionLabel = "Hoàn tác",
            onAction = {
                if (::tabSwitcherController.isInitialized && tabSwitcherController.isShowing) tabSwitcherController.close()
                // Mở lại theo thứ tự cũ: mục cuối mở sau cùng nên là tab đang xem.
                entries.forEach { reopenClosedTab(it) }
            }
        )
    }

    /** Giải phóng WebView của các tab nền lâu không dùng để tiết kiệm RAM; mở lại tab sẽ tải lại từ URL đã lưu. */
    private fun trimBackgroundTabs(max: Int = Constants.MAX_LIVE_WEBVIEWS) {
        tabWebViewLifecycle.trim(tabManager, max, if (::web.isInitialized) web else null)
    }

    private fun trimForLowMemory() {
        // Hệ thống thiếu RAM: chỉ giữ tab đang xem và một tab gần nhất.
        if (browserTabs != null && ::web.isInitialized) {
            trimBackgroundTabs(Constants.LOW_MEMORY_LIVE_WEBVIEWS)
            if (::pageTransition.isInitialized) pageTransition.clear()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Android 14+ ngừng gọi onLowMemory(); chỉ thu gọn khi app ở nền và hệ thống báo áp lực RAM,
        // không cắt ở TRIM_MEMORY_UI_HIDDEN để tránh reload tab khi chuyển app nhanh.
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            trimForLowMemory()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        trimForLowMemory()
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        organizerLastInteractionAt = SystemClock.uptimeMillis()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> organizerTouchDown = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> organizerTouchDown = false
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) webNavigationFade?.cancel()
        if (smartGripDelegate.isInitialized()) {
            smartGrip.observeWindowTouch(ev.actionMasked)
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                toolbar.recheckReachMove()
            }
        }
        screenTranslate?.onTouch(ev)
        if (isLockUiActive()) return super.dispatchTouchEvent(ev)
        // Reader owns its native surface; do not feed taps into hidden browser chrome gestures.
        if (readerModeController?.isActive == true) {
            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) readerModeController?.cancelGripMove()
            readerModeController?.observeSelectionTouch(ev)
            return super.dispatchTouchEvent(ev)
        }
        if (::web.isInitialized) {
            selectionPill.observeTouch(ev)
            if (selectionPill.hasActiveSession) {
                markGripUiOwned()
                // Cancel only browser gesture tracking; do not synthesize CANCEL into WebView.
                pullRefresh?.setPageHandlesTouch(true)
                if (::tabSwipe.isInitialized) tabSwipe.cancelNow()
                return super.dispatchTouchEvent(ev)
            }
        }
        if (::menu.isInitialized && menu.isTranslationBannerShowing) return super.dispatchTouchEvent(ev)
        if (isFullscreenVideoShowing()) {
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> fullscreenTouchAt = SystemClock.elapsedRealtime()
                android.view.MotionEvent.ACTION_CANCEL, android.view.MotionEvent.ACTION_POINTER_DOWN -> fullscreenTouchAt = 0L
            }
        }
        if (toolbar.isCreated) toolbar.observeAddressPull(ev)
        pullRefresh?.onTouch(ev)
        if (::tabSwipe.isInitialized) {
            when (tabSwipe.onTouch(ev)) {
                TabSwipeController.Touch.BEGAN -> {
                    markGripUiOwned()
                    // Cử chỉ vuốt viên thuốc bắt đầu: huỷ chạm đang gửi cho các view con (EditText, nút) rồi giữ sự kiện lại.
                    val cancel = android.view.MotionEvent.obtain(ev)
                    cancel.action = android.view.MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    return true
                }
                TabSwipeController.Touch.CONSUMED -> return true
                TabSwipeController.Touch.IGNORED -> Unit
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private var lastPipExitUptime = 0L

    private companion object PipTiming {
        const val PIP_RETURN_REFRESH_DELAY_MS = 180L
        /** true: giữ toàn màn hình khi thu từ PiP về (hiện còn lỗi lớp trang/lớp video); false: thoát về trang sạch sẽ. */
        const val PIP_RETURN_KEEP_FULLSCREEN = false
        /** Quay về từ PiP vào toàn màn hình: có gỡ/gắn lại view video không (nháy một cái, nhưng từng cần để khỏi đen). */
        const val PIP_RETURN_REATTACH_VIEW = false
        const val PIP_CLOSE_WINDOW_MS = 1_500L
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (!browserStarted) return
        if (dockEdge.isSide) syncOrbMenuVisibility()
        if (::pipController.isInitialized) pipController.trace("modeChanged pip=$isInPictureInPictureMode state=${lifecycle.currentState}")
        if (!isInPictureInPictureMode && ::pipController.isInitialized) pipController.flushTrace()
        WebMediaHub.jsRunner?.invoke(mediaJs("pip($isInPictureInPictureMode)"))
        // Đang ở PiP: giữ guard cho tới khi thoát PiP.
        WebMediaHub.jsRunner?.invoke(mediaJs(if (isInPictureInPictureMode) "guard(true, 0)" else "guard(false, 0)"))
        // Không can thiệp gì lên view video khi đang ở PiP: ẩn/hiện view, trả hướng, gửi resize... đều làm player thoát toàn màn hình
        // hoặc làm cửa sổ PiP hiện giao diện trình duyệt.
        if (!isInPictureInPictureMode && isFullscreenVideoShowing()) lastPipExitUptime = SystemClock.uptimeMillis()
        if (!isInPictureInPictureMode && !isFullscreenVideoShowing()) {
            pipController.setVideoActive(false)
        }
        if (!isInPictureInPictureMode && isFullscreenVideoShowing()) {
            // Bấm vào cửa sổ PiP để mở lại app: activity tiếp tục (STARTED trở lên), giữ nguyên toàn màn hình.
            // Đóng cửa sổ PiP bằng nút X: activity bị dừng, nên tạm dừng video và thoát toàn màn hình.
            handler.post {
                if (!isInPictureInPictureMode && isFullscreenVideoShowing() &&
                    !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                ) {
                    WebMediaHub.jsRunner?.invoke(mediaJs("pause()"))
                    exitFullscreenView()
                }
            }
            // Bấm cửa sổ PiP để mở lại app: đợi cửa sổ ổn định kích thước rồi gắn lại view video cho khỏi đen.
            // Animation phóng từ PiP ra toàn màn hình mất ~300-500ms; làm một lượt quá sớm thì surface bị tạo lại giữa chừng
            // và vẫn đen (chỉ hiện điều khiển của trang). Nên làm nhiều lượt, lượt sau cùng chạy khi cửa sổ đã ổn định.
            // Lượt đầu gắn lại view; các lượt sau chỉ "đẩy" trang và tua tại chỗ để trình phát vẽ lại một khung hình mới
            // (giống double tap, vốn là thứ làm video hiện lại).
            // Vào PiP bằng nút PiP của web: quay về thì thoát toàn màn hình (đường đã chạy ổn). Vào PiP bằng cách vuốt về home
            // (đang xem ngang hoặc dọc): quay về giữ nguyên toàn màn hình và hướng hiện tại để xem tiếp.
            val exitOnReturn = fullscreenVideoController?.enteredViaWebPipButton == true
            if (exitOnReturn) {
                // Thu từ PiP về: thoát toàn màn hình bằng đường thoát chuẩn của WebView (onCustomViewHidden) thay vì giữ view
                // toàn màn hình đã hỏng (lớp trang và lớp video lệch nhau). Video vẫn phát tiếp trong trang, điều khiển hoạt động.
                handler.postDelayed({
                    if (isFullscreenVideoShowing() && !this@MainActivity.isInPictureInPictureMode &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                    ) {
                        pipController.trace("pipReturn exit fullscreen")
                        WebMediaHub.jsRunner?.invoke(mediaJs("holdPlaying()"))
                        exitFullscreenView()
                        handler.postDelayed({ mediaScriptRunner(mediaJs("restorePlaying()")) }, 300L)
                    }
                    pipController.flushTrace()
                }, 400L)
                return
            }
            // Giữ toàn màn hình: chỉ gắn lại view một lần (như thiết kế gốc của app), không thêm thủ thuật làm tươi nào khác
            // (ẩn/hiện view, onPause/onResume... đều từng làm trang thoát toàn màn hình).
            handler.postDelayed({
                val ok = isFullscreenVideoShowing() && !this@MainActivity.isInPictureInPictureMode &&
                    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                pipController.trace("pipReturn keep fullscreen ok=$ok")
                // Gỡ rồi gắn lại view làm khung hình nháy một cái; hiện tắt vì quay về đã không còn đen. Đen lại thì đặt true.
                if (ok && PIP_RETURN_REATTACH_VIEW) fullscreenVideoController?.refreshSurface()
                pipController.flushTrace()
            }, 400L)
        }
    }

    // Đóng PiP bằng nút X: Android gọi onPictureInPictureModeChanged(false) rồi mới onStop, nên kiểm tra ở
    // onPictureInPictureModeChanged dễ chạy trước onStop và bỏ sót. Nếu app dừng khi video vẫn ở toàn màn hình
    // thì surface đã mất: thoát toàn màn hình (vừa đóng PiP thì dừng luôn video) để lần mở lại không bị đen.
    override fun onStart() {
        super.onStart()
        // Consume the persisted departure marker once, including after process death.
        val stoppedAt = homeIdlePrefs.getLong("stopped_at", 0L)
        homeIdlePrefs.edit().remove("stopped_at").apply()
        homeAfterIdlePending = !explicitStartupRequest && HomeIdlePolicy.shouldOpen(stoppedAt, System.currentTimeMillis())
        // Quay lại app thì Live Update tiến độ đọc không còn cần nữa.
        ReaderLiveUpdate.cancel(this)
    }

    override fun onPostResume() {
        super.onPostResume()
        // The biometric gate may defer the decision until onBrowserUnlocked.
        maybeOpenHomeAfterIdle()
    }

    // Only used by the debug sampler. No URL, bitmap or WebView leaves this owner.
    internal fun renderingTabId(target: BlurTarget): Long {
        if (!DeveloperTools.ENABLED || !gripResumed || toolSheetBackdropTarget() !== target ||
            web.parent !== target || !::pageTransition.isInitialized || !::tabSwipe.isInitialized ||
            pageTransition.isRunning || tabSwipe.isRunning) return -1L
        val active = tabManager.getActive() ?: return -1L
        return if (!active.isPrivate && active.webView === web) active.id else -1L
    }

    /** Source policy shared by the debug sampler and native tool-sheet glass. */
    private fun allowsToolSheetBackdrop(): Boolean =
        !isFinishing && !isDestroyed && !isLockUiActive() &&
            ::blurTarget.isInitialized && browserTabs != null && ::web.isInitialized &&
            !tabManager.isPrivateMode && tabManager.getForWebView(web)?.isPrivate == false &&
            (window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) == 0

    /** Only an attached, non-private browser source may be sampled by a tool sheet. */
    internal fun toolSheetBackdropTarget(): BlurTarget? {
        if (!allowsToolSheetBackdrop()) return null
        return blurTarget.takeIf { it.isAttachedToWindow && it.isShown && web.isAttachedToWindow && web.isShown }
    }

    /** Closed-tabs and other native tool sheets sample the visible normal-tab grid,
     * not the hidden webpage under MenuTabs. The debug sampler remains WebView-only. */
    internal fun visibleToolSheetBackdropTarget(): BlurTarget? {
        if (!allowsToolSheetBackdrop()) return null
        if (menuTabsVisible()) return tabSwitcherController.normalSheetSamplingTarget?.takeIf {
            it.isAttachedToWindow && it.isShown
        }
        return toolSheetBackdropTarget()
    }

    /** Tab đang xem có phải tab riêng tư không; false khi Activity chưa khởi tạo đủ. */
    private fun isActiveTabPrivate(): Boolean =
        browserTabs != null && ::web.isInitialized &&
            tabManager.getForWebView(web)?.isPrivate == true

    override fun onStop() {
        updateThumbnailReuseForeground(false)
        homeAfterIdlePending = false
        explicitStartupRequest = false
        if (!isChangingConfigurations && browserStarted && ::web.isInitialized) {
            val editor = homeIdlePrefs.edit()
            if (isInPictureInPictureMode || (::pipController.isInitialized && pipController.isEntering)) {
                editor.remove("stopped_at")
            } else {
                editor.putLong("stopped_at", System.currentTimeMillis())
            }
            editor.apply()
        }
        if (::pipController.isInitialized) pipController.trace("onStop inPip=$isInPictureInPictureMode entering=${pipController.isEntering}")
        // Đang ở Reader mà vuốt ra màn hình chính: hiện % đã đọc dưới dạng Live Update (chỉ hiển thị, không có nút).
        if (!BrowserLockPolicy.enabled(this) && !isChangingConfigurations && !isActiveTabPrivate() && ReaderSpeechService.status == null) {
            readerModeController?.readingSnapshot()?.let { snapshot ->
                ReaderLiveUpdate.post(this, snapshot.title, snapshot.host, snapshot.percent)
            }
        }
        if (isFullscreenVideoShowing() && !isInPictureInPictureMode && !isChangingConfigurations && !pipController.isEntering) {
            if (SystemClock.uptimeMillis() - lastPipExitUptime < PIP_CLOSE_WINDOW_MS) {
                WebMediaHub.jsRunner?.invoke(mediaJs("pause()"))
            }
            exitFullscreenView()
        }
        orbController?.closeLiveCard(immediate = true)
        super.onStop()
    }

    override fun onUserLeaveHint() {
        if (!BrowserLockPolicy.enabled(this) && isFullscreenVideoShowing()) {
            pipController.markEntering()
            // Sắp tự vào PiP: chặn trang tự thoát toàn màn hình trong lúc cửa sổ mất focus/đổi cỡ (tự hết hạn sau 4s nếu không vào PiP).
            WebMediaHub.jsRunner?.invoke(mediaJs("guard(true, 4000)"))
        }
        super.onUserLeaveHint()
    }

    override fun onPause() {
        updateThumbnailReuseForeground(false)
        webNavigationFade?.cancel()
        if (MenuTabsTrace.ENABLED) closeChromeTrace()
        if (DeveloperTools.ENABLED && ::blurTarget.isInitialized) DeveloperTools.resetBlur(blurTarget)
        gripResumed = false
        gripBackActive = false
        syncAutomaticGrip()
        rotationDiagnostics.stop("activity_pause")
        if (smartGripDelegate.isInitialized()) smartGrip.stop(GripBoundary.ACTIVITY_PAUSE)
        if (::menu.isInitialized) menu.pauseOrganizer()
        screenTranslate?.stop()
        pageTranslate?.stop()
        if (::menu.isInitialized) menu.dismissTranslationBanner()
        browserChoiceMenu?.dismiss()
        readerModeController?.dismissSpeechChoices()
        if (::web.isInitialized) selectionPill.close()
        readerModeController?.closeSelection()
        contextMenuController?.closeVisual()
        contextMenuController?.dismiss(false)
        fullscreenTouchAt = 0L
        if (::web.isInitialized) contextMenuController?.invalidateBridgeGesture(web)
        if (::pipController.isInitialized) pipController.trace("onPause")
        pillBackdropSampler?.pause()
        orbController?.pauseBackdropSampling()
        downloadPromptController?.dismissAll()
        popup.dismissDownloadPrompts()
        if (::store.isInitialized) store.flush()
        if (::web.isInitialized) {
            tabPersistence.enqueueActiveTabSave(web, canCaptureTabContent())
        }
        super.onPause()
        // Reassert after the biometric gate conceals the content, before Recents takes its snapshot.
        updateSecureRecentsAppearance(BrowserLockPolicy.enabled(this))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::web.isInitialized) {
            tabPersistence.enqueueActiveTabSave(web, canCaptureTabContent())
            if (canCaptureTabContent() && !BrowserLockPolicy.enabled(this) && tabManager.getForWebView(web)?.isPrivate != true) {
                browserStartupTrace("Summit save instance state") {
                    web.saveState(outState)
                }
            }
        }
        super.onSaveInstanceState(outState)
    }

    /** Mở Reader Module bằng nội dung trích xuất; WebView gốc và vị trí cuộn được giữ nguyên. */
    private fun requestReaderMode() = openReader(
        null, originRect = if (dockEdge.isSide) LiquidMotionEngine.boundsOnScreen(menuBtn) else null
    )

    /** [origin] khác null (banner gợi ý) thì Reader bung ra từ chính view đó và thu ngược về đó khi thoát. */
    private fun canOpenListeningSpace(): Boolean = !isActivityDestroyed && ::web.isInitialized &&
        !isActiveTabPrivate() && !BrowserLockPolicy.enabled(this) && !isLockUiActive() &&
        (window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) == 0

    private fun showListeningSpace() {
        if (!canOpenListeningSpace()) { toast("Không khả dụng trong phiên được bảo vệ"); return }
        ListeningSpaceSheet(this, d, accent, ::canOpenListeningSpace, ::openListeningItem, ::toast).show()
    }

    private fun openListeningItem(item: ListeningSpaceStore.Item, originRect: android.graphics.RectF?) {
        if (!canOpenListeningSpace() || !ListeningSpaceStore.validUrl(item.url)) return
        if (ListeningSpaceStore.normalized(web.url.orEmpty()) == ListeningSpaceStore.normalized(item.url)) {
            openReader(null, item, originRect)
            return
        }
        tabOperations.openInForeground(item.url, item.title)
        if (!canOpenListeningSpace()) return
        listeningOpen = ListeningOpen(item, web, android.os.SystemClock.elapsedRealtime() + listeningOpenTimeoutMs, originRect)
    }

    private fun openReader(origin: View?, listeningItem: ListeningSpaceStore.Item? = null, originRect: android.graphics.RectF? = null) {
        if (readerModeController?.isActive == true) return
        if (!::web.isInitialized || web.url.isNullOrBlank()) {
            toast("Chưa có trang để đọc")
            readerSuggestion.cancelOpening()
            return
        }
        if (findBarController.isShown) closeFind()
        if (urlBar.hasFocus()) leaveEdit()
        WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.ime())
        suggestionController.hide()
        val sourceWeb = web
        val sourceUrl = sourceWeb.url ?: currentUrl
        sourceWeb.evaluateJavascript(ReaderModeController.EXTRACTION_SCRIPT) { raw ->
            if (isActivityDestroyed || sourceWeb !== web) {
                readerSuggestion.cancelOpening()
                return@evaluateJavascript
            }
            if (listeningItem != null && (!canOpenListeningSpace() || !hasWindowFocus() ||
                ListeningSpaceStore.normalized(sourceWeb.url.orEmpty()) != ListeningSpaceStore.normalized(listeningItem.url))) {
                return@evaluateJavascript
            }
            val article = ReaderModeController.parseJavascriptResult(raw, sourceUrl)
            if (article == null) {
                toast("Trang này chưa có nội dung phù hợp với Reader Mode")
                readerSuggestion.cancelOpening()
            } else {
                val reader = readerModeController ?: return@evaluateJavascript
                reader.show(article, origin, originRect = originRect, onOpened = {
                    if (listeningItem != null && canOpenListeningSpace() && sourceWeb === web &&
                        hasWindowFocus() && ListeningSpaceStore.normalized(sourceWeb.url.orEmpty()) == ListeningSpaceStore.normalized(listeningItem.url)) {
                        reader.playFromListeningSpace(listeningItem.fingerprint)
                    }
                })
            }
        }
    }

    /** Browser chrome chỉ tạm ẩn; Reader không thay WebView, tab hay lịch sử điều hướng. */
    /**
     * Thoát Reader: tiến độ đọc nằm lại trên orb (icon sách + vòng %) cho tới khi tab này sang trang khác hoặc bị đóng.
     * Chỉ lưu tạm trong bộ nhớ; chưa cuộn gì thì không có gì để nhớ.
     */
    private fun onReaderExited(snapshot: ReadingSnapshot, articleUrl: String) {
        if (!::web.isInitialized) return
        // Reader luôn mở trên tab đang xem; không tìm được theo WebView thì dùng tab đang hoạt động.
        val tab = tabManager.getForWebView(web) ?: tabManager.getActive()
        if (tab == null) {
            android.util.Log.w("SummitReader", "onReaderExited: không có tab, bỏ qua")
            return
        }
        // Bảo đảm bảng tin biết tab đang xem là tab này, nếu không sự kiện gắn tabId sẽ bị lọc mất khỏi orb.
        LiveEventHub.setActiveTab(tab.id)
        val key = "reader:${tab.id}"
        // tab.url chỉ cập nhật ở vài thời điểm (onPageFinished, chuyển tab) nên có thể cũ hơn trang đang xem
        // (SPA đổi URL bằng pushState, chuyển hướng...). Dùng URL sống của WebView, tab.url chỉ là dự phòng.
        val currentUrl = web.url ?: tab.url
        // Reader đóng vì đã sang trang khác thì bài không còn là trang đang xem.
        val samePage = articleUrl.isEmpty() || currentUrl.isEmpty() ||
            LiveEventHub.pageKeyOf(articleUrl) == LiveEventHub.pageKeyOf(currentUrl)
        if (!samePage) {
            android.util.Log.d("SummitReader", "onReaderExited: sang trang khác ($articleUrl -> $currentUrl), gỡ sự kiện")
            LiveEventHub.remove(key)
            return
        }
        android.util.Log.d("SummitReader", "onReaderExited: đăng sự kiện $key ${snapshot.percent}%")
        // Chưa cuộn (0%) vẫn hiện: orb báo "bạn đang đọc bài này" với vòng tiến độ trống.
        LiveEventHub.post(
            LiveEvent(
                key = key,
                kind = LiveKind.READER,
                title = snapshot.title,
                subtitle = "${snapshot.percent}%",
                progress = snapshot.percent / 100f,
                tabId = tab.id,
                pageKey = LiveEventHub.pageKeyOf(articleUrl.ifEmpty { currentUrl })
            )
        )
    }

    private fun onReaderVisibilityChanged(active: Boolean) {
        if (smartGripDelegate.isInitialized()) {
            smartGrip.contextChanged(rotation = false)
            if (active) smartGrip.stop() // Landscape Lab remains a browser-only recording.
        }
        syncAutomaticGrip()
        if (dockEdge.isSide) ViewCompat.requestApplyInsets(blurTarget)
        if (active) {
            if (::web.isInitialized) selectionPill.close()
            readerSuggestion.onReaderOpened()
        } else readerSuggestion.onReaderClosed()
        val controller = WindowCompat.getInsetsController(window, root)
        if (active) {
            readerBarWasHidden = barHidden
            val rootInsets = ViewCompat.getRootWindowInsets(root)
            readerStatusWasVisible = rootInsets?.isVisible(WindowInsetsCompat.Type.statusBars()) ?: true
            // Keep navigation gestures available. Reader hides only the status bar;
            // a single Android edge-Back gesture must reach the normal Back dispatcher.
            controller.hide(WindowInsetsCompat.Type.statusBars())

            suggestionController.hide()
            suggestionSurface.visibility = View.GONE
            bar.visibility = View.INVISIBLE
            topFadeController.view.visibility = View.GONE
            bottomFade.visibility = View.GONE
            orbController?.setToolbarAvailable(false)
            orbController?.setTemporarilyHidden(true)
            if (dockEdge.isSide) syncOrbMenuVisibility()
            updateBottomReserve()
        } else {
            ReaderLiveUpdate.cancel(this)
            if (readerStatusWasVisible) controller.show(WindowInsetsCompat.Type.statusBars())
            else controller.hide(WindowInsetsCompat.Type.statusBars())

            suggestionSurface.visibility = View.GONE
            topFadeController.view.visibility = View.VISIBLE
            bottomFade.visibility = View.VISIBLE
            setBarHidden(readerBarWasHidden)
            bar.visibility = if (toolbar.barPresent) View.VISIBLE else View.INVISIBLE
            if (!dockEdge.isSide && toolbar.barPresent) {
                bar.alpha = 0f
                bar.translationY = dp(12).toFloat()
                AnimationSystem.spring(bar, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y, 0f, AnimationSystem.MENU_MORPH)
                AnimationSystem.fade(bar, 1f, AnimationSystem.QUICK)
            }
            updateBarVisibility()
            syncOrbMenuVisibility()

            // The browser address pill appears from the same small capsule that just returned from Reader.
            if (!dockEdge.isSide && toolbar.barPresent && !barHidden) {
                urlPillFrame.alpha = 0f
                urlPillFrame.scaleX = 0.72f
                urlPillFrame.scaleY = 0.82f
                AnimationSystem.spring(urlPillFrame, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_X, 1f, AnimationSystem.MENU_POP_BACK)
                AnimationSystem.spring(urlPillFrame, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_Y, 1f, AnimationSystem.MENU_POP_BACK)
                AnimationSystem.fade(urlPillFrame, 1f, AnimationSystem.QUICK)
            }
        }
        if (!active && updateDockEdge()) applyInsets()
        readerModeController?.updateInsets()
    }

    private fun currentReaderAudio(event: LiveEvent): ReaderSpeechService.Status? {
        if (!canOpenListeningSpace()) return null
        return ReaderSpeechService.status?.takeIf { it.sessionKey == event.key }
    }

    private fun openReaderAudio(event: LiveEvent) {
        val session = currentReaderAudio(event) ?: return
        val url = session.url
        val page = LiveEventHub.pageKeyOf(url)
        if (LiveEventHub.pageKeyOf(web.url.orEmpty()) == page) {
            openReader(null)
            return
        }
        if (!ListeningSpaceStore.validUrl(url)) return
        val source = tabManager.getAll().firstOrNull {
            !it.isPrivate && LiveEventHub.pageKeyOf(it.webView?.url ?: it.url) == page
        }
        if (source != null) {
            activateTab(source)
            if (LiveEventHub.pageKeyOf(web.url.orEmpty()) == page) openReader(null)
        } else {
            tabOperations.openInForeground(url, event.title)
        }
    }

    private fun currentWebMedia(event: LiveEvent): WebMediaInfo? {
        if (isBridgeHostDestroyed() || !::web.isInitialized || browserTabs == null) return null
        val tab = tabManager.getForWebView(web) ?: return null
        val page = LiveEventHub.pageKeyOf(web.url ?: tab.url)
        if (event.key != mediaLiveKey || event.tabId != tab.id || event.pageKey != page) return null
        return webMedia.currentInfo.takeIf {
            it.active && it.sessionKey != null && it.sessionKey == event.media?.sessionKey
        }
    }

    private fun runWebMediaAction(info: WebMediaInfo, action: String, positionMs: Long? = null) {
        val session = org.json.JSONObject.quote(info.sessionKey ?: return)
        val position = positionMs?.let { ",${it.coerceIn(0L, info.durationMs) / 1000.0}" }.orEmpty()
        web.evaluateJavascript(mediaJs("capsule($session,'$action'$position)"), null)
    }

    private fun onLiveMediaAction(snapshot: LiveEvent, action: LiveMediaAction) {
        val event = LiveEventHub.findVisible(snapshot.key)?.takeIf(snapshot::sameActivity) ?: return
        when (event.kind) {
            LiveKind.READER_AUDIO -> {
                val session = currentReaderAudio(event)?.takeUnless { it.preparing } ?: return
                when (action) {
                    LiveMediaAction.Toggle -> ReaderSpeechService.toggle(this, session.sessionKey)
                    is LiveMediaAction.Seek -> if (session.durationMs > 0L) {
                        ReaderSpeechService.seekTo(this, session.sessionKey, action.positionMs)
                    } else Unit
                }
            }
            LiveKind.VIDEO, LiveKind.MUSIC -> {
                val info = currentWebMedia(event) ?: return
                when (action) {
                    LiveMediaAction.Toggle -> runWebMediaAction(info, "toggle")
                    is LiveMediaAction.Seek -> if (info.seekable) runWebMediaAction(info, "seek", action.positionMs) else Unit
                }
            }
            else -> Unit
        }
    }

    private val summitAssistant: SummitAssistantController by lazy {
        SummitAssistantController(
            activity = this,
            store = store,
            density = d,
            isNight = { GlassSystem.isDarkPage() },
            foreground = fg,
            accent = accent,
            isPrivate = { tabManager.isPrivateMode },
            toast = ::toast,
            openUrl = { url -> openLinkInNewTab(url) },
            onAutoNotifyOrb = { key -> orbController?.presentLiveEvent(key) }
        )
    }

    private fun setupOrbMenu() {
        orbController = OrbMenuController(
            pillBaseColor = fg,
            blurTarget = blurTarget,
            rootLayout = root,
            d = d,
            isNight = isNight,
            BOTTOM_BAR_HEIGHT_DP = BOTTOM_BAR_HEIGHT_DP,
            onBack = { goBackAnimated() },
            onForward = { goForwardAnimated() },
            onHome = { load(store.homeUrl) },
            onAssistant = { summitAssistant.show() },
            onLiveMediaAction = ::onLiveMediaAction,
            liveRailCover = toolbar.liveRailCover,
            tabGlassFade = tabGlassFade,
            dockEdge = { dockEdge },
            dockInsets = ::dockInsets,
            onOpenLive = { event ->
                when (event.kind) {
                    LiveKind.DOWNLOAD -> menu.showLiveDownloads()
                    LiveKind.FOOTBALL -> menu.showLiveFootball(event.key)
                    LiveKind.READER -> openReader(null)
                    LiveKind.READER_AUDIO -> openReaderAudio(event)
                    LiveKind.VIDEO, LiveKind.MUSIC -> currentWebMedia(event)?.let { runWebMediaAction(it, "reveal") }
                    LiveKind.ORGANIZER -> menu.showOrganizer()
                    LiveKind.ASSISTANT -> summitAssistant.show()
                }
            }
        )
        toolbar.onPillInkChanged = { color -> orbController?.applyPillInk(color) }
        orbController?.bindTabBackdrop(
            window = window,
            source = { owner ->
                owner.takeIf {
                    it === web && it.parent === blurTarget && tabPresentation.canSample(it) &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                        !isLockUiActive() && overlaysIdle() && contextMenuController?.isShowing != true &&
                        !pageTransition.isRunning && !tabSwipe.isRunning
                }?.let { ambientBottom.takeIf(View::isShown) ?: it }
            },
            trace = if (MenuTabsTrace.ENABLED) { state -> chromeTrace?.orbSample(state) } else null
        )
        orbController?.alignWith(backBtn)
        // Menu ba chấm mở: orb thu vào viên thuốc trước, rồi viên thuốc mới bị menu hút vào.
        orbController?.absorbTarget = {
            // Menu trang nằm đè lên viên thuốc nên orb không thu vào viên thuốc.
            if (!dockEdge.isSide && ::menu.isInitialized && menu.isOpen && !menu.isPageMenu && toolbar.isCreated) {
                LiquidMotionEngine.boundsOnScreen(urlPillFrame)?.let { android.graphics.PointF(it.centerX(), it.centerY()) }
            } else null
        }
        backBtn.visibility = View.INVISIBLE
        backBtn.setOnClickListener(null)
        syncOrbMenuVisibility()
    }

    override fun onDestroy() {
        firstFrameCommitted = false
        cancelActiveThumbnailRequest()
        activeThumbnailScope.close()
        webNavigationFade?.cancel()
        if (MenuTabsTrace.ENABLED) closeChromeTrace()
        dockRecheck?.removeListener()
        dockRecheck = null
        rotationDiagnostics.stop("activity_destroy")
        if (smartGripDelegate.isInitialized()) smartGrip.stop(GripBoundary.ACTIVITY_PAUSE)
        if (summitActionsDelegate.isInitialized()) summitActions.close()
        deferredBrowserOpen.take()
        if (!browserStarted) { super.onDestroy(); return }
        isActivityDestroyed = true
        listeningOpen = null
        getSystemService(DisplayManager::class.java)?.unregisterDisplayListener(dockDisplayListener)
        browserChoiceMenu?.dismiss()
        browserChoiceMenu = null
        tabPresentation.cancel()
        toolbar.setTabGlassFallback(null)
        toolbar.dispose()
        pageTranslate?.destroy()
        pageTranslate = null
        screenTranslate?.destroy()
        screenTranslate = null
        pillBackdropSampler?.destroy()
        pillBackdropSampler = null
        GlassSystem.setPageBackground(null, window.decorView, animate = false, resetPillSample = true)
        if (::menu.isInitialized) menu.destroy()
        contextMenuController?.dismiss(false)
        contextMenuController?.destroyVisual()
        if (::tabSwitcherController.isInitialized) tabSwitcherController.destroy()
        if (::pageTransition.isInitialized) pageTransition.cancelNow()
        if (::tabSwipe.isInitialized) tabSwipe.cancelNow()
        pullRefresh?.destroy()
        pullRefresh = null
        if (::pipController.isInitialized) pipController.close()
        readerModeController?.destroy()
        readerModeController = null
        ReaderLiveUpdate.cancel(this)
        downloadPromptController?.dismissAll()
        downloadPromptController = null
        // Trả lời mọi hộp thoại còn treo (JsResult, quyền) trước khi hủy WebView.
        if (::glassDialog.isInitialized) glassDialog.cancelAll()
        if (::webPermissions.isInitialized) webPermissions.cancelAll()
        popup.close(immediate = true)
        fullscreenVideoController?.destroy()
        webMedia.release(mediaScriptRunner)
        // Gỡ listener và giải phóng toàn bộ WebView sau khi các controller phụ thuộc đã dừng.
        if (::tabWebViewLifecycle.isInitialized && ::web.isInitialized) tabWebViewLifecycle.detachCallbacks(web)

        // Dừng nhận yêu cầu lưu tab mới; các tác vụ ghi đã xếp hàng vẫn được hoàn tất.
        browserTabs?.close()

        // 3. Hủy tất cả Runnable đang chờ trong Handler
        handler.removeCallbacksAndMessages(null)
        if (::suggestionController.isInitialized) suggestionController.destroy()

        // 4. Hủy callbacks
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null

        // 5. Cleanup Orb Menu Controller (gỡ PreDrawListener)
        toolbar.onPillInkChanged = null
        orbController?.destroy()
        orbController = null

        // Destroy every tab WebView last, including views detached in the background.
        // The normal profile remains persistent; the ephemeral private profile is deleted afterward.
        if (::tabWebViewLifecycle.isInitialized) browserTabs?.let { tabWebViewLifecycle.destroyAll(it.tabs) }
        if (::privateProfileManager.isInitialized) privateProfileManager.endSession()

        GlassSystem.unbindForegroundRoot(window.decorView)
        super.onDestroy()
    }


    // ==========================================
    // MULTI-TAB: accessibility + Tab Switcher
    // ==========================================
    private fun updateTabDescription() {
        tabBtn.contentDescription = "Thẻ (${tabManager.count()} đang mở)"
    }


    private lateinit var tabSwitcherController: TabSwitcherController

    private fun openTabSwitcher(animate: Boolean = true) {
        tabSwitcherController.show(animate, origin = tabBtn)
    }
}
