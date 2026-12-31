package com.textstudio.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** The project is over [ProjectFiles.MAX_BYTES], so it is not written. */
class ProjectTooLargeException : IOException("Project is too large")

/** What could be made of a project file. */
sealed interface Opened {
    data class Ok(val decoded: Decoded) : Opened
    /** Over the limit, or more than this phone's memory can hold. The file is left as it is. */
    data class TooLarge(val name: String) : Opened
    /** Damaged beyond use, or made by a newer version. The file is left as it is. */
    object Unreadable : Opened
}

/** Reading and writing project files, with one size limit for both. */
object ProjectFiles {
    /**
     * The largest project file, for writing and reading alike: 32 MiB. The subtitle importer takes up to
     * 2,000,000 characters and a Hindi letter takes 9 bytes in the file, so the largest single import
     * needs about 18 MB for its text, plus a few hundred bytes for each cue.
     */
    const val MAX_BYTES = 32L * 1024 * 1024

    /** More than a line can need besides its free text: all the keys and the longest numbers. */
    private const val RECORD = 800L
    /** The most bytes one UTF-16 character can become once URL-encoded. */
    private const val PER_CHAR = 9L
    private const val HEADER_CHARS = 64 * 1024

    /** Whether [project] can be saved. Cheap unless it is anywhere near [max]. */
    fun fits(project: Project, max: Long = MAX_BYTES): Boolean {
        var bound = RECORD + PER_CHAR * (project.id.length + project.name.length + project.videoUri.length + project.imageUri.length)
        project.layers.forEach { bound += RECORD + PER_CHAR * (it.text.length + it.font.length) }
        return bound <= max || size(project, max) <= max
    }

    /** Size of the file in bytes, or some number above [max] as soon as it is known to be over. */
    private fun size(project: Project, max: Long): Long {
        var total = 0L
        for (line in ProjectCodec.encodeLines(project)) {
            total += line.length + 1
            if (total > max) break
        }
        return total
    }

    /**
     * Replaces [target] by way of a temporary file, so a crash cannot leave half a project. A project over
     * [max] is refused before anything is written, and the previously saved file stays.
     */
    fun write(project: Project, target: File, max: Long = MAX_BYTES) {
        if (!fits(project, max)) throw ProjectTooLargeException()
        val temp = File(target.parentFile, project.id + ".tmp")
        try {
            FileOutputStream(temp).use { file ->
                val out = file.buffered(64 * 1024)
                ProjectCodec.encodeLines(project).forEach {
                    out.write(it.toByteArray())
                    out.write('\n'.code)
                }
                out.flush()
                file.fd.sync()
            }
            if (!temp.renameTo(target)) throw IOException("Could not save the project")
        } finally {
            temp.delete()
        }
    }

    fun open(file: File, max: Long = MAX_BYTES): Opened {
        // Checked before anything large is allocated.
        if (file.length() > max) return Opened.TooLarge(name(file))
        return try {
            Opened.Ok(file.bufferedReader().useLines { ProjectCodec.read(it) })
        } catch (e: OutOfMemoryError) {
            Opened.TooLarge(name(file))
        } catch (e: Exception) {
            Opened.Unreadable
        }
    }

    /** The project's name from the start of the file, without reading the rest. */
    private fun name(file: File): String = runCatching {
        val buffer = CharArray(HEADER_CHARS)
        val read = file.reader().use { it.read(buffer) }
        val head = String(buffer, 0, maxOf(read, 0)).lineSequence().first()
        ProjectCodec.read(head).project.name
    }.getOrDefault("").ifEmpty { file.nameWithoutExtension }

    /** The same number as `file.readText().hashCode()`, without holding the file in memory. */
    fun contentHash(file: File): Int = file.reader().use { reader ->
        val buffer = CharArray(8192)
        var hash = 0
        while (true) {
            val read = reader.read(buffer)
            if (read < 0) break
            for (i in 0 until read) hash = 31 * hash + buffer[i].code
        }
        hash
    }
}
