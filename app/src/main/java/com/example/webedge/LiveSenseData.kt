package com.example.webedge

import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

internal data class SenseTeam(val id: String, val name: String, val badge: String, val aliases: String = "")
internal data class SenseFixture(
    val id: String,
    val home: SenseTeam,
    val away: SenseTeam,
    val competition: String,
    val dayOffset: Long,
    val time: LocalTime
) {
    val title get() = "${home.name} – ${away.name}"
    fun date(anchor: LocalDate): LocalDate = anchor.plusDays(dayOffset)
}

internal data class SenseStanding(val team: SenseTeam, val played: Int, val difference: Int, val points: Int)
internal data class SenseKnockout(
    val id: String,
    val round: String,
    val home: SenseTeam?,
    val away: SenseTeam?,
    val advancesTo: String? = null
)
internal data class SenseCompetition(
    val name: String,
    val standings: List<SenseStanding> = emptyList(),
    val groups: Map<String, List<SenseStanding>> = emptyMap(),
    val knockout: List<SenseKnockout> = emptyList()
) {
    val isCup get() = groups.isNotEmpty()
}

internal data class SensePlayerLine(
    val team: SenseTeam,
    val competition: String,
    val goals: Int,
    val assists: Int
)
internal data class SensePlayer(val name: String, val lines: List<SensePlayerLine>)
internal data class SensePlayerTotal(
    val name: String,
    val goals: Int?,
    val assists: Int?,
    val missing: List<String>
)

internal interface LiveSenseData {
    val teams: List<SenseTeam>
    val fixtures: List<SenseFixture>
    val competitions: List<SenseCompetition>
    val squadTeam: SenseTeam
    val squadCompetitions: List<String>
    val squad: List<SensePlayer>
}

internal fun LiveSenseData.personalFixtures(followed: Set<String>) =
    fixtures.filter { it.home.id in followed || it.away.id in followed }
        .distinctBy { it.id }
        .sortedWith(compareBy(SenseFixture::dayOffset, SenseFixture::time))

internal fun adjacentFixtureDay(days: List<LocalDate>, current: LocalDate, forward: Boolean): LocalDate? =
    if (forward) days.filter { it > current }.minOrNull() else days.filter { it < current }.maxOrNull()

