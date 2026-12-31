package com.textstudio.core

import java.net.URLDecoder
import java.net.URLEncoder

/** A decoded project. [repaired] is true if something in the file was invalid and had to be changed. */
data class Decoded(val project: Project, val repaired: Boolean)

/**
 * Versioned text format: one record per line, `key=value` pairs separated by tabs, values URL-encoded.
 * Unknown keys are ignored and missing keys take defaults, so old files keep opening.
 * Invalid values are replaced by defaults or limited to a safe range.
 */
object ProjectCodec {
    private const val VERSION = 1
    private const val MAX_MS = 3_600_000_000L
    private val safeId = Regex("[A-Za-z0-9_-]{1,64}")

    fun encode(p: Project): String = buildString { encodeLines(p).forEach { appendLine(it) } }

    /** The file one line at a time, so a large project is never held as a single string. Always ASCII. */
    fun encodeLines(p: Project): Sequence<String> = sequence {
        yield(record("v" to VERSION, "id" to p.id, "name" to p.name, "aspect" to p.aspect.name,
            "bg" to p.background, "video" to p.videoUri, "image" to p.imageUri, "duration" to p.durationMs))
        p.layers.forEach { l ->
            yield(record("id" to l.id, "text" to l.text, "x" to l.x, "y" to l.y, "size" to l.size,
                "color" to l.color, "color2" to l.color2, "font" to l.font, "bold" to l.bold,
                "italic" to l.italic, "underline" to l.underline, "align" to l.align.name,
                "letter" to l.letterSpacing, "line" to l.lineSpacing, "outline" to l.outline,
                "outlineColor" to l.outlineColor, "shadow" to l.shadow, "glow" to l.glow,
                "glowColor" to l.glowColor, "box" to l.boxColor, "opacity" to l.opacity,
                "rotation" to l.rotation, "start" to l.startMs, "end" to l.endMs,
                "in" to l.animIn.name, "out" to l.animOut.name, "loop" to l.animLoop.name, "anim" to l.animMs))
        }
    }

    fun decode(content: String): Project = read(content).project

    /** Throws [IllegalArgumentException] if this is not a project this version can open. */
    fun read(content: String): Decoded = read(content.lineSequence())

