package com.tfassbender.todo.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** "Today, 09:12", "Yesterday, 18:40", "3 Dec, 14:02" or "3 Dec 2025, 14:02", like in the web app. */
object DateLabel {
    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val day = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val dayAndYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun of(iso: String, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): String {
        val moment = try {
            Instant.parse(iso).atZone(zone)
        } catch (_: DateTimeParseException) {
            return iso
        }
        val date = moment.toLocalDate()
        val label = when {
            date == today -> "Today"
            date == today.minusDays(1) -> "Yesterday"
            date.year == today.year -> day.format(date)
            else -> dayAndYear.format(date)
        }
        return "$label, ${time.format(moment)}"
    }
}
