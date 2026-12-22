package com.tfassbender.todo.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoSearchTest {
    @Test
    fun `finds lines ignoring case, with all matches of a line`() {
        val hits = TodoSearch.find("# Shop\nMilk and milk\n/ bread", " MILK ")

        assertEquals(listOf(SearchHit(1, "Milk and milk", listOf(0..3, 9..12))), hits)
    }

    @Test
    fun `a blank query finds nothing`() = assertTrue(TodoSearch.find("a b", "  ").isEmpty())

    @Test
    fun `long lines are cropped around the first match`() {
        val hit = TodoSearch.find("x".repeat(200) + "needle" + "y".repeat(200), "needle").single()

        assertEquals("…" + "x".repeat(40) + "needle" + "y".repeat(100) + "…", hit.text)
        assertEquals("needle", hit.text.substring(hit.matches.single()))
    }

    @Test
    fun `the query is plain text, not a pattern`() {
        assertEquals(listOf(0), TodoSearch.find("a.c\nabc", "a.c").map { it.lineIndex })
    }
}
