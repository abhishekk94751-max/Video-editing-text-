package com.textstudio.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.textstudio.core.Align
import com.textstudio.core.AnimIn
import com.textstudio.core.AnimLoop
import com.textstudio.core.AnimOut
import com.textstudio.core.Project
import com.textstudio.core.TextLayer

private val swatches = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFFFF3B30, 0xFFFF9500, 0xFFFFD60A, 0xFF34C759,
    0xFF00E5FF, 0xFF0A84FF, 0xFFB066FF, 0xFFFF2D92,
).map { it.toInt() }

private val fonts = listOf("sans-serif", "serif", "monospace", "cursive", "casual", "sans-serif-condensed", "sans-serif-black")

/** Ready-made looks; each resets the style fields but keeps text, position and timing. */
private fun preset(layer: TextLayer, index: Int): TextLayer {
    val plain = layer.copy(color = -1, color2 = 0, outline = 0f, shadow = 0f, glow = 0f, boxColor = 0, bold = false)
    return when (index) {
        1 -> plain.copy(glow = 0.35f, glowColor = 0xFFB066FF.toInt(), bold = true)
        2 -> plain.copy(color = 0xFFFFF2A8.toInt(), color2 = 0xFFC8860A.toInt(), outline = 0.06f, outlineColor = 0xFF4A2E00.toInt(), shadow = 0.05f, bold = true)
        3 -> plain.copy(color = 0xFFFFE000.toInt(), color2 = 0xFFFF2A00.toInt(), glow = 0.25f, glowColor = 0xFFFF6A00.toInt(), bold = true)
        4 -> plain.copy(color = -1, color2 = 0xFF4FC3F7.toInt(), outline = 0.05f, outlineColor = 0xFF0D47A1.toInt(), glow = 0.2f, glowColor = 0xFF80DEEA.toInt(), bold = true)
        5 -> plain.copy(boxColor = 0x99000000.toInt(), bold = true)
        else -> plain
    }
}

