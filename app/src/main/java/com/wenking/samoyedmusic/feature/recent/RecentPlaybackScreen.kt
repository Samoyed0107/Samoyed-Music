package com.wenking.samoyedmusic.feature.recent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPlan
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.localmusic.ManagedBatchDownloadConfirmation
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.localmusic.managedDownloadBatchNotice
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchResults
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionPolicies
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnPolicy
import com.wenking.samoyedmusic.feature.library.components.LibraryCategoryTabs
import com.wenking.samoyedmusic.feature.library.components.LibraryCollectionBackHandler
import com.wenking.samoyedmusic.feature.library.components.LibraryCollectionSearchActivity
import com.wenking.samoyedmusic.feature.library.components.LibraryCollectionRemovalConfirmation
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
import com.wenking.samoyedmusic.feature.library.components.LibraryEmptyState
import com.wenking.samoyedmusic.feature.library.components.LibraryHighlightedMatchText
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryListToolbar
import com.wenking.samoyedmusic.feature.library.components.LibraryMetadataCell
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityBadge
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityCell
import com.wenking.samoyedmusic.feature.library.components.LibraryScopedSearchBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySearchNoResults
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionActionBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRow
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowSelection
import com.wenking.samoyedmusic.feature.library.components.ResponsiveCanonicalCollectionSongTableHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySortPicker
import com.wenking.samoyedmusic.feature.library.components.LibraryToolbarAction
import com.wenking.samoyedmusic.feature.library.components.collectionPickerPresentation
import com.wenking.samoyedmusic.feature.library.components.canonicalResponsiveSongColumnPolicy
import com.wenking.samoyedmusic.feature.library.components.dispatchCollectionSongRowPlayback
import com.wenking.samoyedmusic.feature.library.components.formatLibraryDuration
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.launch
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.SongSourceRemoval
import com.wenking.samoyedmusic.feature.songaction.SongSourceRemovalKind
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest

internal fun recentStage1SelectionPolicy(downloadEnabled: Boolean) = CollectionSelectionPolicies.recent.copy(
    actions = CollectionSelectionPolicies.recent.actions.map { action ->
        when (action.id) {
            CollectionSelectionActionId.Download -> action.copy(available = downloadEnabled)
            else -> action
        }
    },
)