    /** As above, one line at a time. */
    fun read(content: Sequence<String>): Decoded {
        val lines = content.mapIndexed { i, line -> if (i == 0) line.removePrefix("\uFEFF") else line }
            .filter { it.isNotBlank() }.iterator()
        require(lines.hasNext()) { "Empty project file" }
        val head = Fields(lines.next())
        val version = requireNotNull(head["v"]?.toIntOrNull()?.takeIf { it >= 1 }) { "Not a project file" }
        require(version <= VERSION) { "Project was made by a newer app version" }
        // The id becomes the file name, so it must not be able to point anywhere else.
        val id = requireNotNull(head["id"]?.takeIf(safeId::matches)) { "Project has no valid id" }
        val base = Project(id, head["name"].orEmpty())
        var repaired = head.broken

        // Each line is turned into its layer at once; keeping every line's fields would cost far more memory.
        // Ids are settled afterwards, because a replacement id must be above every id in the file.
        var highest = 0L
        val records = ArrayList<Pair<Long?, TextLayer>>()
        lines.forEach { line ->
            val f = Fields(line)
            f["id"]?.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE }?.let { highest = maxOf(highest, it) }
            val layerId = f["id"]?.toLongOrNull()?.takeIf { it in 0..Int.MAX_VALUE }
            if (layerId == null && f["text"] == null) repaired = true else records.add(layerId to layer(layerId ?: 0, f))
            repaired = repaired || f.broken
        }
        var free = highest
        val used = HashSet<Long>()
        val layers = records.map { (wanted, layer) ->
            if (wanted != null && used.add(wanted)) layer else {
                repaired = true
                layer.copy(id = ++free).also { used.add(free) }
            }
        }
        val project = base.copy(
            aspect = head.enum("aspect", base.aspect),
            background = head.int("bg", base.background),
            videoUri = head["video"].orEmpty(),
            imageUri = head["image"].orEmpty(),
            durationMs = head.long("duration", base.durationMs, 100, MAX_MS),
            layers = layers,
        )
        return Decoded(project, repaired || head.broken)
    }

    private fun layer(id: Long, f: Fields): TextLayer {
        val d = TextLayer(id, f["text"].orEmpty())
        return d.copy(
            x = f.float("x", d.x, -1f, 2f), y = f.float("y", d.y, -1f, 2f),
            size = f.float("size", d.size, 0.001f, 2f),
            color = f.int("color", d.color), color2 = f.int("color2", d.color2), font = f["font"] ?: d.font,
            bold = f.bool("bold", d.bold), italic = f.bool("italic", d.italic),
            underline = f.bool("underline", d.underline),
            align = f.enum("align", d.align), letterSpacing = f.float("letter", d.letterSpacing, -1f, 5f),
            lineSpacing = f.float("line", d.lineSpacing, 0.1f, 10f), outline = f.float("outline", d.outline, 0f, 2f),
            outlineColor = f.int("outlineColor", d.outlineColor), shadow = f.float("shadow", d.shadow, 0f, 2f),
            glow = f.float("glow", d.glow, 0f, 2f), glowColor = f.int("glowColor", d.glowColor),
            boxColor = f.int("box", d.boxColor),
            opacity = f.float("opacity", d.opacity, 0f, 1f),
            rotation = f.float("rotation", d.rotation, -36_000f, 36_000f),
            startMs = f.long("start", d.startMs, 0, MAX_MS), endMs = f.long("end", d.endMs, 0, MAX_MS),
            animIn = f.enum("in", d.animIn), animOut = f.enum("out", d.animOut),
            animLoop = f.enum("loop", d.animLoop), animMs = f.long("anim", d.animMs, 1, 600_000),
        )
    }

    /** One line. [broken] is set as soon as anything on it cannot be used as written. */
    private class Fields(line: String) {
        var broken = false
        private val values: Map<String, String> = line.split('\t').associate { pair ->
            if ('=' !in pair) broken = true
            val raw = pair.substringAfter('=', "")
            pair.substringBefore('=') to try {
                URLDecoder.decode(raw, "UTF-8")
            } catch (e: IllegalArgumentException) {
                broken = true
                raw
            }
        }

        operator fun get(key: String): String? = values[key]

        private inline fun <T> value(key: String, fallback: T, parse: (String) -> T?): T {
            val text = values[key] ?: return fallback
            return parse(text) ?: fallback.also { broken = true }
        }

        private fun <T : Comparable<T>> limit(v: T, min: T, max: T): T =
            v.coerceIn(min, max).also { if (it != v) broken = true }

        fun float(key: String, fallback: Float, min: Float, max: Float) =
            limit(value(key, fallback) { s -> s.toFloatOrNull()?.takeIf { it.isFinite() } }, min, max)

        fun long(key: String, fallback: Long, min: Long, max: Long) =
            limit(value(key, fallback) { it.toLongOrNull() }, min, max)

        fun int(key: String, fallback: Int) = value(key, fallback) { it.toIntOrNull() }

        fun bool(key: String, fallback: Boolean) = value(key, fallback) { it.toBooleanStrictOrNull() }

        inline fun <reified E : Enum<E>> enum(key: String, fallback: E): E {
            val text = this[key] ?: return fallback
            return enumValues<E>().firstOrNull { it.name == text } ?: fallback.also { broken = true }
        }
    }

    private fun record(vararg pairs: Pair<String, Any>) =
        pairs.joinToString("\t") { (k, v) -> "$k=" + URLEncoder.encode(v.toString(), "UTF-8") }
}
