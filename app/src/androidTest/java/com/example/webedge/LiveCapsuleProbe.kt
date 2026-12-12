package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import eightbitlab.com.blurview.BlurTarget

/** adb shell am instrument -w -e live_capsule 1 com.example.webedge.test/.SecurityInstrumentation */
internal class LiveCapsuleProbe(private val test: Instrumentation) {
    private lateinit var activity: Activity
    private lateinit var root: FrameLayout
    private lateinit var orb: OrbMenuController
    private lateinit var card: LiveActivityCard
    private var density = 1f
    private val actions = mutableListOf<LiveMediaAction>()
    private val opens = mutableListOf<LiveKind>()
    private val media = LiveEvent(
        "probe-media", LiveKind.VIDEO, "Tiêu đề dài cho bài kiểm thử Summit ".repeat(16),
        tabId = 901L, media = LiveMediaState("session-a", 30_000L, 120_000L, canSeek = true)
    )
    private val status = LiveEvent("probe-status", LiveKind.FOOTBALL, "Tỉ số", subtitle = "2–1")
    private val download = LiveEvent("dl:912", LiveKind.DOWNLOAD, "Tệp thử", progress = 0.25f)

    fun run() {
        val previousTone = GlassSystem.currentPageBackground()
        val result = runCatching {
            activity = test.startActivitySync(Intent().setClassName(test.targetContext, "android.app.Activity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            onMain {
                density = activity.resources.displayMetrics.density
                root = FrameLayout(activity)
                val blur = BlurTarget(activity)
                root.addView(blur, FrameLayout.LayoutParams(-1, -1))
                val anchor = View(activity)
                root.addView(anchor, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.BOTTOM or Gravity.START)
                    .apply { marginStart = dp(16); bottomMargin = dp(24) })
                activity.setContentView(root)
                orb = OrbMenuController(root, blur, density, false, 46, {}, {}, {},
                    { _, action -> actions.add(action) }, { opens.add(it.kind) }, liveRailCover = LiveRailCover { root.invalidate() })
                orb.alignWith(anchor)
                LiveEventHub.setActiveTab(901L)
                LiveEventHub.post(media)
                LiveEventHub.post(status)
                GlassSystem.setPageBackground(Color.WHITE, animate = false, resetPillSample = true)
            }
            test.waitForIdleSync()
            openOrb()
            verifyPaletteAndEllipsis()
            verifySeekAndPaging()
            verifySessionAndTabSwitch()
            verifyDownload()
        }
        if (::activity.isInitialized) onMain {
            if (::orb.isInitialized) orb.destroy()
            listOf(media.key, status.key, download.key).forEach(LiveEventHub::remove)
            GlassSystem.setPageBackground(previousTone, animate = false)
            activity.finish()
        }
        test.finish(
            if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply {
                putString("stream", result.fold(
                    { "PASS Live Capsule layouts, gestures, session and tab switches, dark mode and long title" },
                    { "FAIL Live Capsule: ${it.stackTraceToString()}" }
                ))
            }
        )
    }

    private fun verifyPaletteAndEllipsis() {
        onMain {
            selectMedia()
        }
        waitForPage()
        onMain {
            val title = descendants(card).filterIsInstance<TextView>().first { it.text == media.title }
            check(title.layout.getEllipsisCount(0) > 0) { "Long title must ellipsize" }
            check(title.currentTextColor == GlassSystem.pagePrimaryText(Color.WHITE))
            val lightTrack = seek().progressTintList?.defaultColor
            GlassSystem.setPageBackground(Color.BLACK, animate = false, resetPillSample = true)
            check(title.currentTextColor == GlassSystem.pagePrimaryText(Color.BLACK))
            check(seek().progressTintList?.defaultColor == title.currentTextColor)
            check(lightTrack != seek().progressTintList?.defaultColor)
            check(card.height == dp(104))
            check(seek().progress == 250 && seek().isEnabled) { "Media must use real position and duration" }
        }
    }

