package com.example.webedge

import android.webkit.WebView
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
                    // A/B: retain native Smooth selection but do not forward a synthetic IME inset.
                    allowVirtual = false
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

    fun apply(view: WebView, insets: WindowInsetsCompat, barBottom: Int, reservePx: Int,
              adaptive: Boolean, addressSession: Boolean, providerMajor: Int): WindowInsetsCompat {
        val session = active ?: return insets
        if (!allowVirtual || session.view !== view || session.url != view.url || !allow(view)) return insets
        val ime = WindowInsetsCompat.Type.ime()
        if (!SelectionSmoothPolicy.virtualBottomAllowed(providerMajor, adaptive, addressSession,
                insets.isVisible(ime) || insets.getInsets(ime).bottom > 0)) return insets
        return WindowInsetsCompat.Builder(insets)
            .setInsets(ime, Insets.of(0, 0, 0, barBottom + reservePx))
            .setVisible(ime, true)
            .build()
    }
}

internal object SelectionSmoothPolicy {
    const val RESERVE_DP = 72
    fun virtualBottomAllowed(providerMajor: Int, adaptive: Boolean, addressSession: Boolean, realIme: Boolean) =
        providerMajor >= 139 && !adaptive && !addressSession && !realIme
}
