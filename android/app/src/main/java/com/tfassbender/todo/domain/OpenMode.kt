package com.tfassbender.todo.domain

/** In which view a file opens (a setting of this device). */
enum class OpenMode(val label: String) {
    Previous("Same view as the previous file"),
    Text("Text view"),
    List("List view");

    /** Whether the next file opens in the list view. [listView]: whether the previous one was shown in it. */
    fun opensInList(listView: Boolean): Boolean = when (this) {
        Previous -> listView
        Text -> false
        List -> true
    }

    companion object {
        val DEFAULT = Previous

        fun of(name: String?): OpenMode = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}
