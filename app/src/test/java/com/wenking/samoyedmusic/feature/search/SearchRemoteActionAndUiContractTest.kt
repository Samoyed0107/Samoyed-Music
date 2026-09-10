package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRemoteActionAndUiContractTest {
    @Test
    fun unresolvedRemoteSearchSong_keepsPlaybackAndQueueActionsButNotDownload() {
        val song = unresolvedSong()
        val result = SearchSongResult(song.id, song, null, null, song.id)
        val playback = searchPlaybackRequest(listOf(result), 0)
        val actions = remoteSongActionRequest(
            song = song,
            context = SongActionContext.Search,
            canDownload = true,
        )

        assertTrue(playback?.queue?.single()?.playbackAccess is PlaybackAccess.Unresolved)
        assertTrue(actions.capabilities.canPlayNext)
        assertTrue(actions.capabilities.canAddToPlaylist)
        assertFalse(actions.capabilities.canDownload)
    }

    @Test
    fun onlySongsUseRemoteRepository_otherSearchCategoriesRemainExplicitFake() {
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchScreen.kt").readText()
        val owner = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchSongStateOwner.kt").readText()
        val uiState = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchUiState.kt").readText()

        assertTrue(owner.contains("defaultSearchRepository()"))
        assertTrue(screen.contains("viewModel()"))
        assertTrue(screen.contains("ensureSubmittedQuery"))
        assertFalse(screen.contains("songStateOwner.reset"))
        assertTrue(screen.contains("FakeSearchAlbumsData.resolve"))
        assertTrue(screen.contains("FakeSearchPlaylistsData.resolve"))
        assertTrue(screen.contains("FakeSearchVideosData.resolve"))
        assertFalse(screen.contains("FakeSearchResultsData.resolve"))
        assertFalse(uiState.contains("FakeSearchResultsData.resolve"))
    }

    private fun unresolvedSong() = Song(
        id = "remote_kugou_song_fixture",
        hash = "ABCDEF",
        title = "Fixture",
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
    )
}
