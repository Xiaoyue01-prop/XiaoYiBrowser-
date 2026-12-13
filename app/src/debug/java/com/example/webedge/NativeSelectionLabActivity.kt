package com.example.webedge

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.Insets
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.WebViewAssetLoader
import eightbitlab.com.blurview.BlurTarget
import org.json.JSONObject
import kotlin.math.roundToInt

/** Local, debug-only fixture. Each run creates a new WebView with the same document and provider. */
class NativeSelectionLabActivity : Activity() {
    private enum class Mode(val label: String) {
        PLAIN("WebView nguyên bản"),
        SUMMIT_BARE("SummitWebView trần"),
        CALLBACK_ONLY("Callback + rect thật"),
        HIDE_ONLY("Chỉ Summit hide()"),
        PARK_ONLY("Chỉ rect ngoài màn hình"),
        PARK_NEAR("Hide + rect -10000"),
        V13("V1.3"),
        V14("V1.4");

        fun toolbarOptions(trace: (String) -> Unit) = SelectionToolbarOptions(
            suppressWithHide = this in setOf(HIDE_ONLY, PARK_NEAR, V13, V14),
            parkContentRect = this in setOf(PARK_ONLY, PARK_NEAR, V13, V14),
            parkedCoordinate = if (this == PARK_NEAR) -10_000 else SelectionNativeToolbarPolicy.parkedCoordinate,
            observeProviderHide = this == V14,
            trace = trace
        )
    }

    private enum class Viewport(val label: String, val virtualDp: Int = 0, val smooth: Boolean = false, val quiet: Boolean = false) {
        FIT("Chừa thanh hệ thống"),
        EDGE("Sát mép, giữ insets"),
        EDGE_ZERO("Sát mép, xóa insets dọc"),
        RESERVE("Thêm khoảng trống đáy"),
        VIRTUAL_BOTTOM("Inset đáy ảo · 72dp", 72),
        VIRTUAL_SMOOTH("Smooth · 72dp (chuẩn)", 72, true),
        SMOOTH_QUIET("Smooth · 72dp (đo nhẹ)", 72, true, true),
        SMOOTH_EDGE_BOOST("Smooth · 72dp (sát mép thử)", 72, true, true)
    }

