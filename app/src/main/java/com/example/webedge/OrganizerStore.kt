package com.example.webedge

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/** Encrypted local organizer preview, never synced. Access only from main thread. */
internal object OrganizerStore {
    private const val ALIAS = "summit.organizer.v1"
    private fun file(context: Context, settings: Boolean) = AtomicFile(File(context.noBackupFilesDir, if (settings) "summit_organizer_policy.enc" else "summit_organizer_v1.enc"))
    private fun aad(settings: Boolean) = (ALIAS + if (settings) ".policy" else "").toByteArray(Charsets.UTF_8)
    private fun key(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }
    fun clear(context: Context, settings: Boolean = false) { file(context, settings).delete() }

    fun read(context: Context, settings: Boolean = false): JSONObject {
        try {
            val file = file(context, settings)
            val bytes = try { file.readFully() } catch (e: java.io.FileNotFoundException) {
                if (file.baseFile.exists()) throw e
                return JSONObject()
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, checkNotNull(key(false)), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(aad(settings))
            return JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        } catch (_: Exception) { throw SummitCloud.Failure("session_storage_failed") }
    }

    fun write(context: Context, state: JSONObject, settings: Boolean = false) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, checkNotNull(key(true)))
            cipher.updateAAD(aad(settings))
            check(cipher.iv.size == 12)
            val bytes = cipher.iv + cipher.doFinal(state.toString().toByteArray(Charsets.UTF_8))
            val file = file(context, settings)
            val stream = file.startWrite()
            try {
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        } catch (_: Exception) { throw SummitCloud.Failure("session_storage_failed") }
    }
}
