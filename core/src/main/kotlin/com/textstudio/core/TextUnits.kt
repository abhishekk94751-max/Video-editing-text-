package com.textstudio.core

import java.text.BreakIterator
import java.util.concurrent.ConcurrentHashMap

/** Where a text may be cut while it is being revealed. Worked out once per text, not once per frame. */
object TextUnits {
    private const val LIMIT = 256
    private const val VIRAMA = '\u094D'
    private const val ZWJ = '\u200D'
    private val word = Regex("\\S+")
    private val graphemes = ConcurrentHashMap<String, IntArray>()
    private val words = ConcurrentHashMap<String, IntArray>()

    /** End index of every letter as a reader sees it, including Hindi conjuncts such as क्ष. */
    fun graphemeEnds(text: String): IntArray = cached(graphemes, text) {
        val breaks = BreakIterator.getCharacterInstance()
        breaks.setText(text)
        val ends = IntArray(text.length)
        var count = 0
        var end = breaks.next()
        while (end != BreakIterator.DONE) {
            if (end == text.length || !joined(text, end)) ends[count++] = end
            end = breaks.next()
        }
        ends.copyOf(count)
    }

    /** End index of every word. */
    fun wordEnds(text: String): IntArray = cached(words, text) {
        word.findAll(text).map { it.range.last + 1 }.toList().toIntArray()
    }

    /**
     * True if a cut at [at] would break a letter apart. The platform's rules differ between Android
     * versions (older ones split Hindi conjuncts), so these cases are checked here as well.
     */
    private fun joined(text: String, at: Int): Boolean {
        val next = text[at]
        val previous = text[at - 1]
        val type = Character.getType(next).toByte()
        if (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK ||
            type == Character.ENCLOSING_MARK || next == ZWJ || next == '\u200C'
        ) return true
        // Emoji sequences.
        if (previous == ZWJ && Character.isSurrogate(next)) return true
        // Virama (optionally followed by ZWJ) glues the next consonant on. ZWNJ deliberately does not.
        val virama = previous == VIRAMA || (previous == ZWJ && at >= 2 && text[at - 2] == VIRAMA)
        return virama && (next in '\u0915'..'\u0939' || next in '\u0958'..'\u095F' || next in '\u0978'..'\u097F')
    }

    private inline fun cached(map: ConcurrentHashMap<String, IntArray>, text: String, compute: () -> IntArray): IntArray {
        map[text]?.let { return it }
        // Typing creates a new text per keystroke, so the cache is emptied rather than left to grow.
        if (map.size >= LIMIT) map.clear()
        return compute().also { map[text] = it }
    }
}
