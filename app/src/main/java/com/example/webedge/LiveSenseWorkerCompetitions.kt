package com.example.webedge

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.time.OffsetDateTime

internal enum class LiveSenseCompetitionView(val label: String) {
    STANDINGS("BXH"), GROUPS("Vòng bảng"), LEAGUE_PHASE("Vòng phân hạng"),
    KNOCKOUT("Loại trực tiếp"), STATS("Thống kê")
}

internal enum class LiveSenseCompetitionFormat(val views: List<LiveSenseCompetitionView>) {
    ROUND_ROBIN(listOf(LiveSenseCompetitionView.STANDINGS, LiveSenseCompetitionView.STATS)),
    GROUPS_THEN_KNOCKOUT(listOf(LiveSenseCompetitionView.GROUPS, LiveSenseCompetitionView.KNOCKOUT, LiveSenseCompetitionView.STATS)),
    LEAGUE_PHASE_THEN_KNOCKOUT(listOf(LiveSenseCompetitionView.LEAGUE_PHASE, LiveSenseCompetitionView.KNOCKOUT, LiveSenseCompetitionView.STATS))
}

internal enum class LiveSenseWorkerCompetition(val label: String, val format: LiveSenseCompetitionFormat) {
    C1("C1 2024/25", LiveSenseCompetitionFormat.LEAGUE_PHASE_THEN_KNOCKOUT),
    AFF("AFF Cup 2024", LiveSenseCompetitionFormat.GROUPS_THEN_KNOCKOUT);

    fun feed(view: LiveSenseCompetitionView): LiveSenseWorkerFeed? = when (view) {
        LiveSenseCompetitionView.LEAGUE_PHASE -> LiveSenseWorkerFeed.C1_STANDINGS
        LiveSenseCompetitionView.GROUPS -> LiveSenseWorkerFeed.AFF_FIXTURES
        LiveSenseCompetitionView.KNOCKOUT -> if (this == C1) LiveSenseWorkerFeed.C1_KNOCKOUT else LiveSenseWorkerFeed.AFF_FIXTURES
        LiveSenseCompetitionView.STANDINGS, LiveSenseCompetitionView.STATS -> null
    }
}

internal enum class LiveSenseWorkerFeed(val path: String, val leagueId: Int) {
    C1_STANDINGS("/standings", 2),
    AFF_FIXTURES("/fixtures", 24),
    C1_KNOCKOUT("/fixtures/c1", 2);

    val season: Int get() = 2024
}

internal enum class LiveSenseKnockoutStage(val code: String, val label: String) {
    PLAYOFF("playoff", "Play-off"),
    ROUND_OF_16("round_of_16", "Vòng 1/8"),
    QUARTER_FINAL("quarter_final", "Tứ kết"),
    SEMI_FINAL("semi_final", "Bán kết"),
    FINAL("final", "Chung kết")
}

internal sealed interface LiveSenseWorkerData {
    data class Fixtures(val rounds: List<Round>) : LiveSenseWorkerData
    data class Standings(val rows: List<Standing>) : LiveSenseWorkerData
    data class Knockout(val rounds: List<KnockoutRound>) : LiveSenseWorkerData

    data class Round(val name: String, val matches: List<Match>)
    data class KnockoutRound(val stage: LiveSenseKnockoutStage, val matches: List<Match>)
    data class Team(val id: Long, val name: String)
    data class Match(
        val id: Long,
        val kickoff: OffsetDateTime,
        val status: String,
        val home: Team?,
        val away: Team?,
        val score: Score,
        val penalties: Score?
    )
    data class Score(val home: Int?, val away: Int?)
    data class Standing(val rank: Int, val team: String, val played: Int, val goalDifference: Int, val points: Int)
}

internal data class LiveSenseKnockoutTie(
    val legs: List<LiveSenseWorkerData.Match>,
    /** Oriented to the first leg's home and away teams. Shootouts stay separate. */
    val aggregate: LiveSenseWorkerData.Score?
)

private data class KnockoutPair(val teams: Set<Long>, val unresolvedFixtureId: Long? = null)

internal fun LiveSenseWorkerData.KnockoutRound.ties(): List<LiveSenseKnockoutTie> =
    matches.sortedWith(compareBy({ it.kickoff.toInstant() }, { it.id }))
        .groupBy { match ->
            val teams = setOfNotNull(match.home?.id, match.away?.id)
            KnockoutPair(teams, if (teams.size == 2) null else match.id)
        }
        .values.map { legs ->
            val finished = legs.size == 2 && legs.all {
                it.status in setOf("FT", "AET", "PEN") && it.score.home != null && it.score.away != null
            }
            val aggregate = if (stage != LiveSenseKnockoutStage.FINAL && finished) {
                val first = legs[0]
                val second = legs[1]
                val sameHome = first.home?.id == second.home?.id
                LiveSenseWorkerData.Score(
                    requireNotNull(first.score.home) + requireNotNull(if (sameHome) second.score.home else second.score.away),
                    requireNotNull(first.score.away) + requireNotNull(if (sameHome) second.score.away else second.score.home)
                )
            } else null
            LiveSenseKnockoutTie(legs, aggregate)
        }

