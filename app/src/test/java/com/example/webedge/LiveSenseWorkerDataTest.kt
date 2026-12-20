package com.example.webedge

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSenseWorkerDataTest {
    @Test fun affFixturesKeepApiRoundsAndResults() {
        val parsed = decodeLiveSenseWorkerData(LiveSenseWorkerFeed.AFF_FIXTURES, LiveSenseWorkerFixtures.aff())
            as LiveSenseWorkerData.Fixtures
        assertEquals(listOf("Group Stage - 1", "Group Stage - 2", "Semi-finals", "Final"), parsed.rounds.map { it.name })
        assertEquals(28, parsed.rounds.sumOf { it.matches.size })
        val first = parsed.rounds.first().matches.first()
        assertEquals("Việt Nam", first.home?.name)
        assertEquals("Thái Lan", first.away?.name)
        assertEquals("2024-12-08T12:00Z", first.kickoff.toString())
        assertEquals(LiveSenseWorkerData.Score(2, 1), first.score)
        assertEquals(LiveSenseWorkerData.Score(5, 4), parsed.rounds.last().matches.last().penalties)
    }

    @Test fun standingsKeepExplicitRanksAndPoints() {
        val data = decodeLiveSenseWorkerData(LiveSenseWorkerFeed.C1_STANDINGS, LiveSenseWorkerFixtures.c1())
            as LiveSenseWorkerData.Standings
        assertEquals(36, data.rows.size)
        assertEquals(LiveSenseWorkerData.Standing(1, "Liverpool", 8, 12, 21), data.rows.first())
        assertEquals(36, data.rows.last().rank)
        assertTrue(data.rows.last().goalDifference < 0)
    }

    @Test fun knockoutUsesTeamIdsToGroupLegsAndKeepsUnresolvedSlotsSeparate() {
        val tree = decodeLiveSenseWorkerData(LiveSenseWorkerFeed.C1_KNOCKOUT, LiveSenseWorkerFixtures.knockout())
            as LiveSenseWorkerData.Knockout
        assertEquals(LiveSenseKnockoutStage.entries, tree.rounds.map { it.stage })
        val ties = tree.rounds.first().ties()
        assertEquals(3, ties.size)
        val pair = ties.first()
        assertEquals(listOf(300L, 301L), pair.legs.map { it.id })
        assertEquals("CLB A", pair.legs.first().home?.name)
        assertEquals(LiveSenseWorkerData.Score(3, 4), pair.aggregate)
        assertEquals(LiveSenseWorkerData.Score(5, 4), pair.legs.last().penalties)
        assertNull(ties[1].legs.single().away)
        assertNull(ties[2].legs.single().home)
        assertTrue(ties.drop(1).all { it.aggregate == null })
        assertEquals(1, tree.rounds.last().ties().single().legs.size)
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerFeed.C1_KNOCKOUT, LiveSenseWorkerFixtures.c1()))
    }

    @Test fun unfinishedReturnLegDoesNotMakeAnAggregate() {
        val payload = JSONObject(LiveSenseWorkerFixtures.knockout())
        val rounds = payload.getJSONArray("rounds")
        val legs = (0 until rounds.length()).map(rounds::getJSONObject)
            .single { it.getString("stage") == "playoff" }.getJSONArray("matches")
        legs.getJSONObject(0).put("status", "NS")
        val tree = decodeLiveSenseWorkerData(LiveSenseWorkerFeed.C1_KNOCKOUT, payload.toString())
            as LiveSenseWorkerData.Knockout
        assertNull(tree.rounds.first().ties().first().aggregate)
    }

    @Test fun formatMenuUsesOnlyModesForThatFormat() {
        assertEquals(listOf("BXH", "Thống kê"), LiveSenseCompetitionFormat.ROUND_ROBIN.views.map { it.label })
        assertEquals(
            listOf("Vòng bảng", "Loại trực tiếp", "Thống kê"),
            LiveSenseWorkerCompetition.AFF.format.views.map { it.label }
        )
        assertEquals(
            listOf("Vòng phân hạng", "Loại trực tiếp", "Thống kê"),
            LiveSenseWorkerCompetition.C1.format.views.map { it.label }
        )
        assertNull(LiveSenseWorkerCompetition.AFF.feed(LiveSenseCompetitionView.STATS))
        assertEquals(LiveSenseWorkerFeed.C1_KNOCKOUT, LiveSenseWorkerCompetition.C1.feed(LiveSenseCompetitionView.KNOCKOUT))
    }

    @Test fun mismatchedOrMalformedSnapshotsAreRejected() {
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerFeed.C1_STANDINGS, LiveSenseWorkerFixtures.aff()))
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerFeed.AFF_FIXTURES, LiveSenseWorkerFixtures.c1()))
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerFeed.C1_STANDINGS, """{"error":"football_upstream_error"}"""))
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerFeed.AFF_FIXTURES, """{"leagueId":24,"season":2024,"rounds":[]}"""))

        val partial = JSONObject(LiveSenseWorkerFixtures.c1())
        partial.getJSONArray("standings").getJSONObject(0).remove("points")
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerFeed.C1_STANDINGS, partial.toString()))
        val wrongSeason = JSONObject(LiveSenseWorkerFixtures.aff()).put("season", 2025)
        assertNull(decodeLiveSenseWorkerData(LiveSenseWorkerFeed.AFF_FIXTURES, wrongSeason.toString()))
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

    fun knockout(): String {
        val a = JSONObject().put("id", 100).put("name", "CLB A")
        val b = JSONObject().put("id", 200).put("name", "CLB B")
        fun leg(id: Int, day: Int, home: Any, away: Any, goals: JSONObject, pens: Any = JSONObject.NULL) =
            JSONObject().put("id", id).put("kickoff", "2025-02-${day}T20:00:00+00:00")
                .put("status", if (pens == JSONObject.NULL) "FT" else "PEN")
                .put("home", home).put("away", away).put("score", goals).put("penalties", pens)
        fun round(stage: String, name: String, vararg matches: JSONObject) =
            JSONObject().put("stage", stage).put("round", name).put("matches", JSONArray(matches.toList()))
        val rounds = JSONArray(listOf(
            round("final", "Final", leg(500, 28, a, b, score(3, 1))),
            round("semi_final", "Semi-finals", leg(403, 28, a, JSONObject.NULL, score(2, 0))),
            round("round_of_16", "Round of 16", leg(401, 28, a, b, score(1, 0))),
            round("quarter_final", "Quarter-finals", leg(402, 28, a, b, score(2, 0))),
            round("playoff", "Knockout Round Play-offs",
                leg(301, 19, b, a, score(3, 1), score(5, 4)),
                leg(300, 12, a, b, score(2, 1)),
                leg(302, 14, a, JSONObject.NULL, score(0, 0)),
                leg(303, 15, JSONObject.NULL, a, score(0, 0)))
        ))
        return JSONObject().put("leagueId", 2).put("season", 2024).put("rounds", rounds).toString()
    }

    private fun score(home: Int, away: Int) = JSONObject().put("home", home).put("away", away)
}
