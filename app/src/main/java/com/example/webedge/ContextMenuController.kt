package com.example.webedge

import android.app.Activity
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.doOnLayout
import eightbitlab.com.blurview.BlurTarget
import org.json.JSONObject
import org.json.JSONTokener
import java.util.WeakHashMap


/**
 * Chạy từ đầu tài liệu. Long press lên liên kết/ảnh làm WebView bắt đầu kéo-thả
 * (hiện "bóng" chứa chữ + URL) nên onLongClick không bao giờ được gọi, nhất là với
 * kết quả Google (thẻ <a> bọc cả khối). Tắt kéo-thả cho a/img và bắt sự kiện
 * contextmenu để lấy đúng liên kết/ảnh tại điểm chạm.
 */
internal const val LONG_PRESS_JS = """
(function(){
if (window.__summitLongPress) return;
window.__summitLongPress = true;
try {
  var st = document.createElement('style');
  st.textContent = 'a,img{-webkit-user-drag:none !important;-webkit-touch-callout:none !important;}';
  (document.head || document.documentElement).appendChild(st);
} catch (e) {}
document.addEventListener('contextmenu', function(e){
  try {
    var t = e.target;
    if (!e.isTrusted || !t || !t.closest || !window.EdgeBridge || !EdgeBridge.longPress) return;
    var img = t.closest('img');
    var a = t.closest('a[href]');
    var imgUrl = img ? (img.currentSrc || img.src || '') : '';
    var linkUrl = a ? (a.href || '') : '';
    if (!imgUrl && !linkUrl) return;
    e.preventDefault();
    EdgeBridge.longPress(linkUrl, imgUrl, e);
  } catch (err) {}
}, true);
})();
"""

