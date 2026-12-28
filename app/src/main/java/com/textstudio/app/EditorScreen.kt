package com.textstudio.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.textstudio.core.Aspect
import com.textstudio.core.Cue
import com.textstudio.core.History
import com.textstudio.core.Project
import com.textstudio.core.Subtitles
import com.textstudio.core.TextLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
fun EditorScreen(initial: Project, s: Strings, store: ProjectStore, renderer: Renderer, onBack: () -> Unit) {
    val context = LocalContext.current
    val history = remember { History(initial) }
    var project by remember { mutableStateOf(initial) }
    var selectedId by remember { mutableStateOf(initial.layers.lastOrNull()?.id) }
    var timeMs by remember { mutableLongStateOf(initial.layers.lastOrNull()?.let { (it.startMs + it.endMs) / 2 } ?: 0L) }
    var playing by remember { mutableStateOf(false) }
    var exportMenu by remember { mutableStateOf(false) }
    var quality by remember { mutableIntStateOf(1080) }
    var exportingVideo by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    val videoExport = remember { VideoExport(context.applicationContext) }

    fun edit(next: Project, tag: String? = null) {
        history.push(next, tag)
        project = history.present
    }
    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    val latest by rememberUpdatedState(project)
    fun saveNow() {
        runCatching { store.save(latest) }.onFailure { toast(s.failed + ": " + it.message) }
    }
    LaunchedEffect(project) { delay(500); saveNow() }
    DisposableEffect(Unit) { onDispose { saveNow(); videoExport.cancel() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playing = false; saveNow() }
    // Save before leaving, so the home screen never lists (and re-saves) an older copy.
    fun leave() { saveNow(); onBack() }
    BackHandler { leave() }

    val player = remember(project.videoUri) {
        if (project.videoUri.isEmpty()) null else ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(project.videoUri))
            prepare()
            seekTo(timeMs)
        }
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    val image by produceImage(context, project.imageUri)

    LaunchedEffect(playing, player, project.durationMs) {
        if (!playing) { player?.pause(); return@LaunchedEffect }
        if (timeMs >= project.durationMs) timeMs = 0
        if (player != null) {
            player.seekTo(timeMs)
            player.play()
            while (playing) {
                withFrameMillis { }
                timeMs = player.currentPosition.coerceAtMost(project.durationMs)
                if (player.playbackState == Player.STATE_ENDED) playing = false
            }
        } else {
            val start = withFrameMillis { it } - timeMs
            while (playing) {
                timeMs = (withFrameMillis { it } - start).coerceAtMost(project.durationMs)
                if (timeMs >= project.durationMs) playing = false
            }
        }
    }
    fun seek(value: Long) {
        playing = false
        timeMs = value
        player?.seekTo(value)
    }

    fun addText() {
        val layer = TextLayer(project.nextId(), s.newText, endMs = project.durationMs, y = 0.5f)
        edit(project.copy(layers = project.layers + layer))
        selectedId = layer.id
        if (timeMs < layer.startMs || timeMs > layer.endMs) seek(0)
    }

    val videoPicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            val next = withVideo(context, project, uri)
            if (next == null) toast(s.badFile) else { edit(next); seek(0) }
        }
    }
    val imagePicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            keepAccess(context, uri)
            if (loadImage(context, uri.toString()) == null) toast(s.badFile)
            else edit(project.copy(imageUri = uri.toString(), videoUri = ""))
        }
    }
    val fontPicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            val font = importFont(context, uri)
            val layer = project.layers.firstOrNull { it.id == selectedId }
            if (font == null) toast(s.badFile) else if (layer != null) edit(project.replace(layer.copy(font = font)))
        }
    }
    val subtitlePicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            val cues = runCatching {
                context.contentResolver.openInputStream(uri)!!.bufferedReader().use { Subtitles.parse(it.readText()) }
            }.getOrDefault(emptyList())
            if (cues.isEmpty()) toast(s.badFile) else {
                val first = project.nextId()
                val layers = cues.mapIndexed { i, c ->
                    TextLayer(first + i, c.text, y = 0.82f, size = 0.055f, bold = true,
                        boxColor = 0x99000000.toInt(), startMs = c.startMs, endMs = c.endMs)
                }
                val end = if (project.videoUri.isEmpty()) maxOf(project.durationMs, cues.maxOf { it.endMs }) else project.durationMs
                edit(project.copy(layers = project.layers + layers, durationMs = end))
                selectedId = first
                seek(cues.first().startMs + 1)
            }
        }
    }

    fun exportFile(kind: String) {
        playing = false
        val name = fileName(project)
        runCatching {
            when (kind) {
                "srt", "vtt" -> {
                    val cues = project.layers.map { Cue(it.startMs, it.endMs, it.text) }
                    val text = if (kind == "srt") Subtitles.toSrt(cues) else Subtitles.toVtt(cues)
                    val mime = if (kind == "srt") "application/x-subrip" else "text/vtt"
                    saveToPhone(context, "$name.$kind", mime) { it.write(text.toByteArray()) } to mime
                }
                else -> {
                    val jpeg = kind == "jpg"
                    check(project.videoUri.isEmpty() || kind == "clear") { s.video }
                    val bitmap = renderStill(context, renderer, project, timeMs, quality, kind == "clear")
                    val mime = if (jpeg) "image/jpeg" else "image/png"
                    saveToPhone(context, "$name.${if (jpeg) "jpg" else "png"}", mime) {
                        check(bitmap.compress(if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 95, it))
                    } to mime
                }
            }
        }.onSuccess { result = it }.onFailure { toast(s.failed + ": " + it.message) }
    }
    fun exportVideo() {
        playing = false
        saveNow()
        progress = null
        exportingVideo = true
        videoExport.start(
            renderer, project, quality,
            done = { exportingVideo = false; result = it to "video/mp4" },
            failed = { exportingVideo = false; toast(s.failed + ": " + it) },
        )
    }
    if (exportingVideo) {
        val view = LocalView.current
        DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
        LaunchedEffect(Unit) { while (true) { progress = videoExport.progress(); delay(300) } }
    }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(::leave) { Text("←", style = MaterialTheme.typography.titleLarge) }
            Text(project.name, Modifier.weight(1f), maxLines = 1)
            TextButton({ project = history.undo() }, enabled = history.canUndo) { Text("↶", style = MaterialTheme.typography.titleLarge) }
            TextButton({ project = history.redo() }, enabled = history.canRedo) { Text("↷", style = MaterialTheme.typography.titleLarge) }
            Box {
                Button({ exportMenu = true }, Modifier.padding(end = 8.dp)) { Text(s.export) }
                DropdownMenu(exportMenu, { exportMenu = false }) {
                    fun pick(action: () -> Unit) { exportMenu = false; action() }
                    DropdownMenuItem({ Text("${s.quality}: ${quality}p") }, { quality = if (quality == 1080) 720 else 1080 })
                    DropdownMenuItem({ Text(s.video) }, { pick(::exportVideo) })
                    if (project.videoUri.isEmpty()) {
                        DropdownMenuItem({ Text(s.png) }, { pick { exportFile("png") } })
                        DropdownMenuItem({ Text(s.jpeg) }, { pick { exportFile("jpg") } })
                    }
                    DropdownMenuItem({ Text(s.pngClear) }, { pick { exportFile("clear") } })
                    if (project.layers.isNotEmpty()) {
                        DropdownMenuItem({ Text(s.srt) }, { pick { exportFile("srt") } })
                        DropdownMenuItem({ Text(s.vtt) }, { pick { exportFile("vtt") } })
                    }
                }
            }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            val ratio = project.aspect.width.toFloat() / project.aspect.height
            val current by rememberUpdatedState(project)
            val now by rememberUpdatedState(timeMs)
            Box(Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = maxWidth / maxHeight > ratio)) {
                if (player != null) {
                    AndroidView(
                        factory = { PlayerView(it).apply { useController = false; setShutterBackgroundColor(android.graphics.Color.BLACK) } },
                        update = { it.player = player },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Canvas(
                    Modifier.fillMaxSize()
                        .pointerInput(project.id) {
                            detectTapGestures { p -> pick(renderer, current, now, p.x, p.y, size.width, size.height)?.let { selectedId = it } }
                        }
                        .pointerInput(project.id) {
                            var dragging: Long? = null
                            var tag = ""
                            detectDragGestures(
                                onDragStart = { p ->
                                    dragging = pick(renderer, current, now, p.x, p.y, size.width, size.height)
                                    dragging?.let { selectedId = it }
                                    tag = "drag" + System.nanoTime()
                                },
                            ) { change, amount ->
                                change.consume()
                                val layer = current.layers.firstOrNull { it.id == dragging } ?: return@detectDragGestures
                                edit(
                                    current.replace(layer.copy(
                                        x = (layer.x + amount.x / size.width).coerceIn(0f, 1f),
                                        y = (layer.y + amount.y / size.height).coerceIn(0f, 1f),
                                    )),
                                    tag,
                                )
                            }
                        },
                ) {
                    drawIntoCanvas {
                        val w = size.width.toInt()
                        val h = size.height.toInt()
                        if (player == null) renderer.drawBackground(it.nativeCanvas, project, image, w, h)
                        renderer.drawLayers(it.nativeCanvas, project, timeMs, w, h)
                        val layer = project.layers.firstOrNull { l -> l.id == selectedId }
                        if (!playing && layer != null && timeMs in layer.startMs..layer.endMs) {
                            val frame = android.graphics.Paint().apply {
                                style = android.graphics.Paint.Style.STROKE
                                strokeWidth = 3f
                                color = 0xFFC58CFF.toInt()
                            }
                            val box = renderer.bounds(layer, w, h)
                            it.nativeCanvas.save()
                            it.nativeCanvas.rotate(layer.rotation, box.centerX(), box.centerY())
                            it.nativeCanvas.drawRect(box, frame)
                            it.nativeCanvas.restore()
                        }
                    }
                }
            }
        }

        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ playing = !playing }) { Text(if (playing) "❚❚" else "▶", style = MaterialTheme.typography.titleLarge) }
            Slider(timeMs.toFloat(), { seek(it.toLong()) }, Modifier.weight(1f), valueRange = 0f..project.durationMs.toFloat())
            Text(clock(timeMs), Modifier.padding(horizontal = 8.dp))
            Button(::addText) { Text(s.addText) }
        }
        if (project.layers.isEmpty()) Text(s.hint, Modifier.padding(horizontal = 16.dp), color = Color.Gray)

        Panel(
            Modifier.height(280.dp), s, project, project.layers.firstOrNull { it.id == selectedId }, renderer,
            onEdit = ::edit,
            onEditDone = history::seal,
            onSelect = { id ->
                selectedId = id
                project.layers.firstOrNull { it.id == id }?.let { if (timeMs !in it.startMs..it.endMs) seek((it.startMs + it.endMs) / 2) }
            },
            onPickVideo = { videoPicker.launch(arrayOf("video/*")) },
            onPickImage = { imagePicker.launch(arrayOf("image/*")) },
            onImportFont = { fontPicker.launch(arrayOf("*/*")) },
            onImportSubtitles = { subtitlePicker.launch(arrayOf("*/*")) },
            onPreview = { from -> seek(from); playing = true },
        )
    }

    if (exportingVideo) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(s.exporting) },
            text = {
                val value = progress
                if (value == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator({ value / 100f }, Modifier.fillMaxWidth())
                    Text("$value%")
                }
            },
            confirmButton = { TextButton({ videoExport.cancel(); exportingVideo = false }) { Text(s.cancel) } },
        )
    }
    result?.let { (uri, mime) ->
        AlertDialog(
            onDismissRequest = { result = null },
            title = { Text(s.saved) },
            confirmButton = {
                TextButton({
                    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, s.share))
                    result = null
                }) { Text(s.share) }
            },
            dismissButton = { TextButton({ result = null }) { Text(s.ok) } },
        )
    }
}

