package com.example.webedge

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.sqrt

/** Holds the old page until a same-tab navigation has submitted a drawable frame. */
internal class WebNavigationFade(
    private val contentHost: FrameLayout,
    private val webHost: FrameLayout,
    private val handler: Handler,
    private val pageColor: () -> Int
) {
    enum class Kind { LINK, ADDRESS, HISTORY, RELOAD }

    private class Cover(
        val web: WebView,
        val image: ImageView,
        val sourceUrl: String,
        var url: String,
        val kind: Kind,
        val requestedAt: Long
    ) {
        var awaitingStart = true
        var committed = false
        var animator: ValueAnimator? = null
    }

    private var active: Cover? = null
    private val timeout = Runnable { cancel() }

    fun holds(view: WebView) = active?.web === view

    fun onRequest(view: WebView, target: String, eligibleLink: Boolean, redirect: Boolean) {
        val cover = active?.takeIf { it.web === view }
        if (redirect) {
            if (cover == null) return
            if (cover.animator != null || !isHttpUrl(target)) {
                cancel(view)
            } else if (documentUrl(target) != cover.url) {
                cover.url = documentUrl(target)
                cover.awaitingStart = true
                cover.committed = false
            }
            return
        }

        // Some providers report the already requested history navigation here without a gesture.
        if (cover?.awaitingStart == true && cover.url == documentUrl(target)) return
        if (eligibleLink) begin(view, target, Kind.LINK) else cancel(view)
    }

    fun begin(view: WebView, target: String, kind: Kind) {
        cancel()
        val source = view.url ?: return
        val sourceDocument = documentUrl(source)
        val targetDocument = documentUrl(target)
        val sameDocument = sourceDocument == targetDocument
        val fragmentChanged = sameDocument && Uri.parse(source).encodedFragment != Uri.parse(target).encodedFragment
        // Fragment navigation keeps the current document. Reload can keep the exact URL.
        if ((sameDocument && kind == Kind.LINK) ||
            (fragmentChanged && kind != Kind.RELOAD) ||
            !ValueAnimator.areAnimatorsEnabled() || !isHttpUrl(target) || view.parent !== webHost ||
            !view.isAttachedToWindow || !view.isShown || view.alpha < .99f ||
            view.width <= 0 || view.height <= 0 || contentHost.indexOfChild(webHost) < 0) return

        val bitmap = capture(view) ?: return
        val image = ImageView(view.context).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setImageBitmap(bitmap)
        }
        val cover = Cover(view, image, sourceDocument, targetDocument, kind, SystemClock.uptimeMillis())
        val position = IntArray(2).also(view::getLocationInWindow)
        val hostPosition = IntArray(2).also(contentHost::getLocationInWindow)
        val lp = FrameLayout.LayoutParams(view.width, view.height, Gravity.LEFT or Gravity.TOP).apply {
            leftMargin = position[0] - hostPosition[0]
            topMargin = position[1] - hostPosition[1]
        }
        // Above the page, below the browser's existing fades and overlays, outside the toolbar's blur target.
        contentHost.addView(image, contentHost.indexOfChild(webHost) + 1, lp)
        active = cover
        handler.postDelayed(timeout, HOLD_TIMEOUT_MS)
    }

    fun started(view: WebView, url: String) {
        val cover = active?.takeIf { it.web === view } ?: return
        if (!cover.awaitingStart || cover.url != documentUrl(url)) {
            cancel(view)
            return
        }
        cover.awaitingStart = false
        cover.committed = false
    }

    fun committed(view: WebView, url: String) {
        val cover = forDocument(view, url) ?: return
        // Chromium can commit a redirect target without another onPageStarted.
        cover.awaitingStart = false
        cover.committed = true
    }

    /** Same-document history and some cached restores report the new URL without a commit callback. */
    fun historyEntryAvailable(view: WebView, url: String): Boolean {
        val cover = forDocument(view, url) ?: return false
        if (cover.kind != Kind.HISTORY || cover.committed || cover.sourceUrl == cover.url) return false
        cover.committed = true
        return true
    }

    fun presented(view: WebView) {
        val cover = forDocument(view, view.url ?: return) ?: return
        if (!cover.committed || cover.animator != null) return
        if (SystemClock.uptimeMillis() - cover.requestedAt <= INSTANT_FRAME_MS ||
            !ValueAnimator.areAnimatorsEnabled() || view.parent !== webHost || !view.isAttachedToWindow) {
            cancel(view)
            return
        }

        val animator = AnimationSystem.floatTimeline(1f, 0f, FADE_MS, FADE_EASE)
        animator.addUpdateListener { cover.image.alpha = it.animatedValue as Float }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (active === cover && cover.animator === animation) {
                    cover.animator = null
                    cancel(view)
                }
            }
        })
        cover.animator = animator
        // Wait one display frame so the first committed WebView paint is composited before lifting the cover.
        view.postOnAnimation {
            if (active === cover && cover.animator === animator && view.isAttachedToWindow) {
                animator.start()
            }
        }
    }

    fun failed(view: WebView, url: String) {
        if (active?.let { it.web === view && it.url == documentUrl(url) } == true) cancel(view)
    }

    private fun forDocument(view: WebView, url: String): Cover? =
        active?.takeIf { it.web === view && it.url == documentUrl(url) && view.url?.let(::documentUrl) == it.url }

    fun cancel(view: WebView? = null) {
        val cover = active ?: return
        if (view != null && cover.web !== view) return
        active = null
        handler.removeCallbacks(timeout)
        AnimationSystem.discardTimeline(cover.animator)
        contentHost.removeView(cover.image)
        cover.image.setImageDrawable(null)
    }

    private fun capture(view: WebView): Bitmap? = try {
        val width = view.width
        val height = view.height
        val scale = sqrt(MAX_PIXELS.toDouble() / (width.toDouble() * height)).coerceAtMost(1.0)
        val bitmap = Bitmap.createBitmap(
            (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), Bitmap.Config.RGB_565
        )
        val canvas = Canvas(bitmap)
        canvas.drawColor(pageColor())
        canvas.scale(bitmap.width.toFloat() / width, bitmap.height.toFloat() / height)
        canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
        view.draw(canvas)
        bitmap
    } catch (_: RuntimeException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private companion object {
        const val MAX_PIXELS = 2_500_000
        const val HOLD_TIMEOUT_MS = 10_000L
        // Keep a subtle cross-dissolve even on quick cached restores; only skip near-instant frames.
        const val INSTANT_FRAME_MS = 30L
        const val FADE_MS = 230L
        val FADE_EASE = PathInterpolator(0.2f, 0f, 0f, 1f)

        fun documentUrl(url: String): String {
            val origin = UrlIdentity.parse(url)?.origin ?: return url.substringBefore('#')
            val uri = Uri.parse(url)
            val path = uri.encodedPath.orEmpty().ifEmpty { "/" }
            val query = uri.encodedQuery?.let { "?$it" }.orEmpty()
            // WebView can add the root slash and normalize the origin before its first callback.
            return origin + path + query
        }

        fun isHttpUrl(url: String): Boolean {
            val uri = Uri.parse(url)
            return (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.host.isNullOrEmpty()
        }
    }
}
