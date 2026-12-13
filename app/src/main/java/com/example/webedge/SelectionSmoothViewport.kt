package com.example.webedge

import android.content.res.Configuration
import android.webkit.WebView
import kotlin.math.roundToInt
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat

/** Selected, non-editable webpage text only. No real IME or WebView layout changes. */
internal class SelectionSmoothViewport(private val allow: (WebView) -> Boolean,
                                       private val insetsChanged: () -> Unit) {
    private data class Session(val view: WebView, val key: Long, val url: String)
    private var serial = 0L
    private var pending: Session? = null
    private var active: Session? = null
    private var allowVirtual = false
    private var cachedScript: String? = null

    fun start(view: WebView) {
        end()
        val url = view.url ?: return
        if (!allow(view) || HomePage.isHome(url) ||
            !(url.startsWith("https://") || url.startsWith("http://"))) return
        val script = cachedScript ?: runCatching {
            view.context.assets.open("selection_smooth.js").bufferedReader().use { it.readText() }
        }.getOrNull()?.also { cachedScript = it } ?: return
        val session = Session(view, ++serial, url)
        pending = session
        // Native ActionMode may start a little before the renderer exposes the DOM selection.
        val elapsedStart = android.os.SystemClock.uptimeMillis()
        fun tryStart() {
            if (pending !== session) return
            if (!view.isAttachedToWindow || view.url != session.url || !allow(view)) { end(view); return }
            if (android.os.SystemClock.uptimeMillis() - elapsedStart > 450L) { end(view); return }
            view.evaluateJavascript("$script(${session.key})") callback@{ result ->
                if (pending !== session) return@callback
                if ((result == "1" || result == "2") && view.url == session.url && allow(view)) {
                    pending = null
                    active = session
                    allowVirtual = result == "1"
                    if (allowVirtual) insetsChanged()
                } else if (result == "0") {
                    view.postDelayed({ tryStart() }, 48L)
                } else end(view)
            }
        }
        view.post { tryStart() }
    }

    fun end(view: WebView? = null) {
        val session = active ?: pending ?: return
        if (view != null && session.view !== view) return
        val hadInset = active != null && allowVirtual
        pending = null
        active = null
        allowVirtual = false
        if (session.view.isAttachedToWindow && session.view.url == session.url) {
            session.view.evaluateJavascript(
                "(function(){var s=window.__summitSelectionSmoothV15;if(s&&s.key===${session.key})s.close();})()", null)
        }
        if (hadInset) insetsChanged()
    }

    fun apply(view: WebView, insets: WindowInsetsCompat, barBottom: Int,
              adaptive: Boolean, addressSession: Boolean, providerMajor: Int): WindowInsetsCompat {
        val session = active ?: return insets
        if (!allowVirtual || session.view !== view || session.url != view.url || !allow(view)) return insets
        val ime = WindowInsetsCompat.Type.ime()
        if (!SelectionSmoothPolicy.virtualBottomAllowed(providerMajor, adaptive, addressSession,
                insets.isVisible(ime) || insets.getInsets(ime).bottom > 0)) return insets
        val reservePx = SelectionSmoothPolicy.reservePx(
            view.resources.displayMetrics.density, view.height,
            insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures()).bottom,
            view.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        )
        return WindowInsetsCompat.Builder(insets)
            .setInsets(ime, Insets.of(0, 0, 0, barBottom + reservePx))
            .setVisible(ime, true)
            .build()
    }
}

internal object SelectionSmoothPolicy {
    const val RESERVE_DP = 72
    private const val GESTURE_GAP_DP = 8
    private const val LANDSCAPE_GAP_DP = 16
    private const val LANDSCAPE_MIN_DP = 24

    fun reservePx(density: Float, height: Int, gestureBottom: Int, landscape: Boolean): Int {
        fun dp(value: Int) = (value * density).roundToInt()
        return if (landscape) {
            maxOf(gestureBottom + dp(LANDSCAPE_GAP_DP), dp(LANDSCAPE_MIN_DP))
                .coerceAtMost(height * 12 / 100)
        } else {
            maxOf(dp(RESERVE_DP), gestureBottom + dp(GESTURE_GAP_DP))
        }
    }

    fun virtualBottomAllowed(providerMajor: Int, adaptive: Boolean, addressSession: Boolean, realIme: Boolean) =
        providerMajor >= 139 && !adaptive && !addressSession && !realIme
}
