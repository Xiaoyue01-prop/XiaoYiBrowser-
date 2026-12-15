package com.example.webedge

import java.net.IDN
import java.net.InetAddress
import java.net.URI
import java.util.Locale

/** A strict network-URL identity. Permission grants still use the WebView provider's origin. */
internal data class UrlIdentity private constructor(val scheme: String, val host: String, val port: Int) {
    val origin: String
        get() = "$scheme://$host" + if (port == defaultPort(scheme)) "" else ":$port"

    fun schemefulSite(suffixes: DomainSuffixLookup): String =
        "$scheme://${suffixes.registrableDomain(host) ?: host}"

    companion object {
        fun parse(url: String): UrlIdentity? {
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
            if (scheme != "http" && scheme != "https") return null
            val authority = uri.rawAuthority ?: return null
            val hostPart = if (authority.startsWith("[")) authority.substringBefore(']') + "]"
                else authority.substringBefore(':')
            val host = canonicalHost(hostPart) ?: return null
            val remainder = authority.removePrefix(hostPart)
            val port = if (remainder.isEmpty()) defaultPort(scheme) else {
                if (!remainder.startsWith(':')) return null
                val digits = remainder.drop(1)
                if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
                digits.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            }
            return UrlIdentity(scheme, host, port)
        }

        fun canonicalHost(raw: String): String? {
            if (raw.startsWith('[') && raw.endsWith(']')) {
                val literal = raw.substring(1, raw.lastIndex)
                if (':' !in literal || literal.any { it !in "0123456789abcdefABCDEF:." }) return null
                // The restricted input above only permits IP literals, so no DNS lookup occurs.
                val address = runCatching { InetAddress.getByName(literal) }.getOrNull() ?: return null
                val normalized = address.hostAddress ?: return null
                return if (address.address.size == 4) "[::ffff:$normalized]" else "[$normalized]"
            }
            val ascii = runCatching { IDN.toASCII(raw, IDN.USE_STD3_ASCII_RULES) }.getOrNull()
                ?.removeSuffix(".")?.lowercase(Locale.ROOT) ?: return null
            if (ascii.isEmpty() || ascii.length > 253 || ascii.endsWith('.')) return null
            if (ascii.last().isDigit() && ascii.substringAfterLast('.').all { it in '0'..'9' }) {
                val fields = ascii.split('.')
                if (fields.size != 4 || fields.any { field ->
                        val value = field.toIntOrNull()
                        value == null || value !in 0..255 || value.toString() != field
                    }) return null
            }
            return ascii
        }

        private fun defaultPort(scheme: String) = if (scheme == "https") 443 else 80
    }
}

internal interface DomainSuffixLookup {
    fun registrableDomain(host: String): String?
}

/** Text resolver retained for compatibility and full-list comparison. */
internal class PublicSuffixRules private constructor(
    private val exact: Set<String>,
    private val wildcard: Set<String>,
    private val exceptions: Set<String>
) : DomainSuffixLookup {
    internal val isEmpty: Boolean get() = exact.isEmpty() && wildcard.isEmpty() && exceptions.isEmpty()

    internal fun flags(suffix: String): Int =
        (if (suffix in exact) 1 else 0) or
            (if (suffix in wildcard) 2 else 0) or
            (if (suffix in exceptions) 4 else 0)

    override fun registrableDomain(host: String): String? {
        if (host.startsWith('[') || host.all { it in '0'..'9' || it == '.' }) return null
        val labels = host.split('.')
        if (labels.size < 2) return null
        var suffixSize = 1 // PSL default rule: *
        for (index in labels.indices) {
            val suffix = labels.subList(index, labels.size).joinToString(".")
            val size = labels.size - index
            if (suffix in exceptions) return labels.takeLast(size).joinToString(".")
            if (suffix in exact) suffixSize = maxOf(suffixSize, size)
            if (index > 0 && suffix in wildcard) suffixSize = maxOf(suffixSize, size + 1)
        }
        return if (labels.size > suffixSize) labels.takeLast(suffixSize + 1).joinToString(".") else null
    }

    companion object {
        fun read(lines: Sequence<String>): PublicSuffixRules {
            val exact = hashSetOf<String>()
            val wildcard = hashSetOf<String>()
            val exceptions = hashSetOf<String>()
            for (line in lines) {
                val rule = line.trim()
                if (rule.isEmpty() || rule.startsWith("//")) continue
                when {
                    rule.startsWith("!") -> UrlIdentity.canonicalHost(rule.drop(1))?.let(exceptions::add)
                    rule.startsWith("*.") -> UrlIdentity.canonicalHost(rule.drop(2))?.let(wildcard::add)
                    else -> UrlIdentity.canonicalHost(rule)?.let(exact::add)
                }
            }
            return PublicSuffixRules(exact, wildcard, exceptions)
        }
    }
}
