package com.example.webedge

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/**
 * Intercepts single-choice HTML <select> taps in WebView via WebMessageListener + JavaScriptReplyProxy
 * (no @JavascriptInterface, no evaluateJavascript) and presents Summit's Liquid Glass picker dialog.
 * Multiple-select, date/time inputs, and unsupported edge cases fall back cleanly to Summit's frosted dialog theme.
 */
internal object WebSelectPicker {
    private const val BRIDGE_NAME = "__summitSelect"
    private const val MAX_PAYLOAD_CHARS = 16_384
    private const val MAX_OPTIONS = 200
    private const val MAX_LABEL_CHARS = 120
    private const val MAX_TITLE_CHARS = 64

    private const val SELECT_PICKER_JS = """
(function(){
  if (window.__summitSelectInstalled) return;
  window.__summitSelectInstalled = true;
  var activeSelect = null;
  function findLabel(sel) {
    try {
      var aria = sel.getAttribute('aria-label');
      if (aria && aria.trim()) return aria.trim().slice(0, 64);
      if (sel.labels && sel.labels.length > 0) {
        var txt = (sel.labels[0].textContent || '').replace(/\s+/g, ' ').trim();
        if (txt) return txt.slice(0, 64);
      }
      var title = sel.getAttribute('title');
      if (title && title.trim()) return title.trim().slice(0, 64);
    } catch (_) {}
    return '';
  }
  function isInterceptable(sel) {
    if (!sel || sel.tagName !== 'SELECT') return false;
    if (sel.disabled || sel.multiple) return false;
    if (sel.size && sel.size > 1) return false;
    var opts = sel.options;
    return !!opts && opts.length >= 1 && opts.length <= 200;
  }
  function openPicker(sel, ev) {
    var bridge = window.__summitSelect;
    if (!bridge || typeof bridge.postMessage !== 'function') return;
    if (!ev || ev.isTrusted !== true) return;
    if (!isInterceptable(sel)) return;
    ev.preventDefault();
    ev.stopPropagation();
    try { sel.blur(); } catch (_) {}
    var opts = sel.options;
    var labels = [];
    for (var i = 0; i < opts.length; i++) {
      var text = (opts[i].textContent || opts[i].label || '').replace(/\s+/g, ' ').trim();
      labels.push(text.slice(0, 120));
    }
    activeSelect = sel;
    bridge.onmessage = function(reply) {
      var target = activeSelect;
      activeSelect = null;
      if (!target || !reply || typeof reply.data !== 'string') return;
      var idx = parseInt(reply.data, 10);
      if (!(idx >= 0 && idx < target.options.length)) return;
      if (target.options[idx] && target.options[idx].disabled) return;
      if (target.selectedIndex === idx) return;
      try {
        var setter = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'selectedIndex');
        if (setter && setter.set) setter.set.call(target, idx);
        else target.selectedIndex = idx;
      } catch (_) {
        target.selectedIndex = idx;
      }
      try { target.dispatchEvent(new Event('input', { bubbles: true })); } catch (_) {}
      try { target.dispatchEvent(new Event('change', { bubbles: true })); } catch (_) {}
    };
    try {
      bridge.postMessage(JSON.stringify({
        t: findLabel(sel),
        o: labels,
        s: sel.selectedIndex
      }));
    } catch (_) {
      activeSelect = null;
    }
  }
  document.addEventListener('mousedown', function(ev) {
    var el = ev.target;
    if (el && el.tagName === 'OPTION') el = el.parentElement;
    if (isInterceptable(el)) openPicker(el, ev);
  }, true);
})();
"""

    fun install(view: WebView, dialogs: () -> GlassDialogController) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) return
        WebViewCompat.addWebMessageListener(
            view,
            BRIDGE_NAME,
            setOf("*"),
            object : WebViewCompat.WebMessageListener {
                override fun onPostMessage(
                    webView: WebView,
                    message: WebMessageCompat,
                    sourceOrigin: Uri,
                    isMainFrame: Boolean,
                    replyProxy: JavaScriptReplyProxy
                ) {
                    if (message.type != WebMessageCompat.TYPE_STRING) return
                    val raw = message.data ?: return
                    if (raw.length > MAX_PAYLOAD_CHARS || !isAllowedOrigin(sourceOrigin)) return
                    val parsed = runCatching { JSONObject(raw) }.getOrNull() ?: return
                    val arr = parsed.optJSONArray("o") ?: return
                    if (arr.length() !in 1..MAX_OPTIONS) return
                    val labels = ArrayList<String>(arr.length())
                    for (i in 0 until arr.length()) {
                        labels += arr.optString(i, "").take(MAX_LABEL_CHARS)
                    }
                    val selected = parsed.optInt("s", -1).let { if (it in labels.indices) it else -1 }
                    val title = parsed.optString("t", "").trim().take(MAX_TITLE_CHARS).ifEmpty { "Chọn" }
                    webView.post {
                        if (!webView.isAttachedToWindow || !webView.isShown) return@post
                        dialogs().choose(title, labels, selected) { chosen ->
                            runCatching { replyProxy.postMessage(chosen.toString()) }
                        }
                    }
                }
            }
        )
        WebViewCompat.addDocumentStartJavaScript(view, SELECT_PICKER_JS, setOf("*"))
    }

    private fun isAllowedOrigin(origin: Uri): Boolean {
        val scheme = origin.scheme?.lowercase() ?: return false
        return (scheme == "https" || scheme == "http") && !origin.host.isNullOrBlank()
    }
}
