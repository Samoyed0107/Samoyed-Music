package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.remote.RemoteDataError

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLyricsTest {
    @Test
    fun timedLyrics_followPlaybackAndStandardPreviewStaysWithinFrozenRange() {
        val lyrics = PlayerLyricsCatalog.forSong("song-001") as LyricsContent.Timed

        assertEquals(3, lyrics.currentLineIndex(92_000L))
        val fiveLines = lyrics.standardPreview(92_000L, maximumVisibleLines = 5)
        val threeLines = lyrics.standardPreview(92_000L, maximumVisibleLines = 3)

        assertEquals(5, fiveLines.lines.size)
        assertEquals(3, threeLines.lines.size)
        assertEquals("等城市的灯一盏一盏亮起", fiveLines.lines[fiveLines.currentLineIndex!!].text)
        assertTrue(fiveLines.lines.all { it.startPositionMs != null })
    }

    @Test
    fun plainTextLyrics_areStaticAndNeverFabricateTimestampsOrCurrentLine() {
        val lyrics = PlayerLyricsCatalog.forSong("song-007")
        assertTrue(lyrics is LyricsContent.PlainText)

        val preview = lyrics.standardPreview(200_000L, maximumVisibleLines = 5)

        assertEquals(5, preview.lines.size)
        assertNull(preview.currentLineIndex)
        assertTrue(preview.lines.all { it.startPositionMs == null })
    }

    @Test
    fun standardAndImmersivePresentation_shareTruthfulErrorState() {
        val error = PlayerLyricsLoadState.Error("song-error", RemoteDataError.Network)

        assertEquals("歌词加载失败，请稍后重试", standardLyricsPresentationMessage(error))
        assertEquals("歌词加载失败，请稍后重试", immersiveLyricsPresentationMessage(error))
        assertEquals(standardLyricsPresentationMessage(error), immersiveLyricsPresentationMessage(error))
    }

    @Test
    fun successfulNone_remainsDistinctFromErrorPresentation() {
        val none = PlayerLyricsLoadState.Content("song-none", LyricsContent.None)
        val error = PlayerLyricsLoadState.Error("song-none", RemoteDataError.Network)

        assertEquals("暂无歌词", standardLyricsPresentationMessage(none))
        assertEquals("歌词加载失败，请稍后重试", standardLyricsPresentationMessage(error))
    }

    @Test
    fun presentedTimedLyrics_preserveOptionalRomanization() {
        val presented = TimedLyricLine(
            text = "世界",
            startPositionMs = 1_000L,
            romanization = "shi jie",
        ).toPresented(sourceIndex = 2)

        assertEquals("shi jie", presented.romanization)
    }

    @Test
    fun missingAndUnknownLyrics_useTruthfulNoneState() {
        assertEquals(LyricsContent.None, PlayerLyricsCatalog.forSong("song-008"))
        assertEquals(LyricsContent.None, PlayerLyricsCatalog.forSong("unknown-song"))
        assertTrue(
            PlayerLyricsCatalog.forSong("unknown-song")
                .standardPreview(0L, maximumVisibleLines = 5)
                .lines
                .isEmpty(),
        )
    }

    @Test
    fun manualBrowseDoesNotSeekUntilCandidateIsExplicitlyActivated() {
        val lyrics = PlayerLyricsCatalog.forSong("song-001") as LyricsContent.Timed
        val browsing = LyricsBrowseSession().browse(candidateLineIndex = 4, lineCount = lyrics.lines.size)

        assertTrue(browsing.isBrowsing)
        assertEquals(4, browsing.candidateLineIndex)
        assertEquals(120_000L, browsing.activateCandidate(lyrics)?.positionMs)
    }

    @Test
    fun returnToRealtimeCancelsBrowseWithoutProducingSeekRequest() {
        val lyrics = PlayerLyricsCatalog.forSong("song-001") as LyricsContent.Timed
        val returned = LyricsBrowseSession()
            .browse(candidateLineIndex = 4, lineCount = lyrics.lines.size)
            .returnToRealtime()

        assertFalse(returned.isBrowsing)
        assertNull(returned.candidateLineIndex)
        assertNull(returned.activateCandidate(lyrics))
    }

    @Test
    fun lyricWindow_keepsCurrentLineVisibleAtBothEdges() {
        assertEquals(0..4, lyricWindowIndices(7, 0, 5))
        assertEquals(2..6, lyricWindowIndices(7, 6, 5))
        assertTrue(3 in lyricWindowIndices(7, 3, 5))
    }
}
