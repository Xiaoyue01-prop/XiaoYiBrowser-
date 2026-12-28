package com.example.webedge

import java.io.IOException

internal interface DriveSnapshots {
    suspend fun ids(name: String): List<String>
    suspend fun read(id: String, encrypted: Boolean): String
    suspend fun create(name: String, text: String): String
    suspend fun remove(id: String)
}

internal class PasskeyRequired : Exception()

/** Called on IO. Never infer a downgrade from a missing, damaged or unreadable file. */
internal class DriveTransfer(private val drive: DriveSnapshots) {
    companion object {
        const val LEGACY = "summit-sync-v1.json"
        const val SEALED = "summit-sync-v2.s2"
    }

    suspend fun synchronize(
        local: SyncData, subject: String, encrypted: Boolean, pinned: DriveVault?,
        register: suspend () -> DriveVault,
        unlock: suspend (DriveVault) -> ByteArray,
        beforeWrite: suspend (DriveVault?) -> Unit
    ): SyncData {
        val protectedIds = drive.ids(SEALED)
        if (!encrypted && (pinned != null || protectedIds.isNotEmpty())) throw PasskeyRequired()
        val first = protectedIds.firstOrNull()?.let { drive.read(it, true) }
        val vault = when {
            first != null -> DriveVault.fromFile(first).also { check(pinned == null || pinned == it) }
            !encrypted -> null
            pinned != null -> error("Missing encrypted snapshot")
            else -> register()
        }
        val key = vault?.let { unlock(it) }
        try {
            if (encrypted) require(key?.size == 32)
            val migration = encrypted && first == null
            val ids = if (encrypted) protectedIds else drive.ids(LEGACY)
            var merged = local
            var onlyRemote: SyncData? = null
            // Import v1 once on first enrollment. Its files are never compacted by v2.
            val inputs = if (migration) drive.ids(LEGACY) else ids
            for ((index, id) in inputs.withIndex()) {
                val text = if (first != null) {
                    val ciphertext = if (index == 0) first else drive.read(id, true)
                    checkNotNull(vault).open(subject, checkNotNull(key), ciphertext)
                } else drive.read(id, false)
                val remote = SyncJson.decode(text)
                if (ids.size == 1) onlyRemote = remote
                merged = merged.merge(remote)
            }
            if (merged == onlyRemote) {
                beforeWrite(vault)
                return merged
            }
            val json = SyncJson.encode(merged)
            val payload = vault?.seal(subject, checkNotNull(key), json) ?: json
            // Recheck before publishing, including first enrollment from two devices.
            if (protectedIds.isEmpty() && drive.ids(SEALED).isNotEmpty()) throw PasskeyRequired()
            beforeWrite(vault)
            val newId = drive.create(if (encrypted) SEALED else LEGACY, payload)
            for (id in ids) if (id != newId) {
                try { drive.remove(id) } catch (_: IOException) { /* Compact next time. */ }
            }
            return merged
        } finally { key?.fill(0) }
    }
}
