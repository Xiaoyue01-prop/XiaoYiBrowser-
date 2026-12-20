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

internal enum class LiveSenseWorkerCompetition(
    val label: String,
    val heading: String,
    val path: String,
    val leagueId: Int
) {
    C1("C1 2024/25", "BXH vòng phân hạng", "/standings", 2),
    AFF("AFF Cup 2024", "Lịch và kết quả theo vòng", "/fixtures", 24);

    val season: Int get() = 2024
}

internal sealed interface LiveSenseWorkerData {
    data class Fixtures(val rounds: List<Round>) : LiveSenseWorkerData
    data class Standings(val rows: List<Standing>) : LiveSenseWorkerData

    data class Round(val name: String, val matches: List<Match>)
    data class Match(
        val id: Long,
        val kickoff: OffsetDateTime,
        val status: String,
        val home: String,
        val away: String,
        val score: Score,
        val penalties: Score?
    )
    data class Score(val home: Int?, val away: Int?)
    data class Standing(val rank: Int, val team: String, val played: Int, val goalDifference: Int, val points: Int)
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

    private fun key(competition: LiveSenseWorkerCompetition) =
        "${origin.trimEnd('/')}${competition.path}/${competition.leagueId}/${competition.season}"

    suspend fun cached(competition: LiveSenseWorkerCompetition): LiveSenseWorkerData? = withContext(Dispatchers.IO) {
        preferences.getString(key(competition), null)?.let { decodeLiveSenseWorkerData(competition, it) }
    }

    suspend fun refresh(competition: LiveSenseWorkerCompetition): LiveSenseWorkerData? = withContext(Dispatchers.IO) {
        val json = download(competition) ?: return@withContext null
        val data = decodeLiveSenseWorkerData(competition, json) ?: return@withContext null
        ensureActive()
        preferences.edit().putString(key(competition), json).apply()
        data
    }

    private fun download(competition: LiveSenseWorkerCompetition): String? {
        val url = URI.create(origin.trimEnd('/') + competition.path).toURL()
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
    competition: LiveSenseWorkerCompetition,
    json: String
): LiveSenseWorkerData? = runCatching {
    val root = JSONObject(json)
    require(root.integer("leagueId") == competition.leagueId && root.integer("season") == competition.season)
    when (competition) {
        LiveSenseWorkerCompetition.AFF -> {
            val rounds = root.objects("rounds").map { round ->
                LiveSenseWorkerData.Round(round.name("round"), round.objects("matches").map { match ->
                    val id = match.get("id") as Number
                    require(id.toLong() > 0 && id.toLong().toDouble() == id.toDouble())
                    LiveSenseWorkerData.Match(
                        id.toLong(),
                        OffsetDateTime.parse(match.name("kickoff")),
                        match.name("status"),
                        match.getJSONObject("home").name("name"),
                        match.getJSONObject("away").name("name"),
                        match.getJSONObject("score").score(),
                        if (match.get("penalties") == JSONObject.NULL) null else match.getJSONObject("penalties").score()
                    )
                })
            }
            val ids = rounds.flatMap { it.matches }.map { it.id }
            require(rounds.distinctBy { it.name }.size == rounds.size && ids.toSet().size == ids.size)
            LiveSenseWorkerData.Fixtures(rounds)
        }
        LiveSenseWorkerCompetition.C1 -> {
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
