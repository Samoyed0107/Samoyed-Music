package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h1600dp")
class SearchLiteCategoryActionSemanticsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun liteAlbumRowWithNullActionHasNoClickableSemantics() {
        compose.setContent {
            SearchResultsAlbums(
                submittedQuery = "Q",
                results = SearchAlbumResults(
                    1,
                    listOf(SearchAlbumResult("960399", "Lite Album", "Artist")),
                ),
                onAlbumClick = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        compose.onNodeWithText("Lite Album").assertExists()
        compose.onAllNodes(hasClickAction(), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun litePlaylistRowWithNullActionHasNoClickableOrOpenDetailSemantics() {
        compose.setContent {
            SearchResultsPlaylists(
                submittedQuery = "Q",
                results = listOf(playlist("Lite Playlist")),
                onPlaylistClick = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        compose.onNodeWithText("Lite Playlist").assertExists()
        compose.onAllNodes(hasClickAction(), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun liteVideoRowWithNullActionHasNoClickableSemantics() {
        compose.setContent {
            SearchResultsVideos(
                submittedQuery = "Q",
                results = SearchVideoResults(1, listOf(video("117613", "Lite MV"))),
                onCanonicalVideoClick = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        compose.onNodeWithText("Lite MV").assertExists()
        compose.onAllNodes(hasClickAction(), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun existingStandardAlbumCallbackRemainsExecutable() {
        var albumCalls = 0
        compose.setContent {
            SearchResultsAlbums(
                submittedQuery = "Q",
                results = SearchAlbumResults(
                    1,
                    listOf(SearchAlbumResult("standard-album", "Standard Album", "Artist")),
                ),
                onAlbumClick = { albumCalls += 1 },
                modifier = Modifier.fillMaxSize(),
            )
        }
        compose.onAllNodes(hasClickAction(), useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodes(hasClickAction(), useUnmergedTree = true)[0].performClick()
        assertEquals(1, albumCalls)
    }

    @Test
    fun existingStandardPlaylistCallbackRemainsExecutable() {
        var playlistCalls = 0
        compose.setContent {
            SearchResultsPlaylists(
                submittedQuery = "Q",
                results = listOf(playlist("Standard Playlist")),
                onPlaylistClick = { playlistCalls += 1 },
                modifier = Modifier.fillMaxSize(),
            )
        }
        compose.onAllNodes(hasClickAction(), useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodes(hasClickAction(), useUnmergedTree = true)[0].performClick()
        assertEquals(1, playlistCalls)
    }

    @Test
    fun existingStandardVideoCallbackRemainsExecutable() {
        var videoCalls = 0
        compose.setContent {
            SearchResultsVideos(
                submittedQuery = "Q",
                results = SearchVideoResults(1, listOf(video("standard-video", "Standard MV"))),
                onCanonicalVideoClick = { videoCalls += 1 },
                modifier = Modifier.fillMaxSize(),
            )
        }
        compose.onAllNodes(hasClickAction(), useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodes(hasClickAction(), useUnmergedTree = true)[0].performClick()
        assertEquals(1, videoCalls)
    }

    private fun playlist(title: String) = SearchPlaylistResult(
        playlist = PlaylistSummary(
            id = "lite-public-search-specialid:6409645",
            title = title,
            songCount = 12,
            description = null,
            origin = PlaylistOrigin.SearchResults,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        creator = null,
        playCount = 42L,
    )

    private fun video(nativeId: String, title: String) = SearchVideoResult(
        video = Video(
            remoteRef = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Video,
                nativeId,
            ),
            title = title,
            durationMs = 1_000L,
        ),
    )
}
