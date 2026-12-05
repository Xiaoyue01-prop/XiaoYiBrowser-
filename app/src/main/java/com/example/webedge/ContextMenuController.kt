package com.example.webedge

import android.app.Activity
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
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


/** One classifier for the native preflight and the trusted DOM contextmenu event. */
internal const val SELECTION_HIT_JS = """
(function(x,y){
  var empty = {kind:'unknown',linkUrl:'',imageUrl:''};
  try {
    var el = document.elementFromPoint(x,y);
    if (!el || !el.closest) return empty;
    var a = el.closest('a[href]');
    var link = a ? (a.href || '') : '';
    var result = function(kind,image){return {kind:kind,linkUrl:link,imageUrl:image||''};};
    var sel = window.getSelection();
    if (sel && !sel.isCollapsed) return result('text');
    if (el.isContentEditable || el.closest('input,textarea,select')) return result('text');
    var img = el.closest('img');
    if (img) return result('image',img.currentSrc||img.src||'');
    // A linked card is not a single link label. Check the actual glyph at the touch.
    var caret = document.caretRangeFromPoint ? document.caretRangeFromPoint(x,y) : null;
    var n = caret && caret.startContainer;
    if (n && n.nodeType === 3 && (el.contains(n) || n.parentElement === el)) {
      var text = n.nodeValue || '';
      var offset = caret.startOffset;
      for (var i=Math.max(0,offset-1); i<Math.min(text.length,offset+1); i++) {
        if (!/\S/.test(text.charAt(i))) continue;
        var r = document.createRange(); r.setStart(n,i); r.setEnd(n,i+1);
        var rects = r.getClientRects();
        for (var j=0;j<rects.length;j++) {
          var q=rects[j];
          if (x<q.left-1 || x>q.right+1 || y<q.top-1 || y>q.bottom+1) continue;
          if (!a) return result('text');
          var block = a.querySelector('article,section,div,p,h1,h2,h3,h4,h5,h6,li,figure,summary,blockquote');
          var display = getComputedStyle(a).display;
          var label = (a.innerText || a.textContent || '').trim();
          // Preserve explicit URLs and compact link labels; prefer selection for card prose.
          if (/^(https?:\/\/|www\.)\S+$/i.test(label)) return result('link');
          if (block || label.length>80 || (display!=='inline' && label.length>40)) return result('text');
          return result('link');
        }
      }
    }
    if (a) return result('link');
    return empty;
  } catch(e) { return empty; }
})
"""

