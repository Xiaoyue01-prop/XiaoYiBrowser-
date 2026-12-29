package com.example.webedge

import android.content.res.AssetManager

/** One immutable publication shared by UI navigation and WebView interception. */
internal object WebSiteIdentity {
    @Volatile private var suffixes: DomainSuffixLookup? = null

    @Synchronized
    fun initialize(assets: AssetManager) {
        if (suffixes != null) return
        suffixes = runCatching {
            val platformRules = browserStartupTrace("Summit PSL platform read") {
                assets.open("public_suffix_platform.dat").bufferedReader().useLines(PublicSuffixRules::read)
            }
            browserStartupTrace("Summit PSL index read") {
                assets.open("public_suffix_index.bin").use { IndexedPublicSuffixRules.read(it, platformRules) }
            }
        }.getOrElse {
            runCatching {
                browserStartupTrace("Summit PSL fallback read") {
                    assets.open("public_suffix_list.dat").bufferedReader().useLines(PublicSuffixRules::read)
                }
            }.getOrNull()
        }
    }

    fun trialParty(host: String): String? = suffixes?.registrableDomain(host)

    fun party(rawHost: String): String? = UrlIdentity.canonicalHost(rawHost)?.let { host ->
        // Without the list, use exact host equality instead of merging unrelated tenants.
        suffixes?.registrableDomain(host) ?: host
    }
}
