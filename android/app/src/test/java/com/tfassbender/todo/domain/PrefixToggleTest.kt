package com.tfassbender.todo.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PrefixToggleTest {

    @Test
    fun `adds the prefix at the start of the cursor's line and moves the cursor along`() {
        val result = PrefixToggle.toggle("first\nsecond", 9, 9, "/ ")
        assertEquals("first\n/ second", result.text)
        assertEquals(11, result.selectionStart)
    }

    @Test
    fun `removes the prefix after the indentation`() {
        val result = PrefixToggle.toggle("  / done", 6, 6, "/ ")
        assertEquals("  done", result.text)
        assertEquals(4, result.selectionStart)
    }

    @Test
    fun `adds to all selected lines unless all have it`() {
        val text = "! a\nb\n! c"
        val added = PrefixToggle.toggle(text, 0, text.length, "! ")
        assertEquals("! ! a\n! b\n! ! c", added.text)

        val all = "! a\n! b"
        assertEquals("a\nb", PrefixToggle.toggle(all, 0, all.length, "! ").text)
    }

    @Test
    fun `a cursor inside the removed prefix ends at its start`() {
        val result = PrefixToggle.toggle("x\n// comment", 3, 3, "// ")
        assertEquals("x\ncomment", result.text)
        assertEquals(2, result.selectionStart)
    }

    @Test
    fun `works on an empty text`() {
        val result = PrefixToggle.toggle("", 0, 0, "# ")
        assertEquals("# ", result.text)
        assertEquals(2, result.selectionStart)
    }
}
