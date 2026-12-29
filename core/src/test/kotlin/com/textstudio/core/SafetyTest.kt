package com.textstudio.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyTest {
    @Test fun onlyPickedMediaIsOpened() {
        assertTrue(Safety.isPickedMedia("content://media/external/video/media/1"))
        listOf("", "http://a/b.mp4", "https://a/b.mp4", "file:///data/data/x", "rtsp://a").forEach {
            assertFalse(it, Safety.isPickedMedia(it))
        }
    }

    @Test fun fontNamesCannotLeaveTheFontFolder() {
        assertTrue(Safety.isFontFileName("Noto Sans.ttf"))
        assertTrue(Safety.isFontFileName("फ़ॉन्ट.OTF"))
        listOf("", "..", "../a.ttf", "a/b.ttf", "a\\b.ttf", "settings.xml").forEach {
            assertFalse(it, Safety.isFontFileName(it))
        }
    }

    @Test fun updatesOnlyFromOwnReleases() {
        val base = "https://github.com/abhishekk94751-max/Video-editing-text-/releases/download/v5/"
        assertTrue(Safety.isOwnDownload(base + "TextStudio.apk"))
        listOf(
            "http://github.com/abhishekk94751-max/video-editing-text-/releases/download/v5/a.apk",
            "https://github.com/someone/else/releases/download/v5/a.apk",
            "https://github.com.evil.example/abhishekk94751-max/video-editing-text-/releases/download/a.apk",
            base + "../../../../other/a.apk",
            base + "a.zip",
        ).forEach { assertFalse(it, Safety.isOwnDownload(it)) }
    }
}
