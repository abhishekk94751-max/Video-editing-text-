@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.textstudio.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import com.textstudio.core.Animator
import com.textstudio.core.Frame
import com.textstudio.core.Project
import com.textstudio.core.Safety
import java.io.File
import kotlin.concurrent.thread

/** Writes into the phone's public Pictures, Movies or Downloads. */
fun saveToPhone(context: Context, name: String, mime: String, write: (java.io.OutputStream) -> Unit): Uri {
    val (collection, folder) = when {
        mime.startsWith("video") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
        mime.startsWith("image") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
        else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
    }
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/TextStudio")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(collection, values)) { "Cannot create the file" }
    try {
        checkNotNull(resolver.openOutputStream(uri)).use(write)
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
    }
    return uri
}

/** Output size for a quality of 720 or 1080 (the short side). */
fun outputSize(project: Project, quality: Int): Pair<Int, Int> =
    project.aspect.width * quality / 720 to project.aspect.height * quality / 720

fun renderStill(context: Context, renderer: Renderer, project: Project, timeMs: Long, quality: Int, transparent: Boolean): Bitmap {
    val (w, h) = outputSize(project, quality)
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    if (!transparent) {
        val image = if (project.imageUri.isEmpty()) null else checkNotNull(loadImage(context, project.imageUri))
        renderer.drawBackground(canvas, project, image, w, h)
    }
    renderer.drawLayers(canvas, project, timeMs, w, h)
    return bitmap
}

private class TextOverlay(
    private val renderer: Renderer,
    private val project: Project,
    private val width: Int,
    private val height: Int,
) : BitmapOverlay() {
    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private var firstUs = -1L
    private var drawn: List<Frame?>? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        if (firstUs < 0) firstUs = presentationTimeUs
        val timeMs = (presentationTimeUs - firstUs) / 1000
        // While nothing moves the picture is left alone, which saves redrawing it and uploading it again.
        val next = project.layers.map { Animator.frame(it, timeMs) }
        if (next != drawn) {
            bitmap.eraseColor(Color.TRANSPARENT)
            renderer.drawLayers(canvas, project, timeMs, width, height)
            drawn = next
        }
        return bitmap
    }
}

/** Burns the text into the video (or into a still background) and saves an MP4. Call on the main thread. */
class VideoExport(private val context: Context) {
    private var transformer: Transformer? = null
    private val output = File(context.cacheDir, "export.mp4")
    private val still = File(context.cacheDir, "background.png")
    /** Goes up on every start and cancel, so work finishing late knows it is no longer wanted. */
    private var job = 0

    fun start(renderer: Renderer, project: Project, quality: Int, done: (Uri) -> Unit, failed: (String) -> Unit) {
        val id = ++job
        if (project.videoUri.isNotEmpty()) {
            if (!Safety.isPickedMedia(project.videoUri)) {
                failed("Unsupported video address")
                return
            }
            transform(EditedMediaItem.Builder(MediaItem.fromUri(project.videoUri)), renderer, project, quality, done, failed)
            return
        }
        // Drawing and compressing the background picture is slow; keep it off the main thread.
        thread {
            val prepared = runCatching {
                val background = renderStill(context, renderer, project.copy(layers = emptyList()), 0, quality, false)
                // A file per job, so a cancelled export cannot write over the next one.
                val file = File(context.cacheDir, "background-$id.png")
                file.outputStream().use { background.compress(Bitmap.CompressFormat.PNG, 100, it) }
                file
            }
            context.mainExecutor.execute {
                if (id != job) {
                    prepared.getOrNull()?.delete()
                    return@execute
                }
                prepared.onSuccess { file ->
                    still.delete()
                    if (!file.renameTo(still)) {
                        failed("Cannot prepare the background")
                        return@execute
                    }
                    val media = MediaItem.Builder().setUri(Uri.fromFile(still)).setImageDurationMs(project.durationMs).build()
                    val item = EditedMediaItem.Builder(media).setDurationUs(project.durationMs * 1000).setFrameRate(30)
                    transform(item, renderer, project, quality, done, failed)
                }.onFailure { failed(it.message.orEmpty()) }
            }
        }
    }

    private fun transform(
        item: EditedMediaItem.Builder, renderer: Renderer, project: Project, quality: Int,
        done: (Uri) -> Unit, failed: (String) -> Unit,
    ) {
        try {
            val (w, h) = outputSize(project, quality)
            val effects = Effects(
                emptyList(),
                listOf(
                    Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT),
                    OverlayEffect(ImmutableList.of<TextureOverlay>(TextOverlay(renderer, project, w, h))),
                ),
            )
            output.delete()
            transformer = Transformer.Builder(context)
                // Media3 would otherwise report editing sessions to Android's media metrics service.
                .setUsePlatformDiagnostics(false)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        transformer = null
                        // Copying a long video takes a while; keep it off the main thread.
                        thread {
                            val saved = runCatching {
                                saveToPhone(context, "${fileName(project)}.mp4", "video/mp4") { out ->
                                    output.inputStream().use { it.copyTo(out) }
                                }
                            }
                            output.delete()
                            context.mainExecutor.execute {
                                saved.onSuccess(done).onFailure { failed(it.message.orEmpty()) }
                            }
                        }
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        transformer = null
                        output.delete()
                        failed(exportException.errorCodeName)
                    }
                })
                .build()
                .also { it.start(item.setEffects(effects).build(), output.absolutePath) }
        } catch (e: Exception) {
            transformer = null
            failed(e.message.orEmpty())
        }
    }

    /** 0..100, or null while unknown. */
    fun progress(): Int? {
        val holder = ProgressHolder()
        val state = transformer?.getProgress(holder)
        return if (state == Transformer.PROGRESS_STATE_AVAILABLE) holder.progress else null
    }

    fun cancel() {
        job++
        transformer?.cancel()
        transformer = null
        output.delete()
    }
}

fun fileName(project: Project): String =
    project.name.replace(Regex("[^\\p{L}\\p{M}\\p{N} _-]"), "").trim().ifEmpty { "text" } + "-" + System.currentTimeMillis() / 1000
