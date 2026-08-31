package com.kugouconcept.pad.feature.recent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpContentLane
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.PlaylistSummary
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.entitydetail.FakeEntityDetailCatalog
import com.kugouconcept.pad.feature.localmusic.Stage1DownloadLibraryState
import com.kugouconcept.pad.feature.localmusic.Stage1BatchDownloadConfirmation
import com.kugouconcept.pad.feature.localmusic.Stage1DownloadPlan
import com.kugouconcept.pad.feature.library.components.CollectionSelectionActionId
import com.kugouconcept.pad.feature.library.components.CollectionSelectionPolicies
import com.kugouconcept.pad.feature.library.components.LibraryCategoryTabs
import com.kugouconcept.pad.feature.library.components.LibraryCollectionBackHandler
import com.kugouconcept.pad.feature.library.components.LibraryCollectionSearchActivity
import com.kugouconcept.pad.feature.library.components.LibraryCollectionRemovalConfirmation
import com.kugouconcept.pad.feature.library.components.LibraryDensity
import com.kugouconcept.pad.feature.library.components.LibraryEmptyState
import com.kugouconcept.pad.feature.library.components.LibraryHighlightedMatchText
import com.kugouconcept.pad.feature.library.components.LibraryIconGraphic
import com.kugouconcept.pad.feature.library.components.LibraryListToolbar
import com.kugouconcept.pad.feature.library.components.LibraryMetadataCell
import com.kugouconcept.pad.feature.library.components.LibraryQualityBadge
import com.kugouconcept.pad.feature.library.components.LibraryScopedSearchBar
import com.kugouconcept.pad.feature.library.components.LibrarySearchNoResults
import com.kugouconcept.pad.feature.library.components.LibrarySelectionActionBar
import com.kugouconcept.pad.feature.library.components.LibrarySelectionHeader
import com.kugouconcept.pad.feature.library.components.LibrarySongRow
import com.kugouconcept.pad.feature.library.components.LibrarySongRowSelection
import com.kugouconcept.pad.feature.library.components.LibrarySongTableHeader
import com.kugouconcept.pad.feature.library.components.LibrarySortPicker
import com.kugouconcept.pad.feature.library.components.LibraryTableHeaderCell
import com.kugouconcept.pad.feature.library.components.LibraryToolbarAction
import com.kugouconcept.pad.feature.library.components.collectionPickerPresentation
import com.kugouconcept.pad.feature.library.components.dispatchCollectionSongRowPlayback
import com.kugouconcept.pad.feature.library.components.formatLibraryDuration
import com.kugouconcept.pad.playback.PlayerUiState
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.feature.songaction.SongDownloadState
import com.kugouconcept.pad.feature.songaction.SongSourceRemoval
import com.kugouconcept.pad.feature.songaction.SongSourceRemovalKind
import com.kugouconcept.pad.feature.songaction.remoteSongActionRequest
import com.kugouconcept.pad.feature.playlist.PlaylistAddRequest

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
    downloadLibrary: Stage1DownloadLibraryState,
    onPlaylistSelected: (PlaylistSummary) -> Unit,
    modifier: Modifier = Modifier,
    entries: List<RecentSongEntry> = FakeRecentPlaybackData.songEntries,
    onAlbumSelected: ((RecentAlbumEntry) -> Unit)? = null,
    onVideoSelected: ((RecentVideoEntry) -> Unit)? = null,
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
) {
    var selectedCategory by rememberSaveable { mutableStateOf(RecentPlaybackCategory.Songs) }
    var songsState by remember(entries) { mutableStateOf(RecentSongsCollectionState(entries = entries)) }
    var sortExpanded by remember { mutableStateOf(false) }
    val songsVisible = selectedCategory == RecentPlaybackCategory.Songs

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
            onConfirm = { songsState = songsState.confirmRemoval() },
            onDismiss = { songsState = songsState.cancelRemoval() },
        )
    }

    Box(modifier.fillMaxSize().background(KcpTheme.colors.background)) {
        RecentBackground(Modifier.fillMaxSize())
        KcpPage(contentLane = KcpContentLane.Library) {
            Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
                RecentHeader(onBack)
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
                if (selectedCategory == RecentPlaybackCategory.Songs) {
                    RecentSongsContent(
                        state = songsState,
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
                            songsState = songsState.removeHistoryEntries(listOf(historyEntryId))
                        },
                        onAddToPlaylist = onAddToPlaylist,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    RecentBrowseContent(
                        category = selectedCategory,
                        onPlaylistSelected = onPlaylistSelected,
                        onAlbumSelected = onAlbumSelected,
                        onVideoSelected = onVideoSelected,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentSongsContent(
    state: RecentSongsCollectionState,
    playerState: PlayerUiState,
    sortExpanded: Boolean,
    onStateChange: (RecentSongsCollectionState) -> Unit,
    onSortExpandedChange: (Boolean) -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    downloadLibrary: Stage1DownloadLibraryState,
    onVideoClick: (String) -> Unit,
    onRemoveHistoryEntry: (String) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDownloadPlan by remember { mutableStateOf<Stage1DownloadPlan?>(null) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val presentation = collectionPickerPresentation(maxWidth.value.toInt())
        val results = state.searchResults
        val displayedEntries = state.displayedEntries
        val displayedQueue = displayedEntries.map(RecentSongEntry::song)
        val selectedIds = state.selection.selectedIds.toSet()
        val selectedSongs = state.sortedEntries
            .filter { it.historyEntryId in selectedIds }
            .map(RecentSongEntry::song)
        val downloadPlan = downloadLibrary.planDownloads(selectedSongs)

        pendingDownloadPlan?.let { pendingPlan ->
            Stage1BatchDownloadConfirmation(
                plan = pendingPlan,
                onConfirm = {
                    downloadLibrary.confirmDownloads(pendingPlan)
                    pendingDownloadPlan = null
                    onStateChange(state.exitSelection())
                },
                onDismiss = { pendingDownloadPlan = null },
            )
        }

        Column(Modifier.fillMaxSize()) {
            when {
                state.search.isActive -> LibraryScopedSearchBar(
                    state = state.search,
                    onQueryChange = { onStateChange(state.updateSearchQuery(it)) },
                    onCancel = { onStateChange(state.cancelSearch()) },
                )

                state.selection.isActive -> LibrarySelectionHeader(
                    selectedCount = state.selection.selectedCount,
                    allSelected = state.selection.isAllSelected(
                        state.sortedEntries.map(RecentSongEntry::historyEntryId),
                    ),
                    onToggleAll = { onStateChange(state.toggleSelectAll()) },
                    onDone = { onStateChange(state.exitSelection()) },
                )

                else -> LibraryListToolbar(
                    songCount = state.entries.size,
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

            when {
                state.entries.isEmpty() -> LibraryEmptyState(
                    title = FakeRecentPlaybackData.emptySongsTitle,
                    message = FakeRecentPlaybackData.emptySongsMessage,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    graphic = LibraryIconGraphic.HistoryMusic,
                )

                results.isExplicitNoResult -> LibrarySearchNoResults(
                    query = results.query,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )

                else -> RecentSongRows(
                    state = state,
                    entries = displayedEntries,
                    playerState = playerState,
                    onStateChange = onStateChange,
                    onPlayQueue = onPlayQueue,
                    onPlayPause = onPlayPause,
                    onSongActionRequest = onSongActionRequest,
                    onVideoClick = onVideoClick,
                    onRemoveHistoryEntry = onRemoveHistoryEntry,
                    modifier = Modifier.weight(1f),
                )
            }

            if (state.selection.isActive) {
                LibrarySelectionActionBar(
                    policy = recentStage1SelectionPolicy(downloadPlan.selectedCount > 0),
                    selectedCount = state.selection.selectedCount,
                    onAction = { action ->
                        when (action) {
                            CollectionSelectionActionId.PlayNext -> {
                                val selected = state.sortedEntries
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

@Composable
private fun RecentSongRows(
    state: RecentSongsCollectionState,
    entries: List<RecentSongEntry>,
    playerState: PlayerUiState,
    onStateChange: (RecentSongsCollectionState) -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoveHistoryEntry: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val showArtist = maxWidth >= 720.dp
        val queue = entries.map(RecentSongEntry::song)
        Column(Modifier.fillMaxSize()) {
            LibrarySongTableHeader {
                LibraryTableHeaderCell("#", Modifier.width(LibraryDensity.indexColumnWidth))
                LibraryTableHeaderCell("歌曲", Modifier.weight(2.2f))
                if (showArtist) LibraryTableHeaderCell("歌手", Modifier.weight(1.2f))
                LibraryTableHeaderCell("时长", Modifier.weight(.72f))
                LibraryTableHeaderCell("操作", Modifier.width(LibraryDensity.actionsColumnWidth))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(entries, key = { _, entry -> entry.historyEntryId }) { index, entry ->
                    val current = playerState.currentSong?.id == entry.song.id
                    val result = state.searchResults.items.first { it.item.id == entry.historyEntryId }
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
                                    canDownload = true,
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
                        titleTrailing = { LibraryQualityBadge(entry.song.quality, showStandard = false) },
                        metadata = {
                            if (showArtist) {
                                LibraryHighlightedMatchText(
                                    text = entry.song.artist,
                                    matchRanges = result.artistMatchRanges,
                                    modifier = Modifier.weight(1.2f).padding(horizontal = KcpSpacing.xs),
                                    color = KcpTheme.colors.textSecondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            LibraryMetadataCell(
                                formatLibraryDuration(entry.song.durationMs),
                                Modifier.weight(.72f),
                            )
                        },
                    )
                }
            }
        }
    }
}

internal fun formatRecentDuration(durationMs: Long?): String = formatLibraryDuration(durationMs)
