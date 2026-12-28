package com.example.webedge

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Public credential locator and per-vault PRF salt. Never persist the unwrapped PRF result. */
internal data class DriveVault(val credential: String, val salt: String) {
    init {
        require(credential.length in 1..1364 && decode(credential).size in 1..1023)
        require(salt.length == 43 && decode(salt).size == 32)
    }
    val header = "S2.$credential.$salt"

    private fun context(subject: String): ByteArray {
        require(subject.isNotBlank())
        return "com.example.webedge/drive-sync/v2/$header/$subject".toByteArray()
    }

    fun prfInput(subject: String) = encode(MessageDigest.getInstance("SHA-256").digest(context(subject)))

    private fun cipher(mode: Int, subject: String, secret: ByteArray, iv: ByteArray): Cipher {
        require(secret.size == 32 && iv.size == 12)
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(secret, "AES"), GCMParameterSpec(128, iv))
            updateAAD(context(subject))
        }
    }

    fun seal(subject: String, secret: ByteArray, text: String): String {
        val iv = random(12)
        val bytes = text.toByteArray()
        try {
            require(bytes.size <= MAX_PLAIN)
            val body = cipher(Cipher.ENCRYPT_MODE, subject, secret, iv).doFinal(bytes)
            return "$header.${encode(iv)}.${encode(body)}"
        } finally { bytes.fill(0) }
    }

    fun open(subject: String, secret: ByteArray, file: String): String {
        require(file.length <= MAX_FILE && file.startsWith("$header."))
        val start = header.length + 1
        require(file.length > start + 17 && file[start + 16] == '.')
        val iv = decode(file.substring(start, start + 16))
        val body = decode(file.substring(start + 17))
        require(body.size in 16..(MAX_PLAIN + 16))
        val plain = cipher(Cipher.DECRYPT_MODE, subject, secret, iv).doFinal(body)
        return try { plain.toString(Charsets.UTF_8) } finally { plain.fill(0) }
    }

    companion object {
        const val MAX_PLAIN = 8 * 1024 * 1024
        const val MAX_FILE = 12 * 1024 * 1024
        private val rng = SecureRandom()
        fun random(n: Int) = ByteArray(n).also(rng::nextBytes)
        fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        fun decode(text: String): ByteArray = Base64.getUrlDecoder().decode(text).also {
            require(encode(it) == text)
        }
        fun parseHeader(header: String): DriveVault {
            require(header.length <= 1411)
            val fields = header.split('.', limit = 4)
            require(fields.size == 3 && fields[0] == "S2")
            return DriveVault(fields[1], fields[2])
        }
        fun fromFile(file: String): DriveVault {
            val prefix = file.take(1412)
            val end = prefix.indexOf('.', prefix.indexOf('.', 3) + 1)
            require(end > 0)
            return parseHeader(prefix.substring(0, end))
        }
    }
}
