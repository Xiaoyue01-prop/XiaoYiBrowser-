package com.example.webedge

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DriveTransferTest {
    private val vault = DriveVault("YWJj", DriveVault.encode(ByteArray(32)))
    private val secret = ByteArray(32) { it.toByte() }
    private val local = SyncData.seed(listOf(Entry("private title", "https://example.org/x", 7)), emptyList())
    private val legacy = SyncData.seed(emptyList(), listOf(Entry("old", "https://example.org/y", 3)))

    private class Fake : DriveSnapshots {
        val files = linkedMapOf<String, Pair<String, String>>()
        var serial = 0
        var fail = false
        override suspend fun ids(name: String) = files.filterValues { it.first == name }.keys.toList()
        override suspend fun read(id: String, encrypted: Boolean) = files.getValue(id).second
        override suspend fun create(name: String, text: String): String {
            if (fail) throw java.io.IOException()
            return (++serial).toString().also { files[it] = name to text }
        }
        override suspend fun remove(id: String) { files.remove(id) }
    }
    private val drive = Fake()
    private suspend fun sync(data: SyncData = local, encrypted: Boolean = true, pin: DriveVault? = null,
                             key: ByteArray = secret.copyOf(), allow: Boolean = true) =
        DriveTransfer(drive).synchronize(data, "alice", encrypted, pin, { vault }, { key }, { check(allow) })

    @Test fun authenticatedEnvelope() {
        val a = vault.seal("alice", secret, "hello")
        val b = vault.seal("alice", secret, "hello")
        assertNotEquals(a, b)
        assertEquals("hello", vault.open("alice", secret, a))
        assertNotEquals(vault.prfInput("alice"), vault.prfInput("bob"))
        assertThrows(Exception::class.java) { vault.open("bob", secret, a) }
        assertThrows(Exception::class.java) { vault.open("alice", secret, a.dropLast(4)) }
        val other = vault.copy(credential = "YWJk")
        assertThrows(Exception::class.java) { other.open("alice", secret, a.replace(vault.header, other.header)) }
        assertThrows(Exception::class.java) { DriveVault.fromFile(a.replaceFirst("S2", "S3")) }
    }

    @Test fun migrateAndRestore() = runBlocking {
        val old = drive.create(DriveTransfer.LEGACY, SyncJson.encode(legacy))
        val key = secret.copyOf()
        val result = sync(key = key)
        assertArrayEquals(ByteArray(32), key)
        assertEquals(local.merge(legacy), result)
        assertEquals(SyncJson.encode(legacy), drive.read(old, false))
        val sealed = drive.read(drive.ids(DriveTransfer.SEALED).single(), true)
        assertFalse(sealed.contains("example.org"))
        assertFalse(sealed.contains("private title"))
        assertEquals(vault, DriveVault.fromFile(sealed))
        assertEquals(result, sync(SyncData()))
        assertEquals(2, drive.serial)
    }

    @Test fun neverOverwriteOnFailure() = runBlocking {
        sync()
        val files = drive.files.toMap()
        val key = ByteArray(32)
        assertTrue(runCatching { sync(key = key) }.isFailure)
        assertTrue(runCatching { sync(encrypted = false) }.exceptionOrNull() is PasskeyRequired)
        assertTrue(runCatching { sync(pin = vault.copy(credential = "YWJk")) }.isFailure)
        assertTrue(runCatching { sync(legacy, allow = false) }.isFailure)
        drive.fail = true
        assertTrue(runCatching { sync(legacy) }.isFailure)
        assertEquals(files, drive.files)
    }

    @Test fun mixedOrBrokenFilesStopBeforeWrites() = runBlocking {
        sync()
        drive.create(DriveTransfer.SEALED, SyncJson.encode(legacy))
        val files = drive.files.toMap()
        assertTrue(runCatching { sync(legacy) }.isFailure)
        assertEquals(files, drive.files)
    }

    @Test fun legacyStillWorksAndPinBlocksRecreation() = runBlocking {
        assertEquals(local, sync(encrypted = false))
        assertTrue(runCatching { sync(pin = vault) }.isFailure)
        assertEquals(1, drive.serial)
        assertEquals(local, SyncJson.decode(drive.read("1", false)))
    }

    @Test fun cancelOrMissingPrfNeverWrites() = runBlocking {
        val result = runCatching {
            DriveTransfer(drive).synchronize(local, "alice", true, null,
                { vault }, { throw kotlinx.coroutines.CancellationException() }, {})
        }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertTrue(runCatching { sync(key = ByteArray(16)) }.isFailure)
        assertTrue(drive.files.isEmpty())
    }

    @Test fun concurrentSnapshotsAreMergedAndOnlyEncryptedOnesCompacted() = runBlocking {
        val old = drive.create(DriveTransfer.LEGACY, SyncJson.encode(SyncData()))
        sync()
        drive.create(DriveTransfer.SEALED, vault.seal("alice", secret, SyncJson.encode(legacy)))
        assertEquals(local.merge(legacy), sync())
        assertEquals(1, drive.ids(DriveTransfer.SEALED).size)
        assertEquals(listOf(old), drive.ids(DriveTransfer.LEGACY))
    }

    @Test fun otherDeviceEnrollingBeforePublicationStopsLocalWrite() = runBlocking {
        val result = runCatching {
            DriveTransfer(drive).synchronize(local, "alice", true, null,
                { vault }, {
                    drive.create(DriveTransfer.SEALED, "other device")
                    secret.copyOf()
                }, {})
        }
        assertTrue(result.exceptionOrNull() is PasskeyRequired)
        assertEquals(1, drive.serial)
        assertEquals("other device", drive.read("1", true))
    }

    @Test fun consecutiveSyncsAndNewDeviceReuseOriginalPasskey() = runBlocking {
        var registrations = 0
        var unlocks = 0
        suspend fun transfer(data: SyncData, pin: DriveVault?) =
            DriveTransfer(drive).synchronize(data, "alice", true, pin,
                { registrations++; vault },
                { active -> assertEquals(vault, active); unlocks++; secret.copyOf() },
                { assertEquals(vault, it) })
        transfer(local, null)
        transfer(legacy, vault)
        assertEquals(local.merge(legacy), transfer(SyncData(), null))
        assertEquals(1, registrations)
        assertEquals(3, unlocks)
        assertEquals(1, drive.ids(DriveTransfer.SEALED).size)
    }

    @Test fun missingBoundSnapshotNeverCreatesAnotherCredential() = runBlocking {
        var registered = false
        val failure = runCatching {
            DriveTransfer(drive).synchronize(local, "alice", true, vault,
                { registered = true; vault }, { secret.copyOf() }, {})
        }
        assertTrue(failure.isFailure)
        assertFalse(registered)
        assertTrue(drive.files.isEmpty())
    }
}
