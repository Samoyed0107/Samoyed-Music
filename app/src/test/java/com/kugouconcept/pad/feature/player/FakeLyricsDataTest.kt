package com.kugouconcept.pad.feature.player

import com.kugouconcept.pad.core.model.FakeMusicData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeLyricsDataTest {
    @Test
    fun knownSong_hasReadableLinesAroundCurrentLine() {
        val lyrics = FakeLyricsData.forSong("song-001")
        val preview = lyrics.selectionAt(92_000L)

        assertTrue(preview.lines.size >= 7)
        assertTrue(preview.currentLineIndex > 0)
        assertTrue(preview.currentLineIndex < preview.lines.lastIndex)
        assertTrue(preview.lines.all { it.text.isNotBlank() })
        assertSame(lyrics.lines, preview.lines)
    }

    @Test
    fun everyFakeSong_hasDeterministicDedicatedLyrics() {
        FakeMusicData.songs.forEach { song ->
            assertTrue(FakeLyricsData.hasLyricsFor(song.id))
            assertEquals(
                FakeLyricsData.forSong(song.id),
                FakeLyricsData.forSong(song.id),
            )
        }
    }

    @Test
    fun selectionAt_usesPlayerPositionAndAlwaysReturnsAValidIndex() {
        val lyrics = FakeLyricsData.forSong("song-001")

        assertEquals(0, lyrics.selectionAt(-1L).currentLineIndex)
        assertEquals(3, lyrics.selectionAt(92_000L).currentLineIndex)
        assertEquals(lyrics.lines.lastIndex, lyrics.selectionAt(Long.MAX_VALUE).currentLineIndex)
    }

    @Test
    fun lyricWindow_keepsCurrentLineVisibleAtBothEdges() {
        assertEquals(0..4, lyricWindowIndices(7, 0, 5))
        assertEquals(2..6, lyricWindowIndices(7, 6, 5))
        assertTrue(3 in lyricWindowIndices(7, 3, 5))
    }

    @Test
    fun unknownSong_usesDeterministicFallback() {
        assertEquals(
            FakeLyricsData.forSong("unknown-a"),
            FakeLyricsData.forSong("unknown-b"),
        )
    }
}
