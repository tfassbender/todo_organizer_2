package com.tfassbender.todo.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class FileOrderTest {
    private val files = listOf("a", "b", "c")

    @Test
    fun `a file changes places once it covers half of its neighbor`() {
        assertEquals(files to 49f, FileOrder.drag(files, 0, 49f, 100))
        assertEquals(listOf("b", "a", "c") to -40f, FileOrder.drag(files, 0, 60f, 100))
        assertEquals(listOf("c", "a", "b") to 0f, FileOrder.drag(files, 2, -200f, 100))
    }

    @Test
    fun `it stops at the ends`() {
        assertEquals(listOf("b", "c", "a") to 800f, FileOrder.drag(files, 0, 1000f, 100))
        assertEquals(files to -500f, FileOrder.drag(files, 0, -500f, 100))
    }

    @Test
    fun `hidden files are stored after the shown ones`() {
        assertEquals(listOf("c", "a", "b"), FileOrder.complete(listOf("c", "a"), files))
    }
}
