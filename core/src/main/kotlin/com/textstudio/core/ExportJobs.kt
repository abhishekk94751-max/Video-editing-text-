package com.textstudio.core

import java.io.File
import java.io.OutputStream
import java.util.UUID

/**
 * Keeps video exports apart. Each one has its own working files and its own cancel flag, so a late or
 * cancelled export can neither touch a newer one nor report success.
 */
class ExportJobs(private val dir: File) {
    private var current: Job? = null

    inner class Job internal constructor(private val key: String) {
        val video = File(dir, "export-$key.mp4")
        val background = File(dir, "background-$key.png")

        @Volatile var cancelled = false
            private set
        private var finished = false

        /** Stops the job unless its result has already been handed over. */
        @Synchronized fun cancel() {
            if (finished) return
            cancelled = true
            close()
        }

        /**
         * Called once, on the thread that also cancels, just before reporting success or failure.
         * False means the job was cancelled and nothing may be reported.
         */
        @Synchronized fun complete(): Boolean {
            if (cancelled || finished) return false
            finished = true
            return true
        }

        /** Deletes the working files. Safe to call more than once. */
        fun close() {
            video.delete()
            background.delete()
            live.remove(key)
        }

        /**
         * Copies the encoded video into a new, still hidden destination, then makes it visible. Cancelling
         * on the way stops the copy and discards the destination, as does any error.
         * Returns the destination, or null if cancelled.
         */
        fun <T : Any> save(
            create: () -> T,
            open: (T) -> OutputStream,
            publish: (T) -> Unit,
            discard: (T) -> Unit,
        ): T? {
            var target: T? = null
            var published = false
            try {
                if (cancelled) return null
                video.inputStream().use { input ->
                    val destination = create().also { target = it }
                    open(destination).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (!cancelled) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
                if (cancelled) return null
                publish(target!!)
                published = true
                return target
            } catch (e: Exception) {
                // A cancel can remove the source file under us; that is not a failure.
                if (cancelled) return null
                throw e
            } finally {
                if (!published) target?.let(discard)
            }
        }
    }

    /** Cancels whatever is running and returns a new job. Also removes files left by a killed app. */
    fun start(): Job {
        cancel()
        dir.listFiles { f -> leftover.matches(f.name) }?.forEach { file ->
            if (live.none { it in file.name }) file.delete()
        }
        val key = UUID.randomUUID().toString()
        live.add(key)
        return Job(key).also { current = it }
    }

    fun cancel() {
        current?.cancel()
        current = null
    }

    private companion object {
        /** Jobs of every editor in this process whose files are still in use. */
        val live: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        val leftover = Regex("""(export|background)(-[0-9a-f-]+)?\.(mp4|png)""")
    }
}
