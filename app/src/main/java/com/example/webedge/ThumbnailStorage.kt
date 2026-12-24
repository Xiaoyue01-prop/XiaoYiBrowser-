package com.example.webedge

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Independent, device-bound cache key. No user authentication requirement or plaintext write path. */
internal class ThumbnailStorage(private val directory: File) {
    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "summit.security.thumbnails.v1"
    }
    private fun file(ref: PreviewFileKey) = AtomicFile(File(directory, ref.name))
    private fun file(id: Long) = file(PreviewFileKey(id))
    private fun refs() = checkNotNull(directory.listFiles()).mapNotNull {
        PreviewFileKey.parse(it.name)
    }.distinct()
    fun ids() = refs().filter { it.version == null }.map { it.id }
    private fun exists(ref: PreviewFileKey): Boolean = file(ref).baseFile.isFile ||
        File(file(ref).baseFile.path + ".bak").isFile
    fun exists(id: Long, version: Long): Boolean =
        exists(PreviewFileKey(id, version)) || exists(PreviewFileKey(id))
    private fun read(file: AtomicFile): ByteArray? = try {
        file.openRead().use(ThumbnailCipher::readBounded)
    } catch (e: java.io.FileNotFoundException) {
        if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) throw e
        null
    }
    private fun key(create: Boolean): SecretKey {
        val store = browserStartupTrace("Summit thumbnail keystore key") {
            KeyStore.getInstance(PROVIDER).apply { load(null) }
        }
        if (store.containsAlias(ALIAS)) return checkNotNull(store.getKey(ALIAS, null) as? SecretKey)
        check(create)
        // Do not recreate a missing key while there are unreadable/encrypted cache files.
        check(refs().all { ref ->
            read(file(ref))?.let { ref.version == null && ThumbnailCipher.isLegacy(it) } != false
        })
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
        }.generateKey()
    }
    private fun load(ref: PreviewFileKey): ByteArray? {
        val raw = browserStartupTrace("Summit thumbnail read file") { read(file(ref)) } ?: return null
        if (ref.version == null && ThumbnailCipher.isLegacy(raw)) return raw
        val key = browserStartupTrace("Summit thumbnail get key") { key(false) }
        return browserStartupTrace("Summit thumbnail decrypt") {
            ThumbnailCipher.open(key, ref.id, raw, ref.version)
        }
    }
    fun load(id: Long, version: Long): ByteArray? =
        load(PreviewFileKey(id, version)) ?: load(PreviewFileKey(id))

    /** Materialize the old metadata's image before publishing any newer version. */
    fun prepareVersioned(id: Long, previousVersion: Long) {
        val legacy = PreviewFileKey(id)
        val jpeg = load(legacy) ?: return
        val previous = PreviewFileKey(id, previousVersion)
        // A crash before deleting legacy is harmless: both paths contain the old image.
        if (load(previous) == null) save(previous, jpeg)
        file(legacy).delete()
        // Never write a newer image while legacy fallback can still point to the old path.
        check(!exists(legacy))
    }
    fun save(id: Long, jpeg: ByteArray) = save(PreviewFileKey(id), jpeg)
    fun save(id: Long, version: Long, jpeg: ByteArray) = save(PreviewFileKey(id, version), jpeg)
    private fun save(ref: PreviewFileKey, jpeg: ByteArray) {
        if (!directory.isDirectory) check(directory.mkdirs() || directory.isDirectory)
        val target = file(ref)
        val old = read(target)
        if (old != null && !(ref.version == null && ThumbnailCipher.isLegacy(old)))
            ThumbnailCipher.open(key(false), ref.id, old, ref.version)
        val encrypted = ThumbnailCipher.seal(key(true), ref.id, jpeg, ref.version)
        val stream = target.startWrite()
        try {
            stream.write(encrypted)
            target.finishWrite(stream)
        } catch (e: Exception) {
            target.failWrite(stream)
            throw e
        }
        // AtomicFile can log rename/sync failures rather than throw. Verify the published file.
        check(read(target)?.contentEquals(encrypted) == true)
    }
    /** Called only after a successful durable metadata commit. */
    fun prune(active: Map<Long, Long>) {
        if (!directory.isDirectory) return
        for (ref in refs()) {
            val version = active[ref.id]
            if (version == null || (ref.version != null && ref.version != version)) file(ref).delete()
        }
    }
    fun migrateLegacy(id: Long) {
        runCatching {
            val raw = read(file(id)) ?: return@runCatching
            if (ThumbnailCipher.isLegacy(raw)) save(id, raw)
        }
        // Preserve originals on errors; retry at a later startup. Never log image content.
    }
}
