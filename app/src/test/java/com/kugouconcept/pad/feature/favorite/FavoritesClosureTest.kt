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
        assertEquals(listOf("Dream It Possible"), titleState.displayedSongs(FakeFavoritesData.songs).map { it.title })
        assertTrue(titleState.search.isActive)

        val artistState = titleState.updateSearchQuery("delacey")
        assertEquals(listOf("Dream It Possible"), artistState.displayedSongs(FakeFavoritesData.songs).map { it.title })
        assertTrue(artistState.searchResults(FakeFavoritesData.songs).items.single().artistMatchRanges.isNotEmpty())
    }

    @Test
    fun songsSortOptionsMatchFrozenFavoriteDimensionsWithoutCustomSort() {
        assertEquals(
            listOf("collection", "song_name", "artist_name", "play_count"),
            favoriteSongSortOptions.map { it.id },
        )
        assertEquals(
            listOf("收藏时间", "歌曲名", "歌手名", "播放次数"),
            favoriteSongSortOptions.map { it.label },
        )
        assertFalse(favoriteSongSortOptions.any { it.id == "custom" || it.label == "自定义" })
        val sorted = FavoriteSongsCollectionState().selectSort("song_name").sortedSongs(FakeFavoritesData.songs)
        assertEquals(
            sorted.map { it.title }.sortedWith(String.CASE_INSENSITIVE_ORDER),
            sorted.map { it.title },
        )
    }

    @Test
    fun selectionPolicyKeepsDownloadDeferredAndEnablesSharedPlaylistAdd() {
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
        assertTrue(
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
        val confirmed = pending.confirmRemoval()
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
