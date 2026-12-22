package com.tfassbender.todo.domain

/** The order of the files in the drawer while one of them is dragged. */
object FileOrder {
    /**
     * Moves the item at [index] while it is dragged by [offset] pixels: it changes places with a neighbor once it
     * covers half of it. Returns the new order and the offset that is left relative to the item's new place.
     */
    fun <T> drag(items: List<T>, index: Int, offset: Float, rowHeight: Int): Pair<List<T>, Float> {
        if (rowHeight <= 0 || index !in items.indices) return items to offset
        val order = items.toMutableList()
        var position = index
        var rest = offset
        while (rest > rowHeight / 2f && position < order.lastIndex) {
            order.add(position + 1, order.removeAt(position))
            position++
            rest -= rowHeight
        }
        while (rest < -rowHeight / 2f && position > 0) {
            order.add(position - 1, order.removeAt(position))
            position--
            rest += rowHeight
        }
        return order to rest
    }

    /** The order to store: the files as shown, then the ones that aren't shown (hidden files), like the web app. */
    fun complete(shown: List<String>, all: List<String>): List<String> = shown + (all - shown.toSet())
}
