package com.textstudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private val layer = TextLayer(1, "नमस्ते दुनिया\tA=B\n% +", startMs = 1000, endMs = 4000)

    @Test fun projectRoundTrip() {
        val p = Project("p1", "मेरा = project", Aspect.WIDE, videoUri = "content://v?a=1&b=2", imageUri = "content://i", layers = listOf(
            layer.copy(color2 = 5, animIn = AnimIn.WORDS, animOut = AnimOut.ZOOM, animLoop = AnimLoop.SPIN, bold = true),
            layer.copy(id = 2),
        ))
        assertEquals(p, ProjectCodec.decode(ProjectCodec.encode(p)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun newerProjectIsRejected() { ProjectCodec.decode("v=99\tid=a") }

    @Test fun srtAndVttRoundTrip() {
        val cues = listOf(Cue(0, 1500, "Hello"), Cue(3_600_000, 3_601_007, "दो\nलाइन"))
        assertEquals(cues, Subtitles.parse(Subtitles.toSrt(cues)))
        assertEquals(cues, Subtitles.parse(Subtitles.toVtt(cues)))
    }

    @Test fun messySubtitles() {
        val text = "\uFEFFWEBVTT\r\n\r\n00:01.000 --> 00:02.500 line:80%\r\n<b>Hi</b>\r\n\r\n00:05.000 --> 00:04.000\r\nbad\r\n"
        assertEquals(listOf(Cue(1000, 2500, "Hi")), Subtitles.parse(text))
    }

    @Test fun layerHiddenOutsideItsTime() {
        assertNull(Animator.frame(layer, 999))
        assertNull(Animator.frame(layer, 4001))
    }

    @Test fun fadeInAndOut() {
        val l = layer.copy(animIn = AnimIn.FADE, animOut = AnimOut.FADE)
        assertEquals(0f, Animator.frame(l, 1000)!!.alpha, 0.001f)
        assertEquals(1f, Animator.frame(l, 2500)!!.alpha, 0.001f)
        assertEquals(0f, Animator.frame(l, 4000)!!.alpha, 0.001f)
    }

    @Test fun typewriterNeverSplitsHindiLetters() {
        val l = TextLayer(1, "कि", animIn = AnimIn.TYPEWRITER)
        (0L..700L step 10).forEach { assertTrue(Animator.frame(l, it)!!.text in listOf("", "कि")) }
    }

    @Test fun undoRedoAndGroupedDrag() {
        val h = History(0)
        h.push(1, "drag"); h.push(2, "drag"); h.push(3)
        assertEquals(2, h.undo())
        assertEquals(0, h.undo())
        assertEquals(2, h.redo())
        h.push(9)
        assertEquals(false, h.canRedo)
    }

    @Test fun onlyNewerReleasesAreOffered() {
        assertTrue(Versions.isNewer("v12", 11))
        assertEquals(false, Versions.isNewer("v11", 11))
        assertEquals(false, Versions.isNewer("v3", 11))
        assertEquals(false, Versions.isNewer("latest", 11))
    }

    @Test fun layerOperations() {
        val p = Project("p", "n", layers = listOf(layer, layer.copy(id = 2)))
        assertEquals(listOf(2L, 1L), p.move(1, 1).layers.map { it.id })
        assertEquals(p, p.move(2, 1))
        assertEquals(3L, p.duplicate(1).layers.last().id)
        assertEquals(listOf(2L), p.remove(1).layers.map { it.id })
    }
}
