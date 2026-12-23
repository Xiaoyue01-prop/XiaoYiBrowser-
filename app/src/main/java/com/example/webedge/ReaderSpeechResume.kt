package com.example.webedge

import android.content.Context

/** Local only: hashed article identity, segment index and relative progress. No article text/audio. */
internal object ReaderSpeechResume {
    private const val PREFS = "summit_reader_resume"
    private const val TTL = 30L * 24 * 60 * 60 * 1000
    private const val LIMIT = 100
    var epoch = 0L
        private set
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun prefix(url: String) = ReaderSpeechTimeline.fingerprint(url.substringBefore('#')) + ":"
    fun key(url: String, fingerprint: String) = prefix(url) + fingerprint
    data class Point(val index: Int, val fraction: Float, val updated: Long)
    private fun parse(value: Any?): Point? = runCatching {
        val fields = (value as String).split(':')
        Point(fields[0].toInt(), fields[1].toFloat(), fields[2].toLong())
    }.getOrNull()?.takeIf { it.index >= 0 && it.fraction.isFinite() && it.fraction in 0f..1f &&
        System.currentTimeMillis() - it.updated in 0L..TTL }
    fun load(context: Context, key: String): Point? =
        parse(try { prefs(context).getString(key, null) } catch (_: ClassCastException) { null })
    fun save(context: Context, key: String, index: Int, fraction: Float) {
        val sp = prefs(context)
        val editor = sp.edit()
        val others = sp.all.filterKeys { it != key }.map { (k,v) -> k to parse(v) }
        others.filter { it.second == null }.forEach { editor.remove(it.first) }
        others.filter { it.second != null }.sortedByDescending { it.second!!.updated }
            .drop(LIMIT - 1).forEach { editor.remove(it.first) }
        editor.putString(key, "$index:$fraction:${System.currentTimeMillis()}").apply()
    }
    fun remove(context: Context, key: String) { prefs(context).edit().remove(key).apply() }
    fun clearUrls(context: Context, urls: Set<String>) {
        if (urls.isEmpty()) return
        if (urls.size == 1) return clear(context, urls.first())
        epoch++
        runCatching { ListeningSpaceStore.clearUrls(context, urls) }
        val sp = prefs(context)
        val keys = sp.all.keys
        if (keys.isEmpty()) return
        val prefixes = urls.mapTo(HashSet(), ::prefix)
        val editor = sp.edit()
        for (key in keys) {
            val separator = key.indexOf(':')
            if (separator >= 0 && key.substring(0, separator + 1) in prefixes) editor.remove(key)
        }
        editor.apply()
    }

    fun clear(context: Context, url: String? = null) {
        epoch++ // Prevent an existing playback session from recreating cleared history.
        runCatching { ListeningSpaceStore.clear(context, url) }
        val sp = prefs(context)
        if (url == null) sp.edit().clear().apply()
        else {
            val prefix = prefix(url)
            val editor = sp.edit()
            sp.all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
            editor.apply()
        }
    }
}
