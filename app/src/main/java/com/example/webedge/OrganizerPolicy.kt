package com.example.webedge

/** Pure policy: automatic requests are proposals, never mutations. */
internal object OrganizerPolicy {
    const val INTERVAL = 8L * 60 * 60 * 1000
    const val RETRY = 30L * 60 * 1000
    fun due(now: Long, first: Long, success: Long, attempt: Long, changed: Boolean): Boolean {
        val anchor = if (success > 0) success else first
        return changed && anchor > 0 && now >= anchor && now - anchor >= INTERVAL &&
            (attempt <= 0 || (now >= attempt && now - attempt >= RETRY))
    }

    // Conservative fallback: group only exact hosts and never combine unrelated domains.
    fun sameHostGroups(items: List<Pair<Long, String>>): List<Pair<String, List<Long>>> =
        items.groupBy({ it.second.lowercase(java.util.Locale.ROOT) }, { it.first })
            .filter { (host, ids) -> host.isNotBlank() && host.length <= 24 && ids.distinct().size >= 2 }
            .map { (host, ids) -> host to ids.distinct() }

    data class TopicTab(val id: Long, val host: String, val title: String)

    // Small, explicit local taxonomy: no page content, networking or AI training.
    private val newsHosts = setOf("vnexpress.net", "tuoitre.vn", "thanhnien.vn", "dantri.com.vn",
        "vietnamnet.vn", "nhandan.vn", "vov.vn", "vtv.vn", "tienphong.vn", "baomoi.com",
        "laodong.vn", "plo.vn", "vietnamplus.vn", "znews.vn", "zingnews.vn", "bbc.com",
        "bbc.co.uk", "reuters.com", "apnews.com", "theguardian.com", "nytimes.com", "cnn.com",
        "baochinhphu.vn", "cafef.vn", "soha.vn", "kenh14.vn", "nguoiduatin.vn", "baotintuc.vn")
    private val devHosts = setOf("github.com", "github.io", "gitlab.com", "bitbucket.org",
        "cloudflare.com", "stackoverflow.com", "developer.android.com", "developer.mozilla.org",
        "rust-lang.org", "docs.rs", "crates.io", "npmjs.com", "pypi.org")
    private fun belongs(host: String, domains: Set<String>): Boolean =
        domains.any { host == it || host.endsWith(".$it") }
    private fun topic(tab: TopicTab): String? {
        val host = tab.host.lowercase(java.util.Locale.ROOT)
        val title = tab.title.lowercase(java.util.Locale.ROOT)
        return when {
            belongs(host, devHosts) -> "Lập trình"
            belongs(host, newsHosts) -> "Tin tức"
            // Explicit news branding, not arbitrary article keywords.
            title.contains("báo điện tử") || title.contains("tin tức 24h") -> "Tin tức"
            else -> null
        }
    }
    fun topicGroups(items: List<TopicTab>): List<Pair<String, List<Long>>> {
        val unique = items.distinctBy { it.id }
        val topics = unique.mapNotNull { tab -> topic(tab)?.let { it to tab.id } }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size >= 2 }
            .map { (name, ids) -> name to ids }
        val used = topics.flatMap { it.second }.toSet()
        return topics + sameHostGroups(unique.filterNot { it.id in used }.map { it.id to it.host })
    }

    // A correction is tied to the local group ID, not its mutable display name.
    data class Rule(val host: String, val page: String, val group: Long)
    fun remember(rules: List<Rule>, rule: Rule): List<Rule> =
        (rules.filterNot { it.page == rule.page } + rule).takeLast(256)

    fun target(rules: List<Rule>, host: String, page: String, validGroups: Set<Long>): Long? {
        rules.lastOrNull { it.page == page }?.let { return it.group.takeIf(validGroups::contains) }
        val matching = rules.filter { it.host == host }
        // Generalize a domain only after two different corrected pages agree, and never on conflicts.
        return matching.map { it.group }.distinct().singleOrNull()
            ?.takeIf { matching.map { r -> r.page }.distinct().size >= 2 && it in validGroups }
    }
}
