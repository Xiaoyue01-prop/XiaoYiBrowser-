package com.example.webedge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectedBrowserStartupTest {
    @Test
    fun aProtectedStartupCanBeQueuedAndRunsOnceEvenIfTheCallbackReenters() {
        val startup = ProtectedBrowserStartup()
        val calls = mutableListOf<String>()
        startup.startOnce()
        startup.register {
            assertTrue(startup.started)
            assertFalse(startup.hasPendingStart)
            calls.add("initialize")
            startup.startOnce()
        }
        assertTrue(startup.hasPendingStart)
        assertFalse(startup.started)

        startup.startOnce()
        startup.register { calls.add("duplicate") }
        startup.startOnce()

        assertEquals(listOf("initialize"), calls)
    }

    @Test
    fun closeInvalidatesAWaitingUnlockAndLaterRegistration() {
        val startup = ProtectedBrowserStartup()
        startup.register { error("Destroyed owner must not initialize") }
        startup.close()
        startup.register { error("Destroyed owner must not register") }
        startup.startOnce()
        assertFalse(startup.hasPendingStart)
        assertFalse(startup.started)
    }

    @Test
    fun aPartiallyStartedCallbackIsConsumedBeforeItThrows() {
        val startup = ProtectedBrowserStartup()
        startup.register { error("partial initialization") }
        assertThrows(IllegalStateException::class.java) { startup.startOnce() }
        assertTrue(startup.started)
        assertFalse(startup.hasPendingStart)
        startup.startOnce()
        startup.close()
    }
}