    private lateinit var root: FrameLayout
    private lateinit var controls: LinearLayout
    private lateinit var host: BlurTarget
    private lateinit var modePicker: Spinner
    private lateinit var pagePicker: Spinner
    private lateinit var viewportPicker: Spinner
    private lateinit var clipPicker: CheckBox
    private lateinit var touchPicker: CheckBox
    private lateinit var metricsLabel: TextView
    private var lastMetrics: JSONObject? = null
    private var web: WebView? = null
    private var selection: SelectionPillController? = null
    private var viewport = Viewport.FIT
    private var observeTouch = true
    private var clip = false
    private val density get() = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density + .5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        root = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        host = BlurTarget(this)
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xffecf2fa.toInt())
        }
        root.addView(host, FrameLayout.LayoutParams(-1, -1))
        root.addView(controls, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val provider = WebView.getCurrentWebViewPackage()
        controls.addView(TextView(this).apply {
            text = "${provider?.packageName.orEmpty()} ${provider?.versionName.orEmpty()}"
            textSize = 11f
            setPadding(dp(8), 0, 0, 0)
        })
        modePicker = picker(Mode.entries.map { it.label })
        pagePicker = picker(listOf("Trang dài", "Scroll container"))
        viewportPicker = picker(Viewport.entries.map { it.label })
        clipPicker = CheckBox(this).apply { text = "Clip đáy" }
        touchPicker = CheckBox(this).apply { text = "Theo dõi chạm"; isChecked = true }
        controls.addView(row().apply { addWeighted(modePicker); addWeighted(pagePicker) })
        controls.addView(row().apply { addWeighted(viewportPicker); addView(clipPicker) })
        controls.addView(row().apply {
            addWeighted(touchPicker)
            addWeighted(Button(this@NativeSelectionLabActivity).apply {
                text = "Chạy lại"
                setOnClickListener { openRun() }
            })
        })
        metricsLabel = TextView(this).apply {
            textSize = 11f
            maxLines = 4
            setPadding(dp(8), 0, dp(8), 0)
        }
        // Fixed height: metrics updates must not resize the WebView during a drag.
        controls.addView(metricsLabel, LinearLayout.LayoutParams(-1, dp(66)))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            if (controls.paddingTop != bars.top) controls.setPadding(0, bars.top, 0, 0)
            updateHostBounds(insets)
            insets
        }
        controls.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            root.rootWindowInsets?.let(::updateHostBounds)
        }
        host.setOnApplyWindowInsetsListener { _, insets -> browserInsets(insets) }
        host.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateClip() }
        setContentView(root)
        openRun()
    }

    private fun picker(labels: List<String>) = Spinner(this).apply {
        adapter = ArrayAdapter(this@NativeSelectionLabActivity, android.R.layout.simple_spinner_dropdown_item, labels)
    }

    private fun row() = LinearLayout(this)
    private fun LinearLayout.addWeighted(view: android.view.View) {
        addView(view, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun updateHostBounds(insets: WindowInsets) {
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val bottom = when (viewport) {
            Viewport.FIT -> bars.bottom
            Viewport.RESERVE -> bars.bottom + dp(72)
            else -> 0
        }
        val lp = host.layoutParams as FrameLayout.LayoutParams
        if (lp.topMargin != controls.height || lp.bottomMargin != bottom ||
            lp.leftMargin != bars.left || lp.rightMargin != bars.right) {
            lp.setMargins(bars.left, controls.height, bars.right, bottom)
            host.layoutParams = lp
        }
    }

    private fun browserInsets(insets: WindowInsets): WindowInsets {
        if (viewport.virtualDp > 0) {
            // Debug-only synthetic IME inset. No real keyboard, window resize, padding,
            // clipping or touch interception. M139+ may shrink only the visual viewport.
            // Preserve real IME insets when the clipboard input opens the keyboard.
            val imeType = WindowInsets.Type.ime()
            if (insets.isVisible(imeType) || insets.getInsets(imeType).bottom > 0) return insets
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val reserve = dp(viewport.virtualDp)
            val bottom = bars.bottom + reserve
            log("virtual IME bottom=$bottom px (bars=${bars.bottom}, reserve=$reserve)")
            return WindowInsets.Builder(insets)
                .setInsets(imeType, Insets.of(0, 0, 0, bottom))
                .setVisible(imeType, true)
                .build()
        }
        if (viewport != Viewport.EDGE_ZERO) return insets
        val builder = WindowInsets.Builder(insets)
        for (type in listOf(WindowInsets.Type.systemBars(), WindowInsets.Type.displayCutout())) {
            val edge = insets.getInsets(type)
            builder.setInsets(type, android.graphics.Insets.of(edge.left, 0, edge.right, 0))
        }
        return builder.build()
    }

    private fun updateClip() {
        host.clipBounds = if (clip) Rect(0, 0, host.width, (host.height - dp(24)).coerceAtLeast(0)) else null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openRun() {
        destroyRun()
        lastMetrics = null
        val page = if (pagePicker.selectedItemPosition == 0) "document" else "container"
        viewport = Viewport.entries[viewportPicker.selectedItemPosition]
        val edgeBoost = viewport == Viewport.SMOOTH_EDGE_BOOST
        if (edgeBoost) modePicker.setSelection(Mode.V14.ordinal)
        val mode = if (edgeBoost) Mode.V14 else Mode.entries[modePicker.selectedItemPosition]
        observeTouch = touchPicker.isChecked
        clip = clipPicker.isChecked
        root.rootWindowInsets?.let(::updateHostBounds)
        updateClip()
        root.requestApplyInsets()
        log("run ${mode.name} page=$page viewport=$viewport clip=$clip observeTouch=$observeTouch " +
            "sdk=${android.os.Build.VERSION.SDK_INT} provider=${WebView.getCurrentWebViewPackage()?.versionName}")
        val view = if (mode == Mode.PLAIN) WebView(this) else SummitWebView(this)
        web = view
        updateMetricsLabel()
        var providerHeld = false
        if (view is SummitWebView && mode != Mode.SUMMIT_BARE) {
            selection = SelectionPillController(
                activity = this, root = { root }, blurTarget = { host }, density = density,
                allowed = { it === web && !isFinishing },
                translate = { _, _ -> Toast.makeText(this, "Dịch (đối chứng)", Toast.LENGTH_SHORT).show() },
                openCurrency = { Toast.makeText(this, "Quy đổi (đối chứng)", Toast.LENGTH_SHORT).show() },
                openUnit = { Toast.makeText(this, "Quy đổi đơn vị (đối chứng)", Toast.LENGTH_SHORT).show() },
                openCalculation = { Toast.makeText(this, "Tính toán (đối chứng)", Toast.LENGTH_SHORT).show() },
                openCalendar = { Toast.makeText(this, "Lịch (đối chứng)", Toast.LENGTH_SHORT).show() },
                openMaps = { Toast.makeText(this, "Bản đồ (đối chứng)", Toast.LENGTH_SHORT).show() },
                openNotes = { Toast.makeText(this, "Ghi chú (đối chứng)", Toast.LENGTH_SHORT).show() },
                search = { Toast.makeText(this, "Tìm kiếm (đối chứng)", Toast.LENGTH_SHORT).show() },
                message = { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() },
                toolbarOptions = mode.toolbarOptions { event ->
                    if (!viewport.quiet) log(event)
                    if (edgeBoost && web === view) {
                        val duration = event.takeIf { it.startsWith("provider hide(") }
                            ?.removePrefix("provider hide(")?.removeSuffix(")")?.toLongOrNull()
                        val held = when {
                            event == "action mode destroyed" || duration == 300L -> false
                            duration == -1L || duration == android.view.ViewConfiguration.getDefaultActionModeHideDuration() -> true
                            else -> providerHeld
                        }
                        if (held != providerHeld) {
                            providerHeld = held
                            view.evaluateJavascript("window.selectionLabEdge?.hold($held)", null)
                        }
                    }
                }
            )
            view.selectionPill = selection
        }
        // The opt-in edge experiment is restricted to the local fixture; controls are unchanged.
        view.settings.javaScriptEnabled = true
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                loader.shouldInterceptRequest(request.url)
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (!message.message().startsWith("SelectionLab ")) return false
                val payload = message.message().removePrefix("SelectionLab ")
                if (!viewport.quiet) log(payload)
                if (view === web) {
                    lastMetrics = runCatching { JSONObject(payload) }.getOrNull()
                    updateMetricsLabel()
                }
                return true
            }
        }
        view.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val p = IntArray(2)
            view.getLocationOnScreen(p)
            log("view x=${p[0]} y=${p[1]} w=${right - left} h=${bottom - top} clip=${host.clipBounds}")
            if (view === web) updateMetricsLabel()
        }
        view.setOnScrollChangeListener { _, _, y, _, oldY ->
            if (!viewport.quiet) log("WebView scrollY $oldY -> $y")
        }
        host.addView(view, FrameLayout.LayoutParams(-1, -1))
        // Dispatch after attaching the new WebView, not just before constructing it.
        root.requestApplyInsets()
        view.requestApplyInsets()
        val query = when {
            edgeBoost -> "?smooth=1&quiet=1&edgeboost=1"
            viewport.quiet -> "?smooth=1&quiet=1"
            viewport.smooth -> "?smooth=1"
            else -> ""
        }
        val diagnostics = if (DeveloperTools.ENABLED) (if (query.isEmpty()) "?" else "&") + "zones=1" else ""
        view.loadUrl("https://appassets.androidplatform.net/assets/selection-lab/$page.html$query$diagnostics")
    }

    private fun updateMetricsLabel() {
        if (!DeveloperTools.ENABLED) return
        val nativeH = web?.height?.let { (it / density).roundToInt() } ?: 0
        val m = lastMetrics
        val layoutH = m?.optDouble("layoutH")?.takeIf { it.isFinite() }
        val visualH = m?.optDouble("viewportH")?.takeIf { it.isFinite() }
        val delta = if (layoutH != null && visualH != null) (layoutH - visualH).roundToInt().toString() else "—"
        val doc = m?.optDouble("documentY")?.takeIf { it.isFinite() }?.roundToInt()?.toString() ?: "—"
        val box = if (m == null || m.isNull("containerY")) "—" else
            m.optDouble("containerY").takeIf { it.isFinite() }?.roundToInt()?.toString() ?: "—"
        val current = m?.optDouble("speedCss")?.takeIf { it.isFinite() }?.roundToInt()?.toString() ?: "—"
        val peak = m?.optDouble("peakCss")?.takeIf { it.isFinite() }?.roundToInt()?.toString() ?: "—"
        val frameP95 = m?.optDouble("frameP95Ms")?.takeIf { it.isFinite() }?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "—"
        val frames = m?.optInt("frameCount", 0) ?: 0
        val gaps = m?.optInt("frameOver25", 0) ?: 0
        val boost = if (viewport == Viewport.SMOOTH_EDGE_BOOST)
            " · +" + (m?.optInt("boostCss") ?: 0) + "px (" + (m?.optString("boostState") ?: "chờ") + ")" else ""
        // Keep the fixed four-line panel so instrumentation never moves the page.
        val zone = m?.optString("zone", "none") ?: "none"
        val auto = if (zone != "none" && (m?.optDouble("speedCss", 0.0) ?: 0.0) > 0) "running" else "stopped"
        metricsLabel.text = "Web: ${nativeH}dp · L/V: ${layoutH?.roundToInt() ?: "—"}/${visualH?.roundToInt() ?: "—"} CSS · zone=$zone\n" +
            "Δ $delta · Cuộn: $doc/$box · autoscroll=$auto\n" +
            "Tốc độ: $current · đỉnh: $peak CSS/s$boost\n" +
            "rAF p95: $frameP95 ms · >25ms: $gaps/$frames"
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!viewport.quiet && event.actionMasked != MotionEvent.ACTION_MOVE) {
            log("Activity touch ${MotionEvent.actionToString(event.actionMasked)}")
        }
        if (observeTouch) selection?.observeTouch(event)
        return super.dispatchTouchEvent(event)
    }

    private fun destroyRun() {
        selection?.close()
        selection = null
        web?.let { view ->
            host.removeView(view)
            view.destroy()
        }
        web = null
    }

    override fun onDestroy() {
        destroyRun()
        super.onDestroy()
    }

    private fun log(message: String) = run { Log.i("SummitSelectionLab", message); Unit }
}
