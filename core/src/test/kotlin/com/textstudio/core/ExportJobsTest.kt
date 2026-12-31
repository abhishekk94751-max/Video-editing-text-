package com.textstudio.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ExportJobsTest {
    @get:Rule val folder = TemporaryFolder()

    private val video = ByteArray(1_000_000) { (it % 251).toByte() }

    /** Stands in for the phone's media library. */
    private class Library {
        class Entry { var bytes = ByteArrayOutputStream(); var visible = false }
        val entries = mutableListOf<Entry>()

        fun save(job: ExportJobs.Job, wrap: (OutputStream) -> OutputStream = { it }) = job.save(
            create = { Entry().also { synchronized(entries) { entries.add(it) } } },
            open = { wrap(it.bytes) },
            publish = { it.visible = true },
            discard = { synchronized(entries) { entries.remove(it) } },
        )
    }

    /** Runs [action] once, after the first chunk has been written. */
    private fun midway(action: () -> Unit): (OutputStream) -> OutputStream = { real ->
        object : OutputStream() {
            private var done = false
            override fun write(b: Int) = real.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) {
                real.write(b, off, len)
                if (!done) { done = true; action() }
            }
        }
    }

    private fun ExportJobs.Job.encode() = apply { video.writeBytes(this@ExportJobsTest.video) }
    private fun leftovers() = folder.root.list()!!.toList()

    @Test fun aNormalExportIsPublishedWholeAndReportedOnce() {
        val library = Library()
        val job = ExportJobs(folder.root).start().encode()
        val entry = library.save(job)!!
        assertTrue(entry.visible)
        assertArrayEquals(video, entry.bytes.toByteArray())
        assertTrue(job.complete())
        assertFalse(job.complete())
        job.cancel() // too late: the result was handed over
        assertFalse(job.cancelled)
        job.close()
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun cancelDuringEncodingPublishesNothing() {
        val jobs = ExportJobs(folder.root)
        val library = Library()
        val job = jobs.start()
        job.video.writeBytes(video.copyOf(1000)) // the encoder is half way
        jobs.cancel()
        assertEquals(emptyList<String>(), leftovers())
        assertNull(library.save(job))
        assertFalse(job.complete())
        assertTrue(library.entries.isEmpty())
    }

    @Test fun cancelDuringTheFinalCopyDiscardsThePartialFile() {
        val jobs = ExportJobs(folder.root)
        val library = Library()
        val job = jobs.start().encode()
        assertNull(library.save(job, midway { jobs.cancel() }))
        assertTrue(library.entries.isEmpty())
        assertFalse(job.complete())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun cancelAfterPublishingButBeforeReportingIsStillHonoured() {
        val jobs = ExportJobs(folder.root)
        val job = jobs.start().encode()
        Library().save(job)!!
        jobs.cancel()
        assertFalse(job.complete())
    }

    @Test fun aRestartDuringTheCopyLeavesTheNewJobAlone() {
        val jobs = ExportJobs(folder.root)
        val library = Library()
        val old = jobs.start().encode()
        val copying = CountDownLatch(1)
        val restarted = CountDownLatch(1)
        var oldResult: Library.Entry? = null
        val worker = thread {
            oldResult = library.save(old, midway { copying.countDown(); restarted.await(5, TimeUnit.SECONDS) })
            old.close()
        }
        assertTrue(copying.await(5, TimeUnit.SECONDS))
        val new = jobs.start().encode()
        assertNotEquals(old.video, new.video)
        restarted.countDown()
        worker.join(5000)
        assertNull(oldResult)
        assertTrue(new.video.exists())
        assertArrayEquals(video, library.save(new)!!.bytes.toByteArray())
        assertTrue(new.complete())
        assertFalse(old.complete())
        assertEquals(1, library.entries.size)
    }

    @Test fun manyRapidRestartsKeepOnlyTheLastJob() {
        val jobs = ExportJobs(folder.root)
        val all = (1..50).map { jobs.start().encode() }
        assertEquals(listOf(all.last().video.name), leftovers())
        assertEquals(1, all.count { !it.cancelled })
    }

    @Test fun anotherEditorsRunningJobIsNotSweptAway() {
        val first = ExportJobs(folder.root).start().encode()
        ExportJobs(folder.root).start()
        assertTrue(first.video.exists())
        first.close()
    }

    @Test fun filesLeftByAKilledAppAreRemoved() {
        listOf("export.mp4", "background.png", "export-dead-beef.mp4", "keep.txt").forEach {
            File(folder.root, it).writeText("x")
        }
        ExportJobs(folder.root).start()
        assertEquals(listOf("keep.txt"), leftovers())
    }

    @Test fun aFailedCopyDiscardsThePartialFile() {
        val library = Library()
        val job = ExportJobs(folder.root).start().encode()
        assertThrows(IOException::class.java) { library.save(job, midway { throw IOException("disk full") }) }
        assertTrue(library.entries.isEmpty())
        job.close()
    }
}
