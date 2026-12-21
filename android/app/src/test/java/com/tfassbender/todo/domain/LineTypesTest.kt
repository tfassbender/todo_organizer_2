package com.tfassbender.todo.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineTypesTest {
    private val lineTypes = LineTypesFixture.lineTypes

    @Test
    fun `every example of the server is classified as listed`() {
        assertTrue(lineTypes.examples.isNotEmpty())
        for (example in lineTypes.examples) {
            assertEquals("line '${example.line}'", example.type, lineTypes.classify(example.line))
        }
    }

    @Test
    fun `the prefix of every rule produces its type`() {
        for (rule in lineTypes.rules) {
            assertEquals(rule.type, lineTypes.classify(rule.prefix + "text"))
        }
    }

    @Test
    fun `the default type has no prefix`() {
        assertEquals("", lineTypes.prefixOf(lineTypes.defaultType))
        assertEquals("! ", lineTypes.prefixOf(LineType.IMPORTANT))
    }
}
