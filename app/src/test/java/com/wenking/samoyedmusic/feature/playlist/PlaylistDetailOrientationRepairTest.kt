package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistDetailOrientationRepairTest {
    private val saverScope = object : SaverScope {
        override fun canBeSaved(value: Any): Boolean = true
    }

    @Test
    fun presentationSaverRestoresSearchAndSortOnly() {
        val state = PlaylistDetailPresentationState.create()
        state.searchState.value = CollectionSearchState(isActive = true, query = "jay")
        state.selectedSortOptionId.value = "song_name"

        val saved = with(PlaylistDetailPresentationState.Saver) {
            with(saverScope) { save(state) }
        }
        val restored = requireNotNull(
            PlaylistDetailPresentationState.Saver.restore(requireNotNull(saved)),
        )

        assertTrue(restored.searchState.value.isActive)
        assertEquals("jay", restored.searchState.value.query)
        assertEquals("song_name", restored.selectedSortOptionId.value)
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun lazyListSaverRestoresScrollPosition() {
        val original = LazyListState(
            firstVisibleItemIndex = 7,
            firstVisibleItemScrollOffset = 39,
        )
        val saver = LazyListState.Saver as Saver<LazyListState, Any>
        val saved = with(saver) {
            with(saverScope) { save(original) }
        }
        val restored = requireNotNull(saver.restore(requireNotNull(saved)))

        assertEquals(7, restored.firstVisibleItemIndex)
        assertEquals(39, restored.firstVisibleItemScrollOffset)
    }

    @Test
    fun actualFavoritesRouteHoistsPresentationAcrossLoadingContentProjection() {
        val route = source("core/navigation/KcpNavHost.kt")
            .substringAfter("composable(AppDestination.Favorites.route) {")
            .substringBefore("composable(AppDestination.LocalDownload.route)")

        val ownerIndex = route.indexOf("rememberPlaylistDetailPresentationState(favoritesPresentationScope)")
        val membershipBranchIndex = route.indexOf("when (membershipState)")
        val screenIndex = route.indexOf("PlaylistDetailScreen(")

        assertTrue(ownerIndex >= 0)
        assertTrue(membershipBranchIndex > ownerIndex)
        assertTrue(screenIndex > membershipBranchIndex)
        assertTrue(route.contains("presentationState = favoritesPresentationState"))
        assertTrue(route.contains("listState = favoritesListState"))
    }

    @Test
    fun sharedPlaylistRouteScopesPresentationByPlaylistIdentity() {
        val route = source("core/navigation/KcpNavHost.kt")
            .substringAfter("composable(AppDestination.PlaylistDetail.route) { entry ->")
            .substringBefore("composable(AppDestination.AlbumDetail.route)")

        assertTrue(route.contains("val playlistPresentationScope = \"playlist:"))
        assertTrue(route.contains("playlistId.orEmpty()"))
        assertTrue(route.contains("rememberPlaylistDetailPresentationState(playlistPresentationScope)"))
        assertTrue(route.contains("rememberPlaylistDetailListState(playlistPresentationScope)"))
        assertTrue(route.countOccurrences("presentationState = playlistPresentationState") >= 4)
        assertTrue(route.countOccurrences("listState = playlistListState") >= 4)
    }

    @Test
    fun destructiveAndPendingAuthorityRemainTransientInScreen() {
        val screen = source("feature/playlist/PlaylistDetailScreen.kt")
        val owner = source("feature/playlist/PlaylistDetailPresentationState.kt")

        assertTrue(screen.contains("var selectionState by remember(detail.id)"))
        assertTrue(screen.contains("var interactionState by remember(detail.id)"))
        assertTrue(screen.contains("var downloadQualityRetry by remember(detail.id)"))
        assertFalse(owner.contains("CollectionSelectionState"))
        assertFalse(owner.contains("PlaylistInteractionState"))
        assertFalse(owner.contains("PlaylistDownloadRequest"))
        assertFalse(owner.contains("SongActionRequest"))
    }

    private fun source(relativePath: String): String =
        File("src/main/java/com/wenking/samoyedmusic", relativePath).readText()

    private fun String.countOccurrences(needle: String): Int =
        windowed(needle.length).count { it == needle }
}
