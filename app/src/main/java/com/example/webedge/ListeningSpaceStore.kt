package com.example.webedge

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Local device-bound library metadata. No audio or article text is retained here. */
internal object ListeningSpaceStore {
    private const val PREFS = "summit_listening_space"
    private const val ALIAS = "summit.security.listening.v1"
    private const val RECORD = "listening_space_v1"
    private const val LIMIT = 100
    private const val TTL = 30L * 24 * 60 * 60 * 1000
    data class Item(val url: String, val title: String, val updated: Long,
                    val resumeKey: String = "", val positionMs: Long = 0, val durationMs: Long = 0) {
        val later get() = resumeKey.isEmpty()
        val fingerprint get() = resumeKey.substringAfter(':', "")
    }
    fun normalized(url: String): String = url.substringBefore('#')
    fun validUrl(url: String): Boolean = runCatching {
        val uri = Uri.parse(url)
        url.length in 1..8192 && uri.scheme in listOf("http", "https") &&
            !uri.host.isNullOrBlank() && uri.userInfo == null && !HomePage.isHome(url)
    }.getOrDefault(false)
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun key(create: Boolean): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (ks.containsAlias(ALIAS)) return checkNotNull(ks.getKey(ALIAS, null) as? SecretKey)
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun read(c: Context): List<Item> {
        val raw = prefs(c).getString(RECORD, null) ?: return emptyList()
        val a = JSONArray(RecordCipher.open(key(false), RECORD, raw))
        require(a.length() <= LIMIT)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Item(o.getString("url"), o.getString("title"), o.getLong("updated"),
                o.optString("resume"), o.optLong("position"), o.optLong("duration"))
        }.filter { validUrl(it.url) }
    }
    private fun write(c: Context, items: List<Item>) {
        val sp = prefs(c)
        if (items.isEmpty()) { sp.edit().remove(RECORD).apply(); return }
        val a = JSONArray()
        items.sortedByDescending { it.updated }.take(LIMIT).forEach { item ->
            a.put(JSONObject().put("url", item.url).put("title", item.title).put("updated", item.updated)
                .put("resume", item.resumeKey).put("position", item.positionMs).put("duration", item.durationMs))
        }
        val encrypted = RecordCipher.seal(key(!sp.contains(RECORD)), RECORD, a.toString())
        sp.edit().putString(RECORD, encrypted).apply()
    }
    private fun active(c: Context, item: Item): Boolean = item.later ||
        (System.currentTimeMillis() - item.updated in 0L..TTL && ReaderSpeechResume.load(c, item.resumeKey) != null)
    @Synchronized fun list(c: Context): List<Item> = read(c).filter { active(c, it) }.sortedByDescending { it.updated }
    @Synchronized fun addLater(c: Context, url: String, title: String): Boolean = runCatching {
        require(validUrl(url))
        val items = list(c)
        val existing = items.firstOrNull { normalized(it.url) == normalized(url) }
        if (existing == null) write(c, listOf(Item(url, title.ifBlank { url }.take(512), System.currentTimeMillis())) + items)
        true
    }.getOrDefault(false)
    @Synchronized fun save(c: Context, url: String, title: String, resumeKey: String, pos: Long, duration: Long) {
        if (!validUrl(url) || pos !in 1L until duration) return
        val items = list(c).filterNot { normalized(it.url) == normalized(url) }
        write(c, listOf(Item(url, title.ifBlank { url }.take(512), System.currentTimeMillis(), resumeKey, pos, duration)) + items)
    }
    @Synchronized fun completed(c: Context, resumeKey: String) {
        val items = read(c)
        if (items.any { it.resumeKey == resumeKey }) write(c, items.filterNot { it.resumeKey == resumeKey })
    }
    @Synchronized fun clear(c: Context, url: String? = null) {
        if (url == null) { prefs(c).edit().clear().apply(); return }
        clearUrls(c, setOf(url))
    }

    @Synchronized fun clearUrls(c: Context, urls: Set<String>) {
        val removed = urls.mapTo(HashSet(), ::normalized)
        val items = read(c)
        val remaining = items.filterNot { normalized(it.url) in removed }
        if (remaining.size != items.size) write(c, remaining)
    }
}
