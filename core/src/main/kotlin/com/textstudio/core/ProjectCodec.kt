package com.textstudio.core

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Versioned text format: one record per line, `key=value` pairs separated by tabs, values URL-encoded.
 * Unknown keys are ignored and missing keys take defaults, so old files keep opening.
 */
object ProjectCodec {
    private const val VERSION = 1

    fun encode(p: Project): String = buildString {
        appendLine(record("v" to VERSION, "id" to p.id, "name" to p.name, "aspect" to p.aspect.name,
            "bg" to p.background, "video" to p.videoUri, "image" to p.imageUri, "duration" to p.durationMs))
        p.layers.forEach { l ->
            appendLine(record("id" to l.id, "text" to l.text, "x" to l.x, "y" to l.y, "size" to l.size,
                "color" to l.color, "color2" to l.color2, "font" to l.font, "bold" to l.bold,
                "italic" to l.italic, "underline" to l.underline, "align" to l.align.name,
                "letter" to l.letterSpacing, "line" to l.lineSpacing, "outline" to l.outline,
                "outlineColor" to l.outlineColor, "shadow" to l.shadow, "glow" to l.glow,
                "glowColor" to l.glowColor, "box" to l.boxColor, "opacity" to l.opacity,
                "rotation" to l.rotation, "start" to l.startMs, "end" to l.endMs,
                "in" to l.animIn.name, "out" to l.animOut.name, "loop" to l.animLoop.name, "anim" to l.animMs))
        }
    }

    fun decode(content: String): Project {
        val lines = content.lines().filter { it.isNotBlank() }
        require(lines.isNotEmpty()) { "Empty project file" }
        val head = fields(lines.first())
        val version = head["v"]?.toIntOrNull() ?: error("Not a project file")
        require(version <= VERSION) { "Project was made by a newer app version" }
        val base = Project(head.getValue("id"), head["name"].orEmpty())
        return base.copy(
            aspect = enumOr(head["aspect"], base.aspect),
            background = head["bg"]?.toInt() ?: base.background,
            videoUri = head["video"].orEmpty(),
            imageUri = head["image"].orEmpty(),
            durationMs = head["duration"]?.toLong() ?: base.durationMs,
            layers = lines.drop(1).map { layer(fields(it)) },
        )
    }

    private fun layer(f: Map<String, String>): TextLayer {
        val d = TextLayer(f.getValue("id").toLong(), f["text"].orEmpty())
        fun float(k: String, v: Float) = f[k]?.toFloat() ?: v
        fun int(k: String, v: Int) = f[k]?.toInt() ?: v
        fun long(k: String, v: Long) = f[k]?.toLong() ?: v
        fun bool(k: String, v: Boolean) = f[k]?.toBoolean() ?: v
        return d.copy(
            x = float("x", d.x), y = float("y", d.y), size = float("size", d.size),
            color = int("color", d.color), color2 = int("color2", d.color2), font = f["font"] ?: d.font,
            bold = bool("bold", d.bold), italic = bool("italic", d.italic), underline = bool("underline", d.underline),
            align = enumOr(f["align"], d.align), letterSpacing = float("letter", d.letterSpacing),
            lineSpacing = float("line", d.lineSpacing), outline = float("outline", d.outline),
            outlineColor = int("outlineColor", d.outlineColor), shadow = float("shadow", d.shadow),
            glow = float("glow", d.glow), glowColor = int("glowColor", d.glowColor), boxColor = int("box", d.boxColor),
            opacity = float("opacity", d.opacity), rotation = float("rotation", d.rotation),
            startMs = long("start", d.startMs), endMs = long("end", d.endMs),
            animIn = enumOr(f["in"], d.animIn), animOut = enumOr(f["out"], d.animOut),
            animLoop = enumOr(f["loop"], d.animLoop), animMs = long("anim", d.animMs),
        )
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback

    private fun record(vararg pairs: Pair<String, Any>) =
        pairs.joinToString("\t") { (k, v) -> "$k=" + URLEncoder.encode(v.toString(), "UTF-8") }

    private fun fields(line: String) = line.split('\t').associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }
}
