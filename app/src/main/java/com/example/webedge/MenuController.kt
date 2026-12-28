package com.example.webedge

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Animatable
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.Settings
import android.view.autofill.AutofillManager
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.dynamicanimation.animation.DynamicAnimation
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.doOnDetach
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import eightbitlab.com.blurview.BlurTarget
import kotlinx.coroutines.launch

/** Những thứ menu cần hỏi lại Activity; luôn đọc giá trị mới nhất vì chúng đổi theo thời gian. */
internal interface MenuHost {
    val web: WebView
    val currentUrl: String
    val insetTop: Int
    val insetBottom: Int
    val insetLeft: Int
    val insetRight: Int
    val imeBottom: Int
    val dockEdge: DockEdge
    val sideMenuInsets: DockLayout.Insets
    val sideMenuCutouts: List<DockLayout.Box>
    fun setSideRailMenuInputBlocked(blocked: Boolean)
    fun onLandscapeDockChanged(): Boolean
    val isPrivateMode: Boolean
    val activeWebViewPrivate: Boolean?
    val regularActiveWebView: WebView?
    fun clearAllWebsiteData()

    fun toast(msg: String)
    fun load(input: String)
    fun openFind(source: android.graphics.RectF?)
    fun isDesktopMode(): Boolean
    fun toggleDesktopMode()

    /** Cỡ chữ (%) của website đang xem. */
    fun textZoomPercent(): Int
    /** Tăng/giảm một bậc cỡ chữ của website đang xem; trả về phần trăm mới. */
    fun stepTextZoom(delta: Int): Int
    /** Đưa cỡ chữ của website đang xem về 100%; trả về phần trăm mới. */
    fun resetTextZoom(): Int
    /** Dựng lại WebView theo [Store.webDarkMode] (WebView chỉ đọc theme lúc tạo). */
    fun setWebDarkMode(enabled: Boolean)
    /** Mở [url] trong một tab mới (dùng cho menu ba chấm của Lịch sử / Dấu trang). */
    fun openInNewTab(url: String)
}

/**
 * Menu ba chấm: khung kính nổi phía trên nút, gồm trang chính, danh sách (dấu trang/lịch sử),
 * cài đặt và các hộp xác nhận. Mọi trang đổi ngay trong cùng một khung.
 */
// Chiều cao (dp) dải mờ dần ở mép trên và dưới của danh sách trong menu.
private const val EDGE_ZONE_DP = 16

