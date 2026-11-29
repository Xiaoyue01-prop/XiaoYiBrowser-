package com.example.webedge

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.util.Base64
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** No extra HTTP request, cookie export, JavaScript bridge, or file cache. */
internal object VisualImageCapture {
    private const val MAX_SIDE = 1600
    private const val MAX_ENCODED = 5_000_000
    data class Target(val web: WebView, val url: String, val page: String?, val cssX: Float, val cssY: Float)
    data class Captured(val bitmap: Bitmap, val visibleOnly: Boolean)

    suspend fun read(target: Target, isCurrent: () -> Boolean): Captured? {
        val web = target.web
        if (!isCurrent() || target.url.length > 16384 || !target.cssX.isFinite() || !target.cssY.isFinite()) return null
        val script = """
            (function(){try {
              const url = ${JSONObject.quote(target.url)};
              const el = document.elementFromPoint(${target.cssX},${target.cssY});
              const img = el && el.closest('img');
              if (!img || (img.currentSrc || img.src) !== url || !img.complete || !img.naturalWidth || !img.naturalHeight) return null;
              const r = img.getBoundingClientRect();
              const v = window.visualViewport;
              const out = {left:r.left-(v?v.offsetLeft:0),top:r.top-(v?v.offsetTop:0),
                right:r.right-(v?v.offsetLeft:0),bottom:r.bottom-(v?v.offsetTop:0),
                vw:v?v.width:window.innerWidth,vh:v?v.height:window.innerHeight};
              try {
                const scale = Math.min(1, $MAX_SIDE / Math.max(img.naturalWidth,img.naturalHeight));
                const c=document.createElement('canvas');
                c.width=Math.max(1,Math.round(img.naturalWidth*scale));
                c.height=Math.max(1,Math.round(img.naturalHeight*scale));
                const ctx=c.getContext('2d'); ctx.fillStyle='#fff'; ctx.fillRect(0,0,c.width,c.height);
                ctx.drawImage(img,0,0,c.width,c.height);
                const data=c.toDataURL('image/jpeg',0.92).split(',')[1];
                if (data && data.length <= $MAX_ENCODED) out.data=data;
              } catch(e) {} // Cross-origin image: only the visible WebView region may be read.
              return out;
            }catch(e){return null}})();
        """.trimIndent()
        val raw = withTimeoutOrNull(2500L) {
            suspendCancellableCoroutine<String?> { cont ->
                try { web.evaluateJavascript(script) { if (cont.isActive) cont.resumeWith(Result.success(it)) } }
                catch (_: Exception) { if (cont.isActive) cont.resumeWith(Result.success(null)) }
            }
        } ?: return null
        if (!isCurrent() || raw.length > MAX_ENCODED + 4096) return null
        val info = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val encoded = info.optString("data")
        if (encoded.isNotBlank() && encoded.length <= MAX_ENCODED) {
            val bitmap = withContext(Dispatchers.Default) {
                runCatching {
                    val bytes = Base64.decode(encoded, Base64.DEFAULT)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth !in 1..MAX_SIDE || bounds.outHeight !in 1..MAX_SIDE) null
                    else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()
            }
            if (!isCurrent()) return null
            if (bitmap != null) return Captured(bitmap, false)
        }
        // Draw only WebView, not the browser chrome/menu/other applications. No network fallback.
        val vw = info.optDouble("vw"); val vh = info.optDouble("vh")
        if (web.width <= 0 || web.height <= 0 || !vw.isFinite() || !vh.isFinite() || vw <= 0 || vh <= 0) return null
        val sx = web.width / vw
        val sy = sx // CSS pixels are square; keyboard / insets may shrink visible height.
        fun coordinate(key: String, scale: Double, max: Int, roundUp: Boolean): Int? {
            val value = info.optDouble(key) * scale
            if (!value.isFinite()) return null
            return (if (roundUp) ceil(value) else floor(value)).coerceIn(0.0, max.toDouble()).toInt()
        }
        val left = coordinate("left", sx, web.width, false) ?: return null
        val top = coordinate("top", sy, web.height, false) ?: return null
        val right = coordinate("right", sx, web.width, true) ?: return null
        val bottom = coordinate("bottom", sy, web.height, true) ?: return null
        val w = right - left; val h = bottom - top
        if (w < 8 || h < 8 || !isCurrent()) return null
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(w, h))
        return runCatching {
            val bitmap = Bitmap.createBitmap((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.scale(scale, scale)
            canvas.translate(-left.toFloat(), -top.toFloat())
            web.draw(canvas)
            Captured(bitmap, true)
        }.getOrNull()
    }
}
