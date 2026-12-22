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

    // Normalize before redaction/length limiting, preserving the page's language and accents.
    fun sanitizedTitle(raw: String): String {
        val normalized = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKC)
            .replace(Regex("[\\p{Cc}\\p{Cf}]"), " ")
        val sanitized = normalized.replace(Regex("https?://\\S+", RegexOption.IGNORE_CASE), "[liên kết]")
            .replace(Regex("[\\w.+-]+@[\\w.-]+\\.[A-Za-z]{2,}"), "[email]")
            .replace(Regex("(?:\\d[ .()-]?){7,}"), "[số]")
            .replace(Regex("[A-Za-z0-9_-]{25,}"), "[ẩn]")
            .replace(Regex("\\s+"), " ").trim()
        // Do not cut a surrogate pair at the existing 120 UTF-16 unit protocol limit.
        val limited = sanitized.take(120)
        return if (limited.lastOrNull()?.let { Character.isHighSurrogate(it) } == true) limited.dropLast(1).trimEnd() else limited.trimEnd()
    }

    private fun canonicalHost(host: String) = host.trim().lowercase(java.util.Locale.ROOT)
        .trimEnd('.').removePrefix("www.")

    private fun belongs(host: String, domains: Set<String>): Boolean =
        domains.any { host == it || host.endsWith(".$it") }

    // Search, social, marketplace and video platforms are not subjects. Their titles
    // may provide strong topic evidence, but a common host alone does not.
    private val broadHosts = setOf("google.com", "google.com.vn", "google.co.uk", "bing.com",
        "duckduckgo.com", "yahoo.com", "youtube.com", "youtu.be", "reddit.com", "facebook.com",
        "instagram.com", "tiktok.com", "x.com", "twitter.com", "wikipedia.org", "pinterest.com",
        "shopee.vn", "shopee.tw", "lazada.vn", "tiki.vn", "amazon.com", "ebay.com")
    private val broadSearchHost = Regex("(?:^|\\.)(?:google|amazon|shopee|lazada)\\.[a-z]{2,}(?:\\.[a-z]{2})?$")
    private fun isBroadHost(host: String) = belongs(host, broadHosts) || broadSearchHost.containsMatchIn(host)

    fun sameHostGroups(items: List<Pair<Long, String>>): List<Pair<String, List<Long>>> =
        items.distinctBy { it.first }.groupBy({ canonicalHost(it.second) }, { it.first })
            .filter { (host, ids) -> host.isNotBlank() && host.length <= 24 && ids.size >= 2 && !isBroadHost(host) }
            .map { (host, ids) -> host to ids }

    data class TopicTab(val id: Long, val host: String, val title: String)

    // Narrow, explicit evidence only. AI remains responsible for nuanced intent,
    // projects and topics that are outside this local fallback's vocabulary.
    private data class Topic(val name: String, val latin: Regex, val cjk: List<String>, val hosts: Set<String>)
    private fun topic(name: String, phrases: String, cjk: String = "", hosts: String = ""): Topic {
        val alternatives = phrases.split('|').joinToString("|") { Regex.escape(it) }
        return Topic(name, Regex("(?<![\\p{L}\\p{N}])(?:$alternatives)(?![\\p{L}\\p{N}])"),
            cjk.split('|').filter { it.isNotBlank() }, hosts.split('|').filter { it.isNotBlank() }.toSet())
    }

    private val topics = listOf(
        topic("Lập trình",
            "lap trinh|programming|source code|android studio|android development|gradle|kotlin|github actions|cloudflare worker|webview|rust book|rust programming|hoc rust|rust compiler|api documentation|api dashboard|api-football|football api|api football|build apk|python tutorial|python documentation|stack overflow",
            "程式設計|编程|軟體開發|软件开发|原始碼",
            "github.com|github.io|gitlab.com|bitbucket.org|cloudflare.com|stackoverflow.com|developer.android.com|developer.mozilla.org|rust-lang.org|docs.rs|crates.io|npmjs.com|pypi.org"),
        topic("Bóng đá",
            "bong da|football|soccer|real madrid|manchester united|premier league|champions league|uefa|la liga|serie a|bundesliga|world cup|v league|v-league",
            "足球|英超|歐冠|欧冠|皇家馬德里|皇家马德里",
            "uefa.com|fifa.com|premierleague.com|laliga.com|realmadrid.com|bongdaplus.vn|bongda.com.vn"),
        topic("Game",
            "valorant|league of legends|lien minh huyen thoai|fc online|fifa online|fo4|football manager|efootball|ea sports fc|genshin impact|gameplay|steam deck|valorant rank",
            "英雄聯盟|英雄联盟|特戰英豪|无畏契约|原神",
            "playvalorant.com|leagueoflegends.com|fconline.garena.vn|store.steampowered.com"),
        topic("Nấu ăn",
            "cach nau|cong thuc nau|cong thuc mon an|mon an ngon|thit kho|recipe|cooking recipe|how to cook",
            "食譜|食谱|紅燒肉|红烧肉|烹飪|烹饪",
            "cookpad.com|allrecipes.com|bbcgoodfood.com|seriouseats.com"),
        topic("Máy in",
            "may in|printer|laserjet|canon lbp|brother hl|toner cartridge|muc in",
            "印表機|打印机|雷射印表機|激光打印机"),
        topic("Phần cứng",
            "build pc|card do hoa|graphics card|ryzen|geforce rtx|radeon rx|mainboard|ssd nvme|pc build",
            "顯示卡|显卡|組裝電腦|组装电脑",
            "pcpartpicker.com|techpowerup.com"),
        topic("Điện thoại",
            "harmonyos|magicos|huawei mate|honor magic|smartphone|dien thoai thong minh",
            "鴻蒙|鸿蒙|智慧型手機|智能手机"),
        topic("Bài tập & học tập",
            "de thi|bai tap toan|de toan|tieng viet lop 1|tieng viet lop 2|toan lop 1|toan lop 2|math worksheet|practice worksheet",
            "數學練習|数学练习|小學試題|小学试题"),
        topic("Ngoại ngữ",
            "hoc tieng anh|hoc tieng trung|hoc tieng han|english vocabulary|learn english|learn chinese|chinese vocabulary|ielts",
            "學英文|学英语|英語單字|英语词汇",
            "duolingo.com"),
        topic("Du lịch",
            "ve may bay|khach san|lich trinh du lich|travel itinerary|hotel booking|flight tickets|flight booking",
            "機票|机票|訂房|订房|旅遊行程|旅游行程",
            "booking.com|agoda.com|skyscanner.com|trip.com"),
        topic("Thời tiết",
            "du bao thoi tiet|thoi tiet hom nay|weather forecast|hourly weather",
            "天氣預報|天气预报",
            "weather.com|accuweather.com"),
        topic("Âm nhạc",
            "loi bai hat|music lyrics|official music video|lyrics video|song lyrics|nhac khong loi",
            "歌詞|歌词|音樂專輯|音乐专辑",
            "spotify.com|soundcloud.com|music.apple.com|music.youtube.com"),
        topic("Phim",
            "xem phim|phim tap|movie trailer|film trailer|anime episode|phim chieu rap",
            "電影預告|电影预告|動畫新番|动画新番",
            "netflix.com|imdb.com"),
        topic("Truyện",
            "doc truyen|truyen tranh|manga chapter|manhwa|light novel chapter",
            "漫畫|漫画|小說章節|小说章节",
            "mangadex.org|webtoons.com"),
        topic("Tỷ giá & giá vàng",
            "ty gia|exchange rate|currency converter|gia vang|gold price",
            "匯率|汇率|金價|金价")
    )
    private val newsHosts = setOf("vnexpress.net", "tuoitre.vn", "thanhnien.vn", "dantri.com.vn",
        "vietnamnet.vn", "nhandan.vn", "vov.vn", "vtv.vn", "tienphong.vn", "baomoi.com",
        "laodong.vn", "plo.vn", "vietnamplus.vn", "znews.vn", "zingnews.vn", "bbc.com",
        "bbc.co.uk", "reuters.com", "apnews.com", "theguardian.com", "nytimes.com", "cnn.com",
        "baochinhphu.vn", "cafef.vn", "soha.vn", "kenh14.vn", "nguoiduatin.vn", "baotintuc.vn")

    private fun foldTitle(title: String) = java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFKD)
        .lowercase(java.util.Locale.ROOT).replace(Regex("\\p{M}+"), "").replace('đ', 'd')
        .replace(Regex("\\s+"), " ").trim()

    private data class Decision(val name: String? = null, val ambiguous: Boolean = false)
    private fun classifyTitle(titleText: String): Decision {
        val title = foldTitle(titleText)
        val matches = topics.filter { it.latin.containsMatchIn(title) || it.cjk.any { word -> title.contains(word) } }.toMutableList()
        // Football video games mention real clubs and competitions; explicit game evidence wins.
        if (matches.any { it.name == "Game" }) matches.removeAll { it.name == "Bóng đá" }
        // An explicitly named football API/dev console is software work, not match coverage.
        if (matches.any { it.name == "Lập trình" } &&
            listOf("api-football", "football api", "api football", "api dashboard", "source code").any { title.contains(it) }) {
            matches.removeAll { it.name == "Bóng đá" }
        }
        if (matches.size == 1) return Decision(matches.single().name)
        if (matches.size > 1) return Decision(ambiguous = true)
        return Decision()
    }

    private fun classify(tab: TopicTab): Decision {
        val titleDecision = classifyTitle(tab.title)
        if (titleDecision.name != null || titleDecision.ambiguous) return titleDecision
        val host = canonicalHost(tab.host)
        val title = foldTitle(tab.title)
        val byHost = topics.filter { belongs(host, it.hosts) }
        if (byHost.size == 1) return Decision(byHost.single().name)
        if (belongs(host, newsHosts) || title.contains("bao dien tu") || title.contains("tin tuc 24h")) return Decision("Tin tức")
        return Decision()
    }

    fun topicGroups(items: List<TopicTab>): List<Pair<String, List<Long>>> {
        val unique = items.distinctBy { it.id }
        val decisions = unique.associateWith(::classify)
        val groups = decisions.mapNotNull { (tab, decision) -> decision.name?.let { it to tab.id } }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size >= 2 }
            .map { (name, ids) -> name to ids }
        // A singleton with a known topic or contradictory signals stays ungrouped.
        // It must not be added to a different topic merely because the hosts match.
        val unknown = decisions.filterValues { it.name == null && !it.ambiguous }.keys
        return groups + sameHostGroups(unknown.map { it.id to it.host })
    }

    // Match only explicit topic labels, not arbitrary project/group names. For example
    // "Summit" or "Học Rust" may be a useful AI-specific group, even with mixed evidence.
    private val topicLabels = topics.associate { foldTitle(it.name) to it.name } +
        mapOf("tin tuc" to "Tin tức", "football" to "Bóng đá", "soccer" to "Bóng đá",
            "gaming" to "Game", "tro choi" to "Game", "game online" to "Game",
            "programming" to "Lập trình", "phat trien phan mem" to "Lập trình",
            "cooking" to "Nấu ăn", "printer" to "Máy in", "printers" to "Máy in")

    fun refineAiGroups(items: List<TopicTab>, groups: List<Pair<String, List<Long>>>): List<Pair<String, List<Long>>> {
        val evidence = items.associate { it.id to classifyTitle(it.title).name }
        val labels = groups.map { topicLabels[foldTitle(it.first)] }
        val displaced = linkedMapOf<String, MutableList<Long>>()
        val corrected = groups.mapIndexed { index, (name, ids) ->
            val expected = labels[index]
            name to ids.filter { id ->
                val actual = evidence[id]
                if (expected != null && actual != null && actual != expected) {
                    displaced.getOrPut(actual) { mutableListOf() }.add(id)
                    false
                } else true
            }.toMutableList()
        }.toMutableList()
        // Reassign only when there is exactly one matching existing topic, or at least two
        // displaced tabs share a topic. Otherwise leave it in Main for review.
        displaced.forEach { (topic, ids) ->
            val candidates = labels.indices.filter { labels[it] == topic }
            when {
                candidates.size == 1 -> corrected[candidates.single()].second.addAll(ids)
                candidates.isEmpty() && ids.size >= 2 -> corrected.add(topic to ids.toMutableList())
            }
        }
        return corrected.mapNotNull { (name, ids) ->
            val unique = ids.distinct()
            if (unique.size >= 2) name to unique else null
        }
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
