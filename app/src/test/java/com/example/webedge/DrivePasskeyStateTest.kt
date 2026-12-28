package com.example.webedge

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DrivePasskeyStateTest {
    private val vault = DriveVault("YWJj", DriveVault.encode(ByteArray(32)))

    @Test fun onlyValidConfirmedHeaderShowsProtection() {
        assertEquals(DrivePasskeyState.OFF, DrivePasskeyState.from(null, null))
        assertEquals(DrivePasskeyState.PENDING, DrivePasskeyState.from("pending", null))
        assertEquals(DrivePasskeyState.DRAFT, DrivePasskeyState.from("pending", vault.header))
        assertEquals(DrivePasskeyState.BOUND, DrivePasskeyState.from(vault.header, null))
        assertEquals(DrivePasskeyState.INVALID, DrivePasskeyState.from("broken", null))
        assertEquals(DrivePasskeyState.INVALID, DrivePasskeyState.from("pending", "broken"))
    }

    @Test fun setupHiddenForDraftBoundAndInvalid() {
        assertEquals(setOf(DrivePasskeyState.OFF, DrivePasskeyState.PENDING),
            DrivePasskeyState.entries.filter { it.canSetup }.toSet())
    }

    @Test fun ordinarySyncNeverCreates() = runBlocking {
        val ordinary = runCatching { enrollDriveKey(null, false) { error("register") } }
        assertTrue(ordinary.exceptionOrNull() is DriveSetupRequired)
    }

    @Test fun draftWinsEvenAfterInterruptedSetup() = runBlocking {
        var created = 0
        val draft = enrollDriveKey(null, true) { created++; vault }
        for (allowCreate in listOf(false, true)) {
            assertSame(vault, enrollDriveKey(draft, allowCreate) { created++; vault })
        }
        assertEquals(1, created)
    }
}
