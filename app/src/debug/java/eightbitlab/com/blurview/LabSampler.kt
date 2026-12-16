package eightbitlab.com.blurview

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.example.webedge.LabTarget
import com.example.webedge.RenderingCounters
import com.example.webedge.RenderingCounters.Event

/**
 * Pinned BlurView 3.2.0. Only the two origin-aligned, attribute-free children use this class.
 * The normal controller still owns pre-draw, software drawing and all fallbacks.
 */
internal open class LabSampler(context: Context) : BlurView(context) {
    private var overlay = Color.TRANSPARENT

    override fun setOverlayColor(color: Int): BlurViewFacade {
        overlay = color
        return super.setOverlayColor(color)
    }

    override fun setupWith(target: BlurTarget, scale: Float, noise: Boolean): BlurViewFacade {
        if (target !is LabTarget || noise || scale != 4f) return super.setupWith(target, scale, noise)
        blurController.destroy()
        val next = AlignedController(this, target, overlay, scale)
        blurController = next
        if (isAttachedToWindow) next.connect()
        return next
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        (blurController as? AlignedController)?.connect()
    }

    override fun onDetachedFromWindow() {
        (blurController as? AlignedController)?.disconnect()
        super.onDetachedFromWindow()
    }

    fun estimatedBytes() = (blurController as? AlignedController)?.estimatedBytes() ?: 0L

    fun releaseCommands() {
        (blurController as? AlignedController)?.clear()
        invalidate()
    }
}

private class AlignedController(
    private val child: LabSampler,
    private val source: LabTarget,
    private var tint: Int,
    private val factor: Float
) : RenderNodeBlurController(child, source, tint, factor, false) {
    private var enabled = true
    private var customClear = false
    private var radius = 1f
    private var commands: LiveBlurCommands? = null
    private var failed = false

    fun connect() { source.consumers.add(child) }
    fun disconnect() {
        source.consumers.remove(child)
        setBlurAutoUpdate(false)
        clear()
    }

    fun estimatedBytes() = commands?.estimatedBytes() ?: 0L

    fun clear() {
        commands?.release()
        commands = null
        failed = false
    }

    override fun destroy() {
        disconnect()
        super.destroy()
    }

    override fun setBlurRadius(value: Float): BlurViewFacade {
        radius = value
        RenderingCounters.add(Event.ALIGNED_RADIUS_INSTALL)
        return super.setBlurRadius(value)
    }

    override fun setOverlayColor(color: Int): BlurViewFacade {
        tint = color
        return super.setOverlayColor(color)
    }

    override fun setBlurEnabled(value: Boolean): BlurViewFacade {
        enabled = value
        if (!value) clear()
        return super.setBlurEnabled(value)
    }

    override fun setFrameClearDrawable(drawable: Drawable?): BlurViewFacade {
        customClear = drawable != null
        return super.setFrameClearDrawable(drawable)
    }

    private fun fallback(canvas: Canvas, reason: Event? = null): Boolean {
        if (reason != null) RenderingCounters.add(reason)
        if (commands != null) clear()
        if (enabled && canvas.isHardwareAccelerated) RenderingCounters.add(Event.V6_ALIGNED_BLUR)
        return super.draw(canvas)
    }

    override fun draw(canvas: Canvas): Boolean {
        val mode = source.mode
        if (enabled && canvas.isHardwareAccelerated) {
            RenderingCounters.add(Event.ALIGNED_DRAW)
            RenderingCounters.add(Event.ALIGNED_AREA, child.width.toLong() * child.height)
        }
        if (mode == 0) return fallback(canvas)
        if (failed) return fallback(canvas, Event.FALLBACK_HWUI)
        if (!canvas.isHardwareAccelerated || !enabled || customClear || !radius.isFinite() || radius <= 0f ||
            child.rotation != 0f || child.scaleX != 1f || child.scaleY != 1f)
            return fallback(canvas, Event.FALLBACK_CONFIG)
        if (!child.isAttachedToWindow || !source.isAttachedToWindow || child.windowToken == null ||
            child.windowToken != source.windowToken || child.rootView !== source.rootView)
            return fallback(canvas, Event.FALLBACK_WINDOW)
        val w = child.width
        val h = child.height
        val live = SummitBackdrop.displayList(source)
        if (source.width != w || source.height != h || live.width != w || live.height != h ||
            w <= 0 || h <= 0 || source.isLayoutRequested)
            return fallback(canvas, Event.FALLBACK_GEOMETRY)
        if (!live.hasDisplayList() || !source.session.matches(source.currentProducer(), w, h))
            return fallback(canvas, Event.FALLBACK_SOURCE)

        // Origin is identical by construction. Parent owns BOTH matrix updates, clip and optics.
        val node = try {
            val local = commands ?: LiveBlurCommands().also { commands = it }
            local.prepare(live, w, h, radius * factor, mode)
        } catch (_: RuntimeException) {
            clear()
            failed = true
            return fallback(canvas, Event.FALLBACK_HWUI)
        }
        val checkpoint = canvas.save()
        try {
            canvas.clipRect(0f, 0f, w.toFloat(), h.toFloat())
            canvas.drawRenderNode(node)
            if (tint != Color.TRANSPARENT) canvas.drawColor(tint)
        } finally {
            canvas.restoreToCount(checkpoint)
        }
        return true
    }
}

/** No raster cache. The retained display list contains exactly one reference to the live source. */
internal class LiveBlurCommands {
    private val node = RenderNode("Summit aligned blur")
    private var input: RenderNode? = null
    private var installedBits = 0

    init { RenderingCounters.add(Event.NODE_NEW) }

    fun prepare(live: RenderNode, w: Int, h: Int, radius: Float, mode: Int): RenderNode {
        val same = input === live && node.width == w && node.height == h && node.hasDisplayList()
        if (mode and 1 != 0 && same) {
            RenderingCounters.add(Event.RECORD_HIT)
        } else {
            RenderingCounters.add(Event.RECORD_MISS)
            node.setPosition(0, 0, w, h)
            val recording = node.beginRecording()
            try { recording.drawRenderNode(live) } finally { node.endRecording() }
            input = live
        }
        // RenderEffect is immutable and receives the node's current contents implicitly.
        // No RuntimeShader or mutable uniform is reused here.
        if (mode and 2 != 0 && same && installedBits == radius.toRawBits()) {
            RenderingCounters.add(Event.EFFECT_HIT)
        } else {
            node.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
            installedBits = radius.toRawBits()
            RenderingCounters.add(Event.EFFECT_MISS)
        }
        return node
    }

    fun estimatedBytes() = node.computeApproximateMemoryUsage()

    fun release() {
        node.discardDisplayList()
        node.setRenderEffect(null)
        input = null
        installedBits = 0
        RenderingCounters.add(Event.NODE_RELEASE)
    }
}
