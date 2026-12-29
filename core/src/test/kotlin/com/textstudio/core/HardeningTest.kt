package com.textstudio.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HardeningTest {
    private fun reveals(text: String, anim: AnimIn): List<String> {
        val l = TextLayer(1, text, animIn = anim, animMs = 1000)
        return (0L..1000L).map { Animator.frame(l, it)!!.text }.distinct()
    }

    @Test fun typewriterKeepsMatrasAndConjunctsWhole() {
        assertEquals(listOf("", "न", "नम", "नमस्ते"), reveals("नमस्ते", AnimIn.TYPEWRITER))
        assertEquals(listOf("", "क्ष", "क्षत्रि", "क्षत्रिय"), reveals("क्षत्रिय", AnimIn.TYPEWRITER))
        assertEquals(listOf("", "स्त्री"), reveals("स्त्री", AnimIn.TYPEWRITER))
        // Nukta, anusvara, candrabindu and visarga stay with their letter.
        assertEquals(listOf("", "फ़ां", "फ़ांसीः"), reveals("फ़ांसीः", AnimIn.TYPEWRITER))
        assertEquals(listOf("", "हूँ"), reveals("हूँ", AnimIn.TYPEWRITER))
    }

    @Test fun zeroWidthNonJoinerKeepsLettersApart() {
        assertArrayEquals(intArrayOf(3, 4), TextUnits.graphemeEnds("क्\u200Cष"))
        assertArrayEquals(intArrayOf(4), TextUnits.graphemeEnds("क्\u200Dष"))
    }

    @Test fun hinglishTypesLetterByLetterAndWordByWord() {
        assertEquals(listOf("", "K", "Ky", "Kya"), reveals("Kya", AnimIn.TYPEWRITER))
        assertEquals(listOf("", "kya", "kya  haal", "kya  haal\nहै"), reveals("kya  haal\nहै", AnimIn.WORDS))
        assertEquals(listOf(""), reveals("   ", AnimIn.WORDS))
    }

    @Test fun boundariesAreCachedPerText() {
        assertTrue(TextUnits.graphemeEnds("same") === TextUnits.graphemeEnds("same"))
        repeat(1000) { assertEquals(1 + "$it".length, TextUnits.graphemeEnds("a$it").size) }
        assertEquals(4, TextUnits.graphemeEnds("same").size)
    }

    /** Exactly what version 0.1 wrote; it must keep opening unchanged. */
    @Test fun versionOneFileStillOpens() {
        val file = "v=1\tid=3f2b9c1e-1111-4a2b-9c3d-123456789abc\tname=Project+1\taspect=REEL\tbg=-15462369\tvideo=\timage=\tduration=5000\n" +
            "id=1\ttext=%E0%A4%A8%E0%A4%AE%E0%A4%B8%E0%A5%8D%E0%A4%A4%E0%A5%87\tx=0.5\ty=0.5\tsize=0.09\tcolor=-1\tbold=true\tin=TYPEWRITER\tstart=0\tend=5000\n"
        val d = ProjectCodec.read(file)
        assertFalse(d.repaired)
        assertEquals("नमस्ते", d.project.layers.single().text)
        assertEquals(AnimIn.TYPEWRITER, d.project.layers.single().animIn)
        assertEquals(d.project, ProjectCodec.decode(ProjectCodec.encode(d.project)))
    }

    @Test fun missingFieldsTakeDefaultsWithoutCountingAsDamage() {
        val d = ProjectCodec.read("v=1\tid=a\nid=4")
        assertFalse(d.repaired)
        assertEquals(Project("a", "", layers = listOf(TextLayer(4, ""))), d.project)
    }

    @Test fun invalidNumbersAreReplacedOrLimited() {
        val d = ProjectCodec.read("v=1\tid=a\tduration=-5\tbg=red\nid=1\ttext=t\tx=NaN\ty=Infinity\tsize=999\topacity=-2\tstart=-10\tend=abc\tanim=0\tin=WARP\tbold=yes")
        val l = d.project.layers.single()
        assertTrue(d.repaired)
        assertEquals(100L, d.project.durationMs)
        assertEquals(Project("a", "").background, d.project.background)
        assertEquals(0.5f, l.x, 0f)
        assertEquals(0.5f, l.y, 0f)
        assertEquals(2f, l.size, 0f)
        assertEquals(0f, l.opacity, 0f)
        assertEquals(0L, l.startMs)
        assertEquals(5000L, l.endMs)
        assertEquals(1L, l.animMs)
        assertEquals(AnimIn.NONE, l.animIn)
        assertFalse(l.bold)
    }

    @Test fun damagedLinesDoNotLoseOtherText() {
        val d = ProjectCodec.read("v=1\tid=a\ngarbage\nid=1\ttext=one\nid=1\ttext=two\nid=x\ttext=three\nid=2\ttext=100%")
        assertTrue(d.repaired)
        assertEquals(listOf("one", "two", "three", "100%"), d.project.layers.map { it.text })
        assertEquals(4, d.project.layers.map { it.id }.toSet().size)
    }

    @Test fun unusableFilesAreRejected() {
        listOf("", "hello", "v=1", "v=0\tid=a", "v=1\tid=", "v=1\tid=..%2F..%2Fsettings", "v=2\tid=a").forEach {
            assertThrows(it, IllegalArgumentException::class.java) { ProjectCodec.read(it) }
        }
    }

    @Test fun randomDamageNeverCrashesWithAnUnexpectedError() {
        val good = ProjectCodec.encode(Project("p", "n", layers = listOf(TextLayer(1, "नमस्ते hi"), TextLayer(2, "x"))))
        val random = java.util.Random(7)
        val junk = "=\t\n%+-.0aZ9E"
        repeat(5000) {
            val s = StringBuilder(good)
            repeat(1 + random.nextInt(8)) { s.setCharAt(random.nextInt(s.length), junk[random.nextInt(junk.length)]) }
            try {
                ProjectCodec.read(s.toString())
            } catch (e: IllegalArgumentException) {
                // Rejecting the file is fine.
            }
        }
    }

    @Test fun cachedResultsExpire() {
        assertTrue(Versions.isFresh(1000, 1000, 10))
        assertTrue(Versions.isFresh(1000, 1009, 10))
        assertFalse(Versions.isFresh(1000, 1010, 10))
        assertFalse(Versions.isFresh(1000, 999, 10))
    }
}
