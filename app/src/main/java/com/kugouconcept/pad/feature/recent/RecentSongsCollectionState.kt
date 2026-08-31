package com.kugouconcept.pad.feature.recent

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
    val entries: List<RecentSongEntry> = FakeRecentPlaybackData.songEntries,
    val search: CollectionSearchState = CollectionSearchState(),
    val selectedSortOptionId: String = recentSongSortOptions.first().id,
    val selection: CollectionSelectionState<String> = CollectionSelectionState(),
    val pendingRemovalIds: List<String> = emptyList(),
) {
    val sortState: CollectionSortState
        get() = CollectionSortState.create(recentSongSortOptions, selectedSortOptionId)

    val sortedEntries: List<RecentSongEntry>
        get() = sortCollectionItems(entries, sortState, recentSongSortOptions)

    val searchResults: CollectionSearchResults<RecentSongEntry>
        get() = filterCollectionSearchItems(
            sortedEntries.map { entry ->
                CollectionSearchItem(
                    id = entry.historyEntryId,
                    title = entry.song.title,
                    artist = entry.song.artist,
                    value = entry,
                )
            },
            search,
        )

    val displayedEntries: List<RecentSongEntry>
        get() = searchResults.items.map { it.item.value }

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

    fun toggleSelectAll(): RecentSongsCollectionState {
        val ids = sortedEntries.map(RecentSongEntry::historyEntryId)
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

    fun confirmRemoval(): RecentSongsCollectionState {
        if (pendingRemovalIds.isEmpty()) return this
        val removed = pendingRemovalIds.toSet()
        val remaining = entries.filterNot { it.historyEntryId in removed }
        return copy(
            entries = remaining,
            selection = selection.reconcile(remaining.map(RecentSongEntry::historyEntryId)),
            pendingRemovalIds = emptyList(),
        )
    }

    fun removeHistoryEntries(historyEntryIds: Collection<String>): RecentSongsCollectionState {
        val removed = historyEntryIds.toSet()
        if (removed.isEmpty()) return this
        val remaining = entries.filterNot { it.historyEntryId in removed }
        return copy(
            entries = remaining,
            selection = selection.reconcile(remaining.map(RecentSongEntry::historyEntryId)),
            pendingRemovalIds = emptyList(),
        )
    }
}
