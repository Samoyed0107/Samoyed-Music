package com.kugouconcept.pad.feature.playlist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpContentLane
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.FakePlaylistCatalog
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.CollectionAccess
import com.kugouconcept.pad.feature.library.components.CollectionSearchState
import com.kugouconcept.pad.feature.library.components.CollectionSelectionActionId
import com.kugouconcept.pad.feature.library.components.CollectionSelectionState
import com.kugouconcept.pad.feature.library.components.CollectionSortState
import com.kugouconcept.pad.feature.library.components.LibraryCollectionBackHandler
import com.kugouconcept.pad.feature.library.components.LibraryCollectionSearchActivity
import com.kugouconcept.pad.feature.library.components.LibraryDensity
import com.kugouconcept.pad.feature.library.components.LibraryHighlightedMatchText
import com.kugouconcept.pad.feature.library.components.LibraryIconGraphic
import com.kugouconcept.pad.feature.library.components.LibraryListToolbar
import com.kugouconcept.pad.feature.library.components.LibraryMetadataCell
import com.kugouconcept.pad.feature.library.components.LibraryQualityCell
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
import com.kugouconcept.pad.feature.library.components.filterCollectionSearchItems
import com.kugouconcept.pad.feature.library.components.formatLibraryDuration
import com.kugouconcept.pad.feature.library.components.sortCollectionItems
import com.kugouconcept.pad.playback.PlayerUiState
import com.kugouconcept.pad.feature.songaction.RemoveSongsFromPlaylistRequest
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.feature.songaction.SongCollectionAccess
import com.kugouconcept.pad.feature.songaction.SongDownloadState
import com.kugouconcept.pad.feature.songaction.SongSourceRemoval
import com.kugouconcept.pad.feature.songaction.SongSourceRemovalKind
import com.kugouconcept.pad.feature.songaction.remoteSongActionRequest

