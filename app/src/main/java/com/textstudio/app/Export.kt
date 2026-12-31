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
import com.textstudio.core.ExportJobs
import com.textstudio.core.Frame
import com.textstudio.core.Project
import com.textstudio.core.Safety
import kotlin.concurrent.thread

/** Writes into the phone's public Pictures, Movies or Downloads. */
fun saveToPhone(context: Context, name: String, mime: String, write: (java.io.OutputStream) -> Unit): Uri {
    val (collection, folder) = when {
        mime.startsWith("video") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
        mime.startsWith("image") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
        else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
    }
    val uri = createPending(context, collection, folder, name, mime)
    try {
        checkNotNull(context.contentResolver.openOutputStream(uri)).use(write)
        publish(context, uri)
    } catch (e: Exception) {
        discard(context, uri)
        throw e
    }
    return uri
}

/** An entry that stays hidden from other apps until [publish]. */
private fun createPending(context: Context, collection: Uri, folder: String, name: String, mime: String): Uri {
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/TextStudio")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    return checkNotNull(context.contentResolver.insert(collection, values)) { "Cannot create the file" }
}

private fun publish(context: Context, uri: Uri) {
    context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
}

private fun discard(context: Context, uri: Uri) {
    runCatching { context.contentResolver.delete(uri, null, null) }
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
    /** Gives every export its own files and cancel flag; see [ExportJobs]. */
    private val jobs = ExportJobs(context.cacheDir)

    fun start(renderer: Renderer, project: Project, quality: Int, done: (Uri) -> Unit, failed: (String) -> Unit) {
        cancel()
        val job = jobs.start()
        fun fail(message: String) {
            job.close()
            if (job.complete()) failed(message)
        }
        if (project.videoUri.isNotEmpty()) {
            if (!Safety.isPickedMedia(project.videoUri)) {
                fail("Unsupported video address")
                return
            }
            transform(job, EditedMediaItem.Builder(MediaItem.fromUri(project.videoUri)), renderer, project, quality, done, ::fail)
            return
        }
        // Drawing and compressing the background picture is slow; keep it off the main thread.
        thread {
            val prepared = runCatching {
                val background = renderStill(context, renderer, project.copy(layers = emptyList()), 0, quality, false)
                job.background.outputStream().use { background.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            context.mainExecutor.execute {
                if (job.cancelled) {
                    // Cancelled while the picture was still being written, so delete it again.
                    job.close()
                    return@execute
                }
                prepared.onSuccess {
                    val media = MediaItem.Builder().setUri(Uri.fromFile(job.background)).setImageDurationMs(project.durationMs).build()
                    val item = EditedMediaItem.Builder(media).setDurationUs(project.durationMs * 1000).setFrameRate(30)
                    transform(job, item, renderer, project, quality, done, ::fail)
                }.onFailure { fail(it.message.orEmpty()) }
            }
        }
    }

    private fun transform(
        job: ExportJobs.Job, item: EditedMediaItem.Builder, renderer: Renderer, project: Project, quality: Int,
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
            transformer = Transformer.Builder(context)
                // Media3 would otherwise report editing sessions to Android's media metrics service.
                .setUsePlatformDiagnostics(false)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (job.cancelled) return
                        transformer = null
                        saveVideo(job, project, done, failed)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (job.cancelled) return
                        transformer = null
                        failed(exportException.errorCodeName)
                    }
                })
                .build()
                .also { it.start(item.setEffects(effects).build(), job.video.absolutePath) }
        } catch (e: Exception) {
            transformer = null
            failed(e.message.orEmpty())
        }
    }

    /** Copying a long video takes a while, so it happens off the main thread and can still be cancelled. */
    private fun saveVideo(job: ExportJobs.Job, project: Project, done: (Uri) -> Unit, failed: (String) -> Unit) {
        val name = "${fileName(project)}.mp4"
        thread {
            val saved = runCatching {
                job.save(
                    create = {
                        createPending(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_MOVIES, name, "video/mp4")
                    },
                    open = { checkNotNull(context.contentResolver.openOutputStream(it)) },
                    publish = { publish(context, it) },
                    discard = { discard(context, it) },
                )
            }
            context.mainExecutor.execute {
                saved.onSuccess { uri ->
                    job.close()
                    if (uri != null) {
                        // Cancel may have been tapped after the file was published but before this ran.
                        if (job.complete()) done(uri) else discard(context, uri)
                    }
                }.onFailure { failed(it.message.orEmpty()) }
            }
        }
    }

    /** 0..100, or null while unknown. */
    fun progress(): Int? {
        val holder = ProgressHolder()
        val state = transformer?.getProgress(holder)
        return if (state == Transformer.PROGRESS_STATE_AVAILABLE) holder.progress else null
    }

    fun cancel() {
        transformer?.cancel()
        transformer = null
        jobs.cancel()
    }
}

fun fileName(project: Project): String =
    project.name.replace(Regex("[^\\p{L}\\p{M}\\p{N} _-]"), "").trim().ifEmpty { "text" } + "-" + System.currentTimeMillis() / 1000