/** Disable drag shadows without consuming native selection on text. */
internal const val LONG_PRESS_JS = """
(function(){
if (window.__summitLongPress) return;
window.__summitLongPress = true;
var classify = $SELECTION_HIT_JS;
try {
  var st = document.createElement('style');
  st.textContent = 'a,img{-webkit-user-drag:none !important;-webkit-touch-callout:none !important;}';
  (document.head || document.documentElement).appendChild(st);
} catch (e) {}
document.addEventListener('contextmenu', function(e){
  try {
    if (!e.isTrusted || !window.EdgeBridge || !EdgeBridge.longPress) return;
    var hit = classify(e.clientX,e.clientY);
    if (hit.kind !== 'link' && hit.kind !== 'image') return;
    if (!hit.linkUrl && !hit.imageUrl) return;
    e.preventDefault();
    EdgeBridge.longPress(hit.linkUrl, hit.imageUrl, e);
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
    private val dialogs: () -> GlassDialogController,
    private val selectionActive: () -> Boolean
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
    private var touchOwner: WebView? = null
    private var touchPage: String? = null
    private var lastShownAt = 0L
    private val bridgeGestures = WeakHashMap<WebView, BridgeTouch>()
    private val bridgeTouchSlop = ViewConfiguration.get(activity).scaledTouchSlop * 1.5f
    val isShowing: Boolean get() = layer != null

    private data class DomTarget(
        val linkUrl: String,
        val imageUrl: String,
        val kind: String
    )


    fun invalidateBridgeGesture(view: WebView) {
        bridgeGestures.remove(view)
        if (touchOwner === view) { touchOwner = null; domTarget = null; ++touchSequence }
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
                    touchOwner = webView
                    touchPage = webView.url
                    touchWebX = event.x
                    touchWebY = event.y
                    val rootLocation = IntArray(2)
                    val webLocation = IntArray(2)
                    root.getLocationOnScreen(rootLocation)
                    webView.getLocationOnScreen(webLocation)
                    touchX = webLocation[0] - rootLocation[0] + event.x
                    touchY = webLocation[1] - rootLocation[1] + event.y

                    val cssScale = cssCoordinateScale(webView)
                    val cssX = touchWebX / cssScale
                    val cssY = touchWebY / cssScale
                    val script = "$SELECTION_HIT_JS($cssX,$cssY)"
                    runCatching {
                        webView.evaluateJavascript(script) { result ->
                            if (sequence != touchSequence || domTargetSequence != sequence || touchOwner !== webView || touchPage != webView.url) return@evaluateJavascript
                            val info = runCatching { JSONObject(result.orEmpty()) }.getOrNull()
                                ?: runCatching {
                                    val decoded = JSONTokener(result.orEmpty()).nextValue() as? String
                                    decoded?.let { JSONObject(it) }
                                }.getOrNull()
                            domTarget = info?.let {
                                DomTarget(
                                    linkUrl = it.optString("linkUrl").orEmpty(),
                                    imageUrl = it.optString("imageUrl").orEmpty(),
                                    kind = it.optString("kind", "unknown")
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
            val targetWebView = view as? WebView ?: return@setOnLongClickListener false
            if (!isCurrentWebView(targetWebView) || selectionActive()) return@setOnLongClickListener false
            val target = currentDomTarget(targetWebView)
            // Missing/ambiguous DOM evidence is not permission to consume native selection.
            if (target?.kind == "text" || target == null || target.kind == "unknown") {
                return@setOnLongClickListener false
            }
            if (isShowing) return@setOnLongClickListener true
            if (android.os.SystemClock.uptimeMillis() - lastShownAt < 600L) return@setOnLongClickListener false
            val image = target.imageUrl.takeIf { target.kind == "image" && isWebUrl(it) }
            val link = target.linkUrl.takeIf { target.kind == "link" && isWebUrl(it) }
            // Keep native phone/email/geo actions for explicit links, not ordinary text.
            val special = targetWebView.hitTestResult?.takeIf { target.kind == "link" &&
                it.type in listOf(WebView.HitTestResult.PHONE_TYPE, WebView.HitTestResult.EMAIL_TYPE,
                    WebView.HitTestResult.GEO_TYPE) && !it.extra.isNullOrBlank() }?.extra
            if (image == null && link == null && special == null) return@setOnLongClickListener false
            if (!consumeRecentBridgeGesture(targetWebView)) return@setOnLongClickListener false
            when {
                image != null -> { showImage(targetWebView, image); true }
                link != null -> { show(linkActions(link)); true }
                special != null -> { show(listOf(Action("Sao chép", Icons.COPY) { onCopy(special) })); true }
                else -> false
            }
        }
    }

    private fun currentDomTarget(web: WebView): DomTarget? = domTarget.takeIf {
        touchOwner === web && touchPage == web.url && domTargetSequence == touchSequence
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
        if (!isCurrentWebView(webView) || selectionActive() || isShowing) return false
        if (android.os.SystemClock.uptimeMillis() - lastShownAt < 600L) return false
        val target = currentDomTarget(webView)
        if (target?.kind == "text") return false
        // If preflight resolved a concrete object, require bridge agreement. Unknown can be an iframe.
        if (target?.kind == "link" && (imageUrl.isNotEmpty() || linkUrl != target.linkUrl)) return false
        if (target?.kind == "image" && imageUrl != target.imageUrl) return false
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

    /** WebView.scale already includes device scale; do not multiply density twice. */
    private fun cssCoordinateScale(webView: WebView): Float {
        return webView.scale.takeIf { it.isFinite() && it > 0f } ?: density.coerceAtLeast(1f)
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
