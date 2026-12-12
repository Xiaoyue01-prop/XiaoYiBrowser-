package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionMorphAnchorTest {
    private val host = SelectionMorphAnchor.Bounds(0, 0, 1080, 2000)
    private val source = SelectionMorphAnchor.Bounds(20, 100, 1060, 1600)
    private val selected = SelectionMorphAnchor.Bounds(100, 300, 700, 500)
    private fun pick(a: SelectionMorphAnchor, now: Long = 500L,
                     old: SelectionMorphAnchor.Bounds? = null) =
        a.consume(now, source, host, selected, old, 24)

    @Test fun exactReleaseAndSingleUse() {
        val a = SelectionMorphAnchor()
        a.release(245.5f, 420.25f, 100L)
        assertEquals(SelectionMorphAnchor.Point(245.5f, 420.25f), pick(a))
        assertEquals(selected.end(), pick(a))
    }
    @Test fun newReleaseReplacesOldOne() {
        val a = SelectionMorphAnchor()
        a.release(200f, 300f, 100L)
        a.release(650f, 490f, 200L)
        assertEquals(SelectionMorphAnchor.Point(650f, 490f), pick(a))
    }
    @Test fun expiredOrCancelledReleaseFallsBack() {
        val a = SelectionMorphAnchor()
        a.release(245f, 420f, 100L)
        assertEquals(selected.end(), pick(a, 2101L))
        a.release(245f, 420f, 100L); a.clear()
        assertEquals(selected.end(), pick(a))
    }
    @Test fun outsideOwnerOrWindowFallsBack() {
        val a = SelectionMorphAnchor()
        a.release(400f, 1800f, 100L)
        assertEquals(selected.end(), pick(a))
        a.release(-1f, 400f, 100L)
        assertEquals(selected.end(), pick(a))
    }
    @Test fun nativeHandleFallbackFollowsMovedEnd() {
        val a = SelectionMorphAnchor()
        assertEquals(selected.start(), pick(a, old = selected.copy(left = 300, top = 400)))
        assertEquals(selected.end(), pick(a, old = selected.copy(right = 400, bottom = 420)))
    }
    @Test fun fallbackStaysInsideVisibleWindow() {
        val a = SelectionMorphAnchor()
        val offscreen = selected.copy(right = 1500, bottom = 2400)
        assertEquals(SelectionMorphAnchor.Point(1080f, 2000f),
            a.consume(500L, source, host, offscreen, null, 24))
    }
}
