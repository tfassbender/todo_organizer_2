package com.tfassbender.todo.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class OpenModeTest {
    @Test
    fun `the view of the previous file only counts for Previous`() {
        assertEquals(listOf(true, false, true), OpenMode.entries.map { it.opensInList(listView = true) })
        assertEquals(listOf(false, false, true), OpenMode.entries.map { it.opensInList(listView = false) })
    }

    @Test
    fun `without a stored setting the view stays`() {
        assertEquals(OpenMode.Previous, OpenMode.of(null))
        assertEquals(OpenMode.Previous, OpenMode.of("from another version"))
        assertEquals(OpenMode.List, OpenMode.of("List"))
    }
}
