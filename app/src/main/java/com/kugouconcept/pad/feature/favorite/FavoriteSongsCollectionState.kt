package com.kugouconcept.pad.feature.favorite

import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.CollectionSearchItem
import com.kugouconcept.pad.feature.library.components.CollectionSearchResults
import com.kugouconcept.pad.feature.library.components.CollectionSearchState
import com.kugouconcept.pad.feature.library.components.CollectionSelectionState
import com.kugouconcept.pad.feature.library.components.CollectionSortOption
import com.kugouconcept.pad.feature.library.components.CollectionSortState
import com.kugouconcept.pad.feature.library.components.filterCollectionSearchItems
import com.kugouconcept.pad.feature.library.components.sortCollectionItems

internal val favoriteSongSortOptions: List<CollectionSortOption<Song>> = listOf(
    CollectionSortOption("collection", "收藏时间", compareBy { 0 }),
    CollectionSortOption(
        "song_name",
        "歌曲名",
        Comparator<Song> { left, right ->
            String.CASE_INSENSITIVE_ORDER.compare(left.title, right.title)
        }.thenBy { it.id },
    ),
    CollectionSortOption(
        "artist_name",
        "歌手名",
        Comparator<Song> { left, right ->
            String.CASE_INSENSITIVE_ORDER.compare(left.artist, right.artist)
        }.thenBy { it.id },
    ),
    CollectionSortOption(
        "play_count",
        "播放次数",
        compareByDescending<Song> { song -> deterministicFavoritePlayCount(song.id) }
            .thenBy(Song::id),
    ),
)

private fun deterministicFavoritePlayCount(songId: String): Int = songId.hashCode().ushr(1) % 1_000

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
