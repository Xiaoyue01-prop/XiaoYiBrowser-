package com.example.webedge

import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Temporary Reader Lab instrumentation, intentionally enabled in debug AND release.
 * Passive only: no event interception, selection mutation or scrolling. No article text or URL. */
internal class ReaderLabTrace {
    private val lastMove = mutableMapOf<String, Long>()
    private var lastScrollLog = 0L
    private var previousState: String? = null
    private var previousSampleAt = 0L

    private var hudLastTouch = "--"
    private var hudCancelCount = 0
    private var hudPreviousMotion: Triple<Int, Int, Int>? = null
    private var hudChangedAt = 0L

    fun reset() {
        lastMove.clear(); lastScrollLog = 0L
        previousState = null; previousSampleAt = 0L
        hudLastTouch = "--"; hudCancelCount = 0
        hudPreviousMotion = null; hudChangedAt = 0L
    }

    fun touch(stage: String, event: MotionEvent, handled: Boolean, detail: String = "") {
        val now = SystemClock.uptimeMillis()
        if (stage == "window") {
            hudLastTouch = "${MotionEvent.actionToString(event.actionMasked).removePrefix("ACTION_")} ${event.rawX.toInt()},${event.rawY.toInt()}"
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) hudCancelCount++
        }
        if (event.actionMasked == MotionEvent.ACTION_MOVE && now - (lastMove[stage] ?: -1000L) < 100L) return
        lastMove[stage] = now
        emit("touch $stage action=${MotionEvent.actionToString(event.actionMasked)} t=${event.eventTime} down=${event.downTime} local=${event.x.toInt()},${event.y.toInt()} raw=${event.rawX.toInt()},${event.rawY.toInt()} pointers=${event.pointerCount} handled=$handled $detail")
    }

    fun scrollChanged(y: Int, oldY: Int) {
        val now = SystemClock.uptimeMillis()
        if (now - lastScrollLog < 100L) return
        lastScrollLog = now
        emit("scroll old=$oldY new=$y")
    }

    private fun bounds(view: View): String {
        val pos = IntArray(2); view.getLocationOnScreen(pos)
        val visible = Rect(); val shown = view.getGlobalVisibleRect(visible)
        val localVisible = Rect(); val localShown = view.getLocalVisibleRect(localVisible)
        return "screen=${pos[0]},${pos[1]} size=${view.width}x${view.height} globalVisible=$shown:$visible localVisible=$localShown:$localVisible padding=${view.paddingLeft},${view.paddingTop},${view.paddingRight},${view.paddingBottom}"
    }

    private fun endpoint(body: TextView, offset: Int): String {
        val layout = body.layout ?: return "no-layout"
        if (offset !in 0..minOf(body.length(), layout.text.length)) return "none"
        val line = layout.getLineForOffset(offset)
        val pos = IntArray(2); body.getLocationOnScreen(pos)
        val x = pos[0] + body.totalPaddingLeft + layout.getPrimaryHorizontal(offset) - body.scrollX
        val y = pos[1] + body.totalPaddingTop + layout.getLineBottom(line) - body.scrollY
        return "line=$line approxScreen=${x.toInt()},$y"
    }

    /** Passive on-screen readout. Selection PopupWindow touches may bypass Activity. */
    fun hudSnapshot(scroll: ScrollView, body: TextView): String {
        val now = SystemClock.uptimeMillis()
        val start = body.selectionStart
        val end = body.selectionEnd
        val selected = start >= 0 && end >= 0 && start != end
        val motion = Triple(start, end, scroll.scrollY)
        if (!selected || motion != hudPreviousMotion) hudChangedAt = now
        hudPreviousMotion = if (selected) motion else null
        val still = ((now - hudChangedAt) / 100L).coerceAtLeast(0L)
        val child = scroll.getChildAt(0)
        val margins = child?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
        val range = ((child?.height ?: 0) + (margins?.topMargin ?: 0) + (margins?.bottomMargin ?: 0) - scroll.height + scroll.paddingTop + scroll.paddingBottom).coerceAtLeast(0)
        val insets = ViewCompat.getRootWindowInsets(scroll)
        val nav = WindowInsetsCompat.Type.navigationBars()
        val mandatory = insets?.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
        val gestures = insets?.getInsets(WindowInsetsCompat.Type.systemGestures())
        val location = IntArray(2); scroll.getLocationOnScreen(location)
        val visible = Rect(); scroll.getGlobalVisibleRect(visible)
        val frame = Rect(); scroll.getWindowVisibleDisplayFrame(frame)
        val pos = endpoint(body, end)
        return buildString {
            append("READER LAB 4 · RELEASE/DEBUG · px\n")
            append("Nav=${insets?.getInsets(nav)?.bottom ?: "?"} visible=${insets?.isVisible(nav)}  mandatory=${mandatory?.bottom ?: "?"}\n")
            append("Gestures L/R/B=${gestures?.left ?: "?"}/${gestures?.right ?: "?"}/${gestures?.bottom ?: "?"}\n")
            append("Bottom view=${location[1] + scroll.height} vis=${visible.bottom} win=${frame.bottom} pad=${scroll.paddingBottom}\n")
            append("ScrollY=${scroll.scrollY}/$range down=${scroll.canScrollVertically(1)}\n")
            append("Selection=$start..$end  still=${if (selected) "${still / 10}.${still % 10}s" else "--"}\n")
            append("End~ $pos\n")
            append("Window touch=$hudLastTouch cancel=$hudCancelCount")
        }
    }

    fun snapshot(stage: String, scroll: ScrollView, body: TextView, activePill: Boolean, force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - previousSampleAt < 100L) return
        val start = body.selectionStart
        val end = body.selectionEnd
        val selected = start >= 0 && end >= 0 && start != end
        if (!force && !selected && !activePill) {
            if (previousState != null) emit("selection idle")
            previousState = null
            return
        }
        val child = scroll.getChildAt(0)
        val margins = child?.layoutParams as? android.view.ViewGroup.MarginLayoutParams
        val range = ((child?.height ?: 0) + (margins?.topMargin ?: 0) + (margins?.bottomMargin ?: 0) - scroll.height + scroll.paddingTop + scroll.paddingBottom).coerceAtLeast(0)
        val state = "selected=$selected offsets=$start..$end pill=$activePill scrollY=${scroll.scrollY} range=$range canUp=${scroll.canScrollVertically(-1)} canDown=${scroll.canScrollVertically(1)} start[${endpoint(body, start)}] end[${endpoint(body, end)}]"
        if (!force && state == previousState && now - previousSampleAt < 1000L) return
        val unchanged = state == previousState
        previousState = state; previousSampleAt = now
        val frame = Rect(); scroll.getWindowVisibleDisplayFrame(frame)
        val insets = ViewCompat.getRootWindowInsets(scroll)
        val navType = WindowInsetsCompat.Type.navigationBars()
        val metrics = scroll.resources.displayMetrics
        emit("sample $stage unchanged=$unchanged $state density=${metrics.density} display=${metrics.widthPixels}x${metrics.heightPixels} visibleFrame=$frame")
        emit("geometry scroll[${bounds(scroll)}] text[${bounds(body)}] navVisible=${insets?.isVisible(navType)} nav=${insets?.getInsets(navType)} navIgnoringVisibility=${insets?.getInsetsIgnoringVisibility(navType)} mandatory=${insets?.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())} gestures=${insets?.getInsets(WindowInsetsCompat.Type.systemGestures())} ime=${insets?.getInsets(WindowInsetsCompat.Type.ime())}")
    }

    companion object {
        fun emit(message: String) { Log.i("SummitReaderLab", "t=${SystemClock.uptimeMillis()} $message") }
    }
}
