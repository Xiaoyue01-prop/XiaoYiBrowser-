package com.example.webedge

import android.content.SharedPreferences
import java.net.URI
import java.util.Base64
import java.util.Locale
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

internal enum class SiteCapability(val label: String) {
    CAMERA("Máy ảnh"), MICROPHONE("Microphone"), LOCATION("Vị trí")
}

internal data class SitePermissions(
    val camera: PermissionState = PermissionState.ASK,
    val microphone: PermissionState = PermissionState.ASK,
    val location: PermissionState = PermissionState.ASK
) {
    operator fun get(kind: SiteCapability) = when (kind) {
        SiteCapability.CAMERA -> camera
        SiteCapability.MICROPHONE -> microphone
        SiteCapability.LOCATION -> location
    }

    fun with(kind: SiteCapability, value: PermissionState) = when (kind) {
        SiteCapability.CAMERA -> copy(camera = value)
        SiteCapability.MICROPHONE -> copy(microphone = value)
        SiteCapability.LOCATION -> copy(location = value)
    }
}

internal object SiteOrigin {
    fun fromUrl(url: String): String? = runCatching {
        val uri = URI(url)
        parse("${uri.scheme}://${uri.rawAuthority ?: return null}")
    }.getOrNull()

    fun parse(value: String): String? {
        if (!WebOrigin.accepts(value)) return null
        val uri = URI(value)
        val scheme = uri.scheme.lowercase(Locale.ROOT)
        val port = uri.port
        val suffix = if (port == -1 || port == (if (scheme == "https") 443 else 80)) "" else ":$port"
        return "$scheme://${uri.host.lowercase(Locale.ROOT)}$suffix"
    }
}

/** One authenticated map, including its origin keys. Independent of opt-in history encryption. */
internal class SitePermissionVault(
    private val prefs: SharedPreferences,
    private val wrappingKey: (create: Boolean) -> SecretKey
) {
    companion object {
        const val NAME = "summit.website.permissions.v2"
        private const val MEDIA = "perm_media_"
        private const val GEO = "perm_geo_"
    }

    private var key: SecretKey? = null
    private var wrapped: String? = null
    private var cache: Map<String, SitePermissions>? = null
    private var writeFailed = false
    @Volatile var revision = 0L
        private set

    private fun legacyKeys() = prefs.all.keys.filter { it.startsWith(MEDIA) || it.startsWith(GEO) }

    private fun migrate(keys: List<String>): Map<String, SitePermissions> {
        val result = mutableMapOf<String, SitePermissions>()
        for (name in keys) {
            val media = name.startsWith(MEDIA)
            val origin = SiteOrigin.parse(name.removePrefix(if (media) MEDIA else GEO)) ?: continue
            val old = result[origin] ?: SitePermissions()
            val value = prefs.getString(name, null)
            // A legacy allow did not identify the requested device. Never infer either grant.
            val next = when {
                media && value == "deny" -> old.copy(camera = PermissionState.DENY, microphone = PermissionState.DENY)
                !media && value == "deny" -> old.copy(location = PermissionState.DENY)
                !media && value == "allow" && old.location != PermissionState.DENY -> old.copy(location = PermissionState.ALLOW)
                else -> old
            }
            if (next != SitePermissions()) result[origin] = next
        }
        return result
    }

    private fun read(): Map<String, SitePermissions> {
        check(!writeFailed)
        cache?.let { return it }
        val stored = prefs.getString(NAME, null)
        val legacy = legacyKeys()
        if (stored == null) {
            val migrated = migrate(legacy)
            if (legacy.isNotEmpty()) persist(migrated, legacy)
            cache = migrated
            return migrated
        }
        // Never import plaintext beside an existing vault, even on authentication failure.
        val envelope = stored.substringBefore('|')
        val raw = Base64.getDecoder().decode(SecurityEnvelope.open(wrappingKey(false), NAME, envelope))
        val dataKey = try {
            require(raw.size == 32)
            SecretKeySpec(raw, "AES")
        } finally { raw.fill(0) }
        val plain = RecordCipher.open(dataKey, NAME, stored.substringAfter('|'))
        val rows = mutableMapOf<String, SitePermissions>()
        if (plain.isNotEmpty()) for (row in plain.lineSequence()) {
            val fields = row.split('\t')
            require(fields.size == 4 && SiteOrigin.parse(fields[0]) == fields[0] && fields[0] !in rows)
            rows[fields[0]] = SitePermissions(PermissionState.valueOf(fields[1]),
                PermissionState.valueOf(fields[2]), PermissionState.valueOf(fields[3]))
        }
        wrapped = envelope
        key = dataKey
        if (legacy.isNotEmpty()) persist(rows, legacy)
        cache = rows
        return rows
    }

    private fun persist(rows: Map<String, SitePermissions>, remove: List<String> = emptyList()) {
        val dataKey = key ?: KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val envelope = wrapped ?: run {
            val kek = wrappingKey(true)
            val raw = dataKey.encoded
            try {
                val encoded = Base64.getEncoder().encodeToString(raw)
                SecurityEnvelope.seal(kek, NAME, encoded).also {
                    check(SecurityEnvelope.open(kek, NAME, it) == encoded)
                }
            } finally { raw.fill(0) }
        }
        // Validated HTTP origins cannot contain literal tabs or newlines.
        val plain = rows.entries.joinToString("\n") { (origin, p) ->
            "$origin\t${p.camera}\t${p.microphone}\t${p.location}"
        }
        val cipher = RecordCipher.seal(dataKey, NAME, plain)
        check(RecordCipher.open(dataKey, NAME, cipher) == plain)
        val edit = prefs.edit().putString(NAME, "$envelope|$cipher")
        remove.forEach { edit.remove(it) }
        // commit() can update the in-memory preferences even if disk IO fails.
        writeFailed = true
        check(edit.commit())
        writeFailed = false
        key = dataKey
        wrapped = envelope
        cache = rows
    }

    @Synchronized fun entries(): Map<String, SitePermissions>? =
        try { read().toSortedMap() } catch (_: Exception) { null }

    @Synchronized fun lookup(origin: String, privateSession: Boolean): SitePermissions? {
        if (SiteOrigin.parse(origin) != origin) return null
        if (privateSession) return SitePermissions()
        return try { read()[origin] ?: SitePermissions() } catch (_: Exception) { null }
    }

    @Synchronized fun update(origin: String, kind: SiteCapability, state: PermissionState): Boolean {
        if (SiteOrigin.parse(origin) != origin) return false
        return try {
            val rows = read().toMutableMap()
            val next = (rows[origin] ?: SitePermissions()).with(kind, state)
            if (next == SitePermissions()) rows.remove(origin) else rows[origin] = next
            persist(rows)
            revision++
            true
        } catch (_: Exception) { false }
    }

    @Synchronized fun reset(): Boolean = try {
        // Explicit reset is also the recovery path for an unreadable vault.
        val edit = prefs.edit().remove(NAME)
        legacyKeys().forEach { edit.remove(it) }
        writeFailed = true
        check(edit.commit())
        key = null
        wrapped = null
        cache = emptyMap()
        writeFailed = false
        revision++
        true
    } catch (_: Exception) { false }
}
