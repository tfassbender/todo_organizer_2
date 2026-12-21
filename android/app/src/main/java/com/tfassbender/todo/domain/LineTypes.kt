package com.tfassbender.todo.domain

import kotlinx.serialization.Serializable

/**
 * The rules that classify the lines of a todo file, loaded from the server (GET /api/v1/line-types, defined in the
 * server's line-types.json). The app has no own copy of the prefixes: the unit tests check it against the examples.
 */
@Serializable
data class LineTypes(
    val rules: List<LineRule>,
    val defaultType: String,
    val emptyType: String,
    val examples: List<LineTypeExample> = emptyList(),
) {
    private val compiled by lazy { rules.map { it to Regex(it.pattern) } }

    /** The first matching rule wins; blank lines are [emptyType], everything else [defaultType]. */
    fun classify(line: String): String {
        if (line.isBlank()) return emptyType
        return compiled.firstOrNull { (_, regex) -> regex.containsMatchIn(line) }?.first?.type ?: defaultType
    }

    fun rule(type: String): LineRule? = rules.firstOrNull { it.type == type }

    /** What to write after the indentation to give a line [type]; "" for the default type. */
    fun prefixOf(type: String): String = rule(type)?.prefix ?: ""
}

@Serializable
data class LineRule(val type: String, val pattern: String, val prefix: String, val cssClass: String? = null)

@Serializable
data class LineTypeExample(val line: String, val type: String)

/** The type names of line-types.json that the app treats specially. */
object LineType {
    const val TODO = "todo"
    const val DONE = "done"
    const val IMPORTANT = "important"
    const val QUESTION = "question"
    const val COMMENT = "comment"
    const val STRUCK_COMMENT = "struck-comment"
    const val RESULT = "result"
    const val STRUCK = "struck"
    const val EMPTY = "empty"

    fun isHeadline(type: String) = type.startsWith("headline-")

    /** 1 to 4, or 0 for other types. */
    fun headlineLevel(type: String) = if (isHeadline(type)) type.removePrefix("headline-").toIntOrNull() ?: 0 else 0
}
