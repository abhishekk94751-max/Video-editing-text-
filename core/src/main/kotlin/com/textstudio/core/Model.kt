package com.textstudio.core

enum class AnimIn { NONE, FADE, SLIDE_UP, SLIDE_LEFT, ZOOM, ROTATE, TYPEWRITER, WORDS }
enum class AnimOut { NONE, FADE, SLIDE_DOWN, ZOOM, ROTATE }
enum class AnimLoop { NONE, PULSE, SHAKE, FLOAT, SPIN, FLICKER }
enum class Align { LEFT, CENTER, RIGHT }
enum class Aspect(val width: Int, val height: Int) {
    REEL(720, 1280), SQUARE(720, 720), WIDE(1280, 720)
}

/** One text box. x/y are the centre as a fraction of the canvas; sizes are fractions of canvas width. */
data class TextLayer(
    val id: Long,
    val text: String,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val size: Float = 0.09f,
    val color: Int = -1,
    /** Second gradient colour; 0 means solid colour. */
    val color2: Int = 0,
    val font: String = "sans-serif",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val align: Align = Align.CENTER,
    val letterSpacing: Float = 0f,
    val lineSpacing: Float = 1.1f,
    val outline: Float = 0f,
    val outlineColor: Int = 0xFF000000.toInt(),
    val shadow: Float = 0f,
    val glow: Float = 0f,
    val glowColor: Int = 0xFFB066FF.toInt(),
    /** Background box colour; 0 means none. */
    val boxColor: Int = 0,
    val opacity: Float = 1f,
    val rotation: Float = 0f,
    val startMs: Long = 0,
    val endMs: Long = 5000,
    val animIn: AnimIn = AnimIn.NONE,
    val animOut: AnimOut = AnimOut.NONE,
    val animLoop: AnimLoop = AnimLoop.NONE,
    val animMs: Long = 600,
)

data class Project(
    val id: String,
    val name: String,
    val aspect: Aspect = Aspect.REEL,
    val background: Int = 0xFF14101F.toInt(),
    val videoUri: String = "",
    val imageUri: String = "",
    val durationMs: Long = 5000,
    val layers: List<TextLayer> = emptyList(),
) {
    fun nextId(): Long = (layers.maxOfOrNull { it.id } ?: 0L) + 1
    fun replace(layer: TextLayer) = copy(layers = layers.map { if (it.id == layer.id) layer else it })
    fun remove(id: Long) = copy(layers = layers.filterNot { it.id == id })
    fun duplicate(id: Long): Project {
        val source = layers.firstOrNull { it.id == id } ?: return this
        return copy(layers = layers + source.copy(id = nextId(), y = (source.y + 0.08f).coerceAtMost(1f)))
    }
    /** Moves a layer one step towards the front (+1) or the back (-1). */
    fun move(id: Long, step: Int): Project {
        val from = layers.indexOfFirst { it.id == id }
        val to = from + step
        if (from < 0 || to !in layers.indices) return this
        return copy(layers = layers.toMutableList().apply { add(to, removeAt(from)) })
    }
}
