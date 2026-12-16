package com.example.webedge

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProducerSessionTest {
    @Test fun fallbackUntilSuccessfulPublicationAndOnPrivateOrDifferentTab() {
        val source = ProducerSession()
        assertFalse(source.matches(7, 10, 20))
        source.publish(source.generation, 7, 10, 20)
        assertTrue(source.matches(7, 10, 20))
        assertFalse(source.matches(8, 10, 20))
        assertFalse(source.matches(-1, 10, 20))
        source.publish(source.generation, -1, 10, 20)
        assertFalse(source.matches(7, 10, 20))
        assertFalse(source.matches(-1, 10, 20))
    }

    @Test fun resizeAndRotationAreCheckedAtRead() {
        val source = ProducerSession()
        source.publish(source.generation, 0, 500, 600)
        assertFalse(source.matches(0, 600, 500))
        assertFalse(source.matches(0, 500, 601))
        source.publish(source.generation, 0, 0, 0)
        assertFalse(source.matches(0, 0, 0))
    }

    @Test fun sameFrameResetRejectsInFlightPublicationEvenIfIdentityReturns() {
        val source = ProducerSession()
        val old = source.generation
        source.publish(old, 42, 20, 10)
        source.reset()
        assertFalse(source.matches(42, 20, 10))
        source.publish(old, 42, 20, 10)
        assertFalse(source.matches(42, 20, 10))
        source.publish(source.generation, 42, 20, 10)
        assertTrue(source.matches(42, 20, 10))
        source.reset()
        source.reset()
        assertFalse(source.matches(42, 20, 10))
    }
}
