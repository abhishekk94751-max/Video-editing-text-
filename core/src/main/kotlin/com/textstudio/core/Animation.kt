package com.textstudio.core

import kotlin.math.PI
import kotlin.math.sin

/** How a layer looks at one instant. dx/dy are fractions of canvas width. */
data class Frame(
    val alpha: Float,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val text: String,
)

object Animator {
    /** Returns null when the layer is not on screen at [timeMs]. */
    fun frame(layer: TextLayer, timeMs: Long): Frame? {
        if (timeMs < layer.startMs || timeMs > layer.endMs) return null
        val length = (layer.endMs - layer.startMs).coerceAtLeast(1)
        val span = layer.animMs.coerceIn(1, (length / 2).coerceAtLeast(1))
        val since = timeMs - layer.startMs
        val inP = ease((since.toFloat() / span).coerceIn(0f, 1f))
        val outP = ease(((layer.endMs - timeMs).toFloat() / span).coerceIn(0f, 1f))

        var alpha = layer.opacity
        var dx = 0f
        var dy = 0f
        var scale = 1f
        var rotation = layer.rotation
        var text = layer.text
        val rawIn = (since.toFloat() / span).coerceIn(0f, 1f)

        when (layer.animIn) {
            AnimIn.NONE -> {}
            AnimIn.FADE -> alpha *= inP
            AnimIn.SLIDE_UP -> { dy += (1 - inP) * 0.3f; alpha *= inP }
            AnimIn.SLIDE_LEFT -> { dx += (1 - inP) * 0.6f; alpha *= inP }
            AnimIn.ZOOM -> { scale *= 0.2f + 0.8f * inP; alpha *= inP }
            AnimIn.ROTATE -> { rotation += (1 - inP) * -180f; alpha *= inP }
            AnimIn.TYPEWRITER -> text = typed(layer.text, rawIn)
            AnimIn.WORDS -> text = words(layer.text, rawIn)
        }
        when (layer.animOut) {
            AnimOut.NONE -> {}
            AnimOut.FADE -> alpha *= outP
            AnimOut.SLIDE_DOWN -> { dy += (1 - outP) * 0.3f; alpha *= outP }
            AnimOut.ZOOM -> { scale *= 0.2f + 0.8f * outP; alpha *= outP }
            AnimOut.ROTATE -> { rotation += (1 - outP) * 180f; alpha *= outP }
        }
        val seconds = since / 1000.0
        when (layer.animLoop) {
            AnimLoop.NONE -> {}
            AnimLoop.PULSE -> scale *= 1f + 0.08f * sin(seconds * 2 * PI).toFloat()
            AnimLoop.SHAKE -> dx += 0.012f * sin(seconds * 16 * PI).toFloat()
            AnimLoop.FLOAT -> dy += 0.02f * sin(seconds * PI).toFloat()
            AnimLoop.SPIN -> rotation += ((seconds * 120) % 360).toFloat()
            AnimLoop.FLICKER -> if ((since / 90) % 7 == 3L) alpha *= 0.25f
        }
        return Frame(alpha.coerceIn(0f, 1f), dx, dy, scale, rotation, text)
    }

    private fun ease(t: Float): Float = 1 - (1 - t) * (1 - t) * (1 - t)

    /** Reveals by grapheme cluster so Hindi matras are never split from their letter. */
    private fun typed(text: String, p: Float): String {
        val breaks = java.text.BreakIterator.getCharacterInstance()
        breaks.setText(text)
        val ends = mutableListOf<Int>()
        var end = breaks.next()
        while (end != java.text.BreakIterator.DONE) { ends += end; end = breaks.next() }
        val shown = (ends.size * p).toInt()
        return if (shown == 0) "" else text.substring(0, ends[shown - 1])
    }

    private fun words(text: String, p: Float): String {
        val ends = Regex("\\S+").findAll(text).map { it.range.last + 1 }.toList()
        val shown = kotlin.math.ceil(ends.size * p).toInt()
        return if (shown == 0) "" else text.substring(0, ends[shown - 1])
    }
}
