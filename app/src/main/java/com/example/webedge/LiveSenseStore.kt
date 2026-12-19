package com.example.webedge

import android.content.Context
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Followed teams and orb pins are independent and local to the prototype. */
internal class LiveSenseStore(context: Context, private val data: LiveSenseData = LiveSenseSample) {
    private val prefs = context.applicationContext.getSharedPreferences("summit_live_sense", Context.MODE_PRIVATE)

    fun anchor(today: LocalDate): LocalDate {
        val day = prefs.getLong("sample_day", Long.MIN_VALUE)
        if (day != Long.MIN_VALUE) return LocalDate.ofEpochDay(day)
        prefs.edit().putLong("sample_day", today.toEpochDay()).apply()
        return today
    }

    fun followed(): Set<String> = prefs.getStringSet("teams", emptySet()).orEmpty()

    fun toggleTeam(id: String): Boolean {
        val teams = followed().toMutableSet()
        val added = teams.add(id)
        if (!added) teams.remove(id)
        prefs.edit().putStringSet("teams", teams).apply()
        return added
    }

    private fun pinnedIds() = prefs.getString("pins", "").orEmpty().split(',').filter { it.isNotEmpty() }

    fun isPinned(fixture: SenseFixture) = fixture.id in pinnedIds()

    fun togglePin(fixture: SenseFixture, sampleDay: LocalDate): Boolean {
        val ids = pinnedIds()
        val pin = fixture.id !in ids
        val updated = if (pin) ids + fixture.id else ids - fixture.id
        prefs.edit().putString("pins", updated.joinToString(",")).apply()
        if (pin) publish(fixture, sampleDay) else LiveEventHub.remove(orbKey(fixture))
        return pin
    }

    fun restorePins() {
        val fixtures = pinnedIds().mapNotNull { id -> data.fixtures.firstOrNull { it.id == id } }
        if (fixtures.isEmpty()) return
        val day = anchor(LocalDate.now())
        fixtures.forEach { publish(it, day) }
    }

    private fun publish(fixture: SenseFixture, sampleDay: LocalDate) {
        LiveEventHub.post(
            LiveEvent(
                key = orbKey(fixture),
                kind = LiveKind.FOOTBALL,
                title = fixture.title,
                subtitle = "${fixture.date(sampleDay).format(liveSenseDateFormat)} · ${fixture.time} · ${fixture.competition}"
            )
        )
    }

    companion object {
        private fun orbKey(fixture: SenseFixture) = "live-sense:${fixture.id}"

        fun fixtureForKey(key: String?, data: LiveSenseData): SenseFixture? =
            data.fixtures.firstOrNull { orbKey(it) == key }
    }
}

internal val liveSenseDateFormat: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.forLanguageTag("vi"))
