package com.example.webedge

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSenseWorkerDataTest {
    @Test fun affFixturesKeepApiRoundsAndResults() {
        val parsed = decodeLiveSenseWorkerData(LiveSenseWorkerCompetition.AFF, LiveSenseWorkerFixtures.aff())
            as LiveSenseWorkerData.Fixtures
        assertEquals(listOf("Group Stage - 1", "Group Stage - 2", "Semi-finals", "Final"), parsed.rounds.map { it.name })
        assertEquals(28, parsed.rounds.sumOf { it.matches.size })
        val first = parsed.rounds.first().matches.first()
        assertEquals("Việt Nam", first.home)
        assertEquals("Thái Lan", first.away)
        assertEquals("2024-12-08T12:00Z", first.kickoff.toString())
        assertEquals(LiveSenseWorkerData.Score(2, 1), first.score)
        assertEquals(LiveSenseWorkerData.Score(5, 4), parsed.rounds.last().matches.last().penalties)
    }

    @Test fun standingsKeepExplicitRanksAndPoints() {
        val data = decodeLiveSenseWorkerData(LiveSenseWorkerCompetition.C1, LiveSenseWorkerFixtures.c1())
            as LiveSenseWorkerData.Standings
        assertEquals(36, data.rows.size)
        assertEquals(LiveSenseWorkerData.Standing(1, "Liverpool", 8, 12, 21), data.rows.first())
        assertEquals(36, data.rows.last().rank)
        assertTrue(data.rows.last().goalDifference < 0)
    }

    @Test fun mismatchedOrMalformedSnapshotsAreRejected() {
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerCompetition.C1, LiveSenseWorkerFixtures.aff()))
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerCompetition.AFF, LiveSenseWorkerFixtures.c1()))
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerCompetition.C1, """{"error":"football_upstream_error"}"""))
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerCompetition.AFF, """{"leagueId":24,"season":2024,"rounds":[]}"""))

        val partial = JSONObject(LiveSenseWorkerFixtures.c1())
        partial.getJSONArray("standings").getJSONObject(0).remove("points")
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerCompetition.C1, partial.toString()))
        val wrongSeason = JSONObject(LiveSenseWorkerFixtures.aff()).put("season", 2025)
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerCompetition.AFF, wrongSeason.toString()))
    }
}

/** Synthetic counts and a real-world-shaped lead row for the Worker contract. */
internal object LiveSenseWorkerFixtures {
    fun aff(): String {
        val rounds = JSONArray()
        var id = 100
        for ((round, count) in listOf("Group Stage - 1" to 12, "Group Stage - 2" to 10, "Semi-finals" to 4, "Final" to 2)) {
            val matches = JSONArray()
            repeat(count) {
                val finalLeg = round == "Final" && it == count - 1
                matches.put(JSONObject()
                    .put("id", id++)
                    .put("kickoff", "2024-12-08T12:00:00+00:00")
                    .put("status", if (finalLeg) "PEN" else "FT")
                    .put("home", JSONObject().put("id", 1).put("name", "Việt Nam"))
                    .put("away", JSONObject().put("id", 2).put("name", "Thái Lan"))
                    .put("score", score(2, 1))
                    .put("penalties", if (finalLeg) score(5, 4) else JSONObject.NULL))
            }
            rounds.put(JSONObject().put("round", round).put("matches", matches))
        }
        return JSONObject().put("leagueId", 24).put("season", 2024).put("rounds", rounds).toString()
    }

    fun c1(): String {
        val rows = JSONArray()
        for (rank in 36 downTo 1) {
            rows.put(JSONObject()
                .put("rank", rank)
                .put("team", if (rank == 1) "Liverpool" else "CLB mẫu $rank")
                .put("played", 8)
                .put("goalDifference", if (rank == 1) 12 else 16 - rank)
                .put("points", if (rank == 1) 21 else 10))
        }
        return JSONObject().put("leagueId", 2).put("season", 2024).put("standings", rows).toString()
    }

    private fun score(home: Int, away: Int) = JSONObject().put("home", home).put("away", away)
}
