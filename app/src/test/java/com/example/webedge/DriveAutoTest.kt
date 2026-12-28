package com.example.webedge

import org.junit.Assert.*
import org.junit.Test
import javax.crypto.spec.SecretKeySpec

class DriveAutoTest {
    private val interval = 1_800_000L
    private val then = 5_000_000L
    private val bound = DrivePasskeyState.BOUND

    @Test fun thirtyMinutesAcrossResumesAndFailedAttempts() {
        assertEquals(interval, DriveAutoPolicy.INTERVAL)
        assertEquals(1L, DriveAutoPolicy.remaining(then + interval - 1, then, 0))
        assertEquals(0L, DriveAutoPolicy.remaining(then + interval, then, 0))
        assertEquals(interval - 100, DriveAutoPolicy.remaining(then + 100, 0, then))
        assertEquals(interval - 10, DriveAutoPolicy.remaining(then + 10, then, then - 50))
        assertEquals(0L, DriveAutoPolicy.remaining(then, 0, then + 1))
    }

    @Test fun skipIdlePrivateLockedAndBackground() {
        assertTrue(DriveAutoPolicy.permitted(bound, true, true, true, false, true))
        assertFalse(DriveAutoPolicy.permitted(bound, true, false, true, false, true))
        assertFalse(DriveAutoPolicy.permitted(bound, true, true, true, true, true))
        assertFalse(DriveAutoPolicy.permitted(bound, true, true, false, false, true))
        assertFalse(DriveAutoPolicy.permitted(bound, true, true, true, false, false))
    }

    @Test fun protectedSyncNeedsBoundKeyNeverPendingOrDraft() {
        for (state in DrivePasskeyState.entries) {
            assertEquals(state == DrivePasskeyState.OFF,
                DriveAutoPolicy.permitted(state, false, true, true, false, true))
            assertEquals(state == DrivePasskeyState.OFF || state == bound,
                DriveAutoPolicy.permitted(state, true, true, true, false, true))
        }
    }

    @Test fun inFlightEditsAndDeletionsRemainPending() {
        val e = Entry("test", "https://example.org", 10)
        val sent = SyncData.seed(listOf(e), listOf(e))
        assertFalse(DriveAutoPolicy.pendingAfterMerge(sent.merge(sent), sent))
        assertTrue(DriveAutoPolicy.pendingAfterMerge(sent.clearHistory(11).merge(sent), sent))
        assertTrue(DriveAutoPolicy.pendingAfterMerge(sent.bookmark(null, e.url, 11).merge(sent), sent))
        assertTrue(DriveAutoPolicy.pendingAfterMerge(sent.visit(e.copy(time = 12), 12).merge(sent), sent))
    }

    private val wrapping = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val secret = ByteArray(32) { (it + 2).toByte() }
    private val vault = DriveVault("YWJj", DriveVault.encode(ByteArray(32)))
    private val scope = DriveDeviceKey.scope("subject", "login", vault)

    @Test fun wrappedKeyWorksWithExistingDriveFormat() {
        val file = vault.seal("subject", secret, "sync")
        val envelope = DriveKeyEnvelope.seal(wrapping, scope, secret)
        assertNotEquals(envelope, DriveKeyEnvelope.seal(wrapping, scope, secret))
        val unwrapped = DriveKeyEnvelope.open(wrapping, scope, envelope)
        assertEquals("sync", vault.open("subject", unwrapped, file))
        assertArrayEquals(secret, unwrapped)
    }

    @Test fun rejectOtherLoginAccountVaultKeyAndDamagedData() {
        val envelope = DriveKeyEnvelope.seal(wrapping, scope, secret)
        val others = listOf(DriveDeviceKey.scope("other", "login", vault),
            DriveDeviceKey.scope("subject", "new", vault),
            DriveDeviceKey.scope("subject", "login", vault.copy(credential = "YWJk")))
        for (other in others) assertThrows(Exception::class.java) {
            DriveKeyEnvelope.open(wrapping, other, envelope)
        }
        assertThrows(Exception::class.java) { DriveKeyEnvelope.open(SecretKeySpec(secret, "AES"), scope, envelope) }
        val altered = DriveVault.decode(envelope).apply { this[16] = (this[16].toInt() xor 1).toByte() }
        assertThrows(Exception::class.java) { DriveKeyEnvelope.open(wrapping, scope, DriveVault.encode(altered)) }
        assertThrows(Exception::class.java) { DriveKeyEnvelope.open(wrapping, scope, envelope.dropLast(1)) }
    }
}
