package com.example.webedge

import android.content.Context
import java.security.KeyStore
import javax.crypto.SecretKey

/** One active login per app. Ciphertext is excluded from backup and never put on Drive. */
internal object DriveDeviceKey {
    const val ALIAS = "summit.drive.auto.v1"
    private fun prefs(c: Context) = c.getSharedPreferences("drive_auto", Context.MODE_PRIVATE)
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun scope(subject: String, login: String, vault: DriveVault): String =
        "$ALIAS/${SyncData.hash(subject)}/${SyncData.hash(login)}/${vault.header}"

    fun ready(c: Context, scope: String): Boolean = prefs(c).getString("scope", null) == scope &&
        prefs(c).contains("wrapped")

    // Main thread, only after a successful transfer and final account/session check.
    fun publish(c: Context, scope: String, wrapped: String) {
        prefs(c).edit().putString("scope", scope).putString("wrapped", wrapped).apply()
    }

    fun clear(c: Context) {
        prefs(c).edit().clear().apply()
    }

    // Serialize Keystore operations with logout, away from the UI.
    @Synchronized
    fun prepare(c: Context, login: String, scope: String, secret: ByteArray): String? {
        if (AuthManager.account(c) != login) return null
        return try {
            val key = AdaptiveSecurity.newDriveWrappingKey(c)
            val wrapped = DriveKeyEnvelope.seal(key, scope, secret)
            val check = DriveKeyEnvelope.open(key, scope, wrapped)
            try { if (check.contentEquals(secret)) wrapped else null }
            finally { check.fill(0) }
        } catch (_: Exception) { null }
    }

    @Synchronized
    fun load(c: Context, scope: String): ByteArray? {
        if (!ready(c, scope)) return null
        return try {
            val key = store().getKey(ALIAS, null) as SecretKey
            DriveKeyEnvelope.open(key, scope, checkNotNull(prefs(c).getString("wrapped", null)))
        } catch (_: Exception) {
            if (ready(c, scope)) clear(c)
            null
        }
    }

    @Synchronized
    fun forget(c: Context) {
        prefs(c).edit().clear().commit()
        try { store().deleteEntry(ALIAS) } catch (_: Exception) {
            // The ciphertext and login have been removed. Never block sign-out on Keystore.
        }
    }
}