internal class MenuController(
    private val activity: ComponentActivity,
    private val root: FrameLayout,
    private val blurTarget: BlurTarget,
    private val store: Store,
    private val host: MenuHost,
    private val diagnostics: MenuDiagnostics,
    private val menuTabsPanel: MenuTabsPanel? = null,
    private val createBrowserTools: () -> BrowserToolsController,
    private val createOrganizer: () -> SmartOrganizerController,
    private val onOrganizerApplied: () -> Unit,
    private val d: Float,
    private val isNight: () -> Boolean,
    private val fg: Int,
    private val accent: Int,
    private val onVisibilityChanged: () -> Unit = {},
    private val onOpenReader: () -> Unit = {},
    private val onOpenListeningSpace: () -> Unit = {},
    private val onScreenTranslate: (android.graphics.RectF?) -> Unit = {},
    private val onPageTranslate: () -> Unit = {},
    private val isPageTranslated: () -> Boolean = { false },
    private val dialogs: () -> GlassDialogController
) {
    private class Panel(
        val page: LinearLayout,
        val body: LinearLayout,
        val buttons: LinearLayout,
        val widthDp: Int,
        val onBack: (() -> Unit)?,
        val head: LinearLayout,
        val title: TextView
    )

    private var menuLayer: FrameLayout? = null
    private var closingMenuLayer: FrameLayout? = null
    private var menuCard: FrameLayout? = null
    internal val openCard: View? get() = menuCard
    private var menuBackAction: (() -> Unit)? = null
    private var translationBannerLayer: FrameLayout? = null
    private var translationBannerCard: FrameLayout? = null
    private var closingTranslationBanner: FrameLayout? = null
    val isTranslationBannerShowing: Boolean get() = translationBannerLayer != null || closingTranslationBanner != null
    /** Bề rộng (px) của trang menu đang hiển thị; [relayout] dùng để thẻ không tràn ra ngoài lề trái. */
    private var pageWidthPx = 0
    private var menuAnimationStarted = false
    private var toolbarCompact = false
    private var menuWasOpenBeforeCompact = false
    private var compactFallback: CompactFallback? = null
    private val googleAccount = GoogleAccountController(activity, host::toast, dialogs)
    private val googleSync = GoogleSyncController(activity, store, googleAccount, { host.isPrivateMode }, host::toast)

    private val browserTools by lazy(LazyThreadSafetyMode.NONE, createBrowserTools)

    /** Lịch sử / Dấu trang dạng bottom sheet nền đặc (vuốt dòng sang trái để xóa / xem tùy chọn). */
    private val entrySheet by lazy(LazyThreadSafetyMode.NONE) {
        EntryListSheet(
            activity = activity,
            store = store,
            density = d,
            isNight = isNight,
            fgColor = fg,
            accent = accent,
            toast = host::toast,
            openUrl = host::load,
            openInNewTab = host::openInNewTab
        )
    }

    private val notifyMeSheet by lazy(LazyThreadSafetyMode.NONE) {
        NotifyMeSheetController(activity, d, isNight, fg, accent,
            isPrivate = { host.isPrivateMode || host.activeWebViewPrivate == true },
            toast = host::toast, webView = { host.web }, openInNewTab = host::openInNewTab)
    }

    private val echoSheetDelegate = lazy(LazyThreadSafetyMode.NONE) {
        EchoHistorySheet(activity, store, d, isNight, fg, accent, ::canOpenEcho, host::openInNewTab)
    }
    private val echoSheet by echoSheetDelegate

    private fun canOpenEcho(): Boolean =
        !host.isPrivateMode && host.activeWebViewPrivate == false

    fun dismissEchoHistory() {
        if (echoSheetDelegate.isInitialized()) echoSheet.dismiss()
    }

    private val organizerDelegate = lazy(LazyThreadSafetyMode.NONE, createOrganizer)
    private val organizer by organizerDelegate

    private val footballSheet by lazy(LazyThreadSafetyMode.NONE) {
        FootballSheetController(
            activity = activity,
            density = d,
            isNight = isNight,
            foreground = fg,
            accent = accent,
            toast = host::toast
        )
    }

    private val linguaSheet by lazy(LazyThreadSafetyMode.NONE) {
        LinguaSenseSheetController(activity, d, isNight, fg, accent,
            isPrivate = { host.isPrivateMode || host.activeWebViewPrivate != false })
    }

    private data class CompactFallback(
        val translationX: Float,
        val translationY: Float,
        val scaleX: Float,
        val scaleY: Float
    )

    /** Nút đã bấm để mở menu (nút ba chấm): menu bung ra từ đây và thu ngược về đây. */
    var originView: View? = null

    /** Nút menu trang trong viên thuốc địa chỉ: menu trang bung ra từ đây và thu ngược về đây. */
    var pageOriginView: View? = null
    var sideRailView: View? = null

    /** Menu ba chấm (MAIN) hoặc menu trang (PAGE); mỗi loại có nút gốc và nội dung riêng. */
    enum class Kind { MAIN, PAGE }

    private var kind = Kind.MAIN

    /** Nút gốc của lần mở hiện tại ([originView] hoặc [pageOriginView]). */
    private var activeOrigin: View? = null

    /** Menu trang đang mở: không hút viên thuốc/orb vào thẻ, thẻ nằm đè lên viên thuốc. */
    val isPageMenu: Boolean get() = menuLayer != null && kind == Kind.PAGE

    /** Viên thuốc địa chỉ: menu phải rộng đủ để phủ kín nó (không để lộ mép viên thuốc bên trái thẻ). */
    var coverView: View? = null

    // Hai đoạn: (1) orb thu vào viên thuốc, (2) viên thuốc bị thẻ menu trên không hút vào.
    // Thu về: thẻ về lại nút xong thì viên thuốc mới nảy ra, rồi orb nảy ra khỏi viên thuốc.
    private var pillBase: FloatArray? = null
    private var pillAbsorbed = false
    private var pillClipHold: List<ViewGroup>? = null

    /** Tâm (toạ độ màn hình) của thẻ menu đang mở; dùng làm đích dự phòng khi chưa có khung nảy. */
    private fun cardCenterOnScreen(): android.graphics.PointF? {
        val b = menuCard?.let { LiquidMotionEngine.boundsOnScreen(it) } ?: return null
        return android.graphics.PointF(b.centerX(), b.centerY())
    }

    private fun startPillAbsorb(card: View) {
        val pill = coverView ?: return
        if (toolbarCompact || !pill.isShown || pill.alpha < 0.9f) return
        val pillB = LiquidMotionEngine.boundsOnScreen(pill) ?: return
        // Đích là khung nảy trên không (nơi thẻ đang bung ra), theo hướng mũi tên bạn vẽ.
        val air = LiquidMotionEngine.popCenterOnScreen(card) ?: cardCenterOnScreen() ?: return
        val base = floatArrayOf(pill.translationX, pill.translationY, pill.scaleX, pill.scaleY, pill.alpha)
        pillBase = base
        if (pillClipHold == null) pillClipHold = LiquidMotionEngine.holdUnclipped(pill)
        val dx = air.x - pillB.centerX()
        val dy = air.y - pillB.centerY()
        pill.postDelayed({
            // Đóng sớm trong lúc chờ thì bỏ đoạn hút này.
            if (menuCard === card && pillBase === base) {
                pillAbsorbed = true
                AnimationSystem.spring(pill, DynamicAnimation.TRANSLATION_X, base[0] + dx, AnimationSystem.MENU_MORPH)
                AnimationSystem.spring(pill, DynamicAnimation.TRANSLATION_Y, base[1] + dy, AnimationSystem.MENU_MORPH)
                AnimationSystem.scaleTo(pill, base[2] * Constants.ABSORB_SCALE, base[3] * Constants.ABSORB_SCALE, AnimationSystem.MENU_MORPH)
                AnimationSystem.fade(pill, 0f, AnimationSystem.MENU_MORPH)
            }
        }, Constants.PILL_ABSORB_DELAY_MS)
    }

    /** Thẻ đã về lại nút: viên thuốc nảy ra từ nút về chỗ cũ, orb nảy ra khỏi viên thuốc sau đó một nhịp. */
    private fun springPillOut() {
        val pill = coverView
        val b = pillBase
        pillBase = null
        pillAbsorbed = false
        if (pill == null || b == null) {
            releasePillClip()
            return
        }
        val btn = activeOrigin?.let { LiquidMotionEngine.boundsOnScreen(it) }
        val pillB = LiquidMotionEngine.boundsOnScreen(pill)
        AnimationSystem.cancel(pill)
        pill.translationX = b[0] + if (btn != null && pillB != null) btn.centerX() - pillB.centerX() else 0f
        pill.translationY = b[1] + if (btn != null && pillB != null) btn.centerY() - pillB.centerY() else 0f
        pill.scaleX = b[2] * Constants.ABSORB_SCALE
        pill.scaleY = b[3] * Constants.ABSORB_SCALE
        pill.alpha = 0f
        AnimationSystem.spring(pill, DynamicAnimation.TRANSLATION_X, b[0], AnimationSystem.MENU_POP_BACK)
        AnimationSystem.spring(pill, DynamicAnimation.TRANSLATION_Y, b[1], AnimationSystem.MENU_POP_BACK)
        AnimationSystem.scaleTo(pill, b[2], b[3], AnimationSystem.MENU_POP_BACK)
        AnimationSystem.fade(pill, b[4], AnimationSystem.QUICK)
        // Viên thuốc đã nằm trong thanh dưới nên không cần tắt clip nữa.
        releasePillClip()
    }

    /** Menu đã đóng xong: nếu viên thuốc bị hút thì cho nó nảy ra trước, rồi mới trả orb. */
    private fun returnAbsorbed() {
        if (pillAbsorbed) {
            springPillOut()
            root.postDelayed({ onVisibilityChanged() }, Constants.ORB_RETURN_DELAY_MS)
        } else {
            restorePillNow()
            onVisibilityChanged()
        }
    }

    /** Đóng không có animation: trả viên thuốc về nguyên trạng ngay. */
    private fun restorePillNow() {
        val pill = coverView
        val b = pillBase
        pillBase = null
        pillAbsorbed = false
        if (pill != null && b != null) {
            AnimationSystem.cancel(pill)
            pill.translationX = b[0]
            pill.translationY = b[1]
            pill.scaleX = b[2]
            pill.scaleY = b[3]
            pill.alpha = b[4]
        }
        releasePillClip()
    }

    private fun releasePillClip() {
        pillClipHold?.let { LiquidMotionEngine.releaseUnclipped(it) }
        pillClipHold = null
    }

    private fun coverMinWidthPx(): Int {
        if (host.dockEdge.isSide || toolbarCompact || kind == Kind.PAGE) return 0
        val o = activeOrigin?.let { LiquidMotionEngine.boundsOnScreen(it) } ?: return 0
        val c = coverView?.let { LiquidMotionEngine.boundsOnScreen(it) } ?: return 0
        return (o.right - c.left).toInt() + dp(6)
    }

    val isOpen: Boolean get() = menuLayer != null
    val hasClosingMenu: Boolean get() = closingMenuLayer != null

    /** Nút Back của hệ thống: lùi một trang trong menu, hoặc đóng nếu đang ở trang chính. */
    fun handleBack() {
        val back = menuBackAction
        if (back != null) back() else close()
    }


    private fun stylePrimary(view: TextView, color: Int = Color.BLACK) {
        view.setTextColor(color)
        view.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun styleSecondary(view: TextView) {
        view.setTextColor(Color.rgb(82, 82, 88))
        view.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun ripple(): android.graphics.drawable.Drawable = activity.roundedPressBackground(GlassSystem.isDarkPage())


    /**
     * Tên dịch vụ mật khẩu/tự điền hệ thống đang chọn (Google, Bitwarden...); null nếu chưa chọn dịch vụ nào.
     * KHÔNG dùng AutofillManager.hasEnabledAutofillServices(): hàm đó chỉ báo dịch vụ do CHÍNH app gọi cung cấp
     * có đang bật không, nên với Summit luôn false. Phải đọc cài đặt hệ thống:
     * - autofill_service: dịch vụ tự điền cũ (Bitwarden...); giá trị "credential-provider" nghĩa là dùng
     *   nhà cung cấp Credential Manager (Android 14+).
     * - credential_service_primary: "Dịch vụ ưu tiên" ở Cài đặt > Mật khẩu và khóa truy cập (Google...).
     */
    private fun autofillServiceLabel(): String? {
        val resolver = activity.contentResolver
        fun secure(key: String): String? =
            runCatching { Settings.Secure.getString(resolver, key) }.getOrNull()?.takeIf { it.isNotBlank() }

        val autofill = secure("autofill_service")
        val primary = secure("credential_service_primary")
        val credentialMode = autofill == "credential-provider"
        val chosen = (if (credentialMode) null else autofill) ?: primary?.substringBefore(',')
        if (chosen == null) {
            // Không có tên cụ thể: vẫn coi là bật nếu hệ thống báo đã chọn dịch vụ.
            val enabled = credentialMode || runCatching {
                activity.getSystemService(AutofillManager::class.java)?.isEnabled == true
            }.getOrDefault(false)
            return if (enabled) "Đã bật" else null
        }
        val pkg = chosen.substringBefore('/')
        return runCatching {
            val pm = activity.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault("Đã bật")
    }

    /** Mở trang cài đặt chọn dịch vụ mật khẩu/tự điền của hệ thống. */
    private fun openAutofillSettings() {
        val attempts = listOf(Settings.ACTION_CREDENTIAL_PROVIDER, Settings.ACTION_SETTINGS)
        for (action in attempts) {
            val opened = runCatching { activity.startActivity(Intent(action)) }.isSuccess
            if (opened) return
        }
        host.toast("Không mở được cài đặt mật khẩu của hệ thống")
    }

    /** Mở menu; nếu đang mở thì đóng. */
    fun toggle(requested: Kind = Kind.MAIN) {
        dismissTranslationBanner()
        if (menuLayer != null) {
            close()
            return
        }
        discardClosingMenu()
        kind = requested
        activeOrigin = if (requested == Kind.PAGE) pageOriginView else originView
        val sideMenu = host.dockEdge.isSide
        val layer = object : FrameLayout(activity) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
                (!sideMenu || menuLayer === this) && super.dispatchTouchEvent(ev)
        }
        layer.setOnClickListener { close() }

        val card = MenuCardLayout(activity).apply {
            // Vỏ trong suốt cắt góc cho lớp kính bên trong.
            background = GlassSystem.create(GlassSystem.Preset.MENU_CARD, d, isNight())
            clipToOutline = true
            clipChildren = true
            clipToPadding = true
            isClickable = true
            // Lớp kính lớn hơn khung và bị cắt bo góc, nên viền kính vẽ đè lên trên.
            foreground = GlassSystem.createBorder(GlassSystem.Preset.MENU_CARD.radiusDp, d, isNight())
        }

        val glass = GlassSystem.createMenuBackdrop(activity, blurTarget, d, seabedGlass = requested == Kind.MAIN) {
            host.regularActiveWebView
        }
        card.anchoredBackdrop = glass as? MenuGlassBackdropView
        glass.isClickable = false
        glass.isFocusable = false
        // Kính khớp chính xác kích thước thẻ, tránh phần blur chỉ phủ một dải bên phải.
        card.addView(glass, FrameLayout.LayoutParams(-1, -1))

        layer.addView(
            card,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            )
        )
        // Keep the card almost invisible while BlurView draws its first real frame.
        card.alpha = 0.01f


        root.addView(layer, FrameLayout.LayoutParams(-1, -1))
        menuLayer = layer
        menuCard = card
        if (sideMenu) host.setSideRailMenuInputBlocked(true)
        menuAnimationStarted = false
        relayout()
        showMainPage(false)

        fun startMenuAnimation() {
            if (menuCard !== card || menuAnimationStarted) return
            menuAnimationStarted = true
            // Đoạn 1: orb thu vào viên thuốc (orb tự lấy tâm viên thuốc qua absorbTarget).
            onVisibilityChanged()
            val radiusPx = GlassSystem.Preset.MENU_CARD.radiusDp * d
            val morphing = LiquidMotionEngine.open(
                card,
                activeOrigin,
                endCornerRadiusPx = radiusPx,
                springSpec = AnimationSystem.MENU_MORPH,
                // Vỏ kính mờ đặc ngay từ nút (không fade qua kính trong suốt); chỉ nội dung hiện muộn.



                glass = glass,
                contentViews = {
                    (0 until card.childCount).map { card.getChildAt(it) }.filter { it !== glass }
                },
                // Video: chữ đã thấy (nhỏ, co theo thẻ) ngay từ khung thứ 2, nên hiện nội dung sớm.
                contentStart = 0f,
                contentSpan = 0.25f,
                // Video: nút nảy lên (phóng ~1.45x, dời ~30% về phía tâm menu) rồi menu mới nở ra từ đó.
                popScale = if (toolbarCompact) 1f else Constants.MENU_POP_SCALE,
                popTowardTarget = if (toolbarCompact) 0f else Constants.MENU_POP_TOWARD,
                popDelayMs = Constants.MENU_POP_DELAY_MS
            )
            // Đoạn 2: ngay sau đó viên thuốc bị hút vào khung nảy trên không.
            // Menu trang nằm đè lên viên thuốc nên không hút nó (và orb) vào thẻ như menu ba chấm.
            if (morphing && kind == Kind.MAIN && !host.dockEdge.isSide) startPillAbsorb(card)
            if (!morphing) {
                restorePillNow()
                card.pivotX = card.width.toFloat()
                card.pivotY = card.height.toFloat()
                AnimationSystem.enter(card, spec = AnimationSystem.MENU_MORPH)
            }
            syncBlurFor(850)
        }

        // Ép target/BlurView vẽ lại mỗi frame ngay từ lúc thêm thẻ để blur có ảnh thật sớm nhất.
        syncBlurFor(1000)
        // Wait for the attached BlurView to reach its first pre-draw before revealing the card.
        val glassObserver = glass.viewTreeObserver
        if (glassObserver.isAlive) {
            glassObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (glass.viewTreeObserver.isAlive) {
                        glass.viewTreeObserver.removeOnPreDrawListener(this)
                    }
                    // BlurView chỉ có ảnh mờ thật sau khi vẽ xong frame đầu. Chờ thêm 2 nhịp vsync
                    // (thẻ vẫn ẩn ở alpha 0.01) để frame đầu của animation không lộ lớp kính trong.
                    val choreographer = android.view.Choreographer.getInstance()
                    choreographer.postFrameCallback {
                        choreographer.postFrameCallback { startMenuAnimation() }
                    }
                    return true
                }
            })
        }
        // Safety fallback in case a device skips the first pre-draw callback.
        card.postDelayed({ startMenuAnimation() }, 200L)
    }

    /**
     * Đồng bộ menu ba chấm với trạng thái URL Pill. Nếu menu đang mở lúc Pill thu nhỏ,
     * cả thẻ menu morph về Pill; khi Pill mở rộng, thẻ spring bung trở lại đúng trang đang xem.
     */
    fun setToolbarCompact(compact: Boolean, pillAnchor: View) {
        if (toolbarCompact == compact) return
        toolbarCompact = compact
        val layer = menuLayer ?: return
        val card = menuCard ?: return

        if (compact) {
            menuWasOpenBeforeCompact = true
            syncBlurFor(700)
            val retargeted = LiquidMotionEngine.retargetSource(
                card, pillAnchor, hideNewSource = false, sourceScaleX = 0.58f, sourceScaleY = 0.62f
            )
            if (retargeted) {
                // retargetSource khôi phục nút menu gốc trước khi chuyển điểm neo; thẻ đang mở
                // nên nút nguồn phải tiếp tục được giấu trong lúc thẻ thu vào Pill.
                activeOrigin?.let { source ->
                    AnimationSystem.fade(source, 0f, AnimationSystem.QUICK)
                    AnimationSystem.scaleTo(source, AnimationSystem.COLLAPSE_SCALE, spec = AnimationSystem.MENU_MORPH_CLOSE)
                }
            }
            val morphed = retargeted && LiquidMotionEngine.collapseToSource(
                card, AnimationSystem.MENU_MORPH_CLOSE
            ) {
                if (menuLayer === layer && toolbarCompact) layer.visibility = View.GONE
            }
            if (!morphed) {
                LiquidMotionEngine.cancel(card)
                activeOrigin?.let { source ->
                    AnimationSystem.fade(source, 0f, AnimationSystem.QUICK)
                    AnimationSystem.scaleTo(source, AnimationSystem.COLLAPSE_SCALE, spec = AnimationSystem.MENU_MORPH_CLOSE)
                }
                fallbackCollapseToPill(layer, card, pillAnchor)
            }
        } else {
            if (!menuWasOpenBeforeCompact) return
            menuWasOpenBeforeCompact = false
            layer.visibility = View.VISIBLE
            relayout()
            syncBlurFor(900)
            val morphed = LiquidMotionEngine.expandFromSource(
                card, AnimationSystem.MENU_MORPH
            ) {
                if (menuLayer === layer && !toolbarCompact) {
                    activeOrigin?.let { source ->
                        // Nút nguồn có thể đã được scale nhỏ khi toolbar compact; chuẩn hoá hình học
                        // trong lúc còn alpha 0 để lần đóng menu sau này không trả về nút bị teo.
                        AnimationSystem.spring(source, DynamicAnimation.TRANSLATION_X, 0f, AnimationSystem.MENU_MORPH)
                        AnimationSystem.spring(source, DynamicAnimation.TRANSLATION_Y, 0f, AnimationSystem.MENU_MORPH)
                        AnimationSystem.scaleTo(source, 1f, 1f, AnimationSystem.MENU_MORPH)
                        LiquidMotionEngine.retargetSource(card, source, hideNewSource = true)
                    }
                }
            }
            if (!morphed) fallbackExpandFromPill(card)
        }
    }

    private fun fallbackCollapseToPill(layer: FrameLayout, card: View, pillAnchor: View) {
        val cardLoc = IntArray(2)
        val pillLoc = IntArray(2)
        card.getLocationOnScreen(cardLoc)
        pillAnchor.getLocationOnScreen(pillLoc)
        val targetX = card.translationX + pillLoc[0] + pillAnchor.width / 2f - cardLoc[0] - card.width / 2f
        val targetY = card.translationY + pillLoc[1] + pillAnchor.height / 2f - cardLoc[1] - card.height / 2f
        compactFallback = CompactFallback(card.translationX, card.translationY, card.scaleX, card.scaleY)
        AnimationSystem.spring(card, DynamicAnimation.TRANSLATION_X, targetX, AnimationSystem.MENU_MORPH_CLOSE)
        AnimationSystem.spring(card, DynamicAnimation.TRANSLATION_Y, targetY, AnimationSystem.MENU_MORPH_CLOSE)
        AnimationSystem.scaleTo(card, AnimationSystem.COLLAPSE_SCALE, spec = AnimationSystem.MENU_MORPH_CLOSE)
        AnimationSystem.fade(card, 0f, AnimationSystem.MENU_MORPH_CLOSE) {
            if (menuLayer === layer && toolbarCompact) layer.visibility = View.GONE
        }
    }

    private fun fallbackExpandFromPill(card: View) {
        val base = compactFallback ?: CompactFallback(0f, 0f, 1f, 1f)
        AnimationSystem.spring(card, DynamicAnimation.TRANSLATION_X, base.translationX, AnimationSystem.MENU_MORPH)
        AnimationSystem.spring(card, DynamicAnimation.TRANSLATION_Y, base.translationY, AnimationSystem.MENU_MORPH)
        AnimationSystem.scaleTo(card, base.scaleX, base.scaleY, AnimationSystem.MENU_MORPH)
        AnimationSystem.fade(card, 1f, AnimationSystem.QUICK)
        compactFallback = null
    }

    fun resumeOrganizer() { organizer.resume() }
    fun pauseOrganizer() { if (organizerDelegate.isInitialized()) organizer.pause() }

    fun destroy() {
        if (organizerDelegate.isInitialized()) organizer.destroy()
        dismissTranslationBanner()
        discardClosingMenu()
        val layer = menuLayer
        val card = menuCard
        menuLayer = null
        menuCard = null
        menuBackAction = null
        pageWidthPx = 0
        menuAnimationStarted = false
        menuWasOpenBeforeCompact = false
        compactFallback = null
        if (card != null) {
            LiquidMotionEngine.cancel(card)
            AnimationSystem.cancel(card)
        }
        restorePillNow()
        if (layer != null) root.removeView(layer)
        browserTools.dismiss()
        entrySheet.dismiss()
        dismissEchoHistory()
        footballSheet.dismiss()
        notifyMeSheet.dismiss()
        linguaSheet.dismiss()
    }

    /** Deep links from the in-app Live Activity card (not from Android notifications). */
    fun showLiveDownloads() = browserTools.showDownloads()
    fun showLiveFootball(eventKey: String) = footballSheet.show(eventKey)
    fun showSelectedTranslation(text: String, language: String? = null) = linguaSheet.showSmartAction(text, language)
    fun showSelectedCurrency(text: String) = linguaSheet.showSmartAction(text, currency = true)
    fun showSelectedUnit(text: String) = linguaSheet.showUnit(text)
    fun showSelectedCalculation(text: String) = linguaSheet.showCalculation(text)
    fun showSelectedCalendar(text: String) = linguaSheet.showCalendar(text)
    fun showSelectedMaps(text: String) = linguaSheet.showMaps(text)
    fun showSelectedNotes(text: String) = linguaSheet.showNotes(text)

    private fun discardClosingMenu() {
        val layer = closingMenuLayer ?: return
        closingMenuLayer = null
        layer.getChildAt(0)?.let(LiquidMotionEngine::cancel)
        root.removeView(layer)
        restorePillNow()
        host.setSideRailMenuInputBlocked(false)
    }

    fun close(immediate: Boolean = false) {
        if (immediate) discardClosingMenu()
        val layer = menuLayer ?: return
        val card = menuCard
        menuLayer = null
        menuCard = null
        menuBackAction = null
        pageWidthPx = 0
        menuAnimationStarted = false
        menuWasOpenBeforeCompact = false
        compactFallback = null
        if (immediate || card == null) {
            card?.let(LiquidMotionEngine::cancel)
            restorePillNow()
            root.removeView(layer)
            host.setSideRailMenuInputBlocked(false)
            onVisibilityChanged()
            return
        }
        // Menu đã nằm gọn trong Pill thì đóng thẳng lớp đang GONE, tránh fallback exit
        // làm thẻ nhỏ bật ngược ra ngoài khi người dùng nhấn Back trong lúc toolbar compact.
        if (toolbarCompact && layer.visibility != View.VISIBLE) {
            LiquidMotionEngine.cancel(card)
            restorePillNow()
            root.removeView(layer)
            host.setSideRailMenuInputBlocked(false)
            onVisibilityChanged()
            activeOrigin?.let { source ->
                AnimationSystem.scaleTo(source, AnimationSystem.COLLAPSE_SCALE, spec = AnimationSystem.MENU_MORPH_CLOSE)
                AnimationSystem.fade(source, 0f, AnimationSystem.QUICK)
            }
            return
        }
        // Thu hồi: co ngược về nút ba chấm đã bung ra.
        syncBlurFor(600)
        closingMenuLayer = layer
        LiquidMotionEngine.close(card, AnimationSystem.MENU_MORPH_CLOSE) {
            if (closingMenuLayer === layer) closingMenuLayer = null
            root.removeView(layer)
            host.setSideRailMenuInputBlocked(false)
            // Thẻ đã về lại nút: viên thuốc nảy ra trước, orb nảy ra sau.
            returnAbsorbed()
            activeOrigin?.let { source ->
                if (toolbarCompact) {
                    AnimationSystem.scaleTo(source, AnimationSystem.COLLAPSE_SCALE, spec = AnimationSystem.MENU_MORPH_CLOSE)
                    AnimationSystem.fade(source, 0f, AnimationSystem.QUICK)
                } else {
                    AnimationSystem.spring(source, DynamicAnimation.TRANSLATION_X, 0f, AnimationSystem.MENU_MORPH)
                    AnimationSystem.spring(source, DynamicAnimation.TRANSLATION_Y, 0f, AnimationSystem.MENU_MORPH)
                    AnimationSystem.scaleTo(source, 1f, 1f, AnimationSystem.MENU_MORPH)
                    AnimationSystem.fade(source, 1f, AnimationSystem.QUICK)
                }
            }
        }
    }

    // Đặt vị trí khung menu: góc dưới-phải trùng góc dưới-phải của nút ba chấm
    /** Đặt lại vị trí khung menu khi vùng đệm hệ thống (thanh trạng thái, bàn phím) thay đổi. */
    fun relayout() {
        relayoutTranslationBanner()
        val layer = menuLayer ?: return
        val card = menuCard as? MenuCardLayout ?: return
        val top = host.insetTop + dp(12)
        layer.setPadding(0, top, 0, 0)
        val lp = card.layoutParams as FrameLayout.LayoutParams
        val originBounds = activeOrigin?.takeIf { !toolbarCompact }?.let { LiquidMotionEngine.boundsOnScreen(it) }
        val rail = sideRailView?.takeIf { host.dockEdge.isSide }
        if (rail != null && rail.width > 0 && root.width > 0) {
            // Both cards share the rail's outer edge. Their morph origins remain the individual buttons.
            val bounds = DockLayout.Box(rail.left, rail.top, rail.right, rail.bottom)
            val safe = host.sideMenuInsets
            val topLimit = if (kind == Kind.PAGE) minOf(top, bounds.top) else top
            val bottomInset = maxOf(safe.bottom, host.imeBottom)
            val bottomEdge = if (kind == Kind.MAIN && originBounds != null) {
                // Keep the main card's existing vertical space and scrolling capacity.
                val location = IntArray(2).also(root::getLocationOnScreen)
                val floor = bottomInset + dp(8)
                val available = (root.height - topLimit - floor).coerceAtLeast(1)
                val centerY = originBounds.centerY().toInt() - location[1]
                minOf(root.height - floor, centerY + available / 2)
            } else bounds.bottom
            layer.setPadding(0, topLimit, 0, 0)
            val placement = DockLayout.sideMenuCard(host.dockEdge, root.width, root.height,
                pageWidthPx, bounds, safe.copy(top = topLimit, bottom = bottomInset),
                host.sideMenuCutouts, bottomEdge)
            // Anchor the OUTER edge, not the left of the destination rectangle.
            // On the right rail the measured width changes every spring frame.
            // A destination leftMargin would move the whole old card inward first.
            if (host.dockEdge == DockEdge.RIGHT) {
                lp.gravity = Gravity.RIGHT or Gravity.BOTTOM
                lp.leftMargin = 0
                lp.rightMargin = (root.width - placement.left - pageWidthPx).coerceAtLeast(0)
            } else {
                lp.gravity = Gravity.LEFT or Gravity.BOTTOM
                lp.leftMargin = placement.left
                lp.rightMargin = 0
            }
            lp.bottomMargin = placement.bottom
            card.maxHeightPx = placement.maxHeight
            card.layoutParams = lp
            return
        }
        // Clear side-dock margins when returning to portrait.
        lp.gravity = Gravity.RIGHT or Gravity.BOTTOM
        lp.leftMargin = 0
        if (originBounds != null && root.width > 0 && root.height > 0) {
            // Neo góc dưới-phải của thẻ vào đúng góc dưới-phải của nút ba chấm: thẻ mọc lên trên và sang
            // trái, phủ luôn thanh dưới. Khung nút nằm gọn trong khung thẻ nên morph là nút lớn dần thành
            // menu (như iOS 26), không còn cảnh thẻ bay từ nút lên một chỗ khác.
            val rootLoc = IntArray(2)
            root.getLocationOnScreen(rootLoc)
            // Menu trang: nút gốc nhỏ và nằm giữa thanh, nên mép phải thẻ canh theo nút ba chấm (thẻ phủ luôn
            // nút này, không bị lệch trái) và đáy thẻ ngang đáy viên thuốc. Nút menu trang vẫn nằm gọn trong
            // thẻ nên morph là nút lớn dần thành menu.
            val rightRef = if (kind == Kind.PAGE) {
                originView?.let { LiquidMotionEngine.boundsOnScreen(it) } ?: originBounds
            } else originBounds
            val bottomRef = if (kind == Kind.PAGE) {
                coverView?.let { LiquidMotionEngine.boundsOnScreen(it) } ?: originBounds
            } else originBounds
            val right = rootLoc[0] + root.width - rightRef.right
            val bottom = rootLoc[1] + root.height - bottomRef.bottom
            var rightMargin = maxOf(right.toInt(), host.insetRight + dp(8))
            // Các trang con (Lịch sử, Dấu trang, Cài đặt) rộng hơn trang chính. Thẻ neo theo nút ba chấm và mọc
            // sang trái, nên nếu nút cách mép phải hơn ~14dp thì mép trái thẻ tụt sát/vượt lề màn hình và thẻ
            // trông bị lệch trái. Kéo thẻ sang phải vừa đủ để mép trái luôn cách lề tối thiểu 14dp; thẻ vẫn phủ
            // trọn nút gốc nên morph không đổi.
            if (pageWidthPx > 0 && root.width > 0) {
                val maxRight = root.width - host.insetLeft - dp(14) - pageWidthPx
                rightMargin = minOf(rightMargin, maxOf(maxRight, host.insetRight + dp(8)))
            }
            lp.rightMargin = rightMargin
            lp.bottomMargin = maxOf(bottom.toInt() - dp(2), maxOf(host.insetBottom, host.imeBottom) + dp(4))
        } else {
            lp.rightMargin = host.insetRight + dp(14)
            lp.bottomMargin = maxOf(host.insetBottom, host.imeBottom) + dp(10) + dp(Constants.BOTTOM_BAR_HEIGHT_DP) + dp(8)
        }
        val metrics = activity.resources.displayMetrics
        val height = root.height.takeIf { it > 0 } ?: metrics.heightPixels
        val available = (height - top - lp.bottomMargin).coerceAtLeast(1)
        card.maxHeightPx = if (activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            available
        } else minOf(available, (metrics.heightPixels * Constants.MENU_MAX_HEIGHT_FRACTION).toInt())
        card.layoutParams = lp
    }

    // Thay nội dung khung menu bằng một trang khác: thẻ đổi kích thước bằng spring, trang cũ mờ đi, trang mới hiện lên.
    private fun setMenuPage(page: View, widthDp: Int, animate: Boolean) {
        val layer = menuLayer ?: return
        val card = menuCard as? MenuCardLayout ?: return
        val width = root.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        val anchor = activeOrigin?.let(LiquidMotionEngine::boundsOnScreen)
        val maxW = if (host.dockEdge.isSide && kind == Kind.PAGE) {
            (width - host.insetLeft - host.insetRight - dp(16)).coerceAtLeast(1)
        } else if (host.dockEdge.isSide && anchor != null) {
            val location = IntArray(2).also(root::getLocationOnScreen)
            DockLayout.inwardSpace(host.dockEdge, anchor.left.toInt() - location[0],
                anchor.right.toInt() - location[0], host.insetLeft + dp(8), width - host.insetRight - dp(8))
                .minus(dp(8)).coerceAtLeast(1)
        } else (width - dp(28) - host.insetLeft - host.insetRight).coerceAtLeast(1)
        val w = maxOf(minOf(dp(widthDp), maxW), minOf(coverMinWidthPx(), maxW))
        pageWidthPx = w
        // Trang mới có thể rộng hơn trang cũ: đặt lại lề phải ngay để thẻ không tràn sang trái.
        relayout()
        card.dropLeavingPages()
        val oldW = card.width
        val oldH = card.height
        val leaving = (1 until card.childCount).map { card.getChildAt(it) }
        if (animate && oldW > 0 && oldH > 0 && leaving.isNotEmpty()) {
            // Keep both pages on the same resize timeline. No delayed independent
            // fade that can reveal a wider page before the shell has expanded.
            card.holdLeaving(leaving)
            card.addView(page, FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT))
            card.animateSizeFrom(oldW, oldH, incomingPage = page)
            syncBlurFor(900)
        } else {
            if (card.childCount > 1) card.removeViews(1, card.childCount - 1)
            card.addView(page, FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        WindowCompat.getInsetsController(activity.window, layer).hide(WindowInsetsCompat.Type.ime())
    }


    // Kính mờ chụp lại nền mỗi khung hình trong lúc thẻ menu chuyển động (logic nằm ở GlassSystem).
    private val blurSync = GlassSystem.BlurSync(blurTarget)
    private fun syncBlurFor(durationMs: Long) = blurSync.hold(durationMs)

    private fun showMainPage(animate: Boolean = true) {
        val gapColor = Theme.gapColor(isNight())

        val box = LinearLayout(activity)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, dp(8), 0, dp(8))
        val mainRows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val items = if (kind == Kind.MAIN) mainRows else box
        val rowHeight = dp(50)

        fun cell(row: LinearLayout, label: String, path: String, action: () -> Unit) {
            val c = LinearLayout(activity)
            c.orientation = LinearLayout.VERTICAL
            c.gravity = Gravity.CENTER
            c.background = ripple()
            val iv = ImageView(activity)
            iv.setImageDrawable(PathIcon(path, fg))
            c.addView(iv, LinearLayout.LayoutParams(dp(20), dp(20)))
            val t = TextView(activity)
            t.text = label
            t.textSize = 11.5f
            stylePrimary(t)
            t.gravity = Gravity.CENTER
            t.setPadding(0, dp(5), 0, 0)
            c.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            c.setOnClickListener {
                close()
                action()
            }
            AnimationSystem.press(c, Constants.PRESS_SCALE_CELL)
            row.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }

        // closes = true: đóng menu rồi thực hiện; false: mở trang mới ngay trong khung menu
        fun item(label: String, path: String?, closes: Boolean, nebula: Boolean = false, action: (View) -> Unit) {
            val r = LinearLayout(activity)
            r.orientation = LinearLayout.HORIZONTAL
            r.gravity = Gravity.CENTER_VERTICAL
            r.setPadding(dp(22), 0, dp(22), 0)
            r.background = ripple()
            val t = TextView(activity)
            t.text = label
            t.textSize = 15f
            stylePrimary(t)
            r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (nebula) {
                r.addView(makeSenseNebula(animated = false), LinearLayout.LayoutParams(dp(26), dp(26)))
            } else if (path != null) {
                val iv = ImageView(activity)
                iv.setImageDrawable(PathIcon(path, fg))
                r.addView(iv, LinearLayout.LayoutParams(dp(22), dp(22)))
            }
            r.setOnClickListener {
                if (closes) close()
                action(r)
            }
            AnimationSystem.press(r, Constants.PRESS_SCALE_ROW)
            items.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight))
        }

        fun gap(parent: LinearLayout = items) {
            val g = View(activity)
            g.setBackgroundColor(gapColor)
            parent.addView(g, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)))
        }

        if (kind == Kind.PAGE) {
            // Menu trang: thao tác với chính trang đang xem.
            val marked = store.isBookmarked(host.currentUrl)
            val quick = LinearLayout(activity)
            quick.orientation = LinearLayout.HORIZONTAL
            quick.setPadding(dp(8), 0, dp(8), 0)
            cell(quick, "Chia sẻ", Icons.SHARE) { shareUrl() }
            cell(quick, "Dịch", Icons.TRANSLATE) { showTranslationBanner() }
            cell(
                quick,
                if (marked) "Bỏ lưu" else "Lưu trang",
                if (marked) Icons.BOOKMARK else Icons.BOOKMARK_OUTLINE
            ) { toggleBookmark() }
            cell(quick, "Tải lại", Icons.REFRESH) { host.web.reload() }
            box.addView(quick, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(70)))

            gap()
            box.addView(buildTextSizeRow(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))

            gap()
            item("Tìm trong trang", Icons.SEARCH, false) { row ->
                val source = LiquidMotionEngine.boundsOnScreen(row)
                close(immediate = true)
                host.openFind(source)
            }
            item("In / PDF", Icons.PRINT, true) {
                // Chờ thẻ menu thu về xong rồi mới mở hộp thoại in của hệ thống.
                root.postDelayed({ printPage() }, 360L)
            }
            if (!host.isPrivateMode && host.activeWebViewPrivate != true) {
                item("Notify Me", Icons.BELL, true) {
                    if (!showNotifyForActivePage()) notifyMeSheet.showDashboard(host.currentUrl, host.web.title)
                }
            }
            item("Trang web máy tính", if (host.isDesktopMode()) Icons.CHECK else null, true) {
                host.toggleDesktopMode()
            }
            if (DebugDump.enabled(activity)) {
                item("[Debug] Chụp cấu trúc đầu trang", null, true) { DebugDump.run(activity, host.web) }
            }
        } else {
            if (!host.isPrivateMode) {
                val account = googleAccount.profile
                box.addView(buildGoogleAccountRow(account, signedOutLabel = "Tài khoản Google") {
                    showGoogleAccount(account)
                })
                if (RecoveryReminder.due(activity)) {
                    box.addView(TextView(activity).apply {
                        text = activity.getString(R.string.recovery_reminder_due)
                        textSize = 12f
                        styleSecondary(this)
                        setPadding(dp(22), 0, dp(22), dp(8))
                        setOnClickListener { showGoogleAccount(account) }
                    })
                }
                gap(box)
            }
            item("Chế độ đọc", Icons.BOOK_OPEN, true) {
                // Chờ thẻ menu thu về xong rồi mới đưa Reader Module lên trên Browser Module.
                root.postDelayed({ onOpenReader() }, 360L)
            }
            if (!host.isPrivateMode && host.activeWebViewPrivate != true) {
                item("Listening Space", Icons.HEADPHONES, true) {
                    root.postDelayed({ onOpenListeningSpace() }, 360L)
                }
            }
            item("Dấu trang", Icons.BOOKMARK_OUTLINE, true) { entrySheet.show("Dấu trang", "bookmarks") }
            item("Lịch sử", Icons.HISTORY, true) { entrySheet.show("Lịch sử", "history") }
            item("Tải xuống", Icons.DOWNLOAD, true) { browserTools.showDownloads() }
            item("Privacy Dashboard", Icons.SHIELD, true) { browserTools.showPrivacy() }
            item("Visual Sense", null, false, nebula = true) { showVisualSense() }

            gap()
            item("Cài đặt", Icons.TUNE, false) { showSettings() }
        }

        menuBackAction = null
        if (kind == Kind.MAIN) {
            // Account stays fixed above the list. Only five 50dp rows fit in the
            // viewport; the remaining actions are reachable by vertical scrolling.
            // Respect a smaller available height (landscape, insets, accessibility).
            val maxRowsHeight = rowHeight * 5
            val scroll = object : ElasticScrollView(activity) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val limit = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED) {
                        maxRowsHeight
                    } else minOf(maxRowsHeight, View.MeasureSpec.getSize(heightMeasureSpec))
                    super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
                }
            }.apply {
                isFillViewport = false
                isVerticalScrollBarEnabled = false
                addView(mainRows, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        // PageMenu có thêm một hàng In/PDF; cuộn khi chiều cao bị giới hạn.
        val page = if (kind == Kind.PAGE) ElasticScrollView(activity).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            addView(box, FrameLayout.LayoutParams(-1, -2))
        } else box
        setMenuPage(page, 280, animate)
    }

    /** Banner dùng chung vật liệu kính của Toast/DownloadPrompt; chỉ hiện theo thao tác người dùng. */
    private fun showTranslationBanner() {
        if (activity.isFinishing || activity.isDestroyed || !activity.hasWindowFocus()) return
        dismissTranslationBanner()
        val target = host.web
        val url = target.url
        val layer = FrameLayout(activity).apply {
            elevation = dp(24).toFloat()
            setOnClickListener { dismissTranslationBanner(animate = true) }
        }
        val card = GlassSystem.createBannerCard(activity, blurTarget, d, GlassSystem.isDarkPage()).apply {
            // Chạm vào khoảng trống trong banner không được xuyên qua hoặc đóng banner.
            isClickable = true
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
        }
        val heading = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = ImageView(activity).apply {
            setImageDrawable(PathIcon(Icons.TRANSLATE, GlassSystem.pagePrimaryText(Color.WHITE)))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        heading.addView(icon, LinearLayout.LayoutParams(dp(22), dp(22)))
        val title = TextView(activity).apply {
            text = "Chọn chế độ dịch"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            GlassSystem.setGlassTextPalette(this)
            setPadding(dp(10), 0, 0, 0)
        }
        heading.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val cancel = ImageView(activity).apply {
            setImageDrawable(PathIcon(Icons.CLOSE, GlassSystem.pageSecondaryText(Color.WHITE)))
            contentDescription = "Đóng"
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = ripple()
            isFocusable = true
            setOnClickListener { dismissTranslationBanner(animate = true) }
        }
        AnimationSystem.press(cancel, Constants.PRESS_SCALE_CELL)
        heading.addView(cancel, LinearLayout.LayoutParams(dp(48), dp(48)))
        content.addView(heading)

        val rows = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val surfaces = mutableListOf<android.graphics.drawable.GradientDrawable>()
        fun choice(label: String, action: (android.graphics.RectF?) -> Unit): TextView = TextView(activity).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            GlassSystem.setGlassTextPalette(this)
            setPadding(dp(6), dp(8), dp(6), dp(8))
            minHeight = dp(48)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(GlassSystem.pageSheetButtonColor())
                surfaces.add(this)
            }
            isFocusable = true
            setOnClickListener {
                if (translationBannerLayer !== layer || !LiquidMotionEngine.acceptsInput(card)) return@setOnClickListener
                val source = LiquidMotionEngine.boundsOnScreen(it)
                dismissTranslationBanner()
                // Không chạy lựa chọn cũ sau khi đổi tab, điều hướng hoặc rời Activity.
                if (!activity.isFinishing && !activity.isDestroyed && activity.hasWindowFocus() &&
                    host.web === target && target.url == url && target.isAttachedToWindow &&
                    BrowserLockPolicy.allowBrowserWindow(activity)) action(source)
            }
            AnimationSystem.press(this, Constants.PRESS_SCALE_ROW)
        }
        val webChoice = choice(if (isPageTranslated()) "Xem bản gốc" else "Dịch trang web") { onPageTranslate() }
        val screenChoice = choice("Dịch màn hình", onScreenTranslate)
        rows.addView(webChoice, LinearLayout.LayoutParams(0, -2, 1f))
        rows.addView(View(activity), LinearLayout.LayoutParams(dp(8), 1))
        rows.addView(screenChoice, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(rows, LinearLayout.LayoutParams(-1, -2))
        card.addView(content, FrameLayout.LayoutParams(-1, -2))
        layer.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        translationBannerLayer = layer
        translationBannerCard = card
        root.addView(layer, FrameLayout.LayoutParams(-1, -1))
        relayoutTranslationBanner()
        CompactBanner.bind(root, card, { host.dockEdge }, dp(14))
        GlassSystem.observePageTone(card) { color ->
            surfaces.forEach { it.setColor(GlassSystem.pageSheetButtonColor(color)) }
            icon.setImageDrawable(PathIcon(Icons.TRANSLATE, GlassSystem.pagePrimaryText(color)))
            cancel.setImageDrawable(PathIcon(Icons.CLOSE, GlassSystem.pageSecondaryText(color)))
        }
        val origin = if (host.dockEdge.isSide) pageOriginView?.let(LiquidMotionEngine::boundsOnScreen) else null
        if (origin == null) {
            LiquidMotionEngine.enter(card, offsetDp = -64f, preset = LiquidMotionEngine.Preset.BANNER)
        } else {
            card.alpha = 0f
            card.doOnLayout {
                if (translationBannerCard === card) {
                    card.alpha = 1f
                    LiquidMotionEngine.open(card, origin = null, originRect = origin,
                        endCornerRadiusPx = dp(22).toFloat(), glass = card.getChildAt(0),
                        contentViews = { listOf(content) }, preset = LiquidMotionEngine.Preset.BANNER)
                }
            }
        }
    }

    private fun relayoutTranslationBanner() {
        val card = translationBannerCard ?: return
        val lp = card.layoutParams as FrameLayout.LayoutParams
        val system = androidx.core.view.ViewCompat.getRootWindowInsets(root)?.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        lp.topMargin = maxOf(host.insetTop, system?.top ?: 0) + dp(12)
        if (!host.dockEdge.isSide) {
            lp.leftMargin = maxOf(host.insetLeft, system?.left ?: 0) + dp(14)
            lp.rightMargin = maxOf(host.insetRight, system?.right ?: 0) + dp(14)
        }
        card.layoutParams = lp
    }

    fun dismissTranslationBanner(animate: Boolean = false): Boolean {
        // Lifecycle changes and PixelCopy must also clear a previously closing layer.
        val wasClosing = closingTranslationBanner != null
        closingTranslationBanner?.let { old ->
            closingTranslationBanner = null
            root.removeView(old)
        }
        val layer = translationBannerLayer ?: return wasClosing
        val card = translationBannerCard
        translationBannerLayer = null
        translationBannerCard = null
        if (card != null) GlassSystem.removePageToneObserver(card)
        if (animate && card != null && card.isAttachedToWindow) {
            closingTranslationBanner = layer
            LiquidMotionEngine.close(card) {
                if (closingTranslationBanner === layer) closingTranslationBanner = null
                root.removeView(layer)
            }
        } else {
            // Remove before translation callback so PixelCopy never samples this banner.
            card?.let(LiquidMotionEngine::cancel)
            root.removeView(layer)
        }
        return true
    }

    private fun buildGoogleAccountRow(
        account: GoogleAccountProfile?,
        signedOutLabel: String? = null,
        onClick: (() -> Unit)? = null
    ): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(62)
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        val badge = FrameLayout(activity).apply {
            background = ovalDrawable(if (account == null) Color.WHITE else Theme.gapColor(isNight()))
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val picture = ImageView(activity)
        if (account == null) {
            picture.setImageResource(R.drawable.google_sign_in_icon)
            badge.addView(picture, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
        } else {
            val initial = TextView(activity).apply {
                text = account.name.trim().take(1).uppercase()
                textSize = 18f
                gravity = Gravity.CENTER
                stylePrimary(this, GlassSystem.pagePrimaryText(Color.WHITE))
            }
            badge.addView(initial, FrameLayout.LayoutParams(-1, -1))
            picture.scaleType = ImageView.ScaleType.CENTER_CROP
            badge.addView(picture, FrameLayout.LayoutParams(-1, -1))
            picture.doOnAttach {
                val load = activity.lifecycleScope.launch {
                    val image = googleAccount.loadAvatar(account) ?: return@launch
                    picture.setImageBitmap(image)
                    initial.visibility = View.GONE
                }
                picture.doOnDetach { load.cancel() }
            }
        }
        row.addView(badge, LinearLayout.LayoutParams(dp(42), dp(42)))

        val name = TextView(activity).apply {
            text = account?.name ?: signedOutLabel ?: "Đăng nhập bằng Google"
            textSize = 16f
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            stylePrimary(this, GlassSystem.pagePrimaryText(Color.WHITE))
        }
        row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(12)
        })
        if (onClick != null) {
            row.background = ripple()
            row.setOnClickListener { onClick() }
            row.isFocusable = true
            AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
            if (account != null || signedOutLabel != null) {
                val chevron = ImageView(activity).apply {
                    setImageDrawable(PathIcon(Icons.ARROW_FORWARD, GlassSystem.pageSecondaryText(Color.WHITE)))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                row.addView(chevron, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(10) })
            }
        }
        return row
    }

    private fun addRecoveryEntry(panel: Panel) {
        val recoveryButton = panelButton(activity.getString(R.string.recovery_export_button), accent) {
            if (host.isPrivateMode || host.activeWebViewPrivate == true ||
                !BrowserLockPolicy.allowBrowserWindow(activity)) {
                host.toast(activity.getString(R.string.recovery_export_blocked))
                return@panelButton
            }
            if (googleSync.busy) {
                host.toast("Đang đồng bộ")
                return@panelButton
            }
            store.flush()
            close()
            activity.startActivity(Intent(activity, RecoveryArchiveActivity::class.java))
        }
        val recoveryDetail = TextView(activity).apply {
            text = buildString {
                append(RecoveryReminder.description(activity))
                append("\n").append(activity.getString(R.string.recovery_dashboard_description))
            }
            textSize = 12f
            styleSecondary(this)
            setPadding(dp(22), dp(8), dp(22), dp(8))
        }
        panel.body.addView(InlineHelp.wrap(recoveryButton, "Sao lưu", recoveryDetail, dp(44)), LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), dp(12), dp(12), 0)
        })
        if (RecoveryReminder.due(activity)) {
            panel.body.addView(InlineHelp.text(activity, activity.getString(R.string.recovery_reminder_due)))
        }
    }

    /** Dedicated thin menu artwork; notification vectors remain unchanged. */
    private fun makeSenseNebula(animated: Boolean): ImageView = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setImageResource(if (animated) R.drawable.ic_visual_sense_nebula_idle else R.drawable.ic_visual_sense_nebula_orbits)
        imageTintList = android.content.res.ColorStateList.valueOf(
            if (isNight()) Color.rgb(190, 166, 250) else Color.rgb(130, 96, 197)
        )
        if (animated) {
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { (drawable as? Animatable)?.start() }
                override fun onViewDetachedFromWindow(v: View) { (drawable as? Animatable)?.stop() }
            })
        }
    }

    /** Same in-place spring resize and back navigation as the Google account panel. */
    private fun showVisualSense() {
        val panel = makePanel("Visual Sense", null, 340) { showMainPage() }
        panel.body.addView(makeSenseNebula(animated = true), LinearLayout.LayoutParams(dp(72), dp(72)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(2)
            bottomMargin = dp(10)
        })
        fun entry(title: String, description: String, path: String, status: String? = null, action: () -> Unit) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(22), dp(8), dp(18), dp(8))
                background = ripple()
                minimumHeight = dp(48)
            }
            val labels = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(activity).apply { text = title; textSize = 16f; stylePrimary(this) })
                if (status != null) addView(TextView(activity).apply {
                    text = status; textSize = 12f; styleSecondary(this)
                })
            }
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(ImageView(activity).apply {
                setImageDrawable(PathIcon(path, GlassSystem.pagePrimaryText(Color.WHITE)))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(23), dp(23)).apply { marginStart = dp(12) })
            row.setOnClickListener { close(); action() }
            AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
            panel.body.addView(InlineHelp.wrap(row, title, InlineHelp.text(activity, description)), LinearLayout.LayoutParams(-1, -2))
        }
        entry("LiveSense", "Lịch đấu, giải đấu và đội theo dõi", Icons.FOOTBALL) { footballSheet.show() }
        entry("LinguaSense", "Quản lý model ngôn ngữ đã tải", Icons.TRANSLATE) { linguaSheet.showModels() }
        if (canOpenEcho()) {
            entry("Dư âm", "Tìm trong lịch sử duyệt web trên máy", Icons.HISTORY) { echoSheet.show() }
        }
        if (!host.isPrivateMode && host.activeWebViewPrivate != true) {
            entry("Smart Organizer", "Đề xuất nhóm tab bằng AI", Icons.ORGANIZER, organizer.menuStatus()) {
                organizer.show(onOrganizerApplied)
            }
        }
        showPanel(panel)
    }

    private fun showGoogleAccount(account: GoogleAccountProfile?, startSync: Boolean = false, protect: Boolean = false, picker: Boolean = false) {
        if (host.isPrivateMode) return
        val panel = makePanel("Tài khoản Google", null, 340) { showMainPage() }
        if (account == null) {
            panel.body.addView(buildGoogleAccountRow(null) {
                googleAccount.signIn {
                    if (isOpen && !host.isPrivateMode &&
                        menuCard?.let { it.getChildAt(it.childCount - 1) === panel.page } == true) {
                        showGoogleAccount(googleAccount.profile)
                    }
                }
            })
            addRecoveryEntry(panel)
            showPanel(panel)
            return
        }
        panel.body.addView(buildGoogleAccountRow(account))

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), 0, dp(14), 0)
            background = ripple()
            clipChildren = false
            clipToPadding = false
        }
        val label = TextView(activity).apply {
            text = "Đồng bộ lịch sử và dấu trang"
            textSize = 16f
            stylePrimary(this, GlassSystem.pagePrimaryText(Color.WHITE))
        }
        row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        lateinit var syncSwitch: GlassSystem.GlassSwitch
        syncSwitch = GlassSystem.GlassSwitch(activity, d, isNight(), accent, googleSync.enabled()) { enabled ->
            // Công tắc chỉ phản ánh trạng thái thực; không bật khi người dùng hủy OAuth.
            syncSwitch.setCheckedSilently(googleSync.enabled(), true)
            if (googleSync.busy) host.toast("Đang đồng bộ")
            else if (enabled != googleSync.enabled()) showGoogleSyncConfirmation(account, enabled)
        }.apply { contentDescription = "Đồng bộ lịch sử và dấu trang" }
        row.addView(syncSwitch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        row.setOnClickListener { syncSwitch.performClick() }
        AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
        panel.body.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))

        val status = TextView(activity).apply {
            textSize = 12f
            styleSecondary(this)
            setPadding(dp(22), 0, dp(22), dp(8))
        }
        panel.body.addView(status)
        val protectButton = panelButton("Mã hóa bằng Passkey · Thử nghiệm", accent) {
            if (googleSync.busy) host.toast("Đang đồng bộ")
            else showDriveProtection(account)
        }
        panel.body.addView(protectButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        val manageKey = panelButton("Quản lý Passkey", accent) {
            if (googleSync.busy) host.toast("Đang đồng bộ")
            else if (googleAccount.profile == account && !host.isPrivateMode) showDriveKeys(account)
        }
        panel.body.addView(manageKey, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        addRecoveryEntry(panel)
        lateinit var syncNow: View
        fun refreshAccount() {
            val card = menuCard as? ViewGroup ?: return
            if (!isOpen || host.isPrivateMode || googleAccount.profile != account ||
                card.childCount == 0 || card.getChildAt(card.childCount - 1) !== panel.page) return
            val enabled = googleSync.enabled()
            if (syncSwitch.isChecked != enabled) syncSwitch.setCheckedSilently(enabled, true)
            val keyState = googleSync.passkeyState()
            manageKey.visibility = if (keyState != DrivePasskeyState.OFF) View.VISIBLE else View.GONE
            protectButton.visibility = if (keyState == DrivePasskeyState.OFF) View.VISIBLE else View.GONE
            val last = store.syncLastSuccess
            status.text = when {
                googleSync.busy -> "Đang đồng bộ…"
                enabled && ProtectedRecords.failed -> "Lỗi lưu trữ. Kiểm tra trong Privacy Dashboard → Bảo mật."
                enabled && !store.syncHealthy() -> if (googleSync.protectedMode())
                    "Đồng bộ tạm dừng. Nhấn Đồng bộ ngay để kiểm tra nhật ký và dùng Passkey."
                    else "Đồng bộ tạm dừng. Chọn mã hóa hoặc Đồng bộ ngay để kiểm tra nhật ký trước khi tải lên."
                keyState == DrivePasskeyState.INVALID -> "Không đọc được liên kết Passkey. Đồng bộ đã dừng."
                googleSync.protectedMode() && !enabled -> "Đã tắt đồng bộ. Khi bật lại cần Passkey."
                keyState == DrivePasskeyState.PENDING -> "Chưa xác nhận mã hóa. Chọn khóa trong Quản lý Passkey."
                keyState == DrivePasskeyState.DRAFT -> "Đã tạo Passkey. Nhấn Đồng bộ ngay để hoàn tất mã hóa."
                keyState == DrivePasskeyState.BOUND -> "🔒 Đã bảo vệ bằng Passkey · Đồng bộ thủ công\nBản cũ (nếu có) vẫn chưa mã hóa." +
                    if (last > 0) "\nLần đồng bộ cuối: " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(last)) else ""
                !enabled -> "Đồng bộ qua Google Drive đang tắt."
                last > 0 -> "Lần đồng bộ cuối: " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(last))
                else -> "Chưa hoàn tất lần đồng bộ đầu tiên."
            }
            syncNow.visibility = if (enabled) View.VISIBLE else View.GONE
        }
        syncNow = panelButton("Đồng bộ ngay", accent) {
            if (googleSync.busy) host.toast("Đang đồng bộ")
            else {
                googleSync.start(true, ::refreshAccount)
                refreshAccount()
            }
        }
        addButtons(panel, syncNow, panelButton("Đăng xuất", Theme.DANGER_RED) {
            if (googleSync.busy) host.toast("Đang đồng bộ")
            else if (googleSync.enabled()) showGoogleSignOutConfirmation(account)
            else {
                if (!store.disableSync()) host.toast("Không đọc được nhật ký; giữ dữ liệu và liên kết đồng bộ cũ")
                googleAccount.signOut { showMainPage() }
            }
        })
        showPanel(panel)
        if (startSync) googleSync.start(true, ::refreshAccount, protect, picker)
        refreshAccount()
    }

    private fun showDriveKeys(account: GoogleAccountProfile) {
        fun back() = showGoogleAccount(account)
        val p = makePanel("Quản lý Passkey", null, 340) { back() }
        val state = googleSync.passkeyState()
        val enabled = googleSync.enabled()
        fun ready() = !googleSync.busy && !host.isPrivateMode && googleAccount.profile == account &&
            googleSync.enabled() && googleSync.passkeyState() == state
        p.body.addView(TextView(activity).apply {
            text = when {
                state == DrivePasskeyState.INVALID -> "Không đọc được liên kết. Giữ nguyên dữ liệu và Passkey hiện có."
                !enabled -> "Bật lại đồng bộ trong Tài khoản Google để sử dụng Passkey."
                state == DrivePasskeyState.BOUND -> "Đồng bộ ngay dùng lại khóa đã liên kết. Nếu Android chỉ hiện USB hoặc NFC, chọn lại đúng khóa Summit Drive để đồng bộ. Thao tác này không đổi khóa."
                state == DrivePasskeyState.DRAFT -> "Đã tạo khóa nhưng chưa hoàn tất đồng bộ. Chọn lại đúng khóa Summit Drive để tiếp tục."
                else -> "Chọn khóa Summit Drive đã lưu. Nếu được hỏi hai lần, chọn cùng một khóa. Chỉ thiết lập mới nếu chưa có khóa."
            } + "\n\nKhông chọn khóa Lab. Đừng xóa Passkey đang dùng vì có thể mất quyền đọc dữ liệu trên Drive."
            textSize = 14f
            styleSecondary(this)
            setPadding(dp(22), dp(4), dp(22), dp(12))
        })
        if (enabled && state != DrivePasskeyState.INVALID && state != DrivePasskeyState.OFF) {
            p.body.addView(panelButton("Chọn Passkey đã có", accent) {
                if (ready()) showGoogleAccount(account, startSync = true, picker = true)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
            if (state == DrivePasskeyState.PENDING) {
                p.body.addView(panelButton("Thiết lập lần đầu", accent) {
                    if (ready()) showDriveProtection(account)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
            }
        }
        showPanel(p)
    }

    private fun showDriveProtection(account: GoogleAccountProfile) {
        val p = makePanel("Mã hóa thử nghiệm", null, 340) { showGoogleAccount(account) }
        p.body.addView(TextView(activity).apply {
            text = "Hợp nhất lịch sử và dấu trang hiện có trên máy, kể cả từ tài khoản trước, với Drive của tài khoản này. " +
                "Từ khi chọn tiếp tục, máy này chỉ đồng bộ thủ công bằng Passkey, kể cả khi hủy xác thực. " +
                "Bản cũ trên Drive vẫn chưa mã hóa. Hãy tắt đồng bộ trên các bản Summit cũ.\n\n" +
                "Mất Passkey có thể mất quyền mở bản mới. Chưa kiểm chứng khôi phục trên máy khác. " +
                "Hãy xuất bản dự phòng trước và chỉ thử với dữ liệu mẫu."
            textSize = 14f
            styleSecondary(this)
            setPadding(dp(22), dp(4), dp(22), dp(12))
        })
        addButtons(p, panelButton("Hủy", accent) { showGoogleAccount(account) },
            panelButton("Tiếp tục", accent) {
                if (googleSync.busy || googleAccount.profile != account || host.isPrivateMode) return@panelButton
                showGoogleAccount(account, startSync = true, protect = true)
            })
        showPanel(p)
    }

    private fun showGoogleSyncConfirmation(account: GoogleAccountProfile, enable: Boolean) {
        fun back() = showGoogleAccount(account)
        val p = makePanel(if (enable) "Bật đồng bộ?" else "Tắt đồng bộ?", null, 340) { back() }
        val msg = TextView(activity).apply {
            text = if (enable) {
                "Lịch sử và dấu trang web hiện có trên máy sẽ được hợp nhất với Google Drive của tài khoản này, kể cả dữ liệu từ tài khoản trước. Chỉ bật nếu đây là dữ liệu của bạn. Cookie và mật khẩu không được đồng bộ."
            } else {
                "Dữ liệu trên máy và Drive vẫn được giữ. Thay đổi khi tắt đồng bộ, kể cả thao tác xóa, không được gửi sang thiết bị khác. Hãy đồng bộ ngay trước khi tắt nếu muốn gửi thay đổi mới nhất."
            }
            textSize = 14f
            styleSecondary(this)
            setPadding(dp(22), dp(4), dp(22), dp(12))
        }
        p.body.addView(msg)
        addButtons(p, panelButton("Hủy", accent) { back() },
            panelButton(if (enable) "Bật đồng bộ" else "Tắt đồng bộ", if (enable) accent else Theme.DANGER_RED) {
                if (googleSync.busy) { host.toast("Đang đồng bộ"); return@panelButton }
                if (googleAccount.profile != account || host.isPrivateMode) { close(); return@panelButton }
                if (enable) showGoogleAccount(account, startSync = true)
                else {
                    if (!store.disableSync()) {
                        host.toast("Chưa tắt được đồng bộ; nhật ký được giữ nguyên")
                        return@panelButton
                    }
                    back()
                }
            })
        showPanel(p)
    }

    private fun showGoogleSignOutConfirmation(account: GoogleAccountProfile) {
        fun back() = showGoogleAccount(account)
        val p = makePanel("Đăng xuất Google?", null, 340) { back() }
        val msg = TextView(activity).apply {
            text = "Đồng bộ sẽ dừng. Dữ liệu trên máy và Drive vẫn được giữ. Hãy đồng bộ ngay trước khi đăng xuất nếu muốn gửi thay đổi mới nhất."
            textSize = 14f
            styleSecondary(this)
            setPadding(dp(22), dp(4), dp(22), dp(12))
        }
        p.body.addView(msg)
        addButtons(p, panelButton("Hủy", accent) { back() }, panelButton("Đăng xuất", Theme.DANGER_RED) {
            if (googleSync.busy) { host.toast("Đang đồng bộ"); return@panelButton }
            if (googleAccount.profile != account || host.isPrivateMode) { close(); return@panelButton }
            if (!store.disableSync()) host.toast("Không đọc được nhật ký; giữ dữ liệu và liên kết đồng bộ cũ")
            googleAccount.signOut { showMainPage() }
        })
        showPanel(p)
    }

    /**
     * Hàng chỉnh cỡ chữ của menu trang: [A nhỏ] [100%] [A lớn] trong một thanh viên thuốc.
     * Bấm không đóng menu, chữ đổi ngay phía sau; bấm phần trăm để về 100%. Cỡ chữ lưu theo từng website.
     */
    private fun buildTextSizeRow(): View {
        val steps = TextZoomController.STEPS
        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(14), dp(6), dp(14), dp(6))

        val track = LinearLayout(activity)
        track.orientation = LinearLayout.HORIZONTAL
        track.background = pillDrawable(Theme.gapColor(isNight()))

        fun label(text: String, size: Float): TextView {
            val t = TextView(activity)
            t.text = text
            t.textSize = size
            stylePrimary(t)
            t.gravity = Gravity.CENTER
            t.background = ripple()
            AnimationSystem.press(t, Constants.PRESS_SCALE_CELL)
            return t
        }
        val smaller = label("A", 13f)
        val value = label("100%", 14f)
        val larger = label("A", 22f)
        smaller.contentDescription = "Giảm cỡ chữ"
        larger.contentDescription = "Tăng cỡ chữ"
        value.contentDescription = "Đặt lại cỡ chữ"

        fun refresh(percent: Int) {
            value.text = "$percent%"
            smaller.alpha = if (percent <= steps.first()) 0.35f else 1f
            larger.alpha = if (percent >= steps.last()) 0.35f else 1f
        }
        refresh(host.textZoomPercent())
        smaller.setOnClickListener { refresh(host.stepTextZoom(-1)) }
        larger.setOnClickListener { refresh(host.stepTextZoom(1)) }
        value.setOnClickListener { refresh(host.resetTextZoom()) }

        track.addView(smaller, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        track.addView(value, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        track.addView(larger, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        row.addView(track, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return row
    }

    internal fun showNotifyForActivePage(): Boolean {
        if (host.isPrivateMode || host.activeWebViewPrivate == true) return false
        val url = host.currentUrl
        if (NotifyMeDraft.fromPage(url, null) == null) return false
        notifyMeSheet.showForPage(url, host.web.title)
        return true
    }

    private fun toggleBookmark() {
        if (host.isPrivateMode) { host.toast("Không lưu dấu trang từ tab riêng tư"); return }
        if (host.currentUrl.isBlank()) return
        val added = store.toggleBookmark(host.web.title ?: host.currentUrl, host.currentUrl)
        host.toast(if (added) "Đã thêm dấu trang" else "Đã bỏ dấu trang")
    }

    /** In trang đang xem hoặc lưu thành PDF qua hộp thoại in của hệ thống (chọn "Lưu dưới dạng PDF"). */
    private fun printPage() {
        if (host.currentUrl.isBlank()) return
        val view = host.web
        val manager = activity.getSystemService(PrintManager::class.java)
        if (manager == null) {
            host.toast("Máy không hỗ trợ in")
            return
        }
        val name = (view.title?.takeIf { it.isNotBlank() } ?: UrlUtils.shortUrl(host.currentUrl))
            .replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(60).ifBlank { "Summit" }
        runCatching {
            manager.print(name, view.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
        }.onFailure { host.toast("Không in được trang này") }
    }

    private fun shareUrl() {
        if (host.currentUrl.isBlank()) return
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TEXT, host.currentUrl)
        activity.startActivity(Intent.createChooser(i, "Chia sẻ"))
    }


    // ---------------- Các trang trong khung menu ----------------

    private fun makePanel(
        title: String,
        hint: String?,
        widthDp: Int,
        backIcon: String = Icons.ARROW_BACK,
        backDescription: String = "Quay lại",
        headerFade: Boolean = false,
        onBack: (() -> Unit)?
    ): Panel {
        val page = LinearLayout(activity)
        page.orientation = LinearLayout.VERTICAL

        val head = LinearLayout(activity)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.clipChildren = false
        head.clipToPadding = false
        head.setPadding(if (onBack != null) dp(14) else dp(22), dp(12), dp(22), dp(2))
        if (onBack != null) {
            val back = GlassSystem.createGlassIconButton(
                activity, blurTarget, PathIcon(backIcon, GlassSystem.pagePrimaryText(Color.WHITE)), d, isNight(), backDescription,
                liveAffine = true
            )
            back.setOnClickListener { onBack() }
            AnimationSystem.press(back, Constants.PRESS_SCALE_PILL)
            head.addView(back, LinearLayout.LayoutParams(dp(40), dp(40)))
        }
        val t = TextView(activity)
        t.text = title
        t.textSize = 18f
        stylePrimary(t)
        t.setTypeface(null, Typeface.BOLD)
        t.setPadding(if (onBack != null) dp(12) else 0, 0, 0, 0)
        head.addView(t)
        page.addView(head)

        if (hint != null) {
            val h = TextView(activity)
            h.text = hint
            h.textSize = 12f
            styleSecondary(h)
            h.setPadding(dp(22), 0, dp(22), dp(6))
            page.addView(h)
        }

        val body = LinearLayout(activity)
        body.orientation = LinearLayout.VERTICAL
        val scroll = ElasticScrollView(activity)
        // Chừa một dải đệm ở trên và dưới: lúc chưa cuộn, mục đầu và mục cuối không bị mờ; cuộn tới sát mép thì mờ dần.
        scroll.clipToPadding = false
        scroll.setPadding(0, dp(EDGE_ZONE_DP), 0, dp(EDGE_ZONE_DP))
        // headerFade: showList tự áp gradient top fade kiểu Privacy Dashboard (applyHeaderFade).
        if (!headerFade) GlassSystem.installEdgeBlur(scroll, dp(EDGE_ZONE_DP), dp(EDGE_ZONE_DP), dp(7).toFloat(), 0f, 0.9f)
        scroll.addView(body)
        page.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val buttons = LinearLayout(activity)
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.gravity = Gravity.CENTER_VERTICAL
        buttons.setPadding(dp(16), dp(6), dp(16), dp(14))
        // Nút kính phồng 1.12x khi nhấn tràn ~3dp ra ngoài ô 44dp;
        // mặc định ViewGroup clip con vào vùng padding nên viền trên/dưới bị cắt.
        buttons.clipChildren = false
        buttons.clipToPadding = false
        page.addView(buttons)

        return Panel(page, body, buttons, widthDp, onBack, head, t)
    }

    private fun showPanel(p: Panel) {
        menuBackAction = p.onBack
        setMenuPage(p.page, p.widthDp, true)
    }

    // Mỗi nút là một viên kính mờ riêng (bo tròn, có viền), không còn là chữ trần trên nền menu.
    private fun panelButton(text: String, color: Int, onClick: () -> Unit): View {
        val b = GlassSystem.createGlassButton(activity, blurTarget, text, color, d, isNight(), liveAffine = true)
        b.setOnClickListener { onClick() }
        AnimationSystem.press(b, Constants.PRESS_SCALE_PILL)
        return b
    }

    private fun addButtons(p: Panel, left: View?, right: View) {
        val h = dp(44)
        if (left != null) p.buttons.addView(left, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h))
        p.buttons.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        p.buttons.addView(right, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h))
    }

    private fun showList(title: String, key: String, state: MenuEntryListState = MenuEntryListState()) {
        val selecting = state.selecting
        fun reopen() = showList(title, key, state)
        fun exitSelect() {
            state.exitSelection()
            reopen()
        }

        val p = if (selecting) {
            makePanel("Chưa chọn", null, 340, Icons.CLOSE, "Thoát chế độ chọn", headerFade = true) { exitSelect() }
        } else {
            makePanel(title, null, 340, headerFade = true) { showMainPage() }
        }
        val iconColor = GlassSystem.pagePrimaryText(Color.WHITE)
        p.head.setPadding(p.head.paddingLeft, p.head.paddingTop, dp(14), p.head.paddingBottom)
        p.head.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))

        fun visibleItems(): List<Entry> = state.visible { store.list(key) }

        var allItems = emptyList<Entry>()
        var displayedCount = 0
        val chunkSize = 30 // Chỉ tải 30 mục mỗi lần
        val checks = HashMap<String, FrameLayout>()

        fun styleCheck(frame: FrameLayout, on: Boolean) {
            (frame.background as android.graphics.drawable.GradientDrawable).apply {
                setColor(if (on) accent else Color.TRANSPARENT)
                setStroke(dp(2), if (on) accent else Color.rgb(150, 150, 158))
            }
            frame.getChildAt(0).visibility = if (on) View.VISIBLE else View.INVISIBLE
        }

        // Nút "chọn tất cả" (chỉ có ở chế độ chọn): icon vòng rỗng khi chưa chọn hết, vòng đặc khi đã chọn tất cả.
        var selectIcon: SelectGridIcon? = null
        var selectAllButton: View? = null

        fun updateSelectionUi() {
            val n = state.selectionCount
            p.title.text = if (n == 0) "Chưa chọn" else "Đã chọn $n"
            checks.forEach { (url, frame) -> styleCheck(frame, state.isSelected(url)) }
            val everything = state.allSelected(allItems)
            selectIcon?.setFilled(everything)
            selectAllButton?.contentDescription = if (everything) "Bỏ chọn tất cả" else "Chọn tất cả"
        }

        fun buildRow(entry: Entry) {
            val row = LinearLayout(activity)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(22), dp(10), dp(22), dp(10))
            row.background = ripple()
            if (selecting) {
                val frame = FrameLayout(activity)
                frame.background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                }
                frame.addView(ImageView(activity).apply {
                    setImageDrawable(PathIcon(Icons.CHECK, Color.WHITE))
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                }, FrameLayout.LayoutParams(-1, -1))
                styleCheck(frame, state.isSelected(entry.url))
                checks[entry.url] = frame
                row.addView(frame, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(14) })
            }
            val col = LinearLayout(activity)
            col.orientation = LinearLayout.VERTICAL
            val t = TextView(activity)
            t.text = if (UrlUtils.isUrlLike(entry.title, entry.url)) UrlUtils.domain(entry.url) else entry.title
            t.textSize = 15f
            stylePrimary(t)
            t.setSingleLine()
            t.ellipsize = TextUtils.TruncateAt.END
            col.addView(t)
            val u = TextView(activity)
            u.text = UrlUtils.domain(entry.url)
            u.textSize = 12f
            styleSecondary(u)
            u.setSingleLine()
            u.ellipsize = TextUtils.TruncateAt.END
            col.addView(u)
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (selecting) {
                row.setOnClickListener {
                    state.toggle(entry.url)
                    updateSelectionUi()
                }
            } else {
                row.setOnClickListener {
                    close()
                    host.load(entry.url)
                }
                row.setOnLongClickListener {
                    it.parent?.requestDisallowInterceptTouchEvent(true)
                    store.remove(key, entry.url)
                    reopen() // Tải lại trang sau khi xóa (giữ nguyên ô tìm kiếm)
                    true
                }
            }
            AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
            p.body.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun loadMore() {
            val end = minOf(displayedCount + chunkSize, allItems.size)
            for (i in displayedCount until end) {
                buildRow(allItems[i])
            }
            displayedCount = end
        }

        fun fill() {
            p.body.removeAllViews()
            checks.clear()
            displayedCount = 0
            allItems = visibleItems()
            if (allItems.isEmpty()) {
                val empty = TextView(activity)
                empty.text = if (state.query.isBlank()) "Chưa có gì" else "Không tìm thấy"
                empty.textSize = 15f
                styleSecondary(empty)
                empty.setPadding(dp(22), dp(16), dp(22), dp(16))
                p.body.addView(empty)
                return
            }
            loadMore()
            // Nút "Xem thêm" nếu còn ẩn
            if (displayedCount < allItems.size) {
                val moreBtn = TextView(activity)
                moreBtn.text = "Xem thêm ${allItems.size - displayedCount} mục..."
                moreBtn.textSize = 14f
                moreBtn.setTextColor(accent)
                moreBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
                moreBtn.gravity = Gravity.CENTER
                moreBtn.setPadding(dp(22), dp(12), dp(22), dp(12))
                moreBtn.setOnClickListener {
                    p.body.removeView(moreBtn)
                    loadMore()
                    if (displayedCount < allItems.size) {
                        moreBtn.text = "Xem thêm ${allItems.size - displayedCount} mục..."
                        p.body.addView(moreBtn)
                    }
                }
                AnimationSystem.press(moreBtn, Constants.PRESS_SCALE_ROW)
                p.body.addView(moreBtn)
            }
        }

        // Trang thực sự đưa vào khung menu: ở chế độ thường là khung bọc (trang + lớp bắt chạm để thu viên thuốc).
        var content: View = p.page

        if (selecting) {
            // Nút "chọn tất cả / bỏ chọn tất cả": vòng rỗng khi chưa chọn hết, vòng đặc khi đã chọn tất cả.
            val icon = SelectGridIcon(iconColor)
            selectIcon = icon
            val selectAll = GlassSystem.createGlassIconButton(
                activity, blurTarget, icon, d, isNight(), "Chọn tất cả", liveAffine = true
            )
            selectAll.setOnClickListener {
                state.toggleAll(allItems)
                updateSelectionUi()
            }
            AnimationSystem.press(selectAll, Constants.PRESS_SCALE_PILL)
            p.head.addView(selectAll, LinearLayout.LayoutParams(dp(40), dp(40)))
            selectAllButton = selectAll
        } else {
            // Nút ba chấm dùng chung (GlassSearchPill, cùng lớp với bảng tab): nút ba chấm (tròn) → viên thuốc chứa
            // kính lúp + chọn tất cả → thanh tìm kiếm kéo dài tới cạnh nút quay lại.
            val backWidth = dp(40)
            val gapToBack = dp(8)
            val sideInset = dp(14)

            // Đưa tiêu đề vào khung chồng để viên kính nằm đè lên được (kể cả đè lên tiêu đề).
            val headWrap = FrameLayout(activity)
            headWrap.clipChildren = false
            headWrap.clipToPadding = false
            p.page.removeView(p.head)
            headWrap.addView(p.head, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            p.page.addView(headWrap, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            // Chạm ra ngoài khi viên thuốc đang bung thì thu về (lớp này chỉ phủ phần dưới tiêu đề).
            val scrim = View(activity).apply {
                isClickable = true
                visibility = View.GONE
            }
            lateinit var pill: GlassSearchPill
            pill = GlassSearchPill(
                activity = activity,
                blurTarget = blurTarget,
                isNight = isNight(),
                iconColor = iconColor,
                hintText = "Tìm trong ${title.lowercase()}",
                initialQuery = state.query,
                startInSearch = state.searchOpen,
                onQueryChange = { q ->
                    state.query = q
                    fill()
                },
                // Chọn: viên thu về tròn, nút chọn ở lại đúng chỗ nút ba chấm rồi dựng lại trang ở chế độ chọn.
                onSelect = {
                    if (store.list(key).isEmpty()) {
                        host.toast("Chưa có gì để chọn")
                    } else {
                        pill.enterSelectMode {
                            state.enterSelection()
                            reopen()
                        }
                    }
                },
                onSelectAll = {}, // nút chọn tất cả thật nằm ở trang chế độ chọn (dựng lại bằng reopen)
                onSearchProgress = { progress -> p.title.alpha = 1f - (progress * 3f).coerceIn(0f, 1f) },
                onModeChange = { pillOpen, searchOpen ->
                    state.searchOpen = searchOpen
                    scrim.visibility = if (pillOpen) View.VISIBLE else View.GONE
                },
                syncBlur = { ms -> syncBlurFor(ms) },
                liveAffine = true
            )
            state.searchOpen = pill.isSearching
            headWrap.addView(
                pill.view,
                FrameLayout.LayoutParams(pill.restWidthPx, dp(40), Gravity.TOP or Gravity.END).apply {
                    topMargin = p.head.paddingTop
                    marginEnd = sideInset
                }
            )
            pill.setMaxWidth(0) // bề rộng tạm khi dựng lại đang ở thanh tìm kiếm; đo lại chính xác ngay khi có kích thước

            // Chỉ trang quyết định kích thước; lớp bắt chạm bám theo (nếu để MATCH_PARENT thường, lúc nó hiện ra
            // sẽ kéo thẻ menu cao hết cỡ).
            val frame = object : FrameLayout(activity) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val page = getChildAt(0)
                    measureChild(page, widthMeasureSpec, heightMeasureSpec)
                    setMeasuredDimension(page.measuredWidth, page.measuredHeight)
                    val cover = getChildAt(1)
                    val top = (cover.layoutParams as LayoutParams).topMargin
                    cover.measure(
                        MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec((measuredHeight - top).coerceAtLeast(0), MeasureSpec.EXACTLY)
                    )
                }
            }
            frame.addView(p.page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            frame.addView(
                scrim,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    topMargin = p.head.paddingTop + dp(40) + p.head.paddingBottom
                }
            )
            content = frame

            headWrap.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
                if (r - l != oldR - oldL) {
                    pill.setMaxWidth(headWrap.width - p.head.paddingLeft - backWidth - gapToBack - sideInset)
                }
            }

            scrim.setOnClickListener { pill.collapseActions() }

            // Dựng lại khi đang mở ô tìm kiếm trống: giữ con trỏ ở ô để gõ tiếp.
            if (pill.isSearching && state.query.isBlank()) pill.showKeyboard()
        }

        fill()
        if (selecting) {
            updateSelectionUi()
            val delete = panelButton("Xóa", Theme.DANGER_RED) {
                val urls = state.selectedUrls()
                if (urls.isEmpty()) {
                    host.toast("Chưa chọn mục nào")
                } else {
                    store.removeEntries(key, urls.toSet())
                    host.toast("Đã xóa ${urls.size} mục")
                    exitSelect()
                }
            }
            addButtons(p, delete, panelButton("Xong", accent) { exitSelect() })
        } else {
            val left: View? = if (key == "history") {
                panelButton("Xóa tất cả", accent) {
                    store.clearHistory()
                    state.query = ""
                    state.searchOpen = false
                    showList(title, key, state)
                }
            } else null
            addButtons(p, left, panelButton("Xong", accent) { close() })
        }
        applyHeaderFade(p)
        menuBackAction = p.onBack
        setMenuPage(content, p.widthDp, true)
    }

    /**
     * Header (tiêu đề + gợi ý) trong suốt đè lên danh sách, giống Privacy Dashboard: mục cuộn lên chui xuống dưới
     * header và mờ dần theo gradient (blur + veil) ở mép trên. Lúc nghỉ, danh sách nằm đúng chỗ cũ vì phần đệm trên
     * của ScrollView bù đúng chiều cao header (kéo lề trên âm tương ứng), nên kích thước thẻ không đổi.
     */
    private fun applyHeaderFade(p: Panel) {
        val scroll = p.body.parent as? ScrollView ?: return
        val page = p.page
        val basePadTop = scroll.paddingTop
        val lp = scroll.layoutParams as? LinearLayout.LayoutParams ?: return
        // Header vẽ và nhận chạm phía trên danh sách (không có nền nên không đổ bóng).
        for (i in 0 until page.indexOfChild(scroll)) page.getChildAt(i).translationZ = dp(1).toFloat()

        var headerPx = 0
        var lastKey = ""
        scroll.addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
            val w = right - left
            val h = bottom - top
            if (w <= 0 || h <= 0) return@addOnLayoutChangeListener
            v.clipBounds = android.graphics.Rect(0, 0, w, h)
            var headerH = 0
            for (i in 0 until page.indexOfChild(scroll)) headerH += page.getChildAt(i).height
            if (headerH > 0 && headerH != headerPx) {
                headerPx = headerH
                lp.topMargin = -headerH
                v.setPadding(0, headerH + basePadTop, 0, v.paddingBottom)
                v.layoutParams = lp // đo lại; lần layout kế tiếp sẽ áp hiệu ứng
                return@addOnLayoutChangeListener
            }
            val key = "$w x $h x $headerPx"
            if (key == lastKey) return@addOnLayoutChangeListener
            lastKey = key
            GlassSystem.applyMenuHeaderBlur(v, headerPx, dp(EDGE_ZONE_DP), d, isNight())
        }
    }

    private fun showSettings() {
        // Tinh width dong: 80% chieu rong man hinh, toi da 400dp
        val screenWidth = activity.resources.displayMetrics.widthPixels
        val maxWidth = dp(400)
        val dynamicWidth = minOf((screenWidth * 0.8f).toInt(), maxWidth)
        val p = makePanel("Cài đặt", null, (dynamicWidth / d).toInt().coerceAtLeast(240)) { showMainPage() }
        val engines = arrayOf("Google", "Bing", "DuckDuckGo")

        fun addRow(label: String, value: String, labelColor: Int, detail: String? = null, onClick: () -> Unit) {
            val r = LinearLayout(activity)
            r.orientation = LinearLayout.HORIZONTAL
            r.gravity = Gravity.CENTER_VERTICAL
            r.setPadding(dp(22), 0, dp(if (detail == null) 22 else 0), 0)
            r.background = ripple()
            val l = TextView(activity)
            l.text = label
            l.textSize = 16f
            stylePrimary(l, labelColor)
            r.addView(l, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val v = TextView(activity)
            v.text = value
            v.textSize = 14f
            styleSecondary(v)
            v.gravity = Gravity.END
            v.setSingleLine()
            v.ellipsize = TextUtils.TruncateAt.END
            v.maxWidth = dp(if (detail == null) 120 else 76)
            r.addView(v)
            r.setOnClickListener { onClick() }
            AnimationSystem.press(r, Constants.PRESS_SCALE_ROW)
            val item = if (detail == null) r else InlineHelp.wrap(r.apply { minimumHeight = dp(48) }, label, InlineHelp.text(activity, detail))
            p.body.addView(item, LinearLayout.LayoutParams(-1, if (detail == null) dp(52) else -2))
        }

        fun addSwitchRow(label: String, checked: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
            val r = LinearLayout(activity)
            r.orientation = LinearLayout.HORIZONTAL
            r.gravity = Gravity.CENTER_VERTICAL
            r.setPadding(dp(22), 0, dp(if (detail == null) 14 else 0), 0)
            r.background = ripple()
            val l = TextView(activity)
            l.text = label
            l.textSize = 16f
            stylePrimary(l, fg)
            r.addView(l, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val sw = GlassSystem.GlassSwitch(activity, d, isNight(), accent, checked, onChange)
                .apply { contentDescription = label }
            r.addView(sw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            // Chạm vào phần còn lại của hàng cũng đảo công tắc.
            r.setOnClickListener { sw.performClick() }
            AnimationSystem.press(r, Constants.PRESS_SCALE_ROW)
            val item = if (detail == null) r else InlineHelp.wrap(r.apply { minimumHeight = dp(48) }, label, InlineHelp.text(activity, detail))
            p.body.addView(item, LinearLayout.LayoutParams(-1, if (detail == null) dp(52) else -2))
        }

        addRow("Công cụ tìm kiếm", engines[store.searchEngine], fg) { chooseEngine() }
        addSwitchRow("Tầm với thông minh", store.landscapeDockPreference == LandscapeDockPreference.AUTO) { enabled ->
            store.landscapeDockPreference = if (enabled) LandscapeDockPreference.AUTO else LandscapeDockPreference.RIGHT
            host.onLandscapeDockChanged()
        }
        if (MenuTabsTrace.ENABLED && menuTabsPanel != null &&
            !host.isPrivateMode && host.activeWebViewPrivate == false) {
            addRow("Chẩn đoán MenuTabs", menuTabsPanel.status(), fg) {
                close()
                menuTabsPanel.show()
            }
        }
        // Keep developer tools exclusive to Debug.
        if (DeveloperTools.ENABLED) {
            addRow("Test Live Update", "DEMO", fg) { showNotifyMeProbe() }
            addRow("Rotation Lab", if (diagnostics.rotationRecording()) "ĐANG ĐO" else "DEBUG", fg) { showRotationLab() }
            addRow("Smart Grip Lab", if (diagnostics.gripStatus().recording) "ĐANG ĐO" else "LAB", fg) { showSmartGripLab() }
            // Selection Lab is declared and compiled only in the debug source set.
            addRow("Selection Lab", "DEBUG", fg) { openSelectionLab() }
            addRow("Rendering V7", "A/B", fg) { DeveloperTools.showBlurLab(blurTarget) { close() } }
        }

        val autofillLabel = autofillServiceLabel()
        addRow("Mật khẩu & tự điền", autofillLabel ?: "Chưa bật", fg, detail = if (autofillLabel == null) {
            "Chọn trình quản lý mật khẩu của máy (Google, Bitwarden...) để Summit tự điền và lưu mật khẩu. Tab riêng tư không dùng tự điền."
        } else {
            "Mật khẩu do $autofillLabel quản lý, Summit không lưu mật khẩu. Tab riêng tư không dùng tự điền."
        }) { openAutofillSettings() }

        addSwitchRow("Gợi ý chế độ đọc cho bài báo", store.readerHintEnabled) { enabled ->
            store.readerHintEnabled = enabled
        }

        addSwitchRow("Chế độ tối", store.webDarkMode, detail = "Chỉ những web có giao diện tối mới đổi màu; web khác giữ nguyên để không bị đen chữ trên nền đen.") { enabled ->
            store.webDarkMode = enabled
            // Chờ công tắc nảy xong rồi mới dựng lại WebView (việc này nặng và tải lại trang).
            root.postDelayed({ host.setWebDarkMode(enabled) }, 320L)
            host.toast(if (enabled) "Đã bật chế độ tối, trang sẽ tải lại" else "Đã tắt chế độ tối, trang sẽ tải lại")
        }
        addButtons(p, panelButton("Xóa dữ liệu app", Theme.DANGER_RED) { confirmClear() }, panelButton("Xong", accent) { close() })
        showPanel(p)
    }


    private fun showRotationLab() {
        val recording = diagnostics.rotationRecording()
        val hasReport = diagnostics.rotationHasReport()
        val p = makePanel("Rotation Lab", null, 340) { showSettings() }
        fun paragraph(value: String, primary: Boolean = false) {
            val t = TextView(activity).apply {
                text = value
                textSize = if (primary) 15f else 13f
                setPadding(dp(20), dp(8), dp(20), dp(8))
            }
            if (primary) stylePrimary(t, fg) else styleSecondary(t)
            p.body.addView(t, LinearLayout.LayoutParams(-1, -2))
        }
        fun action(label: String, onClick: () -> Unit) {
            val b = panelButton(label, accent, onClick)
            p.body.addView(b, LinearLayout.LayoutParams(-1, dp(44)).apply {
                setMargins(dp(18), dp(4), dp(18), dp(4))
            })
        }
        paragraph(if (recording) "Đang đo · hãy dừng trước khi xuất" else if (hasReport) "Đã dừng · có báo cáo" else "Chưa bắt đầu đo", true)
        paragraph("Xoay dọc/ngang hai phía, nghỉ ít nhất 2 giây giữa mỗi lần. Thử cuộn để đóng/mở Rail. Máy đo tự dừng khi app xuống nền; kết quả tạm giữ trong RAM.")
        if (recording) {
            action("Dừng đo") { diagnostics.stopRotationRecording(); showRotationLab() }
            action("Tiếp tục thử nghiệm") { close() }
        } else {
            if (hasReport) {
                action("Xuất TXT") { diagnostics.exportRotationReport() }
                action("Sao chép báo cáo") { diagnostics.copyRotationReport() }
                paragraph(diagnostics.rotationSummary(), true)
            }
            action(if (hasReport) "Đo lại (xóa kết quả cũ)" else "Bắt đầu đo") {
                if (diagnostics.startRotationRecording()) {
                    close()
                    host.toast("Đang đo · quay lại Rotation Lab để dừng")
                } else host.toast("Không thể bắt đầu đo")
            }
        }
        paragraph("Chỉ đo callback và frame của app, không đo chính xác thời điểm WindowManager chụp hoặc kết thúc xoay.")
        addButtons(p, null, panelButton("Xong", accent) { close() })
        showPanel(p)
    }

    private fun showSmartGripLab() {
        val status = diagnostics.gripStatus()
        val panel = makePanel("Smart Grip Lab", null, 340) { showSettings() }
        fun paragraph(message: String) {
            panel.body.addView(TextView(activity).apply {
                text = message
                textSize = 13f
                styleSecondary(this)
                setPadding(dp(20), dp(8), dp(20), dp(8))
            }, LinearLayout.LayoutParams(-1, -2))
        }
        fun action(label: String, onClick: () -> Unit) {
            panel.body.addView(panelButton(label, accent, onClick), LinearLayout.LayoutParams(-1, dp(44)).apply {
                setMargins(dp(18), dp(4), dp(18), dp(4))
            })
        }
        fun choose(label: String, selected: Boolean, value: GripCondition) {
            panel.body.addView(createChoiceRow(activity, d, label, selected) {
                diagnostics.setGripCondition(value)
                showSmartGripLab()
            }, LinearLayout.LayoutParams(-1, dp(48)))
        }
        fun start(new: Boolean) {
            if (diagnostics.startGripRecording(new)) {
                close()
                host.toast("Đang đo · vuốt dọc trong trang khi xoay ngang")
            } else host.toast("Không thể bắt đầu đo · hãy dùng tab thường")
        }

        paragraph(if (status.recording) "Đang đo" else if (status.samples > 0) "Đã dừng" else "Chưa có mẫu")
        paragraph("${status.accepted}/${status.samples} phiếu hợp lệ · quyết định ${status.prediction.label}" +
            "\nDock mô phỏng ${status.simulatedDock.label} · ${status.applied} lần đổi")
        diagnostics.gripLiveReading()?.let { initial ->
            val live = TextView(activity).apply {
                text = initial
                textSize = 13f
                styleSecondary(this)
                setPadding(dp(20), dp(8), dp(20), dp(8))
            }
            panel.body.addView(live)
            live.post(object : Runnable {
                override fun run() {
                    if (!live.isAttachedToWindow || !live.isShown) return
                    val reading = diagnostics.gripLiveReading() ?: return
                    if (live.text != reading) live.text = reading
                    live.postDelayed(this, 250)
                }
            })
        }
        if (status.recording) {
            action("Dừng đo") { diagnostics.stopGripRecording(); showSmartGripLab() }
            action("Tiếp tục thử nghiệm") { close() }
        } else {
            if (status.samples > 0) {
                action("Xuất TXT") { diagnostics.exportGripReport() }
                if (!status.limited) action("Ghi tiếp vào báo cáo") { start(new = false) }
            }
            action(if (status.samples > 0) "Đo phiên mới (xóa mẫu cũ)" else "Bắt đầu đo") { start(new = true) }
        }
        if (status.limited) paragraph("Đã đạt giới hạn bộ nhớ. Có thể xuất báo cáo hoặc bắt đầu phiên mới.")
        paragraph("Nhãn tay")
        GripLabel.entries.forEach { hand ->
            choose(hand.label, status.condition.hand == hand, status.condition.copy(hand = hand))
        }
        val fixedDock = diagnostics.gripFixedDock()
        paragraph("Nhãn dock đang cố định · cài đặt hiện tại ${fixedDock.label}")
        listOf(GripSide.LEFT, GripSide.RIGHT).forEach { side ->
            choose(side.label, status.condition.dock == side, status.condition.copy(dock = side))
        }
        paragraph("Để đo với dock thật ở cạnh khác, đổi vị trí thanh công cụ trong Cài đặt rồi cập nhật nhãn." +
            " Lab ghi riêng vị trí thật và nhãn. Dữ liệu ở trong RAM cho đến khi bạn xuất TXT.")
        addButtons(panel, null, panelButton("Xong", accent) { close() })
        showPanel(panel)
    }

    private fun openSelectionLab() {
        if (!DeveloperTools.ENABLED) return
        // Use an explicit component name: the Activity class does not exist in release builds.
        val intent = Intent().setClassName(activity, "com.example.webedge.NativeSelectionLabActivity")
        try {
            activity.startActivity(intent)
            close()
        } catch (_: android.content.ActivityNotFoundException) {
            host.toast("Selection Lab không có trong bản cài này")
        } catch (_: SecurityException) {
            host.toast("Không thể mở Selection Lab")
        }
    }

    private fun showNotifyMeProbe() {
        if (!DeveloperTools.ENABLED) return
        dialogs().showStyled("Notify Me – Live Update test",
            NotifyMeLiveUpdateProbe.status(activity) +
                "\n\nThông báo mẫu không tự hết hạn. Xem ngay mô phỏng chuẩn bị 3 giây, tắt mạng để thử trạng thái gián đoạn. Xem sau lưu mẫu. Không gửi request.",
            "Gửi mẫu", "Đóng", neutral = "Hủy mẫu", onNeutral = { NotifyMeLiveUpdateProbe.cancel(activity) }) { confirmed ->
            if (confirmed) {
                if (activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4202)
                    host.toast("Cấp quyền rồi bấm Gửi mẫu lại")
                } else {
                    host.toast(NotifyMeLiveUpdateProbe.post(activity))
                    close()
                }
            }
        }
    }

    private fun chooseEngine() {
        val p = makePanel("Công cụ tìm kiếm", null, 340) { showSettings() }
        val names = arrayOf("Google", "Bing", "DuckDuckGo")
        for (i in names.indices) {
            val r = LinearLayout(activity)
            r.orientation = LinearLayout.HORIZONTAL
            r.gravity = Gravity.CENTER_VERTICAL
            r.setPadding(dp(22), 0, dp(22), 0)
            r.background = ripple()
            val l = TextView(activity)
            l.text = names[i]
            l.textSize = 16f
            stylePrimary(l)
            r.addView(l, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (store.searchEngine == i) {
                val ic = ImageView(activity)
                ic.setImageDrawable(PathIcon(Icons.CHECK, accent))
                r.addView(ic, LinearLayout.LayoutParams(dp(22), dp(22)))
            }
            r.setOnClickListener {
                store.searchEngine = i
                showSettings()
            }
            AnimationSystem.press(r, Constants.PRESS_SCALE_ROW)
            p.body.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        }
        addButtons(p, null, panelButton("Xong", accent) { close() })
        showPanel(p)
    }

    private fun confirmClear() {
        val p = makePanel("Xóa dữ liệu app?", null, 340) { showSettings() }
        val msg = TextView(activity)
        msg.text = "Xóa toàn bộ lịch sử, cookie, bộ nhớ đệm, quyền trang web đã nhớ và mọi dữ liệu khác của Summit. Hành động này không thể hoàn tác."
        msg.textSize = 14f
        styleSecondary(msg)
        msg.setPadding(dp(22), dp(4), dp(22), dp(12))
        p.body.addView(msg)
        addButtons(
            p,
            panelButton("Hủy", accent) { showSettings() },
            panelButton("Xóa", Theme.DANGER_RED) {
                host.clearAllWebsiteData()
                close()
                host.toast("Đã xóa dữ liệu")
            }
        )
        showPanel(p)
    }
}