/** Only snapshots that satisfy the Worker contract enter the per-origin, per-competition cache. */
internal class LiveSenseWorkerCompetitions(
    context: Context,
    private val origin: String = context.getString(R.string.live_sense_worker_base_url),
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) {
    private val preferences by lazy {
        context.applicationContext.getSharedPreferences("summit_live_sense_competitions", Context.MODE_PRIVATE)
    }

    private fun key(feed: LiveSenseWorkerFeed) =
        "${origin.trimEnd('/')}${feed.path}/${feed.leagueId}/${feed.season}"

    suspend fun cached(feed: LiveSenseWorkerFeed): LiveSenseWorkerData? = withContext(Dispatchers.IO) {
        preferences.getString(key(feed), null)?.let { decodeLiveSenseWorkerData(feed, it) }
    }

    suspend fun refresh(feed: LiveSenseWorkerFeed): LiveSenseWorkerData? = withContext(Dispatchers.IO) {
        val json = download(feed) ?: return@withContext null
        val data = decodeLiveSenseWorkerData(feed, json) ?: return@withContext null
        ensureActive()
        preferences.edit().putString(key(feed), json).apply()
        data
    }

    private fun download(feed: LiveSenseWorkerFeed): String? {
        val url = URI.create(origin.trimEnd('/') + feed.path).toURL()
        return try {
            val connection = connect(url)
            try {
                connection.requestMethod = "GET"
                connection.setRequestProperty("Accept", "application/json")
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 8_000
                connection.readTimeout = 12_000
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
                connection.inputStream.use { stream ->
                    val bytes = stream.readNBytes(MAX_RESPONSE_BYTES + 1)
                    bytes.takeIf { it.size <= MAX_RESPONSE_BYTES }?.toString(Charsets.UTF_8)
                }
            } finally {
                connection.disconnect()
            }
        } catch (_: IOException) {
            null
        }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 512 * 1024
    }
}

internal fun decodeLiveSenseWorkerData(
    feed: LiveSenseWorkerFeed,
    json: String
): LiveSenseWorkerData? = runCatching {
    val root = JSONObject(json)
    require(root.integer("leagueId") == feed.leagueId && root.integer("season") == feed.season)
    when (feed) {
        LiveSenseWorkerFeed.AFF_FIXTURES -> {
            val rounds = root.objects("rounds").map { round ->
                LiveSenseWorkerData.Round(round.name("round"), round.objects("matches").map { it.match(unknownTeams = false) })
            }
            require(rounds.distinctBy { it.name }.size == rounds.size)
            requireUniqueMatches(rounds.flatMap { it.matches })
            LiveSenseWorkerData.Fixtures(rounds)
        }
        LiveSenseWorkerFeed.C1_KNOCKOUT -> {
            val stages = root.objects("rounds").groupBy { round ->
                val stage = round.name("stage")
                LiveSenseKnockoutStage.entries.single { it.code == stage }
            }
            val rounds = LiveSenseKnockoutStage.entries.mapNotNull { stage ->
                stages[stage]?.let { rounds ->
                    LiveSenseWorkerData.KnockoutRound(stage, rounds.flatMap { round ->
                        round.name("round")
                        round.objects("matches").map { it.match(unknownTeams = true) }
                    })
                }
            }
            requireUniqueMatches(rounds.flatMap { it.matches })
            LiveSenseWorkerData.Knockout(rounds)
        }
        LiveSenseWorkerFeed.C1_STANDINGS -> {
            val rows = root.objects("standings").map { row ->
                val rank = row.integer("rank")
                val played = row.integer("played")
                require(rank > 0 && played >= 0)
                LiveSenseWorkerData.Standing(
                    rank, row.name("team"), played, row.integer("goalDifference"), row.integer("points")
                )
            }
            require(rows.distinctBy { it.rank }.size == rows.size)
            LiveSenseWorkerData.Standings(rows.sortedBy { it.rank })
        }
    }
}.getOrNull()

private fun JSONObject.objects(key: String): List<JSONObject> {
    val entries: JSONArray = getJSONArray(key)
    require(entries.length() > 0)
    return List(entries.length(), entries::getJSONObject)
}

private fun JSONObject.name(key: String) = (get(key) as String).also { require(it.isNotBlank()) }

private fun JSONObject.integer(key: String): Int {
    val number = get(key) as Number
    return number.toInt().also { require(it.toDouble() == number.toDouble()) }
}

private fun JSONObject.score(): LiveSenseWorkerData.Score {
    fun goals(side: String) = if (get(side) == JSONObject.NULL) null else integer(side).also { require(it >= 0) }
    return LiveSenseWorkerData.Score(goals("home"), goals("away"))
}

private fun requireUniqueMatches(matches: List<LiveSenseWorkerData.Match>) {
    require(matches.distinctBy { it.id }.size == matches.size)
}

private fun JSONObject.match(unknownTeams: Boolean): LiveSenseWorkerData.Match {
    fun team(key: String): LiveSenseWorkerData.Team? {
        if (unknownTeams && get(key) == JSONObject.NULL) return null
        val team = getJSONObject(key)
        return LiveSenseWorkerData.Team(team.positiveId("id"), team.name("name"))
    }
    val home = team("home")
    val away = team("away")
    require(home == null || away == null || home.id != away.id)
    return LiveSenseWorkerData.Match(
        positiveId("id"),
        OffsetDateTime.parse(name("kickoff")),
        name("status"),
        home,
        away,
        getJSONObject("score").score(),
        if (get("penalties") == JSONObject.NULL) null else getJSONObject("penalties").score()
    )
}

private fun JSONObject.positiveId(key: String): Long {
    val number = get(key) as Number
    return number.toLong().also { require(it > 0 && it.toDouble() == number.toDouble()) }
}
