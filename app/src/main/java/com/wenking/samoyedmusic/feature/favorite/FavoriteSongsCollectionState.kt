package com.wenking.samoyedmusic.feature.favorite

import androidx.compose.runtime.saveable.Saver
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchItem
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchResults
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchState
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionState
import com.wenking.samoyedmusic.feature.library.components.CollectionSongSortProjection
import com.wenking.samoyedmusic.feature.library.components.CollectionSortOption
import com.wenking.samoyedmusic.feature.library.components.CollectionSortState
import com.wenking.samoyedmusic.feature.library.components.SongCollectionSortContext
import com.wenking.samoyedmusic.feature.library.components.collectionSongSortSpec
import com.wenking.samoyedmusic.feature.library.components.filterCollectionSearchItems
import com.wenking.samoyedmusic.feature.library.components.sortCollectionItems

internal val favoriteSongSortSpec = collectionSongSortSpec(
    context = SongCollectionSortContext.Favorites,
    projection = CollectionSongSortProjection(
        stableId = Song::id,
        title = Song::title,
        artist = Song::artist,
    ),
)

internal val favoriteSongSortOptions: List<CollectionSortOption<Song>> = favoriteSongSortSpec.options

data class FavoriteSongsCollectionState(
    val search: CollectionSearchState = CollectionSearchState(),
    val selectedSortOptionId: String = favoriteSongSortOptions.first().id,
    val selection: CollectionSelectionState<String> = CollectionSelectionState(),
    val pendingRemovalIds: List<String> = emptyList(),
) {
    companion object {
        // Neither selection nor a pending destructive confirmation survives recreation.
        val Saver: Saver<FavoriteSongsCollectionState, List<String>> = Saver(
            save = { listOf(it.search.isActive.toString(), it.search.query, it.selectedSortOptionId) },
            restore = { saved ->
                FavoriteSongsCollectionState(
                    search = CollectionSearchState(saved.getOrNull(0) == "true", saved.getOrNull(1).orEmpty()),
                    selectedSortOptionId = saved.getOrNull(2)
                        ?.takeIf { id -> favoriteSongSortOptions.any { it.id == id } }
                        ?: favoriteSongSortOptions.first().id,
                )
            },
        )
    }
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
