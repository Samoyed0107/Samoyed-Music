package com.kugouconcept.pad.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeLyricsDataTest {
    @Test
    fun knownSong_hasReadableLinesAroundCurrentLine() {
        val preview = FakeLyricsData.forSong("song-001")

        assertTrue(preview.lines.size >= 3)
        assertTrue(preview.currentLineIndex > 0)
        assertTrue(preview.currentLineIndex < preview.lines.lastIndex)
        assertTrue(preview.lines.all(String::isNotBlank))
    }

    @Test
    fun unknownSong_usesDeterministicFallback() {
        assertEquals(
            FakeLyricsData.forSong("unknown-a"),
            FakeLyricsData.forSong("unknown-b"),
        )
    }
}
