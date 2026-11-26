package com.wenking.samoyedmusic.feature.playlist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.download.ManagedDownloadBatchResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouDownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.localmusic.managedDownloadBatchNotice
import com.wenking.samoyedmusic.feature.library.components.CollectionAccess
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchState
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionState
import com.wenking.samoyedmusic.feature.library.components.CollectionSortState
import com.wenking.samoyedmusic.feature.library.components.rememberCollectionSortPreferenceStore
import com.wenking.samoyedmusic.feature.library.components.CanonicalCollectionSongTableHeader
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics
import com.wenking.samoyedmusic.feature.library.components.LibraryCollectionBackHandler
import com.wenking.samoyedmusic.feature.library.components.LibraryCollectionSearchActivity
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
import com.wenking.samoyedmusic.feature.library.components.LibraryHighlightedMatchText
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryListToolbar
import com.wenking.samoyedmusic.feature.library.components.LibraryMetadataCell
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityVipCell
import com.wenking.samoyedmusic.feature.library.components.LibraryScopedSearchBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySearchNoResults
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionActionBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRow
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowSelection
import com.wenking.samoyedmusic.feature.library.components.LibrarySortPicker
import com.wenking.samoyedmusic.feature.library.components.LibraryToolbarAction
import com.wenking.samoyedmusic.feature.library.components.collectionPickerPresentation
import com.wenking.samoyedmusic.feature.library.components.dispatchCollectionSongRowPlayback
import com.wenking.samoyedmusic.feature.library.components.isCurrentCollectionSongRow
import com.wenking.samoyedmusic.feature.library.components.filterCollectionSearchItems
import com.wenking.samoyedmusic.feature.library.components.formatLibraryDuration
import com.wenking.samoyedmusic.feature.metadata.metadataArtistPresentation
import com.wenking.samoyedmusic.feature.metadata.MetadataQualityEvidence
import com.wenking.samoyedmusic.feature.metadata.metadataTitlePresentation
import com.wenking.samoyedmusic.feature.metadata.songMetadataPresentation
import com.wenking.samoyedmusic.feature.metadata.rememberProviderSongTruthForSongs
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.feature.library.components.songIndexColumnWidthForTotal
import com.wenking.samoyedmusic.feature.library.components.sortCollectionItems
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongCollectionAccess
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.isDownloadStructurallyRequestable
import com.wenking.samoyedmusic.feature.songaction.SongSourceRemoval
import com.wenking.samoyedmusic.feature.songaction.SongSourceRemovalKind
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import kotlinx.coroutines.launch

