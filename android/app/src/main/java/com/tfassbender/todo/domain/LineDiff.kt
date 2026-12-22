package com.tfassbender.todo.domain

data class DiffLine(val type: Type, val text: String) {
    enum class Type { Same, Added, Removed }
}

/** Compares two texts line by line, for the history. The same as diffLines() in the web app's history.js. */
object LineDiff {
    /** In reading order; removed lines come before the added ones that replace them. */
    fun compare(old: String, new: String): List<DiffLine> {
        val a = old.split('\n')
        val b = new.split('\n')
        var start = 0
        while (start < a.size && start < b.size && a[start] == b[start]) start++
        var endA = a.size
        var endB = b.size
        while (endA > start && endB > start && a[endA - 1] == b[endB - 1]) {
            endA--
            endB--
        }

        // longest common subsequence, only for the part in the middle
        val rows = endA - start
        val cols = endB - start
        val common = Array(rows + 1) { IntArray(cols + 1) }
        for (i in rows - 1 downTo 0) {
            for (j in cols - 1 downTo 0) {
                common[i][j] = if (a[start + i] == b[start + j]) common[i + 1][j + 1] + 1 else maxOf(common[i + 1][j], common[i][j + 1])
            }
        }

        val result = a.subList(0, start).mapTo(mutableListOf()) { DiffLine(DiffLine.Type.Same, it) }
        var i = 0
        var j = 0
        while (i < rows || j < cols) {
            when {
                i < rows && j < cols && a[start + i] == b[start + j] -> {
                    result += DiffLine(DiffLine.Type.Same, a[start + i])
                    i++
                    j++
                }
                i < rows && (j == cols || common[i + 1][j] >= common[i][j + 1]) -> result += DiffLine(DiffLine.Type.Removed, a[start + i++])
                else -> result += DiffLine(DiffLine.Type.Added, b[start + j++])
            }
        }
        a.subList(endA, a.size).mapTo(result) { DiffLine(DiffLine.Type.Same, it) }
        return result
    }
}
