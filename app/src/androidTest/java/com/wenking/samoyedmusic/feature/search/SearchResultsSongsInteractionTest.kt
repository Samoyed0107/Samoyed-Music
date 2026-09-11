package com.wenking.samoyedmusic.feature.search

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SearchResultsSongsInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun artistAffordanceClick_navigatesWithoutPlayingSongRow() {
        var artistClicks = 0
        var playbackClicks = 0
        setResultsContent(
            result = searchResult(validArtistRef()),
            onPlayResult = { playbackClicks += 1 },
            onArtistClick = { artistClicks += 1 },
        )

        composeRule.onNodeWithContentDescription("打开歌手周杰伦").performClick()

        composeRule.runOnIdle {
            assertEquals(1, artistClicks)
            assertEquals(0, playbackClicks)
        }
    }

    @Test
    fun songRowBodyClick_playsWithoutNavigatingArtist() {
        var artistClicks = 0
        var playbackClicks = 0
        setResultsContent(
            result = searchResult(validArtistRef()),
            onPlayResult = { playbackClicks += 1 },
            onArtistClick = { artistClicks += 1 },
        )

        composeRule.onNodeWithContentDescription("播放测试歌曲").performClick()

        composeRule.runOnIdle {
            assertEquals(0, artistClicks)
            assertEquals(1, playbackClicks)
        }
    }

    @Test
    fun missingArtistTarget_keepsArtistPassiveAndSongRowPlayable() {
        var artistClicks = 0
        var playbackClicks = 0
        setResultsContent(
            result = searchResult(artistRef = null),
            onPlayResult = { playbackClicks += 1 },
            onArtistClick = { artistClicks += 1 },
        )

        composeRule.onNodeWithContentDescription("打开歌手周杰伦").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("播放测试歌曲").performClick()

        composeRule.runOnIdle {
            assertEquals(0, artistClicks)
            assertEquals(1, playbackClicks)
        }
    }

    private fun setResultsContent(
        result: SearchSongResult,
        onPlayResult: (Int) -> Unit,
        onArtistClick: (ArtistRef) -> Unit,
    ) {
        composeRule.setContent {
            KugouConceptTheme {
                SearchResultsSongs(
                    submittedQuery = "周杰伦",
                    results = SearchSongResults(totalCount = 1, songs = listOf(result)),
                    playerState = idlePlayerState(),
                    onPlayAll = {},
                    onPlayResult = onPlayResult,
                    onSongActionRequest = {},
                    onArtistClick = onArtistClick,
                )
            }
        }
    }

    private fun validArtistRef(): ArtistRef = ArtistRef(
        id = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Artist,
            nativeId = "3520",
        ).canonicalId(),
        name = "周杰伦",
    )

    private fun searchResult(artistRef: ArtistRef?): SearchSongResult {
        val song = Song(
            id = RemoteCatalogRef(
                provider = RemoteCatalogProvider.Kugou,
                entityKind = RemoteCatalogEntityKind.Song,
                nativeId = "32100650",
            ).canonicalId(),
            hash = "B3A52A7A958BF0AED0EBFBA2E9A818B7",
            title = "测试歌曲",
            artist = "周杰伦",
            album = "测试专辑",
            artworkUrl = null,
            durationMs = 180_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
            artistRef = artistRef,
        )
        return SearchSongResult(
            id = song.id,
            song = song,
            albumTitle = song.album,
            qualityLabel = null,
            artworkIdentity = song.id,
        )
    }

    private fun idlePlayerState(): PlayerUiState = PlayerUiState(
        queueEntries = emptyList(),
        currentQueueIndex = -1,
        isPlaying = false,
        positionMs = 0L,
        durationMs = 0L,
        bufferedPositionMs = 0L,
        playbackMode = PlaybackMode.Sequential,
        playbackPhase = PlaybackPhase.Idle,
        playbackError = null,
        hasPrevious = false,
        hasNext = false,
        qualityInfo = null,
    )
}
