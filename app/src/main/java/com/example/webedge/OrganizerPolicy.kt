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
