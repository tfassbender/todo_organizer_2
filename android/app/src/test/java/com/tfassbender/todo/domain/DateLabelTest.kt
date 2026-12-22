package com.tfassbender.todo.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DateLabelTest {
    private fun label(iso: String) = DateLabel.of(iso, ZoneId.of("Europe/Berlin"), LocalDate.of(2026, 12, 22))

    @Test
    fun `dates are relative to today in the zone of the device`() {
        assertEquals("Today, 09:12", label("2026-12-22T08:12:30.123456Z"))
        assertEquals("Today, 00:30", label("2026-12-21T23:30:00Z"))
        assertEquals("Yesterday, 18:40", label("2026-12-21T17:40:00Z"))
        assertEquals("3 Dec, 14:02", label("2026-12-03T13:02:00Z"))
        assertEquals("3 Dec 2025, 14:02", label("2025-12-03T13:02:00Z"))
    }
}
