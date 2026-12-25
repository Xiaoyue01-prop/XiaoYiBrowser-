package com.example.webedge

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RealWebThumbnailReuseObserverTest {
    @Test fun secretsAndTokensAreBoundedLowercaseHex() {
        val a = RealWebThumbnailReuseObserver.newSecret()
        val b = RealWebThumbnailReuseObserver.newSecret()
        assertTrue(RealWebThumbnailReuseObserver.isValidSecret(a))
        assertTrue(RealWebThumbnailReuseObserver.isValidSecret(b))
        assertNotEquals(a, b)
        assertTrue(RealWebThumbnailReuseObserver.secretMatches(a, a))
        assertFalse(RealWebThumbnailReuseObserver.secretMatches(a, b))
        assertFalse(RealWebThumbnailReuseObserver.secretMatches(a, null))
        assertFalse(RealWebThumbnailReuseObserver.secretMatches(a, a.uppercase()))
        assertTrue(RealWebThumbnailReuseObserver.isValidToken("0123456789abcdef"))
        assertFalse(RealWebThumbnailReuseObserver.isValidToken("short"))
        assertFalse(RealWebThumbnailReuseObserver.isValidToken("0123456789ABCDEF"))
        assertFalse(RealWebThumbnailReuseObserver.isValidToken("0123456789abcdef" + "0".repeat(49)))
    }

    @Test fun observerScriptContainsOnlyFixedProtocolAndInjectedSecret() {
        val secret = RealWebThumbnailReuseObserver.newSecret()
        val script = RealWebThumbnailReuseObserver.script(secret)
        assertTrue(script.contains("var SECRET = '$secret';"))
        assertFalse(script.contains("__SUMMIT_RW_SECRET__"))
        assertTrue(script.contains("['rw', SECRET, TOKEN, code]"))
        assertTrue(script.contains("window.top !== window"))
        assertTrue(script.contains("MutationObserver"))
        assertTrue(script.contains("attachShadow"))
        assertTrue(script.contains("getContext"))
        assertTrue(script.contains("play"))
        assertTrue(script.contains("animation-name"))
        assertTrue(script.contains("transition-duration"))
        assertTrue(script.contains("url("))
    }
}