@Composable
fun RecentPlaybackScreen(
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    downloadLibrary: ProductionDownloadLibrary,
    onPlaylistSelected: (PlaylistSummary) -> Unit,
    entries: List<RecentSongEntry>,
    onRemoveHistoryEntries: (Collection<String>) -> Unit,
    modifier: Modifier = Modifier,
    onAlbumSelected: ((RecentAlbumEntry) -> Unit)? = null,
    onVideoSelected: ((RecentVideoEntry) -> Unit)? = null,
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
) {
    var selectedCategory by rememberSaveable { mutableStateOf(RecentPlaybackCategory.Songs) }
    var songsState by remember { mutableStateOf(RecentSongsCollectionState()) }
    var sortExpanded by remember { mutableStateOf(false) }
    val songsVisible = selectedCategory == RecentPlaybackCategory.Songs
    val entryIds = entries.map(RecentSongEntry::historyEntryId)

    LaunchedEffect(entryIds) {
        songsState = songsState.reconcileEntries(entries)
    }

    LibraryCollectionSearchActivity(
        isActive = songsVisible && songsState.search.isActive,
        onActiveChange = onCollectionSearchActiveChange,
    )

    LibraryCollectionBackHandler(
        searchActive = songsVisible && songsState.search.isActive,
        selectionActive = songsVisible && songsState.selection.isActive,
        onCancelSearch = { songsState = songsState.cancelSearch() },
        onExitSelection = { songsState = songsState.exitSelection() },
    )

    if (songsState.pendingRemovalIds.isNotEmpty()) {
        LibraryCollectionRemovalConfirmation(
            title = "从最近播放移除",
            message = "确定移除已选择的 ${songsState.pendingRemovalIds.size} 条当前设备播放历史吗？不会删除媒体文件，也不会清空其他播放记录。",
            confirmLabel = "移除记录",
            onConfirm = {
                onRemoveHistoryEntries(songsState.pendingRemovalIds)
                songsState = songsState.completeRemoval()
            },
            onDismiss = { songsState = songsState.cancelRemoval() },
        )
    }

    Box(modifier.fillMaxSize().background(KcpTheme.colors.background)) {
        RecentBackground(Modifier.fillMaxSize())
        KcpPage(contentLane = KcpContentLane.Library) {
            val header: @Composable () -> Unit = { RecentHeader(onBack) }
            val categoryTabs: @Composable () -> Unit = {
                LibraryCategoryTabs(
                    items = FakeRecentPlaybackData.categories,
                    selectedItem = selectedCategory,
                    label = RecentPlaybackCategory::label,
                    onItemSelected = {
                        sortExpanded = false
                        songsState = songsState.cancelSearch().exitSelection()
                        selectedCategory = it
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 48.dp),
                )
            }
            if (selectedCategory == RecentPlaybackCategory.Songs) {
                RecentSongsContent(
                        state = songsState,
                        entries = entries,
                        playerState = playerState,
                        sortExpanded = sortExpanded,
                        onStateChange = { songsState = it },
                        onSortExpandedChange = { sortExpanded = it },
                        onPlayQueue = onPlayQueue,
                        onQueueNext = onQueueNext,
                        onPlayPause = onPlayPause,
                        onSongActionRequest = onSongActionRequest,
                        downloadLibrary = downloadLibrary,
                        onVideoClick = { videoId ->
                            FakeEntityDetailCatalog.video(videoId)?.let { video ->
                                onVideoSelected?.invoke(video)
                            }
                        },
                        onRemoveHistoryEntry = { historyEntryId ->
                            onRemoveHistoryEntries(listOf(historyEntryId))
                        },
                        onAddToPlaylist = onAddToPlaylist,
                    header = header,
                    categoryTabs = categoryTabs,
                    modifier = Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs),
                )
            } else {
                RecentBrowseContent(
                    category = selectedCategory,
                    onPlaylistSelected = onPlaylistSelected,
                    onAlbumSelected = onAlbumSelected,
                    onVideoSelected = onVideoSelected,
                    header = header,
                    categoryTabs = categoryTabs,
                    modifier = Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs),
                )
            }
        }
    }
}

