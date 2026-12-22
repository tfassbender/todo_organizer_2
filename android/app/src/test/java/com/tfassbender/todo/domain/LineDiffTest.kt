package com.tfassbender.todo.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class LineDiffTest {
    private fun show(old: String, new: String) = LineDiff.compare(old, new).joinToString("|") {
        when (it.type) {
            DiffLine.Type.Same -> " "
            DiffLine.Type.Added -> "+"
            DiffLine.Type.Removed -> "-"
        } + it.text
    }

    @Test
    fun `a changed line is removed and added, a new one added`() {
        assertEquals(" a|-b|+x| c|+d", show("a\nb\nc", "a\nx\nc\nd"))
        assertEquals(" a|-b| c", show("a\nb\nc", "a\nc"))
        assertEquals(" a", show("a", "a"))
    }

    @Test
    fun `both texts can be read from the result`() {
        val random = Random(1)
        fun text() = List(random.nextInt(9)) { "abc"[random.nextInt(3)].toString() }.joinToString("\n")
        repeat(2000) {
            val old = text()
            val new = text()
            val diff = LineDiff.compare(old, new)
            assertEquals(old, diff.filter { it.type != DiffLine.Type.Added }.joinToString("\n") { it.text })
            assertEquals(new, diff.filter { it.type != DiffLine.Type.Removed }.joinToString("\n") { it.text })
        }
    }
}
