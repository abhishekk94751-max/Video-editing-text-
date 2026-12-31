package com.textstudio.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class ProjectFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun target(id: String = "p") = File(folder.root, "$id.tsp")
    private fun ok(file: File) = (ProjectFiles.open(file) as Opened.Ok).decoded

    /** A version-1 file exactly as releases up to commit 6384281 wrote it. Must never change. */
    private val oldFile = "v=1\tid=old-1\tname=%E0%A4%AE%E0%A5%87%E0%A4%B0%E0%A4%BE+project\taspect=WIDE\tbg=-15462369\t" +
        "video=\timage=content%3A%2F%2Fi\tduration=8000\n" +
        "id=1\ttext=%E0%A4%A8%E0%A4%AE%E0%A4%B8%E0%A5%8D%E0%A4%A4%E0%A5%87%0Ahi\tx=0.5\ty=0.3\tsize=0.09\tcolor=-1\t" +
        "color2=0\tfont=sans-serif\tbold=true\titalic=false\tunderline=false\talign=CENTER\tletter=0.0\tline=1.1\t" +
        "outline=0.05\toutlineColor=-16777216\tshadow=0.0\tglow=0.2\tglowColor=-5216513\tbox=0\topacity=1.0\t" +
        "rotation=0.0\tstart=0\tend=8000\tin=TYPEWRITER\tout=NONE\tloop=PULSE\tanim=600\n"

    private val oldProject = Project("old-1", "मेरा project", Aspect.WIDE, imageUri = "content://i", durationMs = 8000, layers = listOf(
        TextLayer(1, "नमस्ते\nhi", y = 0.3f, bold = true, outline = 0.05f, glow = 0.2f, endMs = 8000,
            animIn = AnimIn.TYPEWRITER, animLoop = AnimLoop.PULSE),
    ))

    @Test fun oldVersionOneFilesOpenAndAreRewrittenUnchanged() {
        val file = target("old-1").apply { writeText(oldFile) }
        val decoded = ok(file)
        assertFalse(decoded.repaired)
        assertEquals(oldProject, decoded.project)
        ProjectFiles.write(decoded.project, file)
        assertEquals(oldFile, file.readText())
    }

    @Test fun byteOrderMarkAndWindowsLineEndsStillOpen() {
        val file = target().apply { writeText("\uFEFF" + oldFile.replace("\n", "\r\n")) }
        assertEquals(oldProject, ok(file).project)
    }

    /** The largest subtitle file the app imports, all Hindi: over the old 10 MB read limit. */
    @Test fun largestHindiSubtitleImportRoundTrips() {
        val cues = (0 until 1900).map { Cue(it * 3000L, it * 3000L + 2800, "क".repeat(1000)) }
        val srt = Subtitles.toSrt(cues)
        assertTrue(srt.length in 1_900_000..2_000_000)
        val p = Project("p", "हिन्दी", durationMs = cues.last().endMs,
            layers = Subtitles.parse(srt).mapIndexed { i, c -> TextLayer(i + 1L, c.text, startMs = c.startMs, endMs = c.endMs) })
        assertTrue(ProjectFiles.fits(p))
        ProjectFiles.write(p, target())
        assertTrue(target().length() > 10L * 1024 * 1024)
        assertEquals(Decoded(p, false), ok(target()))
    }

    @Test fun manyShortHindiCuesFitToo() {
        // About 60,000 cues: the other extreme of the same 2,000,000 character import.
        val p = Project("p", "n", layers = (1..60_000).map { TextLayer(it.toLong(), "क", startMs = it * 10L, endMs = it * 10L + 5) })
        ProjectFiles.write(p, target())
        assertEquals(p, ok(target()).project)
    }

    @Test fun sizeLimitIsExactForWritingAndReading() {
        val p = Project("p", "n", layers = listOf(TextLayer(1, "नमस्ते 😀")))
        val bytes = ProjectCodec.encode(p).toByteArray().size.toLong()
        assertTrue(ProjectFiles.fits(p, bytes))
        ProjectFiles.write(p, target(), bytes)
        assertArrayEquals(ProjectCodec.encode(p).toByteArray(), target().readBytes())
        assertTrue(ProjectFiles.open(target(), bytes) is Opened.Ok)
        assertFalse(ProjectFiles.fits(p, bytes - 1))
        assertThrows(ProjectTooLargeException::class.java) { ProjectFiles.write(p, target(), bytes - 1) }
        assertEquals(Opened.TooLarge("n"), ProjectFiles.open(target(), bytes - 1))
    }

    @Test fun aRefusedSaveKeepsTheSavedFileAndLeavesNoTemporaryFile() {
        ProjectFiles.write(oldProject, target())
        val before = target().readText()
        val huge = oldProject.copy(layers = listOf(TextLayer(1, "क".repeat(4_000_000))))
        assertThrows(ProjectTooLargeException::class.java) { ProjectFiles.write(huge, target()) }
        assertEquals(before, target().readText())
        assertEquals(listOf("p.tsp"), folder.root.list()!!.toList())
    }

    @Test fun anOversizedFileIsReportedByNameAndNotTouched() {
        val file = target().apply { writeText(oldFile) }
        RandomAccessFile(file, "rw").use { it.setLength(ProjectFiles.MAX_BYTES + 1) }
        assertEquals(Opened.TooLarge("मेरा project"), ProjectFiles.open(file))
        assertEquals(ProjectFiles.MAX_BYTES + 1, file.length())
    }

    @Test fun malformedFilesAreUnreadableNotFatal() {
        listOf("", "hello", "v=2\tid=a", "v=1\tid=..%2Fx", "\u0000\u0001\u0002").forEach {
            assertEquals(it, Opened.Unreadable, ProjectFiles.open(target().apply { writeText(it) }))
        }
    }

    @Test fun repairsStillGiveUniqueIdsAboveAllOthers() {
        val d = ProjectCodec.read("v=1\tid=a\nid=oops\ttext=a\nid=5\ttext=b\nid=5\ttext=c\nid=9\nx=1\n")
        assertTrue(d.repaired)
        assertEquals(listOf(10L, 5L, 11L, 9L), d.project.layers.map { it.id })
    }

    @Test fun theQuickSizeBoundIsNeverBelowTheRealSize() {
        val worst = TextLayer(Long.MAX_VALUE, "क".repeat(50), x = -1.2345678E-38f, y = -1.2345678E-38f,
            size = -1.2345678E-38f, color = Int.MIN_VALUE, color2 = Int.MIN_VALUE, font = "file:" + "क".repeat(20),
            letterSpacing = -1.2345678E-38f, lineSpacing = -1.2345678E-38f, outline = -1.2345678E-38f,
            outlineColor = Int.MIN_VALUE, shadow = -1.2345678E-38f, glow = -1.2345678E-38f, glowColor = Int.MIN_VALUE,
            boxColor = Int.MIN_VALUE, opacity = -1.2345678E-38f, rotation = -1.2345678E-38f, startMs = Long.MIN_VALUE,
            endMs = Long.MIN_VALUE, animIn = AnimIn.TYPEWRITER, animOut = AnimOut.SLIDE_DOWN, animMs = Long.MIN_VALUE)
        val line = ProjectCodec.encodeLines(Project("p", "n", layers = listOf(worst))).last()
        assertTrue(line.length < 800 + 9 * (worst.text.length + worst.font.length))
    }

    @Test fun contentHashMatchesStringHashSoBackupNamesDoNotChange() {
        val file = target().apply { writeText(oldFile + "नमस्ते 😀".repeat(3000)) }
        assertEquals(file.readText().hashCode(), ProjectFiles.contentHash(file))
    }
}
