package com.example.webedge

import android.content.Context
import android.view.View
import android.webkit.WebView
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat

/** Trạng thái của Activity mà [PageEdgeController] cần đọc (chỉ đọc, không sửa). */
interface PageEdgeHost {
    val density: Float
    val insetTop: Int
    val dockEdge: DockEdge get() = DockEdge.BOTTOM
    /** Home-only left/right/maximum combined reserve in CSS dp. */
    fun homeSideLayout(): Triple<Float, Float, Float>? = null
    val insetBottom: Int
    val imeBottom: Int
    val barHidden: Boolean
    val barPresent: Boolean
    val isEdgeMode: Boolean
    val isAdaptiveViewport: Boolean get() = false
    val isDestroyed: Boolean
    val isFullscreenVideoShowing: Boolean
    /** Thanh địa chỉ nổi đã được dựng chưa. */
    val hasBar: Boolean
    /** WebView của tab đang xem; null nếu chưa khởi tạo. */
    val web: WebView?
    /** Khung viên thuốc địa chỉ; null nếu chưa khởi tạo. */
    val pillFrame: View?
}

/**
 * Chừa chỗ đầu/cuối trang cho các thanh nổi và chạy script xử lý thanh menu cố định của website.
 * Script gốc nằm ở assets/edge_script.js (xem [EdgeScript]).
 */
