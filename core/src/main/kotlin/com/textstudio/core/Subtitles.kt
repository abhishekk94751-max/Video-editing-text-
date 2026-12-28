package com.textstudio.core

data class Cue(val startMs: Long, val endMs: Long, val text: String)

/** SRT and WebVTT reading and writing. */
object Subtitles {
    private val timing = Regex("""((?:\d+:)?\d{1,2}:\d{2}[,.]\d{1,3})\s*-->\s*((?:\d+:)?\d{1,2}:\d{2}[,.]\d{1,3})""")

    fun parse(content: String): List<Cue> {
        val lines = content.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val cues = mutableListOf<Cue>()
        var i = 0
        while (i < lines.size) {
            val match = timing.find(lines[i++]) ?: continue
            val body = mutableListOf<String>()
            while (i < lines.size && lines[i].isNotBlank()) body += lines[i++]
            val start = toMs(match.groupValues[1])
            val end = toMs(match.groupValues[2])
            val text = body.joinToString("\n").replace(Regex("<[^>]*>"), "").trim()
            if (text.isNotEmpty() && end > start) cues += Cue(start, end, text)
        }
        return cues
    }

    fun toSrt(cues: List<Cue>): String = cues.sortedBy { it.startMs }.mapIndexed { i, c ->
        "${i + 1}\n${stamp(c.startMs, ',')} --> ${stamp(c.endMs, ',')}\n${clean(c.text)}\n"
    }.joinToString("\n")

    fun toVtt(cues: List<Cue>): String = "WEBVTT\n\n" + cues.sortedBy { it.startMs }.joinToString("\n") { c ->
        "${stamp(c.startMs, '.')} --> ${stamp(c.endMs, '.')}\n${clean(c.text)}\n"
    }

    /** A blank line would end the cue early, so drop blank lines. */
    private fun clean(text: String) = text.lines().filter { it.isNotBlank() }.joinToString("\n")

    private fun toMs(value: String): Long {
        val (clock, fraction) = value.split(',', '.')
        val seconds = clock.split(':').fold(0L) { total, part -> total * 60 + part.toLong() }
        return seconds * 1000 + fraction.padEnd(3, '0').toLong()
    }

    private fun stamp(ms: Long, mark: Char): String {
        fun two(v: Long) = v.toString().padStart(2, '0')
        return "${two(ms / 3_600_000)}:${two(ms / 60_000 % 60)}:${two(ms / 1000 % 60)}$mark${(ms % 1000).toString().padStart(3, '0')}"
    }
}
