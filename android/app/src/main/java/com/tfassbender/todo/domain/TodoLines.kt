package com.tfassbender.todo.domain

/**
 * A line of a todo file for the list view: indentation, type and text without the prefix.
 * [raw] is the line as it is in the file. Only lines that are edited are written again ([format]), so opening a file
 * in the list view never changes the others (e.g. "!important" without a space stays as it is).
 */
data class TodoLine(val raw: String, val indent: String, val type: String, val text: String)

class TodoLines(private val lineTypes: LineTypes) {

    fun parse(content: String): List<TodoLine> = content.split('\n').map(::parseLine)

    fun parseLine(raw: String): TodoLine {
        val type = lineTypes.classify(raw)
        val indent = raw.takeWhile { it == ' ' || it == '\t' }
        if (type == lineTypes.emptyType) return TodoLine(raw, indent, type, "")

        var rest = raw.substring(indent.length)
        val prefix = lineTypes.prefixOf(type)
        val marker = prefix.trimEnd()
        if (prefix.isNotEmpty()) {
            rest = when {
                rest.startsWith(prefix) -> rest.substring(prefix.length)
                rest.startsWith(marker) -> rest.substring(marker.length).removePrefix(" ")
                else -> rest
            }
        }
        return TodoLine(raw, indent, type, rest)
    }

    /** The line as it is written to the file. Headlines can't be indented. */
    fun format(indent: String, type: String, text: String): String {
        if (type == lineTypes.emptyType && text.isEmpty()) return ""
        val effectiveType = if (type == lineTypes.emptyType) lineTypes.defaultType else type
        val effectiveIndent = if (LineType.isHeadline(effectiveType)) "" else indent
        return effectiveIndent + lineTypes.prefixOf(effectiveType) + text
    }

    fun withType(line: TodoLine, type: String): TodoLine = parseLine(format(line.indent, type, line.text))

    fun withText(line: TodoLine, text: String): TodoLine = parseLine(format(line.indent, line.type, text))

    fun indented(line: TodoLine): TodoLine =
        if (LineType.isHeadline(line.type)) line else parseLine(format(line.indent + INDENT, line.type, line.text))

    fun outdented(line: TodoLine): TodoLine {
        val indent = when {
            line.indent.endsWith(INDENT) -> line.indent.dropLast(INDENT.length)
            line.indent.endsWith("\t") -> line.indent.dropLast(1)
            else -> line.indent.dropLast(1)
        }
        return parseLine(format(indent, line.type, line.text))
    }

    /** Ticks an open item, or opens a done one again; other types stay as they are. */
    fun toggledDone(line: TodoLine): TodoLine = when (line.type) {
        lineTypes.defaultType -> withType(line, LineType.DONE)
        LineType.DONE -> withType(line, lineTypes.defaultType)
        else -> line
    }

    fun join(lines: List<TodoLine>): String = lines.joinToString("\n") { it.raw }

    companion object {
        /** The indentation unit of the web editor. */
        const val INDENT = "  "
    }
}
