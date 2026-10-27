package com.wenking.samoyedmusic.feature.favorite

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSortAvailability
import com.wenking.samoyedmusic.feature.localmusic.Stage1DownloadLibraryState
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesClosureTest {
    @Test
    fun recreationRestoresPresentationOnlyAndDiscardsOldDeletionTargets() {
        val restored = FavoriteSongsCollectionState.Saver.restore(
            listOf("true", "dream", "song_name"),
        )!!
        assertTrue(restored.search.isActive)
        assertEquals("dream", restored.search.query)
        assertEquals("song_name", restored.selectedSortOptionId)
        assertFalse(restored.selection.isActive)
        assertTrue(restored.selection.selectedIds.isEmpty())
        assertTrue(restored.pendingRemovalIds.isEmpty())
        assertEquals(
            favoriteSongSortOptions.first().id,
            FavoriteSongsCollectionState.Saver.restore(listOf("false", "", "invalid_sort"))!!.selectedSortOptionId,
        )
    }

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
    fun songsSortOptionsMatchFrozenFavoriteDimensionsWithUnavailableCustomSort() {
        assertEquals(
            listOf("source_order", "song_name", "artist_name", "custom"),
            favoriteSongSortOptions.map { it.id },
        )
        assertEquals(
            listOf("收藏时间", "歌曲名", "歌手名", "自定义排序"),
            favoriteSongSortOptions.map { it.label },
        )
        val custom = favoriteSongSortOptions.last()
        assertEquals(CollectionSortAvailability.FutureUnavailable, custom.availability)
        assertEquals("当前版本暂不支持", custom.supportingText)
        assertFalse(custom.isSelectable)
        assertEquals("source_order", FavoriteSongsCollectionState().selectSort("custom").selectedSortOptionId)
        val sorted = FavoriteSongsCollectionState().selectSort("song_name").sortedSongs(FakeFavoritesData.songs)
        assertEquals(
            sorted.map { it.title }.sortedWith(String.CASE_INSENSITIVE_ORDER),
            sorted.map { it.title },
        )
    }

    @Test
    fun selectionPolicyKeepsDownloadEntryAvailableForHonestConfirmationState() {
        val downloadLibrary = Stage1DownloadLibraryState(emptyList())
        val selected = FakeFavoritesData.songs.take(2)
        val enabledPolicy = favoriteStage1SelectionPolicy(downloadLibrary.planDownloads(selected).selectedCount > 0)
        assertEquals(
            listOf(
                CollectionSelectionActionId.PlayNext,
                CollectionSelectionActionId.Download,
                CollectionSelectionActionId.AddTo,
                CollectionSelectionActionId.RemoveFavorite,
            ),
            enabledPolicy.actions.map { it.id },
        )
        assertTrue(
            enabledPolicy.actions
                .first { it.id == CollectionSelectionActionId.Download }
                .available,
        )
        assertTrue(
            enabledPolicy.actions
                .first { it.id == CollectionSelectionActionId.AddTo }
                .available,
        )

        downloadLibrary.completeDownloads(selected)
        assertTrue(
            favoriteStage1SelectionPolicy(downloadLibrary.planDownloads(selected).selectedCount > 0).actions
                .first { it.id == CollectionSelectionActionId.Download }
                .available,
        )
        assertTrue(downloadLibrary.planDownloads(selected).isAllDownloaded)
    }

    @Test
    fun changingViewSortDoesNotRewritePlaybackQueueOrSourceMembership() {
        val source = FakeFavoritesData.songs
        val player = FakePlayerController(source, initialQueueIndex = 2, initiallyPlaying = true)
        val playbackBefore = player.state

        val displayed = FavoriteSongsCollectionState()
            .selectSort("artist_name")
            .sortedSongs(source)

        assertEquals(playbackBefore, player.state)
        assertEquals(source, FakeFavoritesData.songs)
        assertEquals(source.map { it.id }.toSet(), displayed.map { it.id }.toSet())
    }

    @Test
    fun selectionDownloadAddsOnlyMissingWithoutChangingFavoritesOrPlayback() {
        val sourceBefore = FakeFavoritesData.songs.toList()
        val selected = sourceBefore.take(3).mapIndexed { index, song ->
            song.copy(
                id = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Song,
                    "favorite-download-$index",
                ).canonicalId(),
            )
        }
        val downloadLibrary = Stage1DownloadLibraryState(emptyList())
        downloadLibrary.completeDownload(selected.first())
        val player = FakePlayerController(sourceBefore, initialQueueIndex = 1, initiallyPlaying = true)
        val playbackBefore = player.state

        val plan = downloadLibrary.planDownloads(selected)
        assertEquals(selected.drop(1).map { it.id }, plan.eligibleMissingSongs.map { it.id })
        assertEquals(setOf(selected.first().id), downloadLibrary.managedSongIds)
        assertEquals(2, downloadLibrary.confirmDownloads(plan))
        assertEquals(selected.mapTo(linkedSetOf()) { it.id }, downloadLibrary.managedSongIds)
        assertEquals(sourceBefore, FakeFavoritesData.songs)
        assertEquals(playbackBefore, player.state)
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

    @Test
    fun favoriteVideoRowPresentationKeepsCanonicalMetadataTruthfulAndNonClickable() {
        val canonicalId = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Video,
            "favorite-row-canonical",
        ).canonicalId()
        val canonical = FavoriteVideoRecord(
            id = canonicalId,
            title = "Canonical row",
            artistDisplayName = null,
            durationMs = null,
            artworkIdentity = null,
        )
        val legacy = FavoriteVideoRecord(
            id = "favorite-video-legacy-row",
            title = "Legacy row",
            artistDisplayName = "Legacy artist",
            durationMs = 65_000L,
            artworkIdentity = "legacy-artwork",
        )

        assertEquals("", favoriteVideoArtistLabel(canonical))
        assertNull(favoriteVideoDurationLabel(canonical))
        assertEquals(canonicalId, favoriteVideoArtworkPresentationSeed(canonical))
        assertFalse(favoriteVideoRowCanNavigate(canonical))

        assertEquals("Legacy artist", favoriteVideoArtistLabel(legacy))
        assertEquals("1:05", favoriteVideoDurationLabel(legacy))
        assertEquals("legacy-artwork", favoriteVideoArtworkPresentationSeed(legacy))
        assertTrue(favoriteVideoRowCanNavigate(legacy))
    }
}
