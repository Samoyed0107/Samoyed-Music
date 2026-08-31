package com.kugouconcept.pad.feature.favorite

import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.CollectionSearchItem
import com.kugouconcept.pad.feature.library.components.CollectionSearchResults
import com.kugouconcept.pad.feature.library.components.CollectionSearchState
import com.kugouconcept.pad.feature.library.components.CollectionSelectionState
import com.kugouconcept.pad.feature.library.components.CollectionSongSortProjection
import com.kugouconcept.pad.feature.library.components.CollectionSortOption
import com.kugouconcept.pad.feature.library.components.CollectionSortState
import com.kugouconcept.pad.feature.library.components.SongCollectionSortContext
import com.kugouconcept.pad.feature.library.components.collectionSongSortSpec
import com.kugouconcept.pad.feature.library.components.deterministicStage1PlayCount
import com.kugouconcept.pad.feature.library.components.filterCollectionSearchItems
import com.kugouconcept.pad.feature.library.components.sortCollectionItems

internal val favoriteSongSortSpec = collectionSongSortSpec(
    context = SongCollectionSortContext.Favorites,
    projection = CollectionSongSortProjection(
        stableId = Song::id,
        title = Song::title,
        artist = Song::artist,
        playCount = { song -> deterministicStage1PlayCount(song.id) },
    ),
)

internal val favoriteSongSortOptions: List<CollectionSortOption<Song>> = favoriteSongSortSpec.options

data class FavoriteSongsCollectionState(
    val search: CollectionSearchState = CollectionSearchState(),
    val selectedSortOptionId: String = favoriteSongSortOptions.first().id,
    val selection: CollectionSelectionState<String> = CollectionSelectionState(),
    val pendingRemovalIds: List<String> = emptyList(),
) {
    val sortState: CollectionSortState
        get() = CollectionSortState.create(favoriteSongSortOptions, selectedSortOptionId)

    fun sortedSongs(songs: List<Song>): List<Song> =
        sortCollectionItems(songs, sortState, favoriteSongSortOptions)

    fun searchResults(songs: List<Song>): CollectionSearchResults<Song> =
        filterCollectionSearchItems(
            sortedSongs(songs).map { song ->
                CollectionSearchItem(song.id, song.title, song.artist, song)
            },
            search,
        )

    fun displayedSongs(songs: List<Song>): List<Song> =
        searchResults(songs).items.map { it.item.value }

    fun activateSearch(): FavoriteSongsCollectionState = copy(
        search = search.activate(),
        selection = selection.exit(),
    )

    fun updateSearchQuery(query: String): FavoriteSongsCollectionState =
        copy(search = search.updateQuery(query))

    fun cancelSearch(): FavoriteSongsCollectionState = copy(search = search.cancel())

    fun selectSort(optionId: String): FavoriteSongsCollectionState {
        val next = sortState.select(optionId, favoriteSongSortOptions)
        return copy(selectedSortOptionId = next.selectedOptionId)
    }

    fun enterSelection(): FavoriteSongsCollectionState = copy(
        search = search.cancel(),
        selection = selection.enter(),
    )

    fun exitSelection(): FavoriteSongsCollectionState = copy(selection = selection.exit())

    fun toggleSelection(songId: String): FavoriteSongsCollectionState =
        copy(selection = selection.toggle(songId))

    fun toggleSelectAll(songs: List<Song>): FavoriteSongsCollectionState {
        val ids = sortedSongs(songs).map(Song::id)
        return copy(
            selection = if (selection.isAllSelected(ids)) {
                selection.deselectAll()
            } else {
                selection.selectAll(ids)
            },
        )
    }

    fun requestRemoval(): FavoriteSongsCollectionState = if (selection.hasSelection) {
        copy(pendingRemovalIds = selection.selectedIds)
    } else {
        this
    }

    fun cancelRemoval(): FavoriteSongsCollectionState = copy(pendingRemovalIds = emptyList())

    fun reconcileSongs(authoritativeSongs: List<Song>): FavoriteSongsCollectionState = copy(
        selection = selection.reconcile(authoritativeSongs.map(Song::id)),
        pendingRemovalIds = pendingRemovalIds.filter { pendingId ->
            authoritativeSongs.any { it.id == pendingId }
        },
    )

    fun confirmRemoval(): FavoriteSongsCollectionState {
        if (pendingRemovalIds.isEmpty()) return this
        return copy(
            selection = selection.exit(),
            pendingRemovalIds = emptyList(),
        )
    }
}
