package com.example.webedge

import java.net.URI
import java.util.Locale

/** In-memory site identity. Only the two reported problem sites have an explicit preset. */
internal object AdaptiveViewportPolicy {
    private val forcedSites = setOf("youtube.com", "instagram.com")

    fun site(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true) && !uri.scheme.equals("http", true)) return null
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
        if (host.isEmpty() || host == "appassets.androidplatform.net") return null
        return forcedSites.firstOrNull { host == it || host.endsWith(".$it") } ?: host
    }

    fun forced(url: String): Boolean = site(url) in forcedSites
    fun sameSite(a: String, b: String): Boolean = site(a)?.let { it == site(b) } == true
}