@Composable
fun PlaylistDetailScreen(
    detail: PlaylistDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onEnqueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onRemoveSongsFromPlaylistRequested: (RemoveSongsFromPlaylistRequest) -> Unit,
    modifier: Modifier = Modifier,
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    isSaved: Boolean = false,
    onToggleSaved: () -> Unit = {},
) {
    val context = LocalContext.current
    val capabilities = remember(detail.id, detail.playlist.writeOwnership) {
        playlistCollectionCapabilities(detail.playlist)
    }
    val sortOptions = remember(detail.id) { playlistSortOptions(detail.tracks) }
    val selectionPolicy = remember(detail.id) { playlistSelectionPolicy(detail.playlist) }
    var displayedTracks by remember(detail.id) { mutableStateOf(detail.tracks) }
    var searchState by remember(detail.id) { mutableStateOf(CollectionSearchState()) }
    var sortState by remember(detail.id) { mutableStateOf(CollectionSortState.create(sortOptions)) }
    var sortPickerOpen by remember(detail.id) { mutableStateOf(false) }
    var selectionState by remember(detail.id) { mutableStateOf(CollectionSelectionState<String>()) }
    var interactionState by remember(detail.id) { mutableStateOf(PlaylistInteractionState()) }

    val sortedTracks = sortCollectionItems(displayedTracks, sortState, sortOptions)
    val searchResults = filterCollectionSearchItems(playlistSearchItems(sortedTracks), searchState)
    val visibleResults = searchResults.items
    val selectedTracks = selectedPlaylistTracks(displayedTracks, selectionState.selectedIds)

    LibraryCollectionSearchActivity(
        isActive = capabilities.canSearch && searchState.isActive,
        onActiveChange = onCollectionSearchActiveChange,
    )

    fun openDownload(scope: PlaylistDownloadScope, tracks: List<Song>) {
        val request = PlaylistDownloadRequest(scope, tracks.map(Song::id))
        val options = playlistDownloadOptions(detail, request.trackIds)
        interactionState = interactionState.openDownload(request, options.firstOrNull()?.quality)
    }

    LibraryCollectionBackHandler(
        searchActive = searchState.isActive,
        selectionActive = selectionState.isActive,
        onCancelSearch = { searchState = searchState.cancel() },
        onExitSelection = { selectionState = selectionState.exit() },
    )

    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val windowWidthDp = maxWidth.value.toInt()
            Column(Modifier.fillMaxSize()) {
                PlaylistHeader(
                    detail = detail,
                    onBack = onBack,
                    onPlayAll = {
                        if (displayedTracks.isNotEmpty()) onPlayQueue(displayedTracks, 0)
                    },
                    onDownload = { openDownload(PlaylistDownloadScope.WholePlaylist, displayedTracks) },
                    onShare = { interactionState = interactionState.openShare() },
                    showSaveAction = capabilities.access == CollectionAccess.READ_ONLY,
                    isSaved = isSaved,
                    onToggleSaved = onToggleSaved,
                )
                interactionState.feedback?.let { message ->
                    PlaylistFeedbackBanner(
                        message = message,
                        onDismiss = { interactionState = interactionState.clearFeedback() },
                        modifier = Modifier.padding(bottom = KcpSpacing.xxs),
                    )
                }
                Box(Modifier.fillMaxWidth()) {
                    when {
                        selectionState.isActive -> LibrarySelectionHeader(
                            selectedCount = selectionState.selectedCount,
                            allSelected = selectionState.isAllSelected(displayedTracks.map(Song::id)),
                            onToggleAll = {
                                selectionState = if (selectionState.isAllSelected(displayedTracks.map(Song::id))) {
                                    selectionState.deselectAll()
                                } else {
                                    selectionState.selectAll(displayedTracks.map(Song::id))
                                }
                            },
                            onDone = { selectionState = selectionState.exit() },
                        )

                        searchState.isActive -> LibraryScopedSearchBar(
                            state = searchState,
                            onQueryChange = { query -> searchState = searchState.updateQuery(query) },
                            onCancel = { searchState = searchState.cancel() },
                        )

                        else -> LibraryListToolbar(
                            songCount = displayedTracks.size,
                            onPlayAll = {
                                if (displayedTracks.isNotEmpty()) onPlayQueue(displayedTracks, 0)
                            },
                            actions = buildList {
                                if (capabilities.canSearch) {
                                    add(LibraryToolbarAction("搜索", LibraryIconGraphic.Search, onClick = {
                                        sortPickerOpen = false
                                        searchState = searchState.activate()
                                    }))
                                }
                                if (capabilities.canSort) {
                                    add(LibraryToolbarAction("排序", LibraryIconGraphic.Sort, onClick = {
                                        sortPickerOpen = true
                                    }, triggerAnchoredContent = {
                                        LibrarySortPicker(
                                            expanded = sortPickerOpen && !searchState.isActive && !selectionState.isActive,
                                            presentation = collectionPickerPresentation(windowWidthDp),
                                            state = sortState,
                                            options = sortOptions,
                                            onOptionSelected = { option ->
                                                sortState = sortState.select(option.id, sortOptions)
                                                sortPickerOpen = false
                                            },
                                            onDismissRequest = { sortPickerOpen = false },
                                        )
                                    }))
                                }
                                if (capabilities.canMultiSelect) {
                                    add(LibraryToolbarAction("多选", LibraryIconGraphic.Manage, onClick = {
                                        sortPickerOpen = false
                                        selectionState = selectionState.enter()
                                    }))
                                }
                            },
                        )
                    }
                }
                PlaylistTableHeader()
                if (searchResults.isExplicitNoResult) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        LibrarySearchNoResults(searchResults.query, Modifier.fillMaxWidth())
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = KcpSpacing.xs),
                    ) {
                        itemsIndexed(visibleResults, key = { _, result -> result.item.id }) { _, result ->
                            val track = result.item.value
                            val collectionIndex = sortedTracks.indexOfFirst { candidate -> candidate.id == track.id }
                            val current = playerState.currentSong?.id == track.id
                            LibrarySongRow(
                                rowNumber = collectionIndex + 1,
                                title = track.title,
                                isCurrentSong = current,
                                isPlaying = current && playerState.isPlaying,
                                onRowPlayback = {
                                    dispatchCollectionSongRowPlayback(
                                        collectionQueue = sortedTracks,
                                        selectedIndex = collectionIndex,
                                        playerState = playerState,
                                        onPlayQueue = onPlayQueue,
                                        onToggleCurrentSong = onPlayPause,
                                    )
                                },
                                onOverflow = { anchor ->
                                    val access = if (capabilities.canRemoveFromSource) {
                                        SongCollectionAccess.OwnedWritable
                                    } else {
                                        SongCollectionAccess.ReadOnly
                                    }
                                    onSongActionRequest(
                                        remoteSongActionRequest(
                                            song = track,
                                            context = SongActionContext.Playlist(detail.id, access),
                                            anchor = anchor,
                                            sourceRemoval = if (access == SongCollectionAccess.OwnedWritable) {
                                                SongSourceRemoval(
                                                    SongSourceRemovalKind.OwnedPlaylist,
                                                    onConfirmed = {
                                                        onRemoveSongsFromPlaylistRequested(
                                                            RemoveSongsFromPlaylistRequest(
                                                                playlistId = detail.id,
                                                                songIds = listOf(track.id),
                                                            ),
                                                        )
                                                    },
                                                )
                                            } else {
                                                null
                                            },
                                            downloadState = if (
                                                detail.downloadCapabilityFor(track.id)
                                                    ?.availableQualities
                                                    ?.isNotEmpty() == true
                                            ) {
                                                SongDownloadState.Available
                                            } else {
                                                SongDownloadState.Unsupported
                                            },
                                        ),
                                    )
                                },
                                selection = if (selectionState.isActive) {
                                    LibrarySongRowSelection(
                                        selected = track.id in selectionState.selectedIds,
                                        onToggle = { selectionState = selectionState.toggle(track.id) },
                                    )
                                } else {
                                    null
                                },
                                artwork = {
                                    PlaylistArtwork(
                                        identity = track.id,
                                        title = track.title,
                                        size = LibraryDensity.songArtworkSize,
                                    )
                                },
                                titleContent = {
                                    LibraryHighlightedMatchText(
                                        text = track.title,
                                        matchRanges = result.titleMatchRanges,
                                        modifier = Modifier.weight(1f, fill = false),
                                        color = KcpTheme.colors.textPrimary,
                                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                },
                                metadata = {
                                    LibraryHighlightedMatchText(
                                        text = track.artist,
                                        matchRanges = result.artistMatchRanges,
                                        modifier = Modifier.weight(1.2f).padding(horizontal = KcpSpacing.xs),
                                        color = KcpTheme.colors.textSecondary,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    LibraryMetadataCell(track.album ?: "单曲", Modifier.weight(1.5f))
                                    LibraryQualityCell(track.quality, Modifier.weight(.72f))
                                    LibraryMetadataCell(formatLibraryDuration(track.durationMs), Modifier.weight(.72f))
                                },
                            )
                        }
                    }
                }
                if (selectionState.isActive) {
                    LibrarySelectionActionBar(
                        policy = selectionPolicy,
                        selectedCount = selectionState.selectedCount,
                        onAction = { action ->
                            when (action) {
                                CollectionSelectionActionId.PlayNext -> {
                                    onEnqueueNext(selectedTracks)
                                    interactionState = interactionState.complete(
                                        "已将 ${selectedTracks.size} 首加入下一首播放",
                                    )
                                    selectionState = selectionState.exit()
                                }
                                CollectionSelectionActionId.Download -> {
                                    openDownload(PlaylistDownloadScope.Selection, selectedTracks)
                                }
                                CollectionSelectionActionId.AddTo -> {
                                    interactionState = interactionState.openAddToPlaylist()
                                }
                                CollectionSelectionActionId.RemoveFromPlaylist -> {
                                    if (capabilities.canRemoveFromSource) {
                                        interactionState = interactionState.openRemovalConfirmation(selectionState.selectedIds)
                                    }
                                }
                                else -> Unit
                            }
                        },
                    )
                }
            }

            val request = interactionState.downloadRequest
            if (interactionState.surface == PlaylistInteractionSurface.DownloadQuality && request != null) {
                val options = playlistDownloadOptions(detail, request.trackIds)
                PlaylistDownloadQualitySurface(
                    request = request,
                    options = options,
                    selectedQuality = interactionState.selectedDownloadQuality,
                    windowWidthDp = windowWidthDp,
                    onQualitySelected = { quality ->
                        interactionState = interactionState.selectDownloadQuality(quality)
                    },
                    onConfirm = {
                        val quality = interactionState.selectedDownloadQuality
                            ?: return@PlaylistDownloadQualitySurface
                        interactionState = interactionState.complete(
                            "已选择 ${request.trackIds.size} 首 · ${playlistDownloadQualityLabel(quality)}",
                        )
                        selectionState = selectionState.exit()
                    },
                    onDismiss = { interactionState = interactionState.dismissSurface() },
                )
            }

            if (interactionState.surface == PlaylistInteractionSurface.Share) {
                val payload = playlistSharePayload(detail)
                PlaylistShareSurface(
                    payload = payload,
                    linkCopied = interactionState.linkCopied,
                    windowWidthDp = windowWidthDp,
                    onCopyLink = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("歌单链接", payload.copyLink))
                        interactionState = interactionState.markLinkCopied()
                    },
                    onSystemShare = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, payload.title)
                            putExtra(Intent.EXTRA_TEXT, payload.systemShareText)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "分享歌单"))
                        interactionState = interactionState.complete("已交给 Android 系统分享")
                    },
                    onDismiss = { interactionState = interactionState.dismissSurface() },
                )
            }

            if (interactionState.surface == PlaylistInteractionSurface.AddToPlaylist) {
                val targets = FakePlaylistCatalog.personalPlaylists.filterNot { playlist -> playlist.id == detail.id }
                PlaylistAddToSurface(
                    targets = targets,
                    selectedTargetId = interactionState.selectedTargetPlaylistId,
                    selectedSongCount = selectedTracks.size,
                    windowWidthDp = windowWidthDp,
                    onTargetSelected = { id -> interactionState = interactionState.selectTargetPlaylist(id) },
                    onConfirm = {
                        val target = targets.firstOrNull { playlist ->
                            playlist.id == interactionState.selectedTargetPlaylistId
                        } ?: return@PlaylistAddToSurface
                        interactionState = interactionState.complete(
                            "已选择 ${selectedTracks.size} 首，目标歌单：“${target.title}”",
                        )
                        selectionState = selectionState.exit()
                    },
                    onDismiss = { interactionState = interactionState.dismissSurface() },
                )
            }

            if (interactionState.surface == PlaylistInteractionSurface.ConfirmRemoval) {
                PlaylistRemovalConfirmationSurface(
                    trackCount = interactionState.pendingRemovalIds.size,
                    windowWidthDp = windowWidthDp,
                    onConfirm = {
                        val removedIds = interactionState.pendingRemovalIds
                        displayedTracks = removeDisplayedPlaylistTracks(displayedTracks, removedIds)
                        selectionState = selectionState.exit()
                        interactionState = interactionState.complete(
                            "已从当前展示歌单移除 ${removedIds.size} 首；全局播放队列保持不变",
                        )
                    },
                    onDismiss = { interactionState = interactionState.dismissSurface() },
                )
            }
        }
    }
}

@Composable
private fun PlaylistTableHeader() {
    LibrarySongTableHeader {
        LibraryTableHeaderCell("#", Modifier.width(LibraryDensity.indexColumnWidth))
        LibraryTableHeaderCell("歌曲", Modifier.weight(2.2f))
        LibraryTableHeaderCell("歌手", Modifier.weight(1.2f))
        LibraryTableHeaderCell("专辑", Modifier.weight(1.5f))
        LibraryTableHeaderCell("音质", Modifier.weight(.72f))
        LibraryTableHeaderCell("时长", Modifier.weight(.72f))
        LibraryTableHeaderCell("操作", Modifier.width(LibraryDensity.actionsColumnWidth))
    }
}

internal fun formatDuration(durationMs: Long?): String = formatLibraryDuration(durationMs)
