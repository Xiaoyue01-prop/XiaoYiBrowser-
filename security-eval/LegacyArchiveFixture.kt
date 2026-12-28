package com.example.webedge

import java.nio.ByteBuffer
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Test-only writer for archives produced by older builds. */
internal object LegacyArchiveFixture {
    private val magic = "SUMMIT-R1".toByteArray(Charsets.US_ASCII)
    private const val NONCE = 12
    private const val TAG = 16
    private const val MAX_PAYLOAD = 16 * 1024 * 1024
    private val allowed = setOf("history", "bookmarks", "closed_tabs", "saved_tabs", "tab_groups", "sync_state_v1", "sync_account_v1")
    private val random = SecureRandom()

    fun newKey(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return try { Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) }
        finally { bytes.fill(0) }
    }

    private fun key(text: String): SecretKeySpec {
        require(text.length == 43)
        val bytes = Base64.getUrlDecoder().decode(text)
        return try {
            require(bytes.size == 32 && Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) == text)
            SecretKeySpec(bytes, "AES")
        } finally { bytes.fill(0) }
    }

    private fun validate(entries: Map<String, String>) {
        require(entries.keys.all { it in allowed })
        require(entries.containsKey("sync_state_v1") == entries.containsKey("sync_account_v1"))
        entries["sync_account_v1"]?.let { require(it.isNotBlank()) }
    }

    private fun encode(entries: Map<String, String>): ByteArray {
        validate(entries)
        // Account binding is authenticated along with all record bytes. Absent != empty.
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.writeInt(entries.size)
            for ((name, value) in entries.toSortedMap()) {
                require(value.length <= MAX_PAYLOAD)
                val bytes = value.toByteArray(Charsets.UTF_8)
                try {
                    require(Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() == value)
                    require(out.size().toLong() + 2 + name.length + 4 + bytes.size <= MAX_PAYLOAD)
                    data.writeUTF(name)
                    data.writeInt(bytes.size)
                    data.write(bytes)
                } finally { bytes.fill(0) }
            }
        }
        return out.toByteArray()
    }

    fun seal(entries: Map<String, String>, recoveryKey: String): ByteArray {
        val plaintext = encode(entries)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val iv = ByteArray(NONCE).also(random::nextBytes)
            cipher.init(Cipher.ENCRYPT_MODE, key(recoveryKey), GCMParameterSpec(128, iv))
            cipher.updateAAD(magic)
            (magic + iv + cipher.doFinal(plaintext)).also { check(RecoveryArchive.open(it, recoveryKey) == entries) }
        } finally { plaintext.fill(0) }
    }

}
