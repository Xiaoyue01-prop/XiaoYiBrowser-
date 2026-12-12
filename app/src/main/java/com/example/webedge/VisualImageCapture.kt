package com.example.webedge

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.app.Activity
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.WindowManager
import android.util.Base64
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    data class Target(val web: WebView, val url: String, val page: String?, val cssX: Float, val cssY: Float, val xFraction: Float, val yFraction: Float)
    data class Captured(val bitmap: Bitmap, val visibleOnly: Boolean, val languageHint: String)

    suspend fun read(target: Target, activity: Activity? = null, isCurrent: () -> Boolean): Captured? {
        val web = target.web
        if (!isCurrent() || target.url.length > 16384 || !target.cssX.isFinite() || !target.cssY.isFinite()) return null
        val script = """
            (function(){try {
              const url = ${JSONObject.quote(target.url)};
              const v = window.visualViewport;
              const vw=v?v.width:window.innerWidth, vh=v?v.height:window.innerHeight;
              const points = [[${target.xFraction}*vw+(v?v.offsetLeft:0),${target.yFraction}*vh+(v?v.offsetTop:0)], [${target.cssX},${target.cssY}]];
              let img=null;
              for (const [x,y] of points) {
                const el=document.elementFromPoint(x,y), candidate=el&&el.closest('img');
                if (candidate && (candidate.currentSrc || candidate.src) === url) {img=candidate;break;}
              }
              if (!img || (img.currentSrc || img.src) !== url || !img.complete || !img.naturalWidth || !img.naturalHeight) return null;
              const r = img.getBoundingClientRect();
              const out = {left:r.left-(v?v.offsetLeft:0),top:r.top-(v?v.offsetTop:0),
                right:r.right-(v?v.offsetLeft:0),bottom:r.bottom-(v?v.offsetTop:0),
                vw:vw,vh:vh,lang:(img.closest('[lang]')?.lang || document.documentElement.lang || '').slice(0,32)};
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
        val info = runCatching { JSONObject(raw) }.getOrNull() ?: run { Log.w("SummitVisual", "capture: DOM target unavailable"); return null }
        val hint = info.optString("lang").take(32)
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
            if (bitmap != null) return Captured(bitmap, false, hint)
        }
        // Passive QR probes may not capture the window while a menu is over the image.
        // Explicit actions capture before presenting the viewer, never from another app.
        val owner = activity ?: return null
        if (!web.isShown || !web.isAttachedToWindow ||
            (owner.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0) return null
        if (withTimeoutOrNull(450L) {
                while (!owner.hasWindowFocus() && isCurrent()) delay(16L)
                owner.hasWindowFocus() && isCurrent()
            } != true) return null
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
        // Global visible rect is root-relative, unlike getLocalVisibleRect (which can include WebView scroll offsets).
        val visible = Rect()
        if (!web.getGlobalVisibleRect(visible)) return null
        val rootLoc = IntArray(2); web.rootView.getLocationInWindow(rootLoc)
        visible.offset(rootLoc[0], rootLoc[1])
        val source = Rect(left, top, right, bottom)
        val loc = IntArray(2); web.getLocationInWindow(loc)
        source.offset(loc[0], loc[1])
        if (!source.intersect(visible) || source.width() < 8 || source.height() < 8) return null
        val decor = owner.window.decorView
        if (!source.intersect(0, 0, decor.width, decor.height) || source.width() < 8 || source.height() < 8) return null
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(source.width(), source.height()))
        // Wait for a fresh WebView frame after removal of the context menu.
        withTimeoutOrNull(900L) {
            suspendCancellableCoroutine<Unit> { cont ->
                web.postVisualStateCallback(0L, object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        web.postOnAnimation { web.postOnAnimation { if (cont.isActive) cont.resumeWith(Result.success(Unit)) } }
                    }
                })
            }
        } ?: return null
        if (!isCurrent() || !owner.hasWindowFocus() || !web.isShown ||
            (owner.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0) return null
        val bitmap = Bitmap.createBitmap((source.width() * scale).roundToInt().coerceAtLeast(1),
            (source.height() * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val result = withTimeoutOrNull(1800L) {
            suspendCancellableCoroutine<Int> { cont ->
                try {
                    PixelCopy.request(owner.window, source, bitmap, { code ->
                        if (cont.isActive) cont.resumeWith(Result.success(code)) else bitmap.recycle()
                    }, Handler(Looper.getMainLooper()))
                } catch (e: Exception) {
                    bitmap.recycle()
                    if (cont.isActive) cont.resumeWith(Result.success(PixelCopy.ERROR_UNKNOWN))
                }
            }
        }
        if (result != PixelCopy.SUCCESS || !isCurrent()) {
            Log.w("SummitVisual", "capture: PixelCopy result=$result")
            if (result != null && !bitmap.isRecycled) bitmap.recycle()
            return null
        }
        val first = bitmap.getPixel(0, 0)
        val hasDetail = (0..12).any { y -> (0..12).any { x ->
            bitmap.getPixel(x * (bitmap.width - 1) / 12, y * (bitmap.height - 1) / 12) != first
        } }
        if (!hasDetail) { bitmap.recycle(); Log.w("SummitVisual", "capture: uniform frame"); return null }
        return Captured(bitmap, true, hint)
    }
}
