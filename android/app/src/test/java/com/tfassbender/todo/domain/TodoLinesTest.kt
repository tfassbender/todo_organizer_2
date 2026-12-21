package com.tfassbender.todo.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class TodoLinesTest {
    private val lineTypes = LineTypesFixture.lineTypes
    private val lines = TodoLines(lineTypes)

    @Test
    fun `parses indentation, type and text`() {
        val line = lines.parseLine("  ! call the electrician")
        assertEquals("  ", line.indent)
        assertEquals(LineType.IMPORTANT, line.type)
        assertEquals("call the electrician", line.text)
    }

    @Test
    fun `a prefix without the space is understood but not rewritten`() {
        val content = "!important\n/ done\nopen"
        val parsed = lines.parse(content)
        assertEquals("important", parsed[0].text)
        // nothing was edited, so the file stays byte for byte the same
        assertEquals(content, lines.join(parsed))
    }

    @Test
    fun `changing the type keeps the text and indentation`() {
        val done = lines.withType(lines.parseLine("    open item"), LineType.DONE)
        assertEquals("    / open item", done.raw)
        val question = lines.withType(done, LineType.QUESTION)
        assertEquals("    ? open item", question.raw)
        assertEquals("    open item", lines.withType(question, LineType.TODO).raw)
    }

    @Test
    fun `headlines drop the indentation and can't be indented`() {
        val headline = lines.withType(lines.parseLine("  Shopping"), "headline-2")
        assertEquals("## Shopping", headline.raw)
        assertEquals(headline, lines.indented(headline))
    }

    @Test
    fun `indent and outdent by two spaces`() {
        val indented = lines.indented(lines.parseLine("/ x"))
        assertEquals("  / x", indented.raw)
        assertEquals("/ x", lines.outdented(indented).raw)
        assertEquals("x", lines.outdented(lines.parseLine("\tx")).raw)
    }

    @Test
    fun `toggling done switches between open and done only`() {
        assertEquals("/ milk", lines.toggledDone(lines.parseLine("milk")).raw)
        assertEquals("milk", lines.toggledDone(lines.parseLine("/ milk")).raw)
        assertEquals("! milk", lines.toggledDone(lines.parseLine("! milk")).raw)
    }

    @Test
    fun `empty lines stay empty`() {
        val empty = lines.parseLine("")
        assertEquals(LineType.EMPTY, empty.type)
        assertEquals("", lines.format(empty.indent, empty.type, ""))
        assertEquals("new", lines.format("", LineType.EMPTY, "new"))
    }
}
