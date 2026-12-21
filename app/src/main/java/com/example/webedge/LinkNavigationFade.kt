package com.example.webedge

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.sqrt

/** A single, disposable frame for an HTTP(S) link opening in the active regular WebView. */
internal class LinkNavigationFade(
    private val contentHost: FrameLayout,
    private val webHost: FrameLayout,
    private val handler: Handler,
    private val pageColor: () -> Int,
    private val awaitFrame: (WebView, () -> Unit) -> (() -> Unit) = ::awaitWebViewFrame
) {
    private class Cover(val web: WebView, val image: ImageView, var url: String) {
        var awaitingStart = true
        var committed = false
        var presented = false
        var layoutReady = false
        var revision = 0
        var cancelFrame: (() -> Unit)? = null
        var animator: ValueAnimator? = null
    }

    private var active: Cover? = null
    private val timeout = Runnable { cancel() }

    fun holds(view: WebView) = active?.web === view

    fun request(view: WebView, target: String, eligibleLink: Boolean, redirect: Boolean) {
        if (redirect) {
            val cover = active?.takeIf { it.web === view } ?: return
            if (cover.animator != null || !isHttpUrl(target)) {
                cancel(view)
                return
            }
            if (documentUrl(target) != cover.url) {
                cover.revision++
                cover.cancelFrame?.invoke()
                cover.cancelFrame = null
                cover.url = documentUrl(target)
                cover.awaitingStart = true
                cover.committed = false
                cover.presented = false
                cover.layoutReady = false
            }
            return
        }

        cancel()
        val sourceUrl = view.url ?: return
        if (!eligibleLink || !ValueAnimator.areAnimatorsEnabled() || !isHttpUrl(target) ||
            documentUrl(sourceUrl) == documentUrl(target) || view.parent !== webHost ||
            !view.isAttachedToWindow || !view.isShown || view.alpha < .99f ||
            view.width <= 0 || view.height <= 0 || contentHost.indexOfChild(webHost) < 0) return

        val bitmap = capture(view) ?: return
        val image = ImageView(view.context).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setImageBitmap(bitmap)
        }
        val cover = Cover(view, image, documentUrl(target))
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
    }

    fun committed(view: WebView, url: String) {
        val cover = forDocument(view, url) ?: return
        // Chromium can commit a redirect target without another onPageStarted.
        cover.awaitingStart = false
        cover.committed = true
        revealIfReady(cover)
    }

    fun presented(view: WebView) {
        val cover = forDocument(view, view.url ?: return) ?: return
        cover.presented = true
        revealIfReady(cover)
    }

    fun layoutReady(view: WebView, url: String) {
        val cover = forDocument(view, url) ?: return
        cover.layoutReady = true
        revealIfReady(cover)
    }

    fun failed(view: WebView, url: String) {
        if (active?.let { it.web === view && it.url == documentUrl(url) } == true) cancel(view)
    }

    private fun forDocument(view: WebView, url: String): Cover? =
        active?.takeIf { it.web === view && it.url == documentUrl(url) && view.url?.let(::documentUrl) == it.url }

    private fun revealIfReady(cover: Cover) {
        if (!cover.committed || !cover.presented || !cover.layoutReady ||
            cover.cancelFrame != null || cover.animator != null) return
        val revision = cover.revision
        cover.cancelFrame = awaitFrame(cover.web) {
            if (active !== cover || cover.revision != revision) return@awaitFrame
            cover.cancelFrame = null
            if (forDocument(cover.web, cover.url) !== cover || !ValueAnimator.areAnimatorsEnabled() ||
                cover.web.parent !== webHost || !cover.web.isAttachedToWindow) {
                cancel()
                return@awaitFrame
            }
            val animator = AnimationSystem.floatTimeline(1f, 0f, FADE_MS, LinearInterpolator()).apply {
                addUpdateListener { cover.image.alpha = it.animatedValue as Float }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (active === cover && cover.animator === animation) {
                            cover.animator = null
                            this@LinkNavigationFade.cancel()
                        }
                    }
                })
            }
            cover.animator = animator
            animator.start()
        }
    }

    fun cancel(view: WebView? = null) {
        val cover = active ?: return
        if (view != null && cover.web !== view) return
        active = null
        handler.removeCallbacks(timeout)
        cover.cancelFrame?.invoke()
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
        const val FADE_MS = 160L

        fun documentUrl(url: String) = url.substringBefore('#')

        fun isHttpUrl(url: String): Boolean {
            val uri = Uri.parse(url)
            return (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.host.isNullOrEmpty()
        }
    }
}
