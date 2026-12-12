package com.example.webedge

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Strict, single absolute date/time. No guesses about relative dates or mixed selections. */
internal object SmartCalendar {
    data class Timing(val beginMillis: Long, val endMillis: Long, val allDay: Boolean)
    data class Event(val date: LocalDate, val time: LocalTime?) {
        fun timing(zone: ZoneId): Timing? {
            if (time == null) {
                val begin = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                val end = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                return Timing(begin, end, true)
            }
            val local = date.atTime(time)
            val offsets = zone.rules.getValidOffsets(local)
            if (offsets.size != 1) return null // DST gap or overlap: do not guess.
            val begin = local.toInstant(offsets.single()).toEpochMilli()
            return Timing(begin, begin + 3_600_000L, false)
        }
    }
    private const val DATE = "(?:[0-9]{4}-[0-9]{2}-[0-9]{2}|[0-9]{1,2}/[0-9]{1,2}/[0-9]{4})"
    private const val TIME = "[0-9]{1,2}:[0-9]{2}"
    private val dateFirst = Regex("(?i)^(ngày +)?($DATE)(?:(?: +(?:lúc +)?|T)($TIME))?$")
    private val timeFirst = Regex("(?i)^($TIME) +(ngày +)?($DATE)$")
    // Google Vietnamese snippets and written Vietnamese dates have an explicit day/month order.
    private const val VI_DATE = "(?:ngày +)?([0-9]{1,2}) +(?:tháng|thg\\.?) +([0-9]{1,2})(?: *, *| +(?:năm +)?)([0-9]{4})"
    private val viDateFirst = Regex("(?i)^$VI_DATE(?: +(?:lúc +)?($TIME))?$")
    private val viTimeFirst = Regex("(?i)^($TIME) +$VI_DATE$")

    private fun normalizeVietnameseDate(text: String): String {
        viDateFirst.matchEntire(text)?.let { match ->
            val (day, month, year, time) = match.destructured
            return "ngày $day/$month/$year" + if (time.isEmpty()) "" else " lúc $time"
        }
        viTimeFirst.matchEntire(text)?.let { match ->
            val (time, day, month, year) = match.destructured
            return "$time ngày $day/$month/$year"
        }
        return text
    }

    fun parse(raw: String): Event? {
        if (raw.length > 80) return null
        val text = normalizeVietnameseDate(raw.trim().replace('\u00a0', ' ').replace('\u202f', ' '))
        val first = dateFirst.matchEntire(text)
        val second = if (first == null) timeFirst.matchEntire(text) else null
        if (first == null && second == null) return null
        val dateText = first?.groupValues?.get(2) ?: second!!.groupValues[3]
        val timeText = first?.groupValues?.get(3) ?: second!!.groupValues[1]
        val explicitVietnamese = (first?.groupValues?.get(1) ?: second!!.groupValues[2]).isNotEmpty()
        return try {
            val date = if ('-' in dateText) {
                val parts = dateText.split('-').map { it.toInt() }
                LocalDate.of(parts[0], parts[1], parts[2])
            } else {
                val parts = dateText.split('/').map { it.toInt() }
                // Without an explicit Vietnamese date marker, 04/05 could mean May 4 or April 5.
                if (!explicitVietnamese && parts[0] in 1..12 && parts[1] in 1..12 && parts[0] != parts[1]) return null
                LocalDate.of(parts[2], parts[1], parts[0])
            }
            if (date.year !in 1900..2100) return null
            val time = if (timeText.isEmpty()) null else {
                val parts = timeText.split(':').map { it.toInt() }
                LocalTime.of(parts[0], parts[1])
            }
            Event(date, time)
        } catch (_: DateTimeException) { null }
        catch (_: IllegalArgumentException) { null }
    }
}
