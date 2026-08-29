package com.kugouconcept.pad.feature.favorite

import com.kugouconcept.pad.feature.library.components.CollectionSelectionActionId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesClosureTest {
    @Test
    fun categoryOrderAndManagementBoundaryMatchFrozenContract() {
        assertEquals(
            listOf("歌曲", "歌手", "专辑", "视频"),
            FavoriteContentCategory.entries.map(FavoriteContentCategory::label),
        )
        assertTrue(FavoriteContentCategory.Songs.exposesSongManagement)
        assertTrue(
            FavoriteContentCategory.entries
                .filterNot { it == FavoriteContentCategory.Songs }
                .none(FavoriteContentCategory::exposesSongManagement),
        )
    }

    @Test
    fun songsSearchMatchesTitleAndArtistWithoutLeavingLocalSearch() {
        val titleState = FavoriteSongsCollectionState()
            .activateSearch()
            .updateSearchQuery("dream")
        assertEquals(listOf("Dream It Possible"), titleState.displayedSongs.map { it.title })
        assertTrue(titleState.search.isActive)

        val artistState = titleState.updateSearchQuery("delacey")
        assertEquals(listOf("Dream It Possible"), artistState.displayedSongs.map { it.title })
        assertTrue(artistState.searchResults.items.single().artistMatchRanges.isNotEmpty())
    }

    @Test
    fun songsSortOptionsUseOnlyExistingTitleArtistAndCollectionOrder() {
        assertEquals(
            listOf("collection", "song_name", "artist_name"),
            favoriteSongSortOptions.map { it.id },
        )
        val sorted = FavoriteSongsCollectionState().selectSort("song_name").sortedSongs
        assertEquals(
            sorted.map { it.title }.sortedWith(String.CASE_INSENSITIVE_ORDER),
            sorted.map { it.title },
        )
    }

    @Test
    fun selectionPolicyIsPageSpecificAndNonPersistentActionsArePassive() {
        assertEquals(
            listOf(
                CollectionSelectionActionId.PlayNext,
                CollectionSelectionActionId.Download,
                CollectionSelectionActionId.AddTo,
                CollectionSelectionActionId.RemoveFavorite,
            ),
            favoriteStage1SelectionPolicy.actions.map { it.id },
        )
        assertFalse(
            favoriteStage1SelectionPolicy.actions
                .first { it.id == CollectionSelectionActionId.Download }
                .available,
        )
        assertFalse(
            favoriteStage1SelectionPolicy.actions
                .first { it.id == CollectionSelectionActionId.AddTo }
                .available,
        )
    }

    @Test
    fun confirmedFakeRemovalOnlyChangesPageStateAndReconcilesSelection() {
        val original = FakeFavoritesData.songs
        val targetIds = original.take(2).map { it.id }
        val pending = FavoriteSongsCollectionState()
            .enterSelection()
            .toggleSelection(targetIds[0])
            .toggleSelection(targetIds[1])
            .requestRemoval()

        assertEquals(targetIds, pending.pendingRemovalIds)
        assertEquals(original, pending.songs)

        val confirmed = pending.confirmRemoval()
        assertEquals(original.drop(2), confirmed.songs)
        assertTrue(confirmed.selection.selectedIds.isEmpty())
        assertTrue(confirmed.pendingRemovalIds.isEmpty())
        assertEquals(original, FakeFavoritesData.songs)
    }

    @Test
    fun purchasedCatalogIsHonestAndBrowseEntitiesHaveStableIds() {
        assertTrue(FakeFavoritesData.purchasedContentCounts.values.all { it == 0 })
        assertTrue(FakeFavoritesData.purchasedContentCounts.keys.containsAll(FavoriteContentCategory.entries))

        listOf(
            FakeFavoritesData.artists.map(FavoriteArtist::id),
            FakeFavoritesData.albums.map(FavoriteAlbum::id),
            FakeFavoritesData.videos.map(FavoriteVideo::id),
        ).forEach { ids ->
            assertTrue(ids.all(String::isNotBlank))
            assertEquals(ids.size, ids.distinct().size)
        }
    }
}