@Composable
private fun RecentSongsContent(
    state: RecentSongsCollectionState,
    entries: List<RecentSongEntry>,
    playerState: PlayerUiState,
    sortExpanded: Boolean,
    onStateChange: (RecentSongsCollectionState) -> Unit,
    onSortExpandedChange: (Boolean) -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    downloadLibrary: ProductionDownloadLibrary,
    onVideoClick: (String) -> Unit,
    onRemoveHistoryEntry: (String) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDownloadPlan by remember { mutableStateOf<ManagedDownloadPlan?>(null) }
    var downloadNotice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val presentation = collectionPickerPresentation(maxWidth.value.toInt())
        val results = state.searchResults(entries)
        val displayedEntries = state.displayedEntries(entries)
        val displayedQueue = displayedEntries.map(RecentSongEntry::song)
        val selectedIds = state.selection.selectedIds.toSet()
        val selectedSongs = state.sortedEntries(entries)
            .filter { it.historyEntryId in selectedIds }
            .map(RecentSongEntry::song)
        val downloadPlan = downloadLibrary.planDownloads(selectedSongs)

        pendingDownloadPlan?.let { pendingPlan ->
            ManagedBatchDownloadConfirmation(
                plan = pendingPlan,
                onConfirm = {
                    pendingDownloadPlan = null
                    onStateChange(state.exitSelection())
                    scope.launch {
                        downloadNotice = managedDownloadBatchNotice(downloadLibrary.confirmDownloads(pendingPlan))
                    }
                },
                onDismiss = { pendingDownloadPlan = null },
            )
        }
        downloadNotice?.let { notice ->
            LocalNoticeSurface(notice = notice, onDismiss = { downloadNotice = null })
        }

        val columnPolicy = canonicalResponsiveSongColumnPolicy(maxWidth.value)
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                item("recent-header") { header() }
                stickyHeader("recent-song-controls") {
                    Column(Modifier.fillMaxWidth().background(KcpTheme.colors.background)) {
                        categoryTabs()
                        when {
                            state.search.isActive -> LibraryScopedSearchBar(
                    state = state.search,
                    onQueryChange = { onStateChange(state.updateSearchQuery(it)) },
                    onCancel = { onStateChange(state.cancelSearch()) },
                )

                            state.selection.isActive -> LibrarySelectionHeader(
                    selectedCount = state.selection.selectedCount,
                    allSelected = state.selection.isAllSelected(
                        state.sortedEntries(entries).map(RecentSongEntry::historyEntryId),
                    ),
                    onToggleAll = { onStateChange(state.toggleSelectAll(entries)) },
                    onDone = { onStateChange(state.exitSelection()) },
                )

                            else -> LibraryListToolbar(
                    songCount = entries.size,
                    onPlayAll = {
                        displayedQueue.takeIf { it.isNotEmpty() }?.let { onPlayQueue(it, 0) }
                    },
                    actions = listOf(
                        LibraryToolbarAction("搜索", LibraryIconGraphic.Search, onClick = {
                            onSortExpandedChange(false)
                            onStateChange(state.activateSearch())
                        }),
                        LibraryToolbarAction("排序", LibraryIconGraphic.Sort, onClick = {
                            onSortExpandedChange(!sortExpanded)
                        }, triggerAnchoredContent = {
                            LibrarySortPicker(
                                expanded = sortExpanded && !state.search.isActive && !state.selection.isActive,
                                presentation = presentation,
                                state = state.sortState,
                                options = recentSongSortOptions,
                                onOptionSelected = { option ->
                                    onStateChange(state.selectSort(option.id))
                                    onSortExpandedChange(false)
                                },
                                onDismissRequest = { onSortExpandedChange(false) },
                            )
                        }),
                        LibraryToolbarAction("管理", LibraryIconGraphic.Manage, onClick = {
                            onSortExpandedChange(false)
                            onStateChange(state.enterSelection())
                        }),
                    ),
                    playAllContentDescription = "播放全部最近播放歌曲",
                            )
                        }
                        ResponsiveCanonicalCollectionSongTableHeader(columnPolicy)
                    }
                }
                when {
                    entries.isEmpty() -> item("recent-empty") {
                        LibraryEmptyState(
                            title = FakeRecentPlaybackData.emptySongsTitle,
                            message = FakeRecentPlaybackData.emptySongsMessage,
                            modifier = Modifier.fillMaxWidth(),
                            graphic = LibraryIconGraphic.HistoryMusic,
                        )
                    }

                    results.isExplicitNoResult -> item("recent-no-results") {
                        LibrarySearchNoResults(query = results.query, modifier = Modifier.fillMaxWidth())
                    }

                    else -> recentSongRows(
                        state = state,
                        entries = displayedEntries,
                        searchResults = results,
                        playerState = playerState,
                        columnPolicy = columnPolicy,
                        onStateChange = onStateChange,
                        onPlayQueue = onPlayQueue,
                        onPlayPause = onPlayPause,
                        onSongActionRequest = onSongActionRequest,
                        onVideoClick = onVideoClick,
                        onRemoveHistoryEntry = onRemoveHistoryEntry,
                    )
                }
            }

            if (state.selection.isActive) {
                LibrarySelectionActionBar(
                    policy = recentStage1SelectionPolicy(downloadPlan.selectedCount > 0),
                    selectedCount = state.selection.selectedCount,
                    onAction = { action ->
                        when (action) {
                            CollectionSelectionActionId.PlayNext -> {
                                val selected = state.sortedEntries(entries)
                                    .filter { it.historyEntryId in selectedIds }
                                    .map(RecentSongEntry::song)
                                onQueueNext(selected)
                                onStateChange(state.exitSelection())
                            }

                            CollectionSelectionActionId.RemoveRecent -> onStateChange(state.requestRemoval())
                            CollectionSelectionActionId.Download -> {
                                pendingDownloadPlan = downloadPlan
                            }
                            CollectionSelectionActionId.AddTo -> {
                                PlaylistAddRequest.of(selectedSongs)?.let(onAddToPlaylist)
                                onStateChange(state.exitSelection())
                            }
                            else -> Unit
                        }
                    },
                )
            }
        }
    }
}