@Composable
fun PlaylistDetailScreen(
    detail: PlaylistDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onEnqueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoteVideoClick: ((SongRowMvTarget) -> Unit)? = null,
    modifier: Modifier = Modifier,
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    isSaved: Boolean = false,
    onToggleSaved: () -> Unit = {},
    /** View the verified original public playlist; never treats source tracks as saved-copy members. */
    onOpenOriginalPublicPlaylist: (() -> Unit)? = null,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
    onRemoveFromPlaylist: (Collection<String>) -> Int = { 0 },
    showSaveAction: Boolean? = null,
    saveActionEnabled: Boolean = true,
    saveActionLabel: String? = null,
    showDeleteAction: Boolean = false,
    deleteConfirmEnabled: Boolean = showDeleteAction,
    onDeletePlaylistConfirmed: () -> Unit = {},
    canAddToPlaylist: Boolean = true,
    canRemoveFromSource: Boolean? = null,
    canRemoveTrack: (Song) -> Boolean = { true },
    optimisticRemovalFeedbackEnabled: Boolean = true,
    isDownloadRootReady: Boolean = false,
    downloadQualityCapabilityRepository: DownloadQualityCapabilityRepository = remember { KugouDownloadQualityCapabilityRepository() },
    downloadQualityPolicy: PlaylistDownloadQualityPolicy = PlaylistDownloadQualityPolicy.ProviderCapabilities,
    catalogActionsEnabled: Boolean = true,
    onDownloadsAdmitted: suspend (
        Collection<Song>,
        com.wenking.samoyedmusic.core.model.AudioQuality?,
    ) -> ManagedDownloadBatchResult = { songs, _ ->
        ManagedDownloadBatchResult(songs.size, 0, 0, 0, songs.size, 0)
    },
    qualifiedPlaybackEntries: ((List<Song>) -> List<PlaybackQueueEntry>)? = null,
    /** Qualified by backend, account, and route ID; absent for legacy synthetic previews. */
    sortPreferenceScope: String? = null,
    presentationState: PlaylistDetailPresentationState =
        rememberPlaylistDetailPresentationState("screen:${detail.id}"),
    listState: LazyListState = rememberPlaylistDetailListState("screen:${detail.id}"),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val capabilities = remember(detail.id, detail.playlist.writeOwnership) {
        playlistCollectionCapabilities(detail.playlist)
    }
    val effectiveCanRemoveFromSource = canRemoveFromSource ?: capabilities.canRemoveFromSource
    val sortOptions = remember(detail.id) { playlistSortOptions(detail.tracks) }
    // Local browsing does not mutate a remote/read-only playlist. Keep the source-write
    // capabilities unchanged while allowing search/sort of tracks already in memory.
    val canBrowseSearch = capabilities.canSearch || detail.tracks.isNotEmpty()
    val canBrowseSort = capabilities.canSort ||
        (detail.tracks.isNotEmpty() && sortOptions.count { it.isSelectable } > 1)
    val selectionPolicy = remember(detail.id, canAddToPlaylist, effectiveCanRemoveFromSource) {
        playlistSelectionPolicy(detail.playlist).copy(
            actions = playlistSelectionPolicy(detail.playlist).actions.map { action ->
                when (action.id) {
                    CollectionSelectionActionId.AddTo -> action.copy(available = canAddToPlaylist)
                    CollectionSelectionActionId.RemoveFromPlaylist -> action.copy(available = effectiveCanRemoveFromSource)
                    else -> action
                }
            },
        )
    }
    val displayedTracks = detail.tracks
    val providerTruthState = rememberProviderSongTruthForSongs(
        displayedTracks,
        enrichMissingDuration = downloadQualityPolicy != PlaylistDownloadQualityPolicy.LiteSingleTruthful,
        incrementalAppendOnly = true,
    )
    val playlistIndexWidth = remember(detail.sourceTrackCount, displayedTracks.size) {
        songIndexColumnWidthForTotal(maxOf(detail.sourceTrackCount, displayedTracks.size))
    }
    var searchState by presentationState.searchState
    val sortPreferences = rememberCollectionSortPreferenceStore()
    var persistedSortId by remember(sortPreferenceScope) {
        mutableStateOf(sortPreferenceScope?.let { sortPreferences.read(it, sortOptions) })
    }
    val sortState = CollectionSortState.create(
        sortOptions,
        if (sortPreferenceScope == null) presentationState.selectedSortOptionId.value else persistedSortId,
    )
    var sortPickerOpen by remember(detail.id) { mutableStateOf(false) }
    var selectionState by remember(detail.id) { mutableStateOf(CollectionSelectionState<String>()) }
    var interactionState by remember(detail.id) { mutableStateOf(PlaylistInteractionState()) }
    val downloadQualityOwner = remember(detail.id, downloadQualityCapabilityRepository, downloadQualityPolicy) {
        PlaylistDownloadQualityStateOwner(downloadQualityCapabilityRepository, downloadQualityPolicy)
    }
    var downloadQualityRetry by remember(detail.id) { mutableStateOf(0) }

    LaunchedEffect(
        downloadQualityOwner,
        interactionState.surface,
        interactionState.downloadRequest,
        detail.tracks,
        isDownloadRootReady,
        downloadQualityRetry,
    ) {
        val request = interactionState.downloadRequest
        if (interactionState.surface == PlaylistInteractionSurface.DownloadQuality && request != null && isDownloadRootReady) {
            downloadQualityOwner.load(request, detail.tracks)
        } else {
            downloadQualityOwner.invalidate()
        }
    }

    LaunchedEffect(detail.tracks) {
        selectionState = selectionState.reconcile(detail.tracks.map(Song::id))
    }
    LaunchedEffect(detail.id, sortState.selectedOptionId) {
        if (presentationState.selectedSortOptionId.value != sortState.selectedOptionId) {
            presentationState.selectedSortOptionId.value = sortState.selectedOptionId
        }
    }

    val displayedTrackIds = remember(displayedTracks) { displayedTracks.map(Song::id) }
    val sortedTracks = remember(displayedTracks, sortState, sortOptions) {
        sortCollectionItems(displayedTracks, sortState, sortOptions)
    }
    val qualifiedRows = remember(sortedTracks, qualifiedPlaybackEntries) {
        qualifiedPlaybackEntries?.invoke(sortedTracks)
    }
    val trackRows = remember(detail.id, sortedTracks) { playlistTrackRows(detail.id, sortedTracks) }
    val searchResults = remember(trackRows, searchState) {
        filterCollectionSearchItems(playlistSearchItems(trackRows), searchState)
    }
    val visibleResults = searchResults.items
    val selectedTracks = remember(displayedTracks, selectionState.selectedIds) {
        selectedPlaylistTracks(displayedTracks, selectionState.selectedIds)
    }
    LibraryCollectionSearchActivity(
        isActive = canBrowseSearch && searchState.isActive,
        onActiveChange = onCollectionSearchActiveChange,
    )

    fun openDownload(scope: PlaylistDownloadScope, tracks: List<Song>) {
        val request = PlaylistDownloadRequest(scope, tracks.map(Song::id))
        if (!isDownloadRootReady) {
            interactionState = interactionState.complete("正在恢复下载状态，请稍候")
        } else if (request.trackIds.isEmpty()) {
            interactionState = interactionState.complete("当前歌曲暂无可下载音质")
        } else {
            downloadQualityOwner.invalidate()
            interactionState = interactionState.openDownload(request)
        }
    }

    LibraryCollectionBackHandler(
        searchActive = searchState.isActive,
        selectionActive = selectionState.isActive,
        onCancelSearch = { searchState = searchState.cancel() },
        onExitSelection = { selectionState = selectionState.exit() },
    )

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val windowWidthDp = maxWidth.value.toInt()
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val phoneChromeInset = if (isPhone) 4.dp else 0.dp
        KcpPage(
            modifier = Modifier.fillMaxSize(),
            contentLane = KcpContentLane.Library,
            compactHorizontalPadding = if (isPhone) 12.dp else null,
        ) {
            Column(Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    state = listState,
                    contentPadding = PaddingValues(
                        top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else 0.dp,
                        bottom = if (selectionState.isActive) KcpSpacing.sm else miniPlayerScrollClearance(
                            if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp,
                        ),
                    ),
                ) {
                item("playlist-hero") {
                Box(Modifier.fillMaxWidth().padding(horizontal = phoneChromeInset)) {
                    PlaylistHeader(
                        detail = detail,
                        onBack = onBack,
                        onPlayAll = {
                            if (detail.providerPagesComplete && displayedTracks.isNotEmpty()) onPlayQueue(sortedTracks, 0)
                        },
                        onDownload = {
                            if (detail.providerPagesComplete) {
                                openDownload(
                                    PlaylistDownloadScope.WholePlaylist,
                                    displayedTracks.filter { isDownloadStructurallyRequestable(it) },
                                )
                            } else {
                                interactionState = interactionState.complete("歌曲仍在加载，完整后可下载全部")
                            }
                        },
                        onShare = { interactionState = interactionState.openShare() },
                        showSaveAction = showSaveAction ?: (capabilities.access == CollectionAccess.READ_ONLY),
                        isSaved = isSaved,
                        saveActionEnabled = saveActionEnabled,
                        saveActionLabel = saveActionLabel,
                        onToggleSaved = onToggleSaved,
                        showDeleteAction = showDeleteAction,
                        onDeletePlaylist = {
                            interactionState = interactionState.openPlaylistDeleteConfirmation()
                        },
                        catalogActionsEnabled = catalogActionsEnabled,
                    )
                }
                if (onOpenOriginalPublicPlaylist != null) {
                    androidx.compose.material3.TextButton(
                        onClick = onOpenOriginalPublicPlaylist,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = if (isPhone) phoneChromeInset else KcpSpacing.md),
                    ) {
                        Text("查看原始公开歌单歌曲（当前收藏副本仍为 0 首）")
                    }
                }
                }
                interactionState.feedback?.let { message ->
                    item("playlist-feedback") {
                    PlaylistFeedbackBanner(
                        message = message,
                        onDismiss = { interactionState = interactionState.clearFeedback() },
                        modifier = Modifier.padding(horizontal = phoneChromeInset).padding(bottom = KcpSpacing.xxs),
                    )
                    }
                }
                item("playlist-toolbar") {
                    Column(if (isPhone) Modifier else Modifier.background(KcpTheme.colors.background)) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = phoneChromeInset)) {
                    when {
                        selectionState.isActive -> LibrarySelectionHeader(
                            selectedCount = selectionState.selectedCount,
                            allSelected = selectionState.isAllSelected(displayedTrackIds),
                            onToggleAll = {
                                selectionState = if (selectionState.isAllSelected(displayedTrackIds)) {
                                    selectionState.deselectAll()
                                } else {
                                    selectionState.selectAll(displayedTrackIds)
                                }
                            },
                            onDone = { selectionState = selectionState.exit() },
                        )

                        searchState.isActive -> LibraryScopedSearchBar(
                            state = searchState,
                            onQueryChange = { query -> searchState = searchState.updateQuery(query) },
                            onCancel = { searchState = searchState.cancel() },
                        )

                        else -> {
                            val playAllToolbarEnabled =
                                catalogActionsEnabled && detail.providerPagesComplete && displayedTracks.isNotEmpty()
                            val onToolbarPlayAll = {
                                if (detail.providerPagesComplete && displayedTracks.isNotEmpty()) onPlayQueue(sortedTracks, 0)
                            }
                            val sortPickerPopup: @Composable () -> Unit = {
                                LibrarySortPicker(
                                    expanded = sortPickerOpen && !searchState.isActive && !selectionState.isActive,
                                    presentation = collectionPickerPresentation(windowWidthDp),
                                    state = sortState,
                                    options = sortOptions,
                                    onOptionSelected = { option ->
                                        val acceptedId = sortState.select(option.id, sortOptions).selectedOptionId
                                        presentationState.selectedSortOptionId.value = acceptedId
                                        if (sortPreferenceScope != null) {
                                            persistedSortId = acceptedId
                                            sortPreferences.write(sortPreferenceScope, acceptedId, sortOptions)
                                        }
                                        sortPickerOpen = false
                                    },
                                    onDismissRequest = { sortPickerOpen = false },
                                )
                            }
                            if (isPhone) {
                                PhonePlaylistToolbar(
                                    songCount = displayedTracks.size,
                                    playAllEnabled = playAllToolbarEnabled,
                                    onPlayAll = onToolbarPlayAll,
                                    canSearch = canBrowseSearch,
                                    onSearchClick = {
                                        sortPickerOpen = false
                                        searchState = searchState.activate()
                                    },
                                    canSort = canBrowseSort,
                                    onSortClick = {
                                        sortPickerOpen = !sortPickerOpen
                                    },
                                    sortPickerContent = sortPickerPopup,
                                    canMultiSelect = capabilities.canMultiSelect && catalogActionsEnabled,
                                    onMultiSelectClick = {
                                        sortPickerOpen = false
                                        selectionState = selectionState.enter()
                                    },
                                )
                            } else {
                                LibraryListToolbar(
                                    songCount = displayedTracks.size,
                                    playAllEnabled = playAllToolbarEnabled,
                                    onPlayAll = onToolbarPlayAll,
                                    actions = buildList {
                                        if (canBrowseSearch) {
                                            add(LibraryToolbarAction("搜索", LibraryIconGraphic.Search, onClick = {
                                                sortPickerOpen = false
                                                searchState = searchState.activate()
                                            }))
                                        }
                                        if (canBrowseSort) {
                                            add(LibraryToolbarAction("排序", LibraryIconGraphic.Sort, onClick = {
                                                sortPickerOpen = true
                                            }, triggerAnchoredContent = sortPickerPopup))
                                        }
                                        if (capabilities.canMultiSelect && catalogActionsEnabled) {
                                            add(LibraryToolbarAction("多选", LibraryIconGraphic.Manage, onClick = {
                                                sortPickerOpen = false
                                                selectionState = selectionState.enter()
                                            }))
                                        }
                                    },
                                )
                            }
                        }
                    }
                    }
                    if (!isPhone) com.wenking.samoyedmusic.feature.library.components.CanonicalCompactSongTableHeader(indexWidth = playlistIndexWidth)
                    }
                }
                if (searchResults.isExplicitNoResult) {
                    item("playlist-no-results") {
                    Box(Modifier.fillMaxWidth()) {
                        LibrarySearchNoResults(searchResults.query, Modifier.fillMaxWidth())
                    }
                    }
                } else {
                    // Render known base tracks immediately; optional metadata must not gate the list.
                        itemsIndexed(visibleResults, key = { _, result -> result.item.id }) { _, result ->
                            val row = result.item.value
                            val track = row.song
                            val collectionIndex = row.queueIndex
                            val current = catalogActionsEnabled &&
                                isCurrentCollectionSongRow(playerState, track, collectionIndex, qualifiedRows)
                            val qualityEvidence = if (detail.playlist.origin == PlaylistOrigin.RemoteCatalog) {
                                MetadataQualityEvidence.CatalogWithoutDefaultStandard
                            } else {
                                MetadataQualityEvidence.Catalog
                            }
                            val providerTruth = providerTruthState.rows[track.id]
                            val truthfulTrack = track.copy(
                                quality = providerTruth?.highestKnownQuality ?: track.quality,
                                playbackAccess = providerTruth?.playbackAccess ?: track.playbackAccess,
                                durationMs = providerTruth?.durationMs ?: track.durationMs,
                            )
                            val presentation = songMetadataPresentation(truthfulTrack, qualityEvidence)
                            val titlePresentation = metadataTitlePresentation(track.title, result.titleMatchRanges)
                            val artistPresentation = metadataArtistPresentation(track.artist, result.artistMatchRanges)
                            LibrarySongRow(
                                presentation = if (isPhone) {
                                    com.wenking.samoyedmusic.feature.library.components.LibrarySongRowPresentation.PhoneCompact
                                } else {
                                    com.wenking.samoyedmusic.feature.library.components.LibrarySongRowPresentation.PadTable
                                },
                                rowNumber = playlistDisplayedIndex(collectionIndex),
                                indexWidth = playlistIndexWidth,
                                title = titlePresentation.label,
                                titleMatchRanges = titlePresentation.matchRanges,
                                isCurrentSong = current,
                                isPlaying = current && playerState.isPlaying,
                                playbackEnabled = catalogActionsEnabled,
                                compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                                    artist = artistPresentation.label,
                                    highestKnownQuality = presentation.highestKnownQuality,
                                    vipLabel = presentation.vipLabel,
                                    durationLabel = presentation.durationLabel,
                                ),
                                onRowPlayback = {
                                    dispatchCollectionSongRowPlayback(
                                        collectionQueue = sortedTracks,
                                        selectedIndex = collectionIndex,
                                        playerState = playerState,
                                        onPlayQueue = onPlayQueue,
                                        onToggleCurrentSong = onPlayPause,
                                        qualifiedQueueEntries = qualifiedRows,
                                    )
                                },
                                onOverflow = if (!catalogActionsEnabled) null else { anchor ->
                                    val access = if (effectiveCanRemoveFromSource && canRemoveTrack(track)) {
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
                                                        onRemoveFromPlaylist(listOf(track.id))
                                                    },
                                                )
                                            } else {
                                                null
                                            },
                                        ),
                                    )
                                },
                                onMv = providerTruth?.mvTarget
                                    ?.takeIf { it.video != null && onRemoteVideoClick != null }
                                    ?.let { target -> { onRemoteVideoClick?.invoke(target) } },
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
                                        size = if (isPhone) 48.dp else LibraryDensity.songArtworkSize,
                                        cornerRadius = KcpRadii.sm,
                                        artworkUrl = track.artworkUrl,
                                        neutralFallback = detail.playlist.origin == PlaylistOrigin.RemoteCatalog,
                                    )
                                },
                                titleContent = {
                                    LibraryHighlightedMatchText(
                                        text = titlePresentation.label,
                                        matchRanges = titlePresentation.matchRanges,
                                        modifier = Modifier.weight(1f, fill = false),
                                        color = KcpTheme.colors.textPrimary,
                                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                },
                                metadata = {
                                    LibraryHighlightedMatchText(
                                        text = artistPresentation.label,
                                        matchRanges = artistPresentation.matchRanges,
                                        modifier = Modifier.weight(CanonicalSongColumnMetrics.artistWeight).padding(horizontal = KcpSpacing.xs),
                                        color = KcpTheme.colors.textSecondary,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    LibraryQualityVipCell(
                                        quality = presentation.highestKnownQuality,
                                        vipLabel = presentation.vipLabel,
                                        modifier = Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                                        showStandard = false,
                                    )
                                    LibraryMetadataCell(
                                        presentation.durationLabel,
                                        Modifier.weight(CanonicalSongColumnMetrics.durationWeight),
                                    )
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
                                    PlaylistAddRequest.of(selectedTracks)?.let(onAddToPlaylist)
                                    selectionState = selectionState.exit()
                                }
                                CollectionSelectionActionId.RemoveFromPlaylist -> {
                                    if (effectiveCanRemoveFromSource &&
                                        selectedTracks.isNotEmpty() &&
                                        selectedTracks.all(canRemoveTrack)
                                    ) {
                                        interactionState = interactionState.openRemovalConfirmation(selectionState.selectedIds)
                                    }
                                }
                                else -> Unit
                            }
                        },
                    )
                }
            }
        }

            val request = interactionState.downloadRequest
            if (interactionState.surface == PlaylistInteractionSurface.DownloadQuality && request != null) {
                val currentState = downloadQualityOwner.state
                val selectedTracksForRequest = request.trackIds.distinct().mapNotNull { id ->
                    detail.tracks.firstOrNull { it.id == id }
                }
                val qualityState = if (currentState is PlaylistDownloadQualityState.Content &&
                    currentState.request == request && currentState.tracks == selectedTracksForRequest
                ) currentState else if (currentState is PlaylistDownloadQualityState.Content) {
                    PlaylistDownloadQualityState.Loading
                } else currentState
                LaunchedEffect(qualityState) {
                    if (qualityState is PlaylistDownloadQualityState.Content &&
                        qualityState.options.none {
                            it.quality == interactionState.selectedDownloadQuality && it.enabled
                        }
                    ) {
                        interactionState = interactionState.copy(
                            selectedDownloadQuality = qualityState.options.firstOrNull { it.enabled }?.quality,
                        )
                    }
                }
                PlaylistDownloadQualitySurface(
                    request = request,
                    state = qualityState,
                    selectedQuality = interactionState.selectedDownloadQuality,
                    windowWidthDp = windowWidthDp,
                    onQualitySelected = { quality ->
                        if (qualityState is PlaylistDownloadQualityState.Content &&
                            qualityState.options.any { it.quality == quality && it.enabled }
                        ) {
                            interactionState = interactionState.selectDownloadQuality(quality)
                        }
                    },
                    onRetry = { downloadQualityRetry++ },
                    onConfirm = {
                        if (!isDownloadRootReady) {
                            interactionState = interactionState.complete("正在恢复下载状态，请稍候")
                            return@PlaylistDownloadQualitySurface
                        }
                        val (songs, quality) = playlistDownloadConfirmation(
                            request, qualityState, interactionState.selectedDownloadQuality, detail.tracks,
                        ) ?: return@PlaylistDownloadQualitySurface
                        downloadQualityOwner.invalidate()
                        interactionState = interactionState.dismissSurface()
                        selectionState = selectionState.exit()
                        scope.launch {
                            val result = onDownloadsAdmitted(songs, quality)
                            interactionState = interactionState.complete(
                                "${managedDownloadBatchNotice(result)} · ${playlistDownloadQualityLabel(quality)}",
                            )
                        }
                    },
                    onDismiss = {
                        downloadQualityOwner.invalidate()
                        interactionState = interactionState.dismissSurface()
                    },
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

            if (interactionState.surface == PlaylistInteractionSurface.ConfirmRemoval) {
                PlaylistRemovalConfirmationSurface(
                    trackCount = interactionState.pendingRemovalIds.size,
                    windowWidthDp = windowWidthDp,
                    onConfirm = {
                        val removedIds = interactionState.pendingRemovalIds
                        val removedCount = onRemoveFromPlaylist(removedIds)
                        selectionState = selectionState.exit()
                        interactionState = interactionState.complete(
                            if (optimisticRemovalFeedbackEnabled) {
                                "已从当前歌单移除 $removedCount 首；全局播放队列保持不变"
                            } else {
                                "已提交移除请求，正在刷新账号歌单"
                            },
                        )
                    },
                    onDismiss = { interactionState = interactionState.dismissSurface() },
                )
            }

            if (interactionState.surface == PlaylistInteractionSurface.ConfirmPlaylistDelete) {
                PlaylistDeleteConfirmationSurface(
                    playlistTitle = detail.title,
                    windowWidthDp = windowWidthDp,
                    confirmEnabled = deleteConfirmEnabled,
                    onConfirm = {
                        interactionState = interactionState.dismissSurface()
                        onDeletePlaylistConfirmed()
                    },
                    onDismiss = { interactionState = interactionState.dismissSurface() },
                )
            }
        }
    }

internal fun formatDuration(durationMs: Long?): String = formatLibraryDuration(durationMs)
