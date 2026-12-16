package com.example.webedge

import android.app.Activity
import android.graphics.Canvas
import android.view.View
import android.webkit.WebView
import com.example.webedge.RenderingCounters.Event
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.LabSampler

/** One browser Window. A session identifies the producer, never the freshness of its pixels. */
internal class LabTarget(
    val owner: Activity,
    private val producer: Producer
) : BlurTarget(owner) {
    fun interface Producer { fun tabId(target: BlurTarget): Long }
    fun currentProducer() = producer.tabId(this)
    val lab = RenderingLab(this)
    val consumers = mutableSetOf<LabSampler>()
    val session = ProducerSession()
    var mode = 0
        private set

    fun select(value: Int) {
        mode = value
        resetSession(force = true)
    }

    fun resetSession(force: Boolean = false) {
        session.reset()
        if (!force && mode == 0) return
        consumers.forEach { it.releaseCommands() }
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val hardware = canvas.isHardwareAccelerated
        val generation = session.generation
        val id = if (hardware && mode != 0) currentProducer() else -1L
        super.dispatchDraw(canvas)
        if (hardware) {
            RenderingCounters.add(Event.BROWSER_RECORD)
            RenderingCounters.add(Event.BROWSER_AREA, width.toLong() * height)
            if (mode != 0) session.publish(generation, id, width, height)
        }
    }

    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        if (child is WebView) resetSession()
    }

    override fun onViewRemoved(child: View) {
        if (child is WebView) resetSession()
        super.onViewRemoved(child)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetSession()
    }

    override fun onDetachedFromWindow() {
        lab.detach()
        select(0)
        super.onDetachedFromWindow()
    }
}
