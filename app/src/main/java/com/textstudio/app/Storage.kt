package com.textstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import com.textstudio.core.Aspect
import com.textstudio.core.Opened
import com.textstudio.core.Project
import com.textstudio.core.ProjectFiles
import com.textstudio.core.Safety
import java.io.File
import java.util.UUID

/** [tooLarge] names saved projects that cannot be opened because of their size. */
class Listing(val projects: List<Project>, val tooLarge: List<String>)

class ProjectStore(context: Context) {
    private val dir = File(context.filesDir, "projects").apply { mkdirs() }

    private fun file(id: String) = File(dir, "$id.tsp")

    /**
     * Null for a damaged file, which stays on disk. Before a file with invalid values can be saved over,
     * a copy of the original is kept.
     */
    private fun open(file: File, tooLarge: MutableList<String>? = null): Project? {
        val decoded = when (val opened = ProjectFiles.open(file)) {
            is Opened.Ok -> opened.decoded
            is Opened.TooLarge -> {
                tooLarge?.add(opened.name)
                return null
            }
            Opened.Unreadable -> return null
        }
        if (decoded.repaired) {
            // Named after the contents, so damage found later does not go without a copy of its own.
            // If no copy can be made, the project is not opened, so it cannot be overwritten.
            val copied = runCatching {
                val backup = File(dir, "${file.name}.${ProjectFiles.contentHash(file).toUInt()}.bak")
                if (!backup.exists()) file.copyTo(backup)
            }
            if (copied.isFailure) return null
        }
        return decoded.project
    }

    /** Newest first. */
    fun list(): Listing {
        val tooLarge = mutableListOf<String>()
        val projects = dir.listFiles { f -> f.extension == "tsp" }.orEmpty()
            .sortedByDescending { it.lastModified() }
            .mapNotNull { open(it, tooLarge) }
        return Listing(projects, tooLarge)
    }

    /** Reads one project without decoding all the others. */
    fun load(id: String): Project? =
        file(id).takeIf { it.isFile }?.let { open(it) }?.takeIf { it.id == id } ?: list().projects.firstOrNull { it.id == id }

    /** Throws [com.textstudio.core.ProjectTooLargeException] rather than write a file that could not be read back. */
    fun save(project: Project) = ProjectFiles.write(project, file(project.id))

    fun create(name: String, aspect: Aspect): Project =
        Project(UUID.randomUUID().toString(), name, aspect).also(::save)

    fun duplicate(project: Project) = save(project.copy(id = UUID.randomUUID().toString(), name = project.name + " (2)"))

    fun delete(project: Project) {
        file(project.id).delete()
        dir.listFiles { f -> f.name.startsWith(project.id + ".tsp.") && f.extension == "bak" }?.forEach { it.delete() }
    }
}

/** Decodes a picture, scaled down so it cannot exhaust memory. */
fun loadImage(context: Context, uri: String): Bitmap? = runCatching {
    require(Safety.isPickedMedia(uri))
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(uri))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val largest = maxOf(info.size.width, info.size.height)
        if (largest > 2048) decoder.setTargetSampleSize((largest + 2047) / 2048)
    }
}.getOrNull()

private const val MAX_FONT_BYTES = 30L * 1024 * 1024

/** Copies a font into the app. Returns its font id, or null if it is not a usable font. */
fun importFont(context: Context, uri: Uri): String? = runCatching {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
        ?.replace(Regex("[/\\\\]"), "_") ?: "font.ttf"
    require(name.endsWith(".ttf", true) || name.endsWith(".otf", true))
    val fonts = File(context.filesDir, "fonts").apply { mkdirs() }
    // Checked under another name first, so a bad file cannot replace a good font of the same name.
    val temp = File.createTempFile("import", ".part", fonts)
    try {
        context.contentResolver.openInputStream(uri)!!.use { input ->
            temp.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_FONT_BYTES) { "Too big to be a font" }
                    output.write(buffer, 0, read)
                }
            }
        }
        checkNotNull(android.graphics.Typeface.Builder(temp).build()) { "Bad font" }
        check(temp.renameTo(File(fonts, name)))
    } finally {
        temp.delete()
    }
    "file:$name"
}.getOrNull()
