package com.example.webedge

import com.example.webedge.RenderingCounters.Event

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import android.webkit.WebView
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurViewFacade
import eightbitlab.com.blurview.SummitBackdrop
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

internal enum class MenuBackdropMode {
    LEGACY, LIVE_AFFINE, GPU_OVERSCAN;

    companion object {
        private val releaseMode = LIVE_AFFINE

        fun resolve(context: Context): MenuBackdropMode {
            if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return releaseMode
            return when {
                Log.isLoggable("SummitGlassLegacy", Log.DEBUG) -> LEGACY
                Log.isLoggable("SummitGlassOverscan", Log.DEBUG) -> GPU_OVERSCAN
                else -> releaseMode
            }
        }
    }
}

/** MenuController's backdrop only. The parent owns geometry and the superclass owns the lens. */
internal class MenuGlassBackdropView(
    context: Context,
    private val density: Float,
    private val corner: Float,
    private val target: BlurTarget,
    private val mode: MenuBackdropMode,
    private val staticSource: () -> WebView?,
    seabedGlass: Boolean,
) : LiquidGlassBlurView(context, density, corner, seabedGlass = seabedGlass) {
    private val targetToWindow = Matrix()
    private val glassToWindow = Matrix()
    private val affineMapping = MenuAffineMapping()
    private val targetToGlass get() = affineMapping.inverse
    private val glassToTarget get() = affineMapping.forward
    private val pull = Matrix()
    private val drawnMatrix = Matrix()
    private val previousMenuBounds = RectF()
    private val menuBounds = RectF()
    private val sampleBounds = RectF()
    private val matrixValues = FloatArray(9)
    private val crop = Rect()
    // Use the same managed hardware blur as the address pill. Its origin already
    // coincides with the target after applying targetToGlass to this child.
    private val sampler = object : AlignedBlurView(context) {
        override fun getLocationOnScreen(outLocation: IntArray) = target.getLocationOnScreen(outLocation)
    }
    private val texturePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var overlay = Color.TRANSPARENT
    private var radius = GlassSystem.GLASS_BLUR_RADIUS_DP * density
    private var snapshot: Bitmap? = null
    private var alignmentValid = false
    private var activeSource: WebView? = null
    private val sourcePosition = IntArray(2)
    private val sourceState = IntArray(9)
    private var sourceScale = 0f
    private var sourceColor: Int? = null
    private var revision = 0L
    private var attemptedRevision = -1L
    private var pending = false
    private var observer: ViewTreeObserver? = null
    private var captures = 0
    private var buffers = 0
    private var successfulCaptures = 0
    private var capturedBytes = 0L
    private var lastCaptureMs = 0L
    private var drawBackend = "legacy"

    private val captureWhenSettled = Runnable { requestCapture() }
    private val captureTimeout = Runnable {
        if (pending) {
            cancelCapture()
            attemptedRevision = revision
        }
    }
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        layoutSampler()
        refreshAlignment()
        if (mode == MenuBackdropMode.GPU_OVERSCAN) refreshSource()
        true
    }

    init {
        sampler.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(sampler)
    }

    // Both live and cached frames must stay noise-free before refraction.
    override fun setupWith(rootView: BlurTarget): BlurViewFacade =
        sampler.setupWith(rootView, 4f, false)

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        layoutSampler()
    }

    private fun layoutSampler() {
        if (target.width > 0 && target.height > 0 &&
            (sampler.width != target.width || sampler.height != target.height)) {
            sampler.layout(0, 0, target.width, target.height)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        observer = viewTreeObserver.also { it.addOnPreDrawListener(preDraw) }
    }

    override fun onDetachedFromWindow() {
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(preDraw)
        observer = null
        affineMapping.reset()
        activeSource = null
        cancelCapture()
        if (Log.isLoggable(LOG_TAG, Log.DEBUG)) {
            Log.d(LOG_TAG, "session=$mode captures=$captures successful=$successfulCaptures " +
                "bufferSetups=$buffers lastTextureBytes=$capturedBytes lastCaptureMs=$lastCaptureMs")
        }
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (mode == MenuBackdropMode.GPU_OVERSCAN) {
            cancelCapture()
            previousMenuBounds.setEmpty()
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible && mode == MenuBackdropMode.GPU_OVERSCAN && activeSource != null) {
            activeSource = null
            cancelCapture()
            previousMenuBounds.setEmpty()
        }
    }

    override fun setBlurRadius(radius: Float): BlurViewFacade {
        if (this.radius != radius) {
            this.radius = radius
            cancelCapture()
        }
        return sampler.setBlurRadius(radius)
    }

    override fun setOverlayColor(color: Int): BlurViewFacade {
        if (overlay != color) {
            overlay = color
            invalidate()
        }
        return super.setOverlayColor(color)
    }

    fun updatePull(matrix: Matrix?) {
        if (matrix != null) pull.set(matrix) else pull.reset()
        invalidate()
    }

    override fun setMovingContour(contour: LiquidGeometry.Contour?, gain: Float) {
        val wasMoving = hasMovingContour
        super.setMovingContour(contour, gain)
        if (wasMoving || hasMovingContour) invalidate()
    }

    private fun refreshAlignment(requestDraw: Boolean = true) {
        val card = parent as? MenuCardLayout
        val layer = card?.parent as? View
        val wasValid = alignmentValid
        alignmentValid = false
        if (card != null && layer != null && target.isAttachedToWindow &&
            windowToken == target.windowToken && target.width > 0 && target.height > 0) {
            glassToWindow.reset()
            layer.transformMatrixToGlobal(glassToWindow)
            // Keep the menu's explicit draw-time pull and the platform mapping of its layer.
            LiveAffineCoordinates.appendChild(glassToWindow, card, layer, pull)
            LiveAffineCoordinates.appendChild(glassToWindow, this, card, null)
            targetToWindow.reset()
            target.transformMatrixToGlobal(targetToWindow)
            // Preserve the existing two inversions, including singular failure and rounding.
            alignmentValid = affineMapping.resolve(glassToWindow, targetToWindow)
        } else {
            affineMapping.reset()
        }
        if (requestDraw && (wasValid != alignmentValid || alignmentValid && targetToGlass != drawnMatrix)) {
            invalidate()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (DeveloperTools.ENABLED) RenderingCounters.add(Event.MENU_DRAW)
        // A morph can update the card after our pre-draw listener ran.
        refreshAlignment(requestDraw = false)
        val texture = snapshot
        if (alignmentValid) drawnMatrix.set(targetToGlass)
        if (canvas.isHardwareAccelerated && alignmentValid && texture != null &&
            !hasMovingContour && snapshotCoversSamples()) {
            recordBackend("overscan")
            canvas.save()
            canvas.concat(targetToGlass)
            canvas.drawBitmap(texture, null, crop, texturePaint)
            canvas.restore()
        } else {
            recordBackend("live")
            canvas.save()
            if (alignmentValid) canvas.concat(targetToGlass)
            super.dispatchDraw(canvas)
            canvas.restore()
        }
        if (overlay != Color.TRANSPARENT) canvas.drawColor(overlay)
    }

    private fun snapshotCoversSamples(): Boolean {
        sampleBounds.set(0f, 0f, width.toFloat(), height.toFloat())
        glassToTarget.mapRect(sampleBounds)
        glassToTarget.getValues(matrixValues)
        val bend = if (hasOpticalEffect) MenuBackdropBounds.refraction(width, height, density, corner) else 0.0
        val guard = MenuBackdropBounds.blurSupport(radius) + 1.0
        val dx = bend * hypot(matrixValues[Matrix.MSCALE_X], matrixValues[Matrix.MSKEW_X]) + guard
        val dy = bend * hypot(matrixValues[Matrix.MSKEW_Y], matrixValues[Matrix.MSCALE_Y]) + guard
        // The original target edge already supplies the blur kernel's clamp condition.
        return (crop.left == 0 || sampleBounds.left - dx >= crop.left) &&
            (crop.top == 0 || sampleBounds.top - dy >= crop.top) &&
            (crop.right == target.width || sampleBounds.right + dx <= crop.right) &&
            (crop.bottom == target.height || sampleBounds.bottom + dy <= crop.bottom)
    }

    private fun recordBackend(backend: String) {
        if (backend == drawBackend) return
        drawBackend = backend
        if (Log.isLoggable(LOG_TAG, Log.DEBUG)) Log.d(LOG_TAG, "session=$mode draw=$backend")
    }

    @Suppress("DEPRECATION")
    private fun refreshSource() {
        // An arbitrary WebView can animate pixels without a navigation or scroll callback.
        // The diagnostic fixture is explicitly static. Other pages always use live sampling.
        val web = staticSource()
        val window = (context as? android.app.Activity)?.window
        val eligible = alignmentValid && isHardwareAccelerated && isShown && width > 0 && height > 0 &&
            web?.isAttachedToWindow == true && web.url == STATIC_FIXTURE &&
            window != null && window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE == 0
        if (!eligible) {
            if (activeSource != null) cancelCapture()
            activeSource = null
            previousMenuBounds.setEmpty()
            return
        }
        web.getLocationOnScreen(sourcePosition)
        val scale = web.scale
        val color = GlassSystem.currentPageBackground()
        if (web !== activeSource || web.scrollX != sourceState[0] || web.scrollY != sourceState[1] ||
            web.width != sourceState[2] || web.height != sourceState[3] ||
            target.width != sourceState[4] || target.height != sourceState[5] ||
            sourcePosition[0] != sourceState[6] || sourcePosition[1] != sourceState[7] ||
            resources.configuration.uiMode != sourceState[8] || scale != sourceScale || color != sourceColor) {
            cancelCapture()
            activeSource = web
            sourceState[0] = web.scrollX
            sourceState[1] = web.scrollY
            sourceState[2] = web.width
            sourceState[3] = web.height
            sourceState[4] = target.width
            sourceState[5] = target.height
            sourceState[6] = sourcePosition[0]
            sourceState[7] = sourcePosition[1]
            sourceState[8] = resources.configuration.uiMode
            sourceScale = scale
            sourceColor = color
            previousMenuBounds.setEmpty()
        }
        if (hasMovingContour || !pull.isIdentity || isLayoutRequested) {
            if (pending) cancelCapture()
            return
        }
        menuBounds.set(0f, 0f, width.toFloat(), height.toFloat())
        glassToTarget.mapRect(menuBounds)
        // Crop margins assume a settled, unscaled card in target space.
        if (kotlin.math.abs(menuBounds.width() - width) > .01f ||
            kotlin.math.abs(menuBounds.height() - height) > .01f || !glassToTarget.rectStaysRect()) {
            if (snapshot != null || pending) cancelCapture()
            previousMenuBounds.setEmpty()
            return
        }
        if (menuBounds != previousMenuBounds) {
            cancelCapture()
            previousMenuBounds.set(menuBounds)
        }
        if (snapshot == null && !pending && attemptedRevision != revision) {
            pending = true
            postDelayed(captureWhenSettled, 160)
        }
    }

    private fun cancelCapture() {
        if (DeveloperTools.ENABLED && pending) RenderingCounters.add(Event.MENU_CAPTURE_CANCELED)
        removeCallbacks(captureWhenSettled)
        removeCallbacks(captureTimeout)
        revision++
        pending = false
        if (snapshot != null) {
            snapshot = null
            invalidate()
        }
    }

    private fun requestCapture() {
        val web = activeSource ?: return
        val token = revision
        if (!canCapture(web, token)) {
            pending = false
            return
        }
        if (DeveloperTools.ENABLED) RenderingCounters.add(Event.MENU_CAPTURE_REQUEST)
        try {
            web.postVisualStateCallback(token, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (!canCapture(web, token)) return
                    if (DeveloperTools.ENABLED) RenderingCounters.add(Event.MENU_VISUAL_READY)
                    viewTreeObserver.registerFrameCommitCallback {
                        post {
                            if (canCapture(web, token)) capture(token)
                        }
                    }
                    target.invalidate()
                    invalidate()
                }
            })
            postDelayed(captureTimeout, 1500)
        } catch (error: RuntimeException) {
            pending = false
            attemptedRevision = token
            Log.w(LOG_TAG, "Unable to schedule WebView capture, using live affine sampling", error)
        }
    }

    private fun canCapture(web: WebView, token: Long): Boolean =
        pending && token == revision && isAttachedToWindow && isShown && activeSource === web &&
            staticSource() === web && web.url == STATIC_FIXTURE && pull.isIdentity && !hasMovingContour

    private fun capture(token: Long) {
        removeCallbacks(captureTimeout)
        pending = false
        attemptedRevision = token
        val (padX, padY) = MenuBackdropBounds.padding(width, height, density,
            ElasticPull.MENU_LIMIT_DP * density, ElasticPull.REBOUND_DAMPING, corner, radius, hasOpticalEffect)
        crop.set(floor(previousMenuBounds.left - padX).toInt(), floor(previousMenuBounds.top - padY).toInt(),
            ceil(previousMenuBounds.right + padX).toInt(), ceil(previousMenuBounds.bottom + padY).toInt())
        if (!crop.intersect(0, 0, target.width, target.height) || crop.isEmpty ||
            crop.width().toLong() * crop.height() * 4 > MAX_TEXTURE_BYTES) return
        captures++
        if (DeveloperTools.ENABLED) RenderingCounters.add(Event.MENU_CAPTURE_ATTEMPT)
        val start = android.os.SystemClock.uptimeMillis()
        android.os.Trace.beginSection("SummitMenuOverscanCapture")
        snapshot = try {
            captureTexture()
        } catch (error: RuntimeException) {
            Log.w(LOG_TAG, "Overscan capture failed, using live affine sampling", error)
            null
        } finally {
            lastCaptureMs = android.os.SystemClock.uptimeMillis() - start
            android.os.Trace.endSection()
        }
        if (snapshot == null && Log.isLoggable(LOG_TAG, Log.DEBUG)) {
            Log.d(LOG_TAG, "Capture returned no usable buffer, using live affine sampling")
        }
        snapshot?.let {
            successfulCaptures++
            if (DeveloperTools.ENABLED) RenderingCounters.add(Event.MENU_CAPTURE_COMPLETED)
            if (DeveloperTools.ENABLED) RenderingCounters.add(Event.MENU_CAPTURE_BYTES, it.allocationByteCount.toLong())
            capturedBytes = it.allocationByteCount.toLong()
            invalidate()
        }
    }

    private fun captureTexture(): Bitmap? {
        val sourceNode = SummitBackdrop.displayList(target)
        if (!sourceNode.hasDisplayList()) return null
        val reader = ImageReader.newInstance(crop.width(), crop.height(), PixelFormat.RGBA_8888, 1,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        buffers++
        try {
            val node = RenderNode("Summit Menu overscan crop")
            node.setPosition(0, 0, crop.width(), crop.height())
            node.setRenderEffect(blurEffect(radius))
            val recording = node.beginRecording()
            try {
                recording.translate(-crop.left.toFloat(), -crop.top.toFloat())
                recording.drawRenderNode(sourceNode)
            } finally {
                node.endRecording()
            }
            val renderer = HardwareRenderer()
            try {
                renderer.isOpaque = false
                renderer.setSurface(reader.surface)
                renderer.setContentRoot(node)
                val result = renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                if (result != HardwareRenderer.SYNC_OK) return null
                return reader.acquireNextImage()?.use { image ->
                    image.hardwareBuffer?.use { buffer ->
                        Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB))
                    }
                }
            } finally {
                renderer.destroy()
            }
        } finally {
            reader.close()
        }
    }

    private fun blurEffect(radius: Float): RenderEffect =
        RenderEffect.createBlurEffect(4f * radius, 4f * radius, Shader.TileMode.CLAMP)

    companion object {
        private const val LOG_TAG = "SummitMenuBackdrop"
        private const val STATIC_FIXTURE = "http://127.0.0.1:8765/summit-glass-grid.html"
        private const val MAX_TEXTURE_BYTES = 12L * 1024 * 1024
    }
}
