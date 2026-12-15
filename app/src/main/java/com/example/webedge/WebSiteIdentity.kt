package com.example.webedge

import android.content.res.AssetManager

/** One immutable publication shared by UI navigation and WebView interception. */
internal object WebSiteIdentity {
    @Volatile private var suffixes: DomainSuffixLookup? = null

    @Synchronized
    fun initialize(assets: AssetManager) {
        if (suffixes != null) return
        suffixes = runCatching {
            val platformRules = assets.open("public_suffix_platform.dat").bufferedReader().useLines(PublicSuffixRules::read)
            assets.open("public_suffix_index.bin").use { IndexedPublicSuffixRules.read(it, platformRules) }
        }.getOrElse {
            runCatching { assets.open("public_suffix_list.dat").bufferedReader().useLines(PublicSuffixRules::read) }
                .getOrNull()
        }
    }

    fun party(rawHost: String): String? = UrlIdentity.canonicalHost(rawHost)?.let { host ->
        // Without the list, use exact host equality instead of merging unrelated tenants.
        suffixes?.registrableDomain(host) ?: host
    }
}
