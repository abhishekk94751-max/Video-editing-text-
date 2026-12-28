package com.textstudio.core

/** Undo/redo. Edits that share a [tag] (e.g. one slider drag) collapse into one step. */
class History<T>(initial: T, private val limit: Int = 100) {
    private val past = ArrayDeque<T>()
    private val future = ArrayDeque<T>()
    private var lastTag: String? = null
    var present: T = initial
        private set
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun push(next: T, tag: String? = null) {
        if (next == present) return
        if (tag == null || tag != lastTag) {
            past.addLast(present)
            if (past.size > limit) past.removeFirst()
        }
        lastTag = tag
        future.clear()
        present = next
    }

    /** Ends the current group, so the next edit is its own undo step. */
    fun seal() { lastTag = null }

    fun undo(): T {
        if (canUndo) { future.addLast(present); present = past.removeLast(); lastTag = null }
        return present
    }

    fun redo(): T {
        if (canRedo) { past.addLast(present); present = future.removeLast(); lastTag = null }
        return present
    }
}
