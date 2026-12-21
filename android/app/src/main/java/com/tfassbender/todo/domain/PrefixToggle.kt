package com.tfassbender.todo.domain

/**
 * The prefix buttons of the editor, with the same behavior as toggleLinePrefix() of the web editor: if every line of
 * the selection already has the prefix (after its indentation), it is removed; otherwise it is added at the start of
 * each line.
 */
object PrefixToggle {

    data class Result(val text: String, val selectionStart: Int, val selectionEnd: Int)

    fun toggle(text: String, selectionStart: Int, selectionEnd: Int, prefix: String): Result {
        val from = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val to = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)

        val lines = text.split('\n')
        val lineStarts = IntArray(lines.size)
        for (i in 1 until lines.size) lineStarts[i] = lineStarts[i - 1] + lines[i - 1].length + 1
        val firstLine = lineIndexAt(lineStarts, from)
        val lastLine = lineIndexAt(lineStarts, to)

        val remove = (firstLine..lastLine).all { lines[it].trimStart().startsWith(prefix) }

        // (position in the old text, chars added (positive) or removed (negative)) per changed line, to move the selection
        val changes = mutableListOf<Pair<Int, Int>>()
        val result = lines.toMutableList()
        for (i in firstLine..lastLine) {
            val line = lines[i]
            if (remove) {
                val indent = line.length - line.trimStart().length
                result[i] = line.substring(0, indent) + line.substring(indent + prefix.length)
                changes += (lineStarts[i] + indent) to -prefix.length
            } else {
                result[i] = prefix + line
                changes += lineStarts[i] to prefix.length
            }
        }

        fun move(offset: Int): Int {
            var moved = offset
            for ((position, delta) in changes) {
                if (delta > 0 && offset >= position) moved += delta
                if (delta < 0 && offset > position) moved -= minOf(-delta, offset - position)
            }
            return moved
        }
        return Result(result.joinToString("\n"), move(selectionStart), move(selectionEnd))
    }

    private fun lineIndexAt(lineStarts: IntArray, offset: Int): Int {
        var index = 0
        while (index + 1 < lineStarts.size && lineStarts[index + 1] <= offset) index++
        return index
    }
}