@Composable
fun Panel(
    modifier: Modifier,
    s: Strings,
    project: Project,
    layer: TextLayer?,
    renderer: Renderer,
    onEdit: (Project, String?) -> Unit,
    onEditDone: () -> Unit,
    onSelect: (Long?) -> Unit,
    onPickVideo: () -> Unit,
    onPickImage: () -> Unit,
    onImportFont: () -> Unit,
    onImportSubtitles: () -> Unit,
    onPreview: (Long) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var more by rememberSaveable { mutableStateOf(false) }
    /** [tag] groups a slider drag or typing into one undo step. */
    fun change(next: TextLayer, tag: String? = null) = onEdit(project.replace(next), tag?.let { "$it${next.id}" })

    Column(modifier) {
        TabRow(tab) {
            listOf(s.tabText, s.tabStyle, s.tabMotion, s.tabTime, s.tabCanvas).forEachIndexed { i, title ->
                Tab(tab == i, { tab = i }, text = { Text(title, maxLines = 1) })
            }
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (tab == 4) {
                Text(s.background)
                Swatches(project.background, null) { onEdit(project.copy(background = it, imageUri = "", videoUri = ""), null) }
                OutlinedButton(onPickVideo, Modifier.fillMaxWidth()) { Text(s.pickVideo) }
                OutlinedButton(onPickImage, Modifier.fillMaxWidth()) { Text(s.pickImage) }
                if (project.videoUri.isNotEmpty() || project.imageUri.isNotEmpty()) {
                    OutlinedButton({ onEdit(project.copy(videoUri = "", imageUri = ""), null) }, Modifier.fillMaxWidth()) { Text(s.removeMedia) }
                }
                if (project.videoUri.isEmpty()) {
                    Labelled(onEditDone, "${s.videoLength}: ${clock(project.durationMs)}", project.durationMs / 1000f, 1f..maxOf(60f, project.durationMs / 1000f)) {
                        val duration = it.toInt() * 1000L
                        val layers = project.layers.map { l -> if (l.endMs == project.durationMs) l.copy(endMs = duration) else l }
                        onEdit(project.copy(durationMs = duration, layers = layers), "duration")
                    }
                }
                OutlinedButton(onImportSubtitles, Modifier.fillMaxWidth()) { Text(s.importSubs) }
                if (project.layers.isNotEmpty()) Text(s.layers)
                project.layers.asReversed().forEach { item ->
                    FilterChip(item.id == layer?.id, { onSelect(item.id) },
                        { Text(item.text.replace('\n', ' ').take(30), maxLines = 1) }, Modifier.fillMaxWidth())
                }
                if (layer != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ onEdit(project.move(layer.id, 1), null) }) { Text(s.forward) }
                        OutlinedButton({ onEdit(project.move(layer.id, -1), null) }) { Text(s.backward) }
                    }
                }
                return@Column
            }
            if (layer == null) {
                Text(s.selectFirst)
                return@Column
            }
            when (tab) {
                0 -> {
                    OutlinedTextField(layer.text, { change(layer.copy(text = it), "text") }, Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({
                            val next = project.duplicate(layer.id)
                            onEdit(next, null)
                            onSelect(next.layers.last().id)
                        }) { Text(s.duplicate) }
                        OutlinedButton({ onEdit(project.remove(layer.id), null); onSelect(null) }) { Text(s.delete) }
                    }
                    Labelled(onEditDone, s.size, layer.size, 0.03f..0.3f) { change(layer.copy(size = it), "size") }
                    Chips(listOf(s.bold, s.italic, s.underline), listOf(layer.bold, layer.italic, layer.underline)) {
                        change(when (it) {
                            0 -> layer.copy(bold = !layer.bold)
                            1 -> layer.copy(italic = !layer.italic)
                            else -> layer.copy(underline = !layer.underline)
                        })
                    }
                    Chips(listOf("⇤", "↔", "⇥"), Align.entries.map { it == layer.align }) { change(layer.copy(align = Align.entries[it])) }
                }
                1 -> {
                    Text(s.presets)
                    Chips(s.presetNames, s.presetNames.map { false }) { change(preset(layer, it)) }
                    Text(s.textColor)
                    Swatches(layer.color, null) { change(layer.copy(color = it)) }
                    Text(s.font)
                    val all = fonts + renderer.importedFonts()
                    Chips(all.map { it.removePrefix("file:") }, all.map { it == layer.font }) { change(layer.copy(font = all[it])) }
                    TextButton(onImportFont) { Text(s.importFont) }
                    TextButton({ more = !more }) { Text(if (more) s.less else s.more) }
                    if (more) {
                        Text(s.gradient)
                        Swatches(layer.color2, s.none) { change(layer.copy(color2 = it)) }
                        Labelled(onEditDone, s.outline, layer.outline, 0f..0.3f) { change(layer.copy(outline = it), "outline") }
                        if (layer.outline > 0f) Swatches(layer.outlineColor, null) { change(layer.copy(outlineColor = it)) }
                        Labelled(onEditDone, s.shadow, layer.shadow, 0f..0.2f) { change(layer.copy(shadow = it), "shadow") }
                        Labelled(onEditDone, s.glow, layer.glow, 0f..0.6f) { change(layer.copy(glow = it), "glow") }
                        if (layer.glow > 0f) Swatches(layer.glowColor, null) { change(layer.copy(glowColor = it)) }
                        Text(s.box)
                        Swatches(layer.boxColor, s.none) { change(layer.copy(boxColor = it)) }
                        Labelled(onEditDone, s.opacity, layer.opacity, 0f..1f) { change(layer.copy(opacity = it), "opacity") }
                        Labelled(onEditDone, s.rotation, layer.rotation, -180f..180f) { change(layer.copy(rotation = it), "rotation") }
                        Labelled(onEditDone, s.letterSpacing, layer.letterSpacing, 0f..0.5f) { change(layer.copy(letterSpacing = it), "letter") }
                        Labelled(onEditDone, s.lineSpacing, layer.lineSpacing, 0.8f..2f) { change(layer.copy(lineSpacing = it), "line") }
                    }
                }
                2 -> {
                    fun animate(next: TextLayer) { change(next); onPreview(next.startMs) }
                    Text(s.animIn)
                    Chips(s.inNames, AnimIn.entries.map { it == layer.animIn }) { animate(layer.copy(animIn = AnimIn.entries[it])) }
                    Text(s.animOut)
                    Chips(s.outNames, AnimOut.entries.map { it == layer.animOut }) {
                        change(layer.copy(animOut = AnimOut.entries[it]))
                        onPreview(maxOf(layer.startMs, layer.endMs - layer.animMs - 500))
                    }
                    Text(s.animLoop)
                    Chips(s.loopNames, AnimLoop.entries.map { it == layer.animLoop }) { animate(layer.copy(animLoop = AnimLoop.entries[it])) }
                    Labelled(onEditDone, "${s.speed}: ${clock(layer.animMs)}", layer.animMs.toFloat(), 100f..3000f) { change(layer.copy(animMs = it.toLong()), "anim") }
                }
                3 -> {
                    val max = maxOf(project.durationMs, layer.endMs).toFloat()
                    Labelled(onEditDone, "${s.start}: ${clock(layer.startMs)}", layer.startMs.toFloat(), 0f..max) {
                        change(layer.copy(startMs = it.toLong().coerceAtMost(layer.endMs - 100).coerceAtLeast(0)), "start")
                    }
                    Labelled(onEditDone, "${s.end}: ${clock(layer.endMs)}", layer.endMs.toFloat(), 0f..max) {
                        change(layer.copy(endMs = it.toLong().coerceAtLeast(layer.startMs + 100)), "end")
                    }
                }
            }
        }
    }
}

@Composable
private fun Labelled(onDone: () -> Unit, label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Text(label)
        Slider(value.coerceIn(range.start, range.endInclusive), onChange, valueRange = range, onValueChangeFinished = onDone)
    }
}

@Composable
private fun Chips(labels: List<String>, selected: List<Boolean>, onClick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label -> FilterChip(selected[i], { onClick(i) }, { Text(label) }) }
    }
}

/** Colour circles plus a HEX box. [noneLabel] adds a "no colour" (0) choice. */
@Composable
private fun Swatches(current: Int, noneLabel: String?, onPick: (Int) -> Unit) {
    var hex by remember(current) { mutableStateOf(if (current == 0) "" else "%06X".format(current and 0xFFFFFF)) }
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (noneLabel != null) FilterChip(current == 0, { onPick(0) }, { Text(noneLabel) })
        swatches.forEach { colour ->
            Box(
                Modifier.size(40.dp).background(Color(colour), CircleShape)
                    .border(if (colour == current) 3.dp else 1.dp, if (colour == current) Color(0xFFC58CFF) else Color.Gray, CircleShape)
                    .clickable { onPick(colour) },
            )
        }
    }
    OutlinedTextField(
        hex,
        { input ->
            hex = input.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
            if (hex.length == 6) onPick(hex.toInt(16) or 0xFF000000.toInt())
        },
        prefix = { Text("#") },
        singleLine = true,
    )
}