private fun LazyListScope.recentSongRows(
    state: RecentSongsCollectionState,
    entries: List<RecentSongEntry>,
    searchResults: CollectionSearchResults<RecentSongEntry>,
    playerState: PlayerUiState,
    columnPolicy: CanonicalSongColumnPolicy,
    onStateChange: (RecentSongsCollectionState) -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoveHistoryEntry: (String) -> Unit,
) {
    val queue = entries.map(RecentSongEntry::song)
    itemsIndexed(entries, key = { _, entry -> entry.historyEntryId }) { index, entry ->
                    val current = playerState.currentSong?.id == entry.song.id
                    val result = searchResults.items.first { it.item.id == entry.historyEntryId }
                    LibrarySongRow(
                        rowNumber = index + 1,
                        title = entry.song.title,
                        titleMatchRanges = result.titleMatchRanges,
                        isCurrentSong = current,
                        isPlaying = current && playerState.isPlaying,
                        onRowPlayback = {
                            dispatchCollectionSongRowPlayback(
                                collectionQueue = queue,
                                selectedIndex = index,
                                playerState = playerState,
                                onPlayQueue = onPlayQueue,
                                onToggleCurrentSong = onPlayPause,
                            )
                        },
                        onOverflow = { anchor ->
                            onSongActionRequest(
                                remoteSongActionRequest(
                                    song = entry.song,
                                    context = SongActionContext.Recent,
                                    anchor = anchor,
                                    sourceRemoval = SongSourceRemoval(
                                        kind = SongSourceRemovalKind.Recent,
                                        onConfirmed = { onRemoveHistoryEntry(entry.historyEntryId) },
                                    ),
                                ),
                            )
                        },
                        onMv = FakeEntityDetailCatalog.videoForSong(entry.song.id)
                            ?.let { video -> ({ onVideoClick(video.id) }) },
                        selection = state.selection.takeIf { it.isActive }?.let { selection ->
                            LibrarySongRowSelection(
                                selected = entry.historyEntryId in selection.selectedIds,
                                onToggle = { onStateChange(state.toggleSelection(entry.historyEntryId)) },
                            )
                        },
                        artwork = { RecentArtwork(entry.artworkIdentity) },
                        titleTrailing = {
                            if (columnPolicy.showQualityInTitle) {
                                LibraryQualityBadge(entry.song.quality, showStandard = false)
                            }
                        },
                        metadata = {
                            if (columnPolicy.showArtistColumn) {
                                LibraryHighlightedMatchText(
                                    text = entry.song.artist,
                                    matchRanges = result.artistMatchRanges,
                                    modifier = Modifier.weight(CanonicalSongColumnMetrics.artistWeight).padding(horizontal = KcpSpacing.xs),
                                    color = KcpTheme.colors.textSecondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (columnPolicy.showQualityColumn) {
                                LibraryQualityCell(
                                    entry.song.quality,
                                    Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                                    showStandard = false,
                                )
                            }
                            LibraryMetadataCell(
                                formatLibraryDuration(entry.song.durationMs),
                                Modifier.weight(CanonicalSongColumnMetrics.durationWeight),
                            )
                        },
                    )
    }
}

internal fun formatRecentDuration(durationMs: Long?): String = formatLibraryDuration(durationMs)
