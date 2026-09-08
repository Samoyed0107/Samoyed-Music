package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.feature.library.components.CollectionSearchItem
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchResults
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchState
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionState
import com.wenking.samoyedmusic.feature.library.components.CollectionSongSortProjection
import com.wenking.samoyedmusic.feature.library.components.CollectionSortOption
import com.wenking.samoyedmusic.feature.library.components.CollectionSortState
import com.wenking.samoyedmusic.feature.library.components.SongCollectionSortContext
import com.wenking.samoyedmusic.feature.library.components.collectionSongSortSpec
import com.wenking.samoyedmusic.feature.library.components.deterministicStage1PlayCount
import com.wenking.samoyedmusic.feature.library.components.filterCollectionSearchItems
import com.wenking.samoyedmusic.feature.library.components.sortCollectionItems

internal val recentSongSortSpec = collectionSongSortSpec(
    context = SongCollectionSortContext.Recent,
    projection = CollectionSongSortProjection(
        stableId = RecentSongEntry::historyEntryId,
        title = { entry -> entry.song.title },
        artist = { entry -> entry.song.artist },
        playCount = { entry -> deterministicStage1PlayCount(entry.historyEntryId) },
    ),
)

internal val recentSongSortOptions: List<CollectionSortOption<RecentSongEntry>> = recentSongSortSpec.options

data class RecentSongsCollectionState(
    val search: CollectionSearchState = CollectionSearchState(),
    val selectedSortOptionId: String = recentSongSortOptions.first().id,
    val selection: CollectionSelectionState<String> = CollectionSelectionState(),
    val pendingRemovalIds: List<String> = emptyList(),
) {
    val sortState: CollectionSortState
        get() = CollectionSortState.create(recentSongSortOptions, selectedSortOptionId)

    fun sortedEntries(entries: List<RecentSongEntry>): List<RecentSongEntry> =
        sortCollectionItems(entries, sortState, recentSongSortOptions)

    fun searchResults(entries: List<RecentSongEntry>): CollectionSearchResults<RecentSongEntry> =
        filterCollectionSearchItems(
            sortedEntries(entries).map { entry ->
                CollectionSearchItem(
                    id = entry.historyEntryId,
                    title = entry.song.title,
                    artist = entry.song.artist,
                    value = entry,
                )
            },
            search,
        )

    fun displayedEntries(entries: List<RecentSongEntry>): List<RecentSongEntry> =
        searchResults(entries).items.map { it.item.value }

    fun activateSearch(): RecentSongsCollectionState = copy(
        search = search.activate(),
        selection = selection.exit(),
    )

    fun updateSearchQuery(query: String): RecentSongsCollectionState =
        copy(search = search.updateQuery(query))

    fun cancelSearch(): RecentSongsCollectionState = copy(search = search.cancel())

    fun selectSort(optionId: String): RecentSongsCollectionState {
        val next = sortState.select(optionId, recentSongSortOptions)
        return copy(selectedSortOptionId = next.selectedOptionId)
    }

    fun enterSelection(): RecentSongsCollectionState = copy(
        search = search.cancel(),
        selection = selection.enter(),
    )

    fun exitSelection(): RecentSongsCollectionState = copy(selection = selection.exit())

    fun toggleSelection(historyEntryId: String): RecentSongsCollectionState =
        copy(selection = selection.toggle(historyEntryId))

    fun toggleSelectAll(entries: List<RecentSongEntry>): RecentSongsCollectionState {
        val ids = sortedEntries(entries).map(RecentSongEntry::historyEntryId)
        return copy(
            selection = if (selection.isAllSelected(ids)) {
                selection.deselectAll()
            } else {
                selection.selectAll(ids)
            },
        )
    }

    fun requestRemoval(): RecentSongsCollectionState = if (selection.hasSelection) {
        copy(pendingRemovalIds = selection.selectedIds)
    } else {
        this
    }

    fun cancelRemoval(): RecentSongsCollectionState = copy(pendingRemovalIds = emptyList())

    fun completeRemoval(): RecentSongsCollectionState = copy(
        selection = selection.deselectAll(),
        pendingRemovalIds = emptyList(),
    )

    fun reconcileEntries(entries: List<RecentSongEntry>): RecentSongsCollectionState = copy(
        selection = selection.reconcile(entries.map(RecentSongEntry::historyEntryId)),
        pendingRemovalIds = pendingRemovalIds.filter { pendingId ->
            entries.any { it.historyEntryId == pendingId }
        },
    )
}