    private fun verifySeekAndPaging() {
        onMain {
            val bounds = boundsOf(seek())
            val x = bounds.exactCenterX()
            val y = bounds.exactCenterY()
            val down = touch(MotionEvent.ACTION_DOWN, x, y)
            touch(MotionEvent.ACTION_MOVE, x + dp(20), y - dp(32), down)
            check(card.preferredHeightPx == dp(104)) { "A seek drag must own the gesture" }
            touch(MotionEvent.ACTION_UP, x + dp(20), y - dp(32), down)
            val seek = actions.single() as LiveMediaAction.Seek
            check(seek.positionMs in 60_000L..90_000L && opens.isEmpty())
            actions.clear()

            val canceled = touch(MotionEvent.ACTION_DOWN, x, y)
            touch(MotionEvent.ACTION_CANCEL, x, y, canceled)
            check(actions.isEmpty()) { "ACTION_CANCEL committed a seek" }

            val switching = touch(MotionEvent.ACTION_DOWN, x, y)
            val mediaIndex = LiveEventHub.visible().indexOfFirst { it.key == media.key }
            check(card.performAccessibilityAction(scrollAwayFrom(mediaIndex), null))
            touch(MotionEvent.ACTION_UP, x, y, switching)
            check(actions.isEmpty() && opens.isEmpty()) { "Page change released a stale seek or body click" }
            check(card.preferredHeightPx == dp(88))
            check(card.height == dp(104)) { "A new height must animate from the current height" }
        }
        waitForPage()
        onMain {
            check(card.height == dp(88))
            val x = card.width / 2f
            val y = card.height / 2f
            val down = touch(MotionEvent.ACTION_DOWN, x, y)
            touch(MotionEvent.ACTION_UP, x, y, down)
        }
        test.waitForIdleSync()
        onMain {
            check(opens == listOf(LiveKind.FOOTBALL))
            check(!orb.isLiveCardShowing)
            opens.clear()
        }
        openOrb()
        onMain {
            if (card.preferredHeightPx != dp(88)) {
                val index = LiveEventHub.visible().indexOfFirst { it.key == media.key }
                check(card.performAccessibilityAction(scrollAwayFrom(index), null))
            }
        }
        waitForPage()
        onMain {
            val x = card.width / 2f
            val y = card.height / 2f
            val delta = if (LiveEventHub.visible().first().key == status.key) -dp(30) else dp(30)
            val down = touch(MotionEvent.ACTION_DOWN, x, y)
            touch(MotionEvent.ACTION_MOVE, x, y + delta, down)
            touch(MotionEvent.ACTION_UP, x, y + delta, down)
            check(card.preferredHeightPx == dp(104)) { "A vertical swipe must switch capsules" }
        }
        waitForPage()
        onMain {
            val play = descendants(card).single { it.visibility == View.VISIBLE && it.contentDescription == "Tạm dừng" }
            val bounds = boundsOf(play)
            val x = bounds.exactCenterX()
            val y = bounds.exactCenterY()
            val down = touch(MotionEvent.ACTION_DOWN, x, y)
            touch(MotionEvent.ACTION_UP, x, y, down)
        }
        test.waitForIdleSync()
        onMain {
            check(actions.single() == LiveMediaAction.Toggle && opens.isEmpty())
            actions.clear()
        }
    }

    private fun verifySessionAndTabSwitch() {
        var down = 0L
        var x = 0f
        var y = 0f
        onMain {
            val bounds = boundsOf(seek())
            x = bounds.exactCenterX()
            y = bounds.exactCenterY()
            down = touch(MotionEvent.ACTION_DOWN, x, y)
            LiveEventHub.post(media.copy(media = media.media?.copy(sessionKey = "session-b", canSeek = false)))
        }
        test.waitForIdleSync()
        onMain {
            touch(MotionEvent.ACTION_UP, x, y, down)
            check(actions.isEmpty()) { "A replacement session received an old seek" }
            check(!seek().isEnabled && seek().progress == 250)
            LiveEventHub.post(media)
        }
        test.waitForIdleSync()
        onMain {
            down = touch(MotionEvent.ACTION_DOWN, x, y)
            orb.cancelLiveCardGesture()
            LiveEventHub.setActiveTab(902L)
        }
        test.waitForIdleSync()
        onMain {
            touch(MotionEvent.ACTION_UP, x, y, down)
            check(actions.isEmpty() && opens.isEmpty()) { "A tab switch retained the old gesture" }
            check(card.preferredHeightPx == dp(88))
            check(LiveEventHub.findVisible(media.key) == null)
        }
    }

    private fun verifyDownload() {
        onMain { LiveEventHub.post(download) }
        test.waitForIdleSync()
        onMain {
            val statusIndex = LiveEventHub.visible().indexOfFirst { it.key == status.key }
            check(card.performAccessibilityAction(scrollAwayFrom(statusIndex), null))
            check(card.preferredHeightPx == dp(96))
            val cancel = descendants(card).single { it.contentDescription == "Hủy tải xuống" }
            check(cancel.visibility == View.VISIBLE)
            check(descendants(card).none { it.visibility == View.VISIBLE && it.contentDescription == "Tạm dừng" })
            check(seek().visibility == View.GONE)
        }
        waitForPage()
        onMain { check(card.height == dp(96)) }
    }

    private fun openOrb() {
        onMain {
            val button = descendants(root).first { it.contentDescription == "Mở điều hướng nhanh" }
            check(button.performLongClick())
            card = descendants(root).filterIsInstance<LiveActivityCard>().single()
            check(card.preferredHeightPx == dp(if (LiveEventHub.visible().first().key == status.key) 88 else 104))
        }
        repeat(40) {
            SystemClock.sleep(100)
            var ready = false
            onMain { ready = card.acceptsInput }
            if (ready) return
        }
        error("Orb morph did not settle")
    }

    private fun selectMedia() {
        if (card.preferredHeightPx == dp(104)) return
        val statusIndex = LiveEventHub.visible().indexOfFirst { it.key == status.key }
        check(card.performAccessibilityAction(scrollAwayFrom(statusIndex), null))
    }

    private fun scrollAwayFrom(index: Int) = if (index == 0) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD

    private fun seek() = descendants(card).filterIsInstance<SeekBar>().single()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    private fun boundsOf(view: View): Rect = Rect(0, 0, view.width, view.height).also {
        card.offsetDescendantRectToMyCoords(view, it)
    }

    private fun touch(action: Int, x: Float, y: Float, downTime: Long = SystemClock.uptimeMillis()): Long {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        try { card.dispatchTouchEvent(event) } finally { event.recycle() }
        return downTime
    }

    private fun dp(value: Int) = (value * density).toInt()

    private fun waitForPage() {
        SystemClock.sleep(650)
        test.waitForIdleSync()
    }

    private fun onMain(action: () -> Unit) {
        var result: Result<Unit>? = null
        test.runOnMainSync { result = runCatching(action) }
        checkNotNull(result).getOrThrow()
    }
}
