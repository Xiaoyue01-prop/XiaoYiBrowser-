package com.example.webedge

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Only the 32-byte S2 secret is wrapped here. The provider generates a fresh IV. */
internal object DriveKeyEnvelope {
    fun seal(key: SecretKey, scope: String, secret: ByteArray): String {
        require(secret.size == 32)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(scope.toByteArray())
        check(cipher.iv.size == 12)
        return DriveVault.encode(cipher.iv + cipher.doFinal(secret))
    }

    fun open(key: SecretKey, scope: String, wrapped: String): ByteArray {
        require(wrapped.length == 80)
        val data = DriveVault.decode(wrapped)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(scope.toByteArray())
        return cipher.doFinal(data, 12, data.size - 12)
    }
}