class PageEdgeController(
    private val context: Context,
    private val host: PageEdgeHost,
    private val bottomBarHeightDp: Int
) {
    private var injectionGeneration = 0L
    // Chừa chỗ đầu/cuối trang cho các thanh và chạy script xử lý thanh menu cố định
    fun injectInsets() {
        val target = host.web ?: return
        val generation = ++injectionGeneration
        val d = host.density
        val adaptive = host.isAdaptiveViewport
        val insetCss = if (adaptive) 0 else (host.insetTop / d).toInt()
        // Giữ khoảng cuộn cuối trang theo toolbar mở rộng để thanh thu gọn không làm bố cục nhảy.
        val scrollBottom = if (adaptive || host.dockEdge.isSide || host.imeBottom > 0 || host.isFullscreenVideoShowing) 0
            else ((host.insetBottom + dp(bottomBarHeightDp + 16)) / d).toInt()
        val mode = if (host.isEdgeMode && !adaptive) "1" else "0"
        val bottom = bottomReserveCss()
        val metrics = compactPillMetricsJs() + homeSideMetricsJs(target)
        // Trang đã nạp script rồi thì chỉ cập nhật vài con số; chỉ gửi cả đoạn script dài khi trang chưa có.
        target.evaluateJavascript(
            "(function(){if(!window.__edgeStarted)return 0;window.__edgeInset=" + insetCss +
                ";window.__edgeMode=" + mode + ";window.__edgeBottom=" + bottom +
                ";window.__edgeScrollBottom=" + scrollBottom +
                ";window.__edgeCompact=" + shouldHideWebsiteBottomNav() + ";" + metrics +
                "if(window.__edgeRun)window.__edgeRun();return 1})()"
        ) { result ->
            if (result != "1" && !host.isDestroyed && target === host.web && generation == injectionGeneration) {
                target.evaluateJavascript(
                    EdgeScript.template(context).replace("%INSET%", insetCss.toString())
                        .replace("%MODE%", mode)
                        .replace("%BOTTOM%", bottom.toString())
                        .replace("%SCROLL_BOTTOM%", scrollBottom.toString())
                        .replace("%COMPACT%", shouldHideWebsiteBottomNav().toString())
                        .replace("%PILL_METRICS%", metrics),
                    null
                )
            }
        }
    }

    private fun homeSideMetricsJs(web: WebView): String {
        if (!HomePage.isHome(web.url)) return ""
        val geometry = host.homeSideLayout()
        val value = geometry?.let { "[${it.first},${it.second},${it.third}]" } ?: "null"
        // Guard the document as navigation can happen before evaluateJavascript runs.
        return "if(location.origin==='https://appassets.androidplatform.net'&&" +
            "location.pathname==='/assets/home/index.html')window.__summitHomeSide=$value;"
    }

    // Chỉ ẩn thanh điều hướng của website khi viên thuốc thực sự ở trạng thái thu gọn.
    // Khi bàn phím, FindBar hoặc video toàn màn hình chiếm UI thì không giữ trạng thái compact cũ.
    private fun shouldHideWebsiteBottomNav(): Boolean =
        !host.dockEdge.isSide && !host.isAdaptiveViewport && host.barHidden && host.barPresent && !host.isFullscreenVideoShowing

    // Khoảng (px CSS) từ mép dưới WebView lên tới đỉnh thanh địa chỉ nổi. Các thanh cố định ở đáy trang
    // được nâng lên đúng khoảng này để không bị thanh địa chỉ đè lên, giống Safari.
    private fun bottomReserveCss(): Int {
        if (host.dockEdge.isSide || host.isAdaptiveViewport || !host.hasBar || !host.barPresent || host.isFullscreenVideoShowing) return 0
        val half = dp(bottomBarHeightDp) / 2f
        val barTop = maxOf(host.insetBottom, host.imeBottom) + dp(10) + half +
            half * (if (host.barHidden) 0.62f else 1f) + dp(Constants.WEB_TOOLBAR_GAP_DP)
        return (maxOf(0f, barTop - host.imeBottom) / host.density).toInt()
    }

    // Tọa độ và kích thước đích của viên thuốc ở trạng thái thu gọn, tính trong hệ tọa độ CSS của WebView.
    // Dùng cùng một đích cho cả hai chiều để thanh website co đúng vào pill rồi bung ra từ chính vị trí đó.
    private fun compactPillMetricsJs(): String {
        val web = host.web
        val pill = host.pillFrame
        val d = host.density
        if (web == null || pill == null ||
            web.width <= 0 || web.height <= 0 || pill.width <= 0 || pill.height <= 0 || d <= 0f
        ) {
            return "window.__edgePillX=(window.innerWidth||0)/2;window.__edgePillY=(window.innerHeight||0)-34;" +
                "window.__edgePillW=(window.innerWidth||0)*0.40;window.__edgePillH=${bottomBarHeightDp * 0.62f};"
        }
        val webPos = IntArray(2)
        val pillPos = IntArray(2)
        web.getLocationOnScreen(webPos)
        pill.getLocationOnScreen(pillPos)
        val x = (pillPos[0] + pill.width / 2f - webPos[0]) / d
        val y = (pillPos[1] + pill.height / 2f - webPos[1]) / d
        val width = pill.width * 0.58f / d
        val height = pill.height * 0.62f / d
        return "window.__edgePillX=$x;window.__edgePillY=$y;" +
            "window.__edgePillW=$width;window.__edgePillH=$height;"
    }

    /** WebView can expose side insets through safe-area-inset-left/right. The WebView itself stays edge-to-edge. */
    internal fun sideWindowInsets(window: WindowInsetsCompat, safe: DockLayout.Insets, addressEditing: Boolean): WindowInsetsCompat {
        val types = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        val builder = WindowInsetsCompat.Builder(window)
            .setInsets(types, Insets.of(safe.left, safe.top, safe.right, safe.bottom))
        if (addressEditing) {
            builder.setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
            builder.setVisible(WindowInsetsCompat.Type.ime(), false)
        }
        return builder.build()
    }

    fun pushBottomReserve() {
        val web = host.web ?: return
        web.evaluateJavascript(
            "window.__edgeBottom=" + bottomReserveCss() +
                ";window.__edgeCompact=" + shouldHideWebsiteBottomNav() + ";" + compactPillMetricsJs() +
                "window.__edgeFsCheck&&window.__edgeFsCheck();window.__edgeLift&&window.__edgeLift();",
            null
        )
    }
}
