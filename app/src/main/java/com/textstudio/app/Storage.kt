package com.textstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import com.textstudio.core.Aspect
import com.textstudio.core.Project
import com.textstudio.core.ProjectCodec
import java.io.File
import java.util.UUID

class ProjectStore(context: Context) {
    private val dir = File(context.filesDir, "projects").apply { mkdirs() }

    /** Newest first. A damaged file is skipped and left on disk. */
    fun list(): List<Project> = dir.listFiles { f -> f.extension == "tsp" }.orEmpty()
        .sortedByDescending { it.lastModified() }
        .mapNotNull { runCatching { ProjectCodec.decode(it.readText()) }.getOrNull() }

    /** Writes to a temporary file first so a crash cannot leave half a project. */
    fun save(project: Project) {
        val target = File(dir, project.id + ".tsp")
        val temp = File(dir, project.id + ".tmp")
        temp.writeText(ProjectCodec.encode(project))
        check(temp.renameTo(target)) { "Could not save the project" }
    }

    fun create(name: String, aspect: Aspect): Project =
        Project(UUID.randomUUID().toString(), name, aspect).also(::save)

    fun duplicate(project: Project) = save(project.copy(id = UUID.randomUUID().toString(), name = project.name + " (2)"))

    fun delete(project: Project) {
        File(dir, project.id + ".tsp").delete()
    }
}

/** Decodes a picture, scaled down so it cannot exhaust memory. */
fun loadImage(context: Context, uri: String): Bitmap? = runCatching {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(uri))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val largest = maxOf(info.size.width, info.size.height)
        if (largest > 2048) decoder.setTargetSampleSize((largest + 2047) / 2048)
    }
}.getOrNull()

/** Copies a font into the app. Returns its font id, or null if it is not a usable font. */
fun importFont(context: Context, uri: Uri): String? = runCatching {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
        ?.replace(Regex("[/\\\\]"), "_") ?: "font.ttf"
    require(name.endsWith(".ttf", true) || name.endsWith(".otf", true))
    val file = File(File(context.filesDir, "fonts").apply { mkdirs() }, name)
    context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use(input::copyTo) }
    android.graphics.Typeface.Builder(file).build() ?: run { file.delete(); error("Bad font") }
    "file:$name"
}.getOrNull()
