package com.example.webedge

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSenseDataTest {
    private val sample = LiveSenseSample
    private val today = LocalDate.of(2026, 12, 19)

    @Test fun personalScheduleSkipsEmptyDaysAndShowsSharedMatchOnce() {
        assertTrue(sample.personalFixtures(emptySet()).isEmpty())
        val followed = setOf("mun", "ars")
        val fixtures = sample.personalFixtures(followed)
        assertEquals(listOf("mu-ars"), fixtures.filter { it.date(today) == today }.map { it.id })
        assertTrue(fixtures.all { it.home.id in followed || it.away.id in followed })
        val dates = fixtures.map { it.date(today) }
        assertEquals(today.minusDays(2), adjacentFixtureDay(dates, today, forward = false))
        assertEquals(today.plusDays(2), adjacentFixtureDay(dates, today, forward = true))
        assertNull(adjacentFixtureDay(dates, today.plusDays(5), forward = true))
    }

    @Test fun matchSearchFindsUnfollowedTeamsWithAccentsAliasesAndReversedOrder() {
        assertEquals(listOf("che-liv"), sample.findFixtures("Liverpool gặp Chelsea").map { it.id })
        assertEquals(listOf("mu-ars"), sample.findFixtures("Arsenal vs MU").map { it.id })
        assertTrue(sample.findFixtures("Fulham vs Arsenal").isEmpty())
        assertEquals("mun", sample.findTeams("man utd").single().id)
    }

    @Test fun squadTotalsExcludePreviousClubAndTrackMissingCompetitions() {
        val players = sample.squadTotals().associateBy { it.name }
        val mbeumo = players.getValue("Bryan Mbeumo")
        assertEquals(10, mbeumo.goals)
        assertEquals(7, mbeumo.assists)
        assertTrue(mbeumo.missing.isEmpty())
        val cunha = players.getValue("Matheus Cunha")
        assertEquals(7, cunha.goals)
        assertEquals(5, cunha.assists)
        assertEquals(listOf("Cúp châu Âu"), cunha.missing)
    }

    @Test fun sampleCupRetainsGroupsAndDeclaresOnlyKnownBracketLinks() {
        val cup = sample.competitions.single { it.isCup }
        assertEquals(setOf("A", "B", "C"), cup.groups.keys)
        assertFalse(sample.competitions.single { !it.isCup }.standings.isEmpty())
        assertTrue(cup.knockout.filter { it.round == "Tứ kết" }.all { it.advancesTo == null })
        assertEquals(2, cup.knockout.count { it.advancesTo == "final" })
        val final = cup.knockout.single { it.id == "final" }
        assertNull(final.home)
        assertNull(final.away)
    }
}
