package com.example.webedge

import java.net.URI
import java.text.Normalizer
import java.util.Locale

internal object EchoHistorySearch {
    data class Visit(val url: String, val time: Long)

    private val accents = Regex("\\p{M}+")
    private val token = Regex("[\\p{L}\\p{N}]+")
    private val publicHost = Regex("(?:[a-z0-9-]+\\.)+[a-z][a-z0-9-]*")
    private val localSuffixes = setOf("local", "localhost", "internal", "lan", "test", "invalid", "onion")
    private val sensitive = Regex(
        "(?:^|[^a-z0-9])(?:login|log-in|sign-?in|sign-?up|account[s]?|auth|oauth[2]?|sso|" +
            "password|checkout|payment[s]?|banking|webmail|mail|inbox|health|medical|patient|" +
            "private|admin|dashboard|portal|token|session|secret|credential[s]?|api[-_]?key|" +
            "access_token|refresh_token|reset|thanh-toan|dang-nhap)(?:$|[^a-z0-9])",
        RegexOption.IGNORE_CASE
    )

    fun visit(entry: Entry) = Visit(entry.url, entry.time)

    private fun openHost(url: String): String? {
        val uri = parse(url) ?: return null
        if (uri.rawUserInfo != null || !(uri.scheme.equals("https", true) || uri.scheme.equals("http", true))) return null
        return uri.host?.takeIf { it.isNotBlank() }
    }

    fun canOpen(url: String): Boolean = openHost(url) != null

    fun canCapture(url: String, isPrivate: Boolean?): Boolean {
        if (isPrivate != false) return false
        val uri = parse(url) ?: return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        return uri.scheme.equals("https", true) && uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443) && host != "appassets.androidplatform.net" &&
            publicHost.matches(host) && host.substringAfterLast('.') !in localSuffixes &&
            listOf(host, uri.path.orEmpty(), uri.query.orEmpty(), uri.fragment.orEmpty()).none(sensitive::containsMatchIn)
    }

    private fun parse(url: String): URI? =
        if (url.length > 8192) null else runCatching { URI(url) }.getOrNull()

    fun fold(value: String): String =
        accents.replace(Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")
            .replace('đ', 'd')

    fun tokens(query: String): List<String> =
        token.findAll(fold(query)).map { it.value }.distinct().toList()

    data class Match(val entry: Entry, val host: String, val rank: Int) {
        val requiresBody: Boolean get() = rank == 2
    }

    fun find(history: List<Entry>, foldedBodies: Map<Visit, String>, query: String): List<Entry> =
        ranked(history, foldedBodies, tokens(query)).map { it.entry }

    fun ranked(
        history: List<Entry>,
        foldedBodies: Map<Visit, String>,
        words: List<String>,
        checkActive: () -> Unit = {}
    ): List<Match> {
        val matches = ArrayList<Match>()
        for (entry in history) {
            checkActive()
            val host = openHost(entry.url) ?: continue
            val rank = if (words.isEmpty()) 0 else {
                val title = fold(entry.title)
                if (words.all(title::contains)) 0 else {
                    val url = fold(entry.url)
                    if (words.all { it in title || it in url }) 1 else {
                        val body = foldedBodies[visit(entry)] ?: continue
                        if (!words.all { it in title || it in url || it in body }) continue
                        2
                    }
                }
            }
            matches.add(Match(entry, host, rank))
        }
        matches.sortWith(compareBy<Match> { it.rank }.thenByDescending { it.entry.time })
        return matches.distinctBy { it.entry.url }
    }
}