private val searchMarks = Regex("\\p{M}+")
private val searchSeparators = Regex("[^a-z0-9]+")
private fun searchWords(value: String): List<String> =
    searchSeparators.split(
        searchMarks.replace(Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")
            .replace('đ', 'd')
    ).filter { it.isNotEmpty() }

private fun SenseTeam.matches(word: String) = searchWords("$name $badge $aliases").any { it.startsWith(word) }

internal fun LiveSenseData.findTeams(query: String): List<SenseTeam> {
    val words = searchWords(query)
    return teams.filter { team -> words.all(team::matches) }
}

internal fun LiveSenseData.findFixtures(query: String): List<SenseFixture> {
    val words = searchWords(query).filterNot { it in setOf("vs", "gap", "voi") }
    return fixtures.filter { match ->
        words.all { match.home.matches(it) || match.away.matches(it) }
    }.sortedWith(compareBy(SenseFixture::dayOffset, SenseFixture::time))
}

internal fun LiveSenseData.squadTotals(): List<SensePlayerTotal> = squad.map { player ->
    val lines = player.lines.filter { it.team.id == squadTeam.id && it.competition in squadCompetitions }
    val missing = squadCompetitions - lines.map { it.competition }.toSet()
    SensePlayerTotal(
        player.name,
        lines.takeIf { it.isNotEmpty() }?.sumOf { it.goals },
        lines.takeIf { it.isNotEmpty() }?.sumOf { it.assists },
        missing
    )
}

internal object LiveSenseSample : LiveSenseData {
    private const val LEAGUE = "Ngoại hạng Anh"
    private const val CUP = "Cúp Summit"
    private const val EUROPE = "Cúp châu Âu"
    private val mu = SenseTeam("mun", "Manchester United", "MU", "Man Utd ManUnited")
    private val arsenal = SenseTeam("ars", "Arsenal", "ARS")
    private val villa = SenseTeam("avl", "Aston Villa", "AVL")
    private val brighton = SenseTeam("bha", "Brighton", "BHA")
    private val chelsea = SenseTeam("che", "Chelsea", "CHE")
    private val everton = SenseTeam("eve", "Everton", "EVE")
    private val fulham = SenseTeam("ful", "Fulham", "FUL")
    private val liverpool = SenseTeam("liv", "Liverpool", "LIV")
    private val city = SenseTeam("mci", "Manchester City", "MCI", "Man City MC")
    private val newcastle = SenseTeam("new", "Newcastle United", "NEW")
    private val spurs = SenseTeam("tot", "Tottenham", "TOT", "Spurs")
    private val westHam = SenseTeam("whu", "West Ham", "WHU")

    override val teams = listOf(arsenal, villa, brighton, chelsea, everton, fulham, liverpool, city, mu, newcastle, spurs, westHam)
    override val squadTeam = mu
    override val squadCompetitions = listOf(LEAGUE, CUP, EUROPE)

    override val fixtures = listOf(
        SenseFixture("mu-villa", mu, villa, LEAGUE, -4, LocalTime.of(20, 0)),
        SenseFixture("ars-brighton", arsenal, brighton, LEAGUE, -2, LocalTime.of(19, 0)),
        SenseFixture("mu-ars", mu, arsenal, LEAGUE, 0, LocalTime.of(20, 30)),
        SenseFixture("che-liv", chelsea, liverpool, LEAGUE, 0, LocalTime.of(22, 0)),
        SenseFixture("city-tot", city, spurs, LEAGUE, 0, LocalTime.of(23, 0)),
        SenseFixture("mu-che", mu, chelsea, CUP, 2, LocalTime.of(21, 0)),
        SenseFixture("liv-ars", liverpool, arsenal, CUP, 2, LocalTime.of(23, 0)),
        SenseFixture("new-mu", newcastle, mu, LEAGUE, 5, LocalTime.of(20, 45)),
        SenseFixture("ful-whu", fulham, westHam, LEAGUE, 5, LocalTime.of(22, 15))
    )

    override val competitions = listOf(
        SenseCompetition(
            LEAGUE,
            standings = listOf(
                SenseStanding(arsenal, 24, 28, 51),
                SenseStanding(liverpool, 24, 24, 49),
                SenseStanding(city, 24, 20, 46),
                SenseStanding(mu, 24, 14, 43),
                SenseStanding(chelsea, 24, 12, 41),
                SenseStanding(villa, 24, 9, 39),
                SenseStanding(newcastle, 24, 3, 35),
                SenseStanding(spurs, 24, 1, 33),
                SenseStanding(brighton, 24, -2, 30),
                SenseStanding(fulham, 24, -5, 27),
                SenseStanding(westHam, 24, -8, 25),
                SenseStanding(everton, 24, -12, 23)
            )
        ),
        SenseCompetition(
            CUP,
            groups = linkedMapOf(
                "A" to listOf(
                    SenseStanding(mu, 3, 5, 7), SenseStanding(chelsea, 3, 3, 6),
                    SenseStanding(villa, 3, -3, 3), SenseStanding(everton, 3, -5, 1)
                ),
                "B" to listOf(
                    SenseStanding(liverpool, 3, 6, 9), SenseStanding(newcastle, 3, 1, 6),
                    SenseStanding(brighton, 3, -2, 3), SenseStanding(fulham, 3, -5, 0)
                ),
                "C" to listOf(
                    SenseStanding(arsenal, 3, 4, 7), SenseStanding(city, 3, 2, 5),
                    SenseStanding(spurs, 3, 0, 4), SenseStanding(westHam, 3, -6, 0)
                )
            ),
            knockout = listOf(
                SenseKnockout("qf1", "Tứ kết", mu, brighton),
                SenseKnockout("qf2", "Tứ kết", liverpool, villa),
                SenseKnockout("qf3", "Tứ kết", chelsea, newcastle),
                SenseKnockout("qf4", "Tứ kết", arsenal, city),
                SenseKnockout("sf1", "Bán kết", mu, chelsea, "final"),
                SenseKnockout("sf2", "Bán kết", liverpool, arsenal, "final"),
                SenseKnockout("final", "Chung kết", null, null)
            )
        )
    )

    override val squad = listOf(
        SensePlayer("Bruno Fernandes", listOf(
            SensePlayerLine(mu, LEAGUE, 8, 9), SensePlayerLine(mu, CUP, 2, 2),
            SensePlayerLine(mu, EUROPE, 3, 4)
        )),
        SensePlayer("Bryan Mbeumo", listOf(
            SensePlayerLine(mu, LEAGUE, 7, 4), SensePlayerLine(mu, CUP, 2, 1),
            SensePlayerLine(mu, EUROPE, 1, 2),
            SensePlayerLine(SenseTeam("bre", "Brentford", "BRE"), LEAGUE, 5, 3)
        )),
        SensePlayer("Matheus Cunha", listOf(
            SensePlayerLine(mu, LEAGUE, 6, 3), SensePlayerLine(mu, CUP, 1, 2)
        )),
        SensePlayer("Amad Diallo", listOf(
            SensePlayerLine(mu, LEAGUE, 4, 5), SensePlayerLine(mu, CUP, 0, 1),
            SensePlayerLine(mu, EUROPE, 2, 0)
        ))
    )
}
