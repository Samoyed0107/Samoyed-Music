package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRemoteActionAndUiContractTest {
    @Test
    fun unresolvedPlaybackDoesNotEraseIndependentDownloadRequestability() {
        val song = unresolvedSong()
        val result = SearchSongResult(song.id, song, null, null, song.id)
        val playback = searchPlaybackRequest(listOf(result), 0)
        val actions = remoteSongActionRequest(
            song = song,
            context = SongActionContext.Search,
        )

        assertTrue(playback?.queue?.single()?.playbackAccess is PlaybackAccess.Unresolved)
        assertTrue(actions.capabilities.canPlayNext)
        assertTrue(actions.capabilities.canAddToPlaylist)
        assertTrue(actions.capabilities.canDownload)
    }

    @Test
    fun songsSuggestionsAlbumsPlaylistsAndVideosUseSeparateRemoteOwners() {
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchScreen.kt").readText()
        val owner = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchSongStateOwner.kt").readText()
        val albumOwner = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchAlbumStateOwner.kt").readText()
        val playlistOwner = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchPlaylistStateOwner.kt").readText()
        val videoOwner = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchVideoStateOwner.kt").readText()
        val suggestionOwner = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchSuggestionStateOwner.kt").readText()
        val historyOwner = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchHistoryStateOwner.kt").readText()
        val uiState = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchUiState.kt").readText()
        val activity = File("src/main/java/com/wenking/samoyedmusic/MainActivity.kt").readText()
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()
        val navHost = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()

        assertTrue(owner.contains("defaultSearchRepository()"))
        assertTrue(albumOwner.contains("defaultSearchAlbumRepository()"))
        assertTrue(playlistOwner.contains("defaultSearchPlaylistRepository()"))
        assertTrue(videoOwner.contains("defaultSearchVideoRepository()"))
        assertTrue(suggestionOwner.contains("defaultSearchSuggestionRepository()"))
        assertTrue(suggestionOwner.contains("KugouLiteSearchSuggestionV3RemoteDataSource(appContext)"))
        assertTrue(screen.contains("val songStateOwner: SearchSongStateOwner = viewModel()"))
        assertTrue(screen.contains("val albumStateOwner: SearchAlbumStateOwner = viewModel()"))
        assertTrue(screen.contains("val playlistStateOwner: SearchPlaylistStateOwner = viewModel()"))
        assertTrue(screen.contains("val videoStateOwner: SearchVideoStateOwner = viewModel()"))
        assertTrue(screen.contains("SearchSuggestionStateOwner.factory(LocalContext.current.applicationContext)"))
        assertTrue(historyOwner.contains("class SearchHistoryStateOwner("))
        assertTrue(historyOwner.contains("private val repository: SearchHistoryRepository"))
        assertTrue(activity.contains("SearchHistoryStateOwner.factory(applicationContext)"))
        assertTrue(app.contains("searchHistoryStateOwner: SearchHistoryStateOwner"))
        assertTrue(navHost.contains("searchHistoryStateOwner: SearchHistoryStateOwner"))
        assertTrue(screen.contains("searchHistoryStateOwner: SearchHistoryStateOwner"))
        assertTrue(screen.contains("recentSearches = searchHistoryStateOwner.recentSearches"))
        assertTrue(screen.contains("onClearHistory = searchHistoryStateOwner::clear"))
        assertFalse(screen.contains("SearchHistoryStateOwner = viewModel()"))
        assertFalse(uiState.contains("recentSearches"))
        assertFalse(uiState.contains("initialRecentSearches"))
        assertTrue(screen.contains("albumStateOwner.acceptSubmittedOperation(submittedOperation)"))
        assertTrue(screen.contains("playlistStateOwner.acceptSubmittedOperation(submittedOperation)"))
        assertTrue(screen.contains("videoStateOwner.acceptSubmittedOperation(submittedOperation)"))
        assertTrue(screen.contains("SearchResultCategory.Albums -> albumStateOwner.ensureSubmittedOperation(operation)"))
        assertTrue(screen.contains("SearchResultCategory.Playlists -> playlistStateOwner.ensureSubmittedOperation(operation)"))
        assertTrue(screen.contains("SearchResultCategory.Videos -> videoStateOwner.ensureSubmittedOperation(operation)"))
        assertFalse(screen.contains("dispatchStandardOnlySearchResultCategory("))
        assertFalse(screen.contains("SearchStandardOnlyCapability.SUGGESTIONS"))
        assertTrue(screen.contains("suggestionStateOwner.updateInput("))
        assertTrue(screen.contains("backendPreferenceState.backend,"))
        assertTrue(screen.contains("suggestionStateOwner.activeBackend == backendPreferenceState.backend"))
        assertTrue(screen.contains("onSuggestionClick = { suggestion -> submitSelectedText(suggestion.text) }"))
        assertFalse(screen.contains("suggestion.artistRef"))
        assertFalse(screen.contains("songStateOwner.reset"))
        assertFalse(screen.contains("FakeSearchData"))
        assertFalse(uiState.contains("FakeSearchData"))
        assertFalse(uiState.contains("val suggestions:"))
        assertFalse(screen.contains("FakeSearchAlbumsData.resolve"))
        assertFalse(screen.contains("FakeSearchPlaylistsData.resolve"))
        assertFalse(screen.contains("FakeSearchVideosData.resolve"))
        assertFalse(screen.contains("FakeSearchResultsData.resolve"))
        assertFalse(uiState.contains("FakeSearchResultsData.resolve"))
    }

    @Test
    fun productionSearchNeverRebindsSubmittedOperationWhenPreferenceAuthorityChanges() {
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchScreen.kt").readText()

        assertFalse(screen.contains("state.rebindSubmittedQuery"))
        assertFalse(screen.contains("submittedOperationMatchesPreference"))
        assertTrue(screen.contains("LaunchedEffect(submittedOperation)"))
        assertTrue(screen.contains("submittedOperation?.let(songStateOwner::ensureSubmittedOperation)"))
    }

    @Test
    fun routedLiteRowCannotInheritStandardPlayerHighlightFromBareSongId() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchResultsSongs.kt").readText()

        assertFalse(source.contains("val isCurrentSong = playerState.currentSong?.id == result.song.id"))
        assertTrue(source.contains("isSearchResultCurrentSong("))
    }

    @Test
    fun productionNonSongCallbacksRetriesAndEffectiveCategoryAreFinallyGuarded() {
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchScreen.kt").readText()

        assertTrue(screen.contains("effectiveSearchResultCategoryFor("))
        assertFalse(screen.contains("onAlbumClick = onAlbumClick"))
        assertFalse(screen.contains("onPlaylistClick = onPlaylistClick"))
        assertFalse(screen.contains("onCanonicalVideoClick = onCanonicalVideoClick,"))
        assertFalse(screen.contains("onRetry = { albumStateOwner.retrySubmittedQuery(submittedQuery) }"))
        assertFalse(screen.contains("onRetry = { playlistStateOwner.retrySubmittedQuery(submittedQuery) }"))
        assertFalse(screen.contains("onRetry = { videoStateOwner.retrySubmittedQuery(submittedQuery) }"))
    }

    private fun unresolvedSong() = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "search-fixture",
        ).canonicalId(),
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