@Composable
private fun produceImage(context: Context, uri: String) =
    androidx.compose.runtime.produceState<Bitmap?>(null, uri) {
        value = if (uri.isEmpty()) null else withContext(Dispatchers.IO) { loadImage(context, uri) }
    }

/** Topmost visible layer under the finger, else the nearest one close to it. */
private fun pick(renderer: Renderer, project: Project, timeMs: Long, x: Float, y: Float, w: Int, h: Int): Long? {
    val visible = project.layers.filter { timeMs in it.startMs..it.endMs }.reversed()
    return visible.firstOrNull { renderer.bounds(it, w, h).contains(x, y) }?.id
        ?: visible.firstOrNull { abs(it.x * w - x) < w * 0.1f && abs(it.y * h - y) < w * 0.1f }?.id
}

private fun keepAccess(context: Context, uri: Uri) {
    runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
}

/** The project with this video as its background, taking its length and shape. */
private fun withVideo(context: Context, project: Project, uri: Uri): Project? = runCatching {
    keepAccess(context, uri)
    val info = MediaMetadataRetriever()
    try {
        info.setDataSource(context, uri)
        fun number(key: Int) = info.extractMetadata(key)?.toLong() ?: 0L
        val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
        var width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        var height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        require(duration > 0 && width > 0 && height > 0)
        if (number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L) width = height.also { height = width }
        val aspect = Aspect.entries.minBy { abs(it.width.toFloat() / it.height - width.toFloat() / height) }
        val layers = project.layers.map {
            if (it.endMs == project.durationMs) it.copy(endMs = duration) else it
        }
        project.copy(videoUri = uri.toString(), imageUri = "", aspect = aspect, durationMs = duration, layers = layers)
    } finally {
        info.release()
    }
}.getOrNull()

fun clock(ms: Long): String = "%d:%02d.%d".format(ms / 60_000, ms / 1000 % 60, ms % 1000 / 100)
