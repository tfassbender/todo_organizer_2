package com.tfassbender.todo.domain

/** A line that contains the query. [matches] are positions in [text], which is cropped around the first match. */
data class SearchHit(val lineIndex: Int, val text: String, val matches: List<IntRange>)

/** Case-insensitive text search, line by line, like the search of the web app. */
object TodoSearch {
    private const val BEFORE = 40
    private const val AFTER = 100

    fun find(content: String, query: String): List<SearchHit> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        return content.split('\n').mapIndexedNotNull { index, line ->
            val first = line.indexOf(needle, ignoreCase = true)
            if (first < 0) null else hit(index, line, first, needle)
        }
    }

    private fun hit(index: Int, line: String, first: Int, needle: String): SearchHit {
        val start = (first - BEFORE).coerceAtLeast(0)
        val end = (first + needle.length + AFTER).coerceAtMost(line.length)
        val text = (if (start > 0) "…" else "") + line.substring(start, end).trimEnd('\r') + (if (end < line.length) "…" else "")
        val matches = generateSequence(text.indexOf(needle, ignoreCase = true)) { text.indexOf(needle, it + needle.length, ignoreCase = true) }
            .takeWhile { it >= 0 }
            .map { it until it + needle.length }
            .toList()
        return SearchHit(index, text, matches)
    }
}