/** Safari-like long-press menu for links, images and page actions. */
class ContextMenuController(
    private val activity: Activity,
    private val root: FrameLayout,
    private val blurTarget: BlurTarget,
    private val density: Float,
    private val isNight: () -> Boolean,
    private val foreground: Int,
    private val onOpenLink: (String) -> Unit,
    private val onCopy: (String) -> Unit,
    private val onShare: (String) -> Unit,
    private val onDownloadImage: (String) -> Unit,
    private val onOpenLinkInBackground: (String) -> Unit,
    private val onFind: () -> Unit,
    private val isCurrentWebView: (WebView) -> Boolean,
    private val isPrivateWebView: (WebView) -> Boolean,
    private val dialogs: () -> GlassDialogController
) {
    private val visual = VisualIntelligenceController(
        activity,
        isCurrent = { target -> isCurrentWebView(target.web) && target.web.url == target.page },
        isPrivate = { target -> isPrivateWebView(target.web) },
        dialogs = dialogs
    )
    private var layer: FrameLayout? = null
    private var card: FrameLayout? = null
    private var touchX = 0f
    private var touchY = 0f
    private var touchWebX = 0f
    private var touchWebY = 0f
    private var hitResolutionToken = 0
    private var touchSequence = 0
    private var domTargetSequence = -1
    private var domTarget: DomTarget? = null
    private var lastShownAt = 0L
    private val bridgeGestures = WeakHashMap<WebView, BridgeTouch>()
    private val bridgeTouchSlop = ViewConfiguration.get(activity).scaledTouchSlop * 1.5f
    val isShowing: Boolean get() = layer != null

    private data class DomTarget(
        val linkUrl: String,
        val imageUrl: String,
        val isDirectImage: Boolean,
        val isAnchor: Boolean
    )


    fun invalidateBridgeGesture(view: WebView) {
        bridgeGestures.remove(view)
    }

    /** Attach to each WebView. Returning false from touch preserves native scrolling/selection. */
    fun attach(webView: WebView) {
        webView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    bridgeGestures[webView] = BridgeTouch(event.eventTime, event.x, event.y)
                    val sequence = ++touchSequence
                    domTargetSequence = sequence
                    domTarget = null
                    touchWebX = event.x
                    touchWebY = event.y
                    val rootLocation = IntArray(2)
                    val webLocation = IntArray(2)
                    root.getLocationOnScreen(rootLocation)
                    webView.getLocationOnScreen(webLocation)
                    touchX = webLocation[0] - rootLocation[0] + event.x
                    touchY = webLocation[1] - rootLocation[1] + event.y

                    // Chuẩn bị hit-test DOM từ đầu cử chỉ. Khi WebView báo UNKNOWN_TYPE
                    // ở thời điểm long-press, dữ liệu này thường đã sẵn sàng mà không
                    // cần chặn thao tác chọn chữ mặc định.
                    // MotionEvent coordinates are physical pixels; elementFromPoint expects
                    // CSS pixels. Convert through both display density and the current page zoom.
                    val cssScale = cssCoordinateScale(webView)
                    val cssX = touchWebX / cssScale
                    val cssY = touchWebY / cssScale
                    val script = """
                        (function() {
                            var el = document.elementFromPoint($cssX, $cssY);
                            if (!el) return {linkUrl:"", imageUrl:"", isDirectImage:false};
                            var tag = (el.tagName || "").toLowerCase();
                            var img = tag === "img" ? el : null;
                            var anchor = el.closest ? el.closest("a") : null;
                            return {
                                linkUrl: anchor ? (anchor.href || anchor.getAttribute("href") || "") : "",
                                imageUrl: img ? (img.currentSrc || img.src || "") : "",
                                isDirectImage: !!img,
                                isAnchor: !!anchor
                            };
                        })();
                    """.trimIndent()
                    runCatching {
                        webView.evaluateJavascript(script) { result ->
                            if (sequence != touchSequence || domTargetSequence != sequence) return@evaluateJavascript
                            val info = runCatching { JSONObject(result.orEmpty()) }.getOrNull()
                                ?: runCatching {
                                    val decoded = JSONTokener(result.orEmpty()).nextValue() as? String
                                    decoded?.let { JSONObject(it) }
                                }.getOrNull()
                            domTarget = info?.let {
                                DomTarget(
                                    linkUrl = it.optString("linkUrl").orEmpty(),
                                    imageUrl = it.optString("imageUrl").orEmpty(),
                                    isDirectImage = it.optBoolean("isDirectImage", false),
                                    isAnchor = it.optBoolean("isAnchor", false)
                                )
                            }
                        }
                    }
                }
                MotionEvent.ACTION_MOVE -> bridgeGestures[webView]?.move(event.x, event.y, bridgeTouchSlop)
                MotionEvent.ACTION_UP -> bridgeGestures[webView]?.apply {
                    move(event.x, event.y, bridgeTouchSlop)
                    release(event.eventTime)
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> invalidateBridgeGesture(webView)
            }
            false
        }
        webView.setOnLongClickListener { view ->
            if (android.os.SystemClock.uptimeMillis() - lastShownAt < 600L) return@setOnLongClickListener true
            val targetWebView = view as? WebView ?: return@setOnLongClickListener false
            val hit = targetWebView.hitTestResult ?: return@setOnLongClickListener false
            val extra = hit.extra.orEmpty().takeIf { isWebUrl(it) }

            // SRC_IMAGE_ANCHOR_TYPE là liên kết có chứa ảnh, không đồng nghĩa
            // với việc ngón tay đang chạm trực tiếp vào ảnh. Hỏi DOM đúng tọa độ
            // để phân biệt chữ trong thẻ liên kết với chính thẻ <img>.
            if (hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                val linkUrl = extra ?: return@setOnLongClickListener false
                resolveLinkedImageHit(targetWebView, linkUrl)
                return@setOnLongClickListener true
            }

            val actions = when (hit.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE,
                WebView.HitTestResult.ANCHOR_TYPE -> {
                    val linkUrl = extra ?: return@setOnLongClickListener false
                    linkActions(linkUrl)
                }
                WebView.HitTestResult.IMAGE_TYPE -> {
                    val imageUrl = extra ?: return@setOnLongClickListener false
                    showImage(targetWebView, imageUrl)
                    return@setOnLongClickListener true
                }
                WebView.HitTestResult.PHONE_TYPE,
                WebView.HitTestResult.EMAIL_TYPE,
                WebView.HitTestResult.GEO_TYPE -> {
                    if (hit.extra.isNullOrBlank()) return@setOnLongClickListener false
                    listOf(Action("Sao chép", Icons.COPY) { onCopy(hit.extra.orEmpty()) })
                }
                WebView.HitTestResult.UNKNOWN_TYPE -> {
                    // Một số trang dùng anchor JavaScript/không có href chuẩn khiến WebView
                    // trả UNKNOWN_TYPE. Dùng kết quả DOM đã lấy từ ACTION_DOWN để vẫn bắt
                    // được liên kết mà không chiếm long-press trên văn bản thông thường.
                    val target = domTarget.takeIf { domTargetSequence == touchSequence }
                        ?: return@setOnLongClickListener false
                    val imageUrl = target.imageUrl.takeIf { target.isDirectImage && isWebUrl(it) }
                    val linkUrl = target.linkUrl.takeIf { isWebUrl(it) }
                    when {
                        imageUrl != null -> { showImage(targetWebView, imageUrl); return@setOnLongClickListener true }
                        linkUrl != null -> linkActions(linkUrl)
                        target.isAnchor -> {
                            // Với anchor dùng javascript: hoặc không có href chuẩn,
                            // WebView cung cấp URL thực qua requestFocusNodeHref().
                            resolveUnknownAnchorHit(targetWebView, target.linkUrl)
                            return@setOnLongClickListener true
                        }
                        else -> return@setOnLongClickListener false
                    }
                }
                // Let WebView perform native text selection for ordinary text/blank areas.
                else -> return@setOnLongClickListener false
            }
            show(actions)
            true
        }
    }

    /**
     * Chỉ chấp nhận context-menu message nếu WebView vừa nhận một ACTION_DOWN thật, ngón tay không kéo
     * thành thao tác cuộn và gesture chưa được dùng. Message giả mạo không gắn với một cử chỉ chạm gần đây sẽ bị loại.
     */
    fun consumeRecentBridgeGesture(
        webView: WebView,
        maxAgeMs: Long = 5_000L,
        minAgeMs: Long = 0L
    ): Boolean {
        val gesture = bridgeGestures[webView] ?: return false
        return gesture.consume(android.os.SystemClock.uptimeMillis(), minAgeMs, maxAgeMs)
    }

    /** Long press do script trong trang báo về (link/ảnh dưới ngón tay). Gọi trên luồng UI. */
    fun showFromDom(webView: WebView, linkUrl: String, imageUrl: String): Boolean {
        if (android.os.SystemClock.uptimeMillis() - lastShownAt < 600L) return false
        // Phải giữ ngón tay đủ lâu cho một long-press thật; một lần chạm ngắn không thể bật menu bằng JS.
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
        if (!consumeRecentBridgeGesture(webView, minAgeMs = longPressTimeout)) return false
        val image = imageUrl.takeIf { isWebUrl(it) }
        val link = linkUrl.takeIf { isWebUrl(it) }
        return when {
            image != null -> { showImage(webView, image); true }
            link != null -> { show(linkActions(link)); true }
            else -> false
        }
    }

    data class Action(val title: String, val icon: String, val run: () -> Unit)

    private fun isWebUrl(value: String): Boolean =
        value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)

    /** Physical WebView pixels -> CSS pixels (display density × page zoom). */
    private fun cssCoordinateScale(webView: WebView): Float {
        val pageScale = webView.scale.takeIf { it > 0f } ?: 1f
        return (density * pageScale).coerceAtLeast(1f)
    }

    private fun resolveUnknownAnchorHit(webView: WebView, fallbackUrl: String) {
        val sequence = touchSequence
        val handler = Handler(Looper.getMainLooper(), Handler.Callback { message ->
            if (sequence == touchSequence) {
                val returnedUrl = message.data?.getString("url").orEmpty()
                val url = returnedUrl.takeIf { isWebUrl(it) }
                    ?: fallbackUrl.takeIf { isWebUrl(it) }
                if (url != null) show(linkActions(url))
            }
            true
        })
        runCatching { webView.requestFocusNodeHref(handler.obtainMessage()) }
    }

    private fun linkActions(url: String) = listOf(
        Action("Mở trong tab mới", Icons.TABS) { onOpenLink(url) },
        Action("Mở ở tab nền", Icons.TABS) { onOpenLinkInBackground(url) },
        Action("Sao chép liên kết", Icons.COPY) { onCopy(url) },
        Action("Chia sẻ", Icons.SHARE) { onShare(url) },
        Action("Mở bằng ứng dụng khác", Icons.OPEN_IN_NEW) { openExternally(url) }
    )

    private fun showImage(web: WebView, url: String) {
        val scale = cssCoordinateScale(web)
        val target = VisualImageCapture.Target(web, url, web.url, touchWebX / scale, touchWebY / scale,
            touchWebX / web.width.coerceAtLeast(1), touchWebY / web.height.coerceAtLeast(1))
        val privateTab = isPrivateWebView(web)
        val actions = mutableListOf(
            Action("Mở hình ảnh", Icons.TABS) { onOpenLink(url) },
            Action("Lưu hình ảnh", Icons.DOWNLOAD) { onDownloadImage(url) },
            Action("Sao chép địa chỉ hình ảnh", Icons.COPY) { onCopy(url) },
            Action("Chia sẻ", Icons.SHARE) { onShare(url) },
            Action("Nhận diện văn bản", Icons.SCAN_TEXT) { visual.open(target, false) },
            Action("Dịch hình ảnh", Icons.TRANSLATE) { visual.open(target, true) }
        )
        if (!privateTab) actions += Action("Tìm hình ảnh bằng Google Lens", Icons.SEARCH) {
            visual.confirmLens(target) {
                onOpenLink("https://lens.google.com/uploadbyurl?url=" + java.net.URLEncoder.encode(url, "UTF-8"))
            }
        }
        var qrValues = emptyList<String>()
        actions += Action("Quét mã QR", Icons.QR) { visual.showQr(target, qrValues) }
        show(actions, imageTarget = target, onQr = { qrValues = it })
    }

    fun closeVisual() { visual.close() }
    fun destroyVisual() { visual.destroy() }

    private fun openExternally(url: String) {
        runCatching {
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            activity.startActivity(android.content.Intent.createChooser(intent, null))
        }
    }

    /**
     * SRC_IMAGE_ANCHOR_TYPE chỉ cho biết anchor có ảnh con. Nó không cho biết
     * ngón tay đang ở trên ảnh hay trên tiêu đề bên cạnh. Dùng elementFromPoint
     * để phân loại đúng phần tử tại tọa độ long-press.
     */
    private fun resolveLinkedImageHit(webView: WebView, fallbackLinkUrl: String) {
        val cssScale = cssCoordinateScale(webView)
        val cssX = touchWebX / cssScale
        val cssY = touchWebY / cssScale
        val script = """
            (function() {
                var el = document.elementFromPoint($cssX, $cssY);
                if (!el) return {isImage:false, imageUrl:"", linkUrl:""};
                var img = el.closest ? el.closest("img") : null;
                var anchor = el.closest ? el.closest("a[href]") : null;
                return {
                    isImage: !!img,
                    imageUrl: img ? (img.currentSrc || img.src || "") : "",
                    linkUrl: anchor ? (anchor.href || "") : ""
                };
            })();
        """.trimIndent()

        val requestToken = ++hitResolutionToken
        val showFallback = { show(linkActions(fallbackLinkUrl)) }
        runCatching {
            webView.evaluateJavascript(script) { result ->
                if (requestToken != hitResolutionToken) return@evaluateJavascript

                val raw = result.orEmpty()
                val info = runCatching { JSONObject(raw) }.getOrNull()
                    ?: runCatching {
                        val decoded = JSONTokener(raw).nextValue() as? String
                        decoded?.let { JSONObject(it) }
                    }.getOrNull()

                val imageUrl = info?.optString("imageUrl").orEmpty()
                val isImage = info?.optBoolean("isImage", false) == true &&
                    imageUrl.isNotBlank() && isWebUrl(imageUrl)

                if (isImage) {
                    showImage(webView, imageUrl)
                } else {
                    val linkUrl = info?.optString("linkUrl")
                        ?.takeIf { isWebUrl(it) } ?: fallbackLinkUrl
                    show(linkActions(linkUrl))
                }
            }
        }.onFailure {
            // Không xác định được DOM thì ưu tiên menu liên kết, tuyệt đối không
            // gắn nhầm thao tác tải ảnh cho phần chữ của một anchor.
            if (requestToken == hitResolutionToken) showFallback()
        }
    }

    /**
     * Menu kính bung ngay phía trên [anchor] (viên thuốc địa chỉ), căn giữa theo điểm chạm [rawX] (toạ độ màn hình),
     * cùng kiểu và cùng animation morph với menu giữ lâu.
     */
    fun showAboveView(anchor: View, rawX: Float, actions: List<Action>, underlay: List<View> = emptyList()) {
        if (actions.isEmpty()) return
        val rootLoc = IntArray(2).also { root.getLocationOnScreen(it) }
        val anchorLoc = IntArray(2).also { anchor.getLocationOnScreen(it) }
        touchX = rawX - rootLoc[0]
        touchY = (anchorLoc[1] - rootLoc[1]).toFloat()
        show(actions, placeAbove = true)
        // show() đã dọn lớp cũ; blur các bề mặt kính nằm dưới menu SAU khi dựng xong.
        blurUnderlay(underlay)
    }

    // ---------------- Kính đè lên kính ----------------
    // BlurView chỉ chụp được nội dung trong BlurTarget (trang web). Một bề mặt kính khác nằm dưới menu
    // (vd. danh sách gợi ý tìm kiếm) không nằm trong BlurTarget nên không bị làm mờ, chữ của nó xuyên thẳng qua menu.
    // Cách chữa: lúc menu mở, tự làm mờ chính các view nằm dưới bằng RenderEffect (spring cùng nhịp menu),
    // kính của menu khi đó đè lên một nền đã mờ nên trông như đã blur thật.
    private var underlay: List<View> = emptyList()
    private var underlayAnim: AnimationSystem.FloatSpringHandle? = null
    private var underlayRadius = 0f

    private fun applyUnderlay(radius: Float) {
        underlayRadius = radius
        val effect = if (radius < 0.5f) null else
            android.graphics.RenderEffect.createBlurEffect(radius, radius, android.graphics.Shader.TileMode.CLAMP)
        underlay.forEach { it.setRenderEffect(effect) }
    }

    private fun blurUnderlay(views: List<View>) {
        if (views.isEmpty()) return
        underlayAnim?.cancel()
        underlay.forEach { it.setRenderEffect(null) }
        underlay = views
        underlayRadius = 0f
        underlayAnim = AnimationSystem.springFloat(
            from = 0f,
            to = dp(16).toFloat(),
            spec = AnimationSystem.MENU_MORPH,
            minimumVisibleChange = 0.1f,
            onUpdate = { applyUnderlay(it) }
        )
    }

    private fun releaseUnderlay(animate: Boolean) {
        if (underlay.isEmpty()) return
        underlayAnim?.cancel()
        val views = underlay
        if (!animate) {
            views.forEach { it.setRenderEffect(null) }
            underlay = emptyList()
            return
        }
        underlayAnim = AnimationSystem.springFloat(
            from = underlayRadius,
            to = 0f,
            spec = AnimationSystem.MENU_MORPH_CLOSE,
            minimumVisibleChange = 0.1f,
            onUpdate = { applyUnderlay(it) },
            onEnd = { canceled, _, _ ->
                if (!canceled) {
                    views.forEach { it.setRenderEffect(null) }
                    if (underlay === views) underlay = emptyList()
                }
            }
        )
    }

    private fun show(
        actions: List<Action>, placeAbove: Boolean = false,
        imageTarget: VisualImageCapture.Target? = null,
        onQr: (List<String>) -> Unit = {}
    ) {
        lastShownAt = android.os.SystemClock.uptimeMillis()
        dismiss(false)
        val layerView = FrameLayout(activity).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { dismiss() }
        }
        val panel = FrameLayout(activity).apply {
            ElasticPull.menu(this)
            background = GlassSystem.create(GlassSystem.Preset.MENU_CARD, density, isNight())
            foreground = GlassSystem.createBorder(GlassSystem.Preset.MENU_CARD.radiusDp, density, isNight())
            clipToOutline = true
            clipChildren = true
            clipToPadding = true
            isClickable = true
            isFocusable = true
        }
        val blur = GlassSystem.createBlurView(activity, blurTarget, GlassSystem.Preset.MENU_CARD, density, isNight(), rim = false)
        blur.isClickable = false
        panel.addView(blur, FrameLayout.LayoutParams(-1, -1))

        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), if (imageTarget != null) 0 else dp(6))
        }
        val rows = ArrayList<View>()
        var qrRow: View? = null
        var qrDivider: View? = null
        actions.forEachIndexed { index, action ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(14), 0)
                minimumHeight = dp(40)
                isClickable = true
                background = activity.roundedPressBackground(GlassSystem.isDarkPage(), insetHDp = 0f, insetVDp = 0f)
                setOnClickListener {
                    if (imageTarget != null && (action.icon == Icons.SCAN_TEXT || action.icon == Icons.TRANSLATE)) {
                        dismiss(after = { postAction(action.run) })
                    } else {
                        dismiss()
                        postAction(action.run)
                    }
                }
            }
            val icon = ImageView(activity).apply {
                setImageDrawable(PathIcon(action.icon, this@ContextMenuController.foreground))
                imageTintList = android.content.res.ColorStateList.valueOf(this@ContextMenuController.foreground)
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)))
            val label = TextView(activity).apply {
                text = action.title
                textSize = 14.5f
                setTextColor(this@ContextMenuController.foreground)
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                setPadding(dp(12), dp(4), 0, dp(4))
            }
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
            rows += row
            if (imageTarget != null && index == actions.lastIndex) {
                row.visibility = View.GONE
                qrRow = row
            }
            list.addView(row, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (index != actions.lastIndex) {
                val divider = View(activity).apply { setBackgroundColor(GlassSystem.pageDividerColor()) }
                val lp = LinearLayout.LayoutParams(-1, dp(1))
                lp.setMargins(dp(12), dp(1), dp(12), dp(1))
                if (imageTarget != null && index == actions.lastIndex - 1) {
                    divider.visibility = View.GONE
                    qrDivider = divider
                }
                list.addView(divider, lp)
            }
        }
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = imageTarget != null
            if (imageTarget != null) {
                // Keep the bottom inset outside the scrolling rows; no seventh-row sliver.
                setPadding(0, 0, 0, dp(6))
                isVerticalScrollBarEnabled = false
                isNestedScrollingEnabled = false
            }
            addView(list, ViewGroup.LayoutParams(-1, -2))
        }
        panel.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val maxHeight = (activity.resources.displayMetrics.heightPixels * 0.62f).toInt()
        // Rộng vừa nhãn dài nhất (trước đây cố định 250dp nên menu ngắn như Sao chép / Dán bị thừa chỗ trống).
        val measurePaint = TextView(activity).apply {
            textSize = 14.5f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }.paint
        val longest = actions.maxOf { measurePaint.measureText(it.title) }
        // 2×6 đệm danh sách + 2×14 đệm hàng + 20 icon + 12 đệm nhãn + chút dư cho khỏi xuống dòng
        val wanted = (longest + dp(6 * 2 + 14 * 2 + 20 + 12 + 10)).toInt()
        val width = wanted.coerceIn(dp(150), minOf(dp(250), activity.resources.displayMetrics.widthPixels - dp(36)))
        val panelLp = FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        panelLp.gravity = Gravity.TOP or Gravity.START
        // Ẩn cho tới khi đã đặt đúng vị trí, tránh nháy ở góc trên trái.
        panel.alpha = 0f
        layerView.addView(panel, panelLp)
        root.addView(layerView, FrameLayout.LayoutParams(-1, -1))
        panel.post {
            if (card !== panel) return@post
            // Cap the image menu at six actual rows, including wrapped labels / larger font sizes.
            // Keep the existing screen-height limit on compact displays.
            val visibleRows = rows.filter { it.visibility == View.VISIBLE }
            val sixRowsHeight = if (imageTarget != null) VisualMenuLimits.viewportHeight(
                visibleRows.map { it.measuredHeight }, list.paddingTop + scroll.paddingBottom, dp(1) * 3
            ) else Int.MAX_VALUE
            val height = minOf(panel.height, maxHeight, sixRowsHeight, (root.height - dp(24)).coerceAtLeast(1))
            val rawLeft = if (placeAbove) touchX - width / 2f else (touchX - dp(24))
            val x = rawLeft.toInt().coerceIn(dp(12), (root.width - width - dp(12)).coerceAtLeast(dp(12)))
            val gap = dp(10)
            val below = touchY.toInt() + gap
            val y = if (placeAbove) {
                (touchY.toInt() - height - gap).coerceAtLeast(dp(12))
            } else if (below + height > root.height - dp(12)) {
                (touchY.toInt() - height - gap).coerceAtLeast(dp(12))
            } else below
            // Đặt vị trí bằng margin (layout), KHÔNG dùng panel.x/panel.y:
            // spring translationY của animation sẽ ghi đè và kéo menu về mép trên màn hình.
            panel.layoutParams = FrameLayout.LayoutParams(width, height).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = x
                topMargin = y
            }
            // Chờ layout xong (khung thật của panel) rồi mới morph từ điểm ngón tay, giống menu ba chấm.
            panel.doOnLayout {
                if (card !== panel) return@doOnLayout
                // touchX/touchY tính theo root; Origin dùng toạ độ màn hình.
                val rootLoc = IntArray(2).also { root.getLocationOnScreen(it) }
                val half = dp(14).toFloat()
                val sx = rootLoc[0] + touchX
                val sy = rootLoc[1] + touchY
                OriginTransitionController.open(
                    panel,
                    origin = null,
                    originRect = RectF(sx - half, sy - half, sx + half, sy + half),
                    endCornerRadiusPx = GlassSystem.Preset.MENU_CARD.radiusDp * density,
                    springSpec = AnimationSystem.MENU_MORPH,
                    // Vỏ kính đặc ngay từ điểm chạm, chỉ nội dung hiện muộn hơn (như menu ba chấm).
                    fadeIn = false,
                    // BlurView nằm trong panel: bù ngược transform để vùng blur đứng yên theo toạ độ cửa sổ.
                    counterTransformView = blur,
                    contentViews = { listOf<View>(scroll) },
                    contentStart = 0f,
                    contentSpan = 0.25f
                )
            }
        }
        layer = layerView
        card = panel
        if (imageTarget != null) visual.probeQr(imageTarget) { values ->
            if (card === panel && layer === layerView) {
                onQr(values)
                qrRow?.visibility = View.VISIBLE
                qrDivider?.visibility = View.VISIBLE
            }
        }
    }

    private fun postAction(action: () -> Unit) {
        root.post { runCatching(action) }
    }

    fun dismiss(animate: Boolean = true, after: (() -> Unit)? = null) {
        visual.cancelProbe()
        val closeToken = ++hitResolutionToken
        releaseUnderlay(animate)
        val old = card ?: run { layer?.let(root::removeView); layer = null; return }
        val oldLayer = layer
        card = null
        layer = null
        if (animate) {
            OriginTransitionController.close(old, AnimationSystem.MENU_MORPH_CLOSE) {
                oldLayer?.let(root::removeView)
                if (hitResolutionToken == closeToken) after?.invoke()
            }
        } else {
            OriginTransitionController.cancel(old)
            AnimationSystem.cancel(old)
            oldLayer?.let(root::removeView)
            if (hitResolutionToken == closeToken) after?.invoke()
        }
    }
}
