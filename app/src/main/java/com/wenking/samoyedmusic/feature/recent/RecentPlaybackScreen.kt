package com.wenking.samoyedmusic.feature.recent
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState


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
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPlan
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.playlist.StandardManagedBatchDownloadQualitySurface
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.localmusic.managedDownloadBatchNotice
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchResults
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionPolicies
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnPolicy
import com.wenking.samoyedmusic.feature.library.components.LibraryCategoryTabs
import com.wenking.samoyedmusic.feature.library.components.PadLibraryCategoryTabs
import com.wenking.samoyedmusic.feature.favorite.PadSongListToolbar
import com.wenking.samoyedmusic.feature.favorite.PadSongTableHeader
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
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityVipCell
import com.wenking.samoyedmusic.feature.library.components.LibraryVipBadge
import com.wenking.samoyedmusic.feature.library.components.LibraryScopedSearchBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySearchNoResults
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionActionBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRow
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowPresentation
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowSelection
import com.wenking.samoyedmusic.feature.library.components.ResponsiveCanonicalCollectionSongTableHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySortPicker
import com.wenking.samoyedmusic.feature.library.components.rememberCollectionSortPreferenceStore
import com.wenking.samoyedmusic.feature.library.components.LibraryToolbarAction
import com.wenking.samoyedmusic.feature.library.components.collectionPickerPresentation
import com.wenking.samoyedmusic.feature.library.components.canonicalResponsiveSongColumnPolicy
import com.wenking.samoyedmusic.feature.metadata.metadataArtistPresentation
import com.wenking.samoyedmusic.feature.metadata.metadataDurationLabel
import com.wenking.samoyedmusic.feature.metadata.MetadataQualityEvidence
import com.wenking.samoyedmusic.feature.metadata.metadataTitlePresentation
import com.wenking.samoyedmusic.feature.metadata.ProviderSongRowTruth
import com.wenking.samoyedmusic.feature.metadata.providerSongRowLookup
import com.wenking.samoyedmusic.feature.metadata.rememberProviderSongTruthForSongs
import com.wenking.samoyedmusic.feature.metadata.songMetadataPresentation
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.launch
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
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
    onPlayQueue: (List<ProductionRecentSongEntry>, Int) -> Unit,
    onQueueNext: (List<ProductionRecentSongEntry>) -> Unit,
    onPlayPause: () -> Unit,
    onSongOverflow: (ProductionRecentSongEntry, SongOverflowAnchor?) -> Unit,
    downloadLibrary: ProductionDownloadLibrary,
    projection: ProductionRecentPlaybackProjection,
    onPlaylistSelected: (ProductionRecentPlaylistEntry) -> Unit,
    onRemoveHistoryEntries: (Collection<String>) -> Unit,
    modifier: Modifier = Modifier,
    onAlbumSelected: ((ProductionRecentAlbumEntry) -> Unit)? = null,
    onVideoSelected: ((ProductionRecentVideoEntry) -> Unit)? = null,
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
    sortPreferenceScope: String? = null,
) {
    val entries = remember(projection.songs) {
        projection.songs.map { entry ->
            RecentSongEntry(
                historyEntryId = entry.key,
                song = entry.song,
                artworkIdentity = entry.song.artworkUrl ?: entry.key,
            )
        }
    }
    val productionByKey = remember(projection.songs) { projection.songs.associateBy(ProductionRecentSongEntry::key) }
    val pagerState = rememberPagerState(pageCount = { RecentPlaybackCategory.entries.size })
    val selectedCategory = RecentPlaybackCategory.entries[pagerState.settledPage]
    val pagerScope = rememberCoroutineScope()
    val sortPreferences = rememberCollectionSortPreferenceStore()
    var songsState by remember(sortPreferenceScope) {
        mutableStateOf(RecentSongsCollectionState(
            selectedSortOptionId = sortPreferenceScope?.let {
                sortPreferences.read(it, recentSongSortOptions)
            } ?: recentSongSortOptions.first().id,
        ))
    }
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

    LaunchedEffect(pagerState.settledPage) {
        sortExpanded = false
        songsState = songsState.cancelSearch().exitSelection()
    }
    Box(modifier.fillMaxSize().background(KcpTheme.colors.background)) {
        RecentBackground(Modifier.fillMaxSize())
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
            KcpPage(
                contentLane = KcpContentLane.Library,
                compactHorizontalPadding = if (isPhone) 0.dp else null,
            ) {
                val header: @Composable () -> Unit = { RecentHeader(onBack, isPhone = isPhone) }
                val categoryTabs: @Composable () -> Unit = {
                    PadLibraryCategoryTabs(
                        items = RecentPlaybackCategory.entries,
                        selected = RecentPlaybackCategory.entries[pagerState.currentPage],
                        label = RecentPlaybackCategory::label,
                        onSelected = { category ->
                            sortExpanded = false
                            songsState = songsState.cancelSearch().exitSelection()
                            pagerScope.launch { pagerState.animateScrollToPage(category.ordinal) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Column(Modifier.fillMaxSize()) {
                    header()
                    categoryTabs()
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        key = { RecentPlaybackCategory.entries[it].name },
                    ) { page ->
                        val pageModifier = Modifier.fillMaxSize().then(
                            if (isPhone) Modifier else Modifier.padding(vertical = KcpSpacing.xs),
                        )
                        if (RecentPlaybackCategory.entries[page] == RecentPlaybackCategory.Songs) {
                            RecentSongsContent(
                                state = songsState,
                                entries = entries,
                                playerState = playerState,
                                sortExpanded = sortExpanded,
                                onStateChange = { next ->
                                            if (sortPreferenceScope != null &&
                                                next.selectedSortOptionId != songsState.selectedSortOptionId
                                            ) sortPreferences.write(
                                                sortPreferenceScope, next.selectedSortOptionId,
                                                recentSongSortOptions,
                                            )
                                            songsState = next
                                        },
                                onSortExpandedChange = { sortExpanded = it },
                                onPlayQueue = onPlayQueue,
                                onQueueNext = onQueueNext,
                                onPlayPause = onPlayPause,
                                onSongOverflow = onSongOverflow,
                                productionByKey = productionByKey,
                                downloadLibrary = downloadLibrary,
                                onAddToPlaylist = onAddToPlaylist,
                                onVideoSelected = onVideoSelected,
                                header = {},
                                categoryTabs = {},
                                modifier = pageModifier,
                            )
                        } else {
                            RecentBrowseContent(
                                category = RecentPlaybackCategory.entries[page],
                                projection = projection,
                                onPlaylistSelected = onPlaylistSelected,
                                onAlbumSelected = onAlbumSelected,
                                onVideoSelected = onVideoSelected,
                                header = {},
                                categoryTabs = {},
                                modifier = pageModifier,
                            )
                        }
                    }
                }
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
    onPlayQueue: (List<ProductionRecentSongEntry>, Int) -> Unit,
    onQueueNext: (List<ProductionRecentSongEntry>) -> Unit,
    onPlayPause: () -> Unit,
    onSongOverflow: (ProductionRecentSongEntry, SongOverflowAnchor?) -> Unit,
    productionByKey: Map<String, ProductionRecentSongEntry>,
    downloadLibrary: ProductionDownloadLibrary,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onVideoSelected: ((ProductionRecentVideoEntry) -> Unit)?,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDownloadPlan by remember { mutableStateOf<ManagedDownloadPlan?>(null) }
    var downloadNotice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val presentation = collectionPickerPresentation(maxWidth.value.toInt())
        val showPadSongTableHeader = maxWidth >= 600.dp
        val results = state.searchResults(entries)
        val displayedEntries = state.displayedEntries(entries)
        val displayedQueue = displayedEntries.mapNotNull { productionByKey[it.historyEntryId] }
        val selectedIds = state.selection.selectedIds.toSet()
        val selectedSongs = state.sortedEntries(entries)
            .filter { it.historyEntryId in selectedIds }
            .map(RecentSongEntry::song)
        val downloadPlan = downloadLibrary.planDownloads(selectedSongs)
        val providerTruthState = rememberProviderSongTruthForSongs(entries.map(RecentSongEntry::song))

        pendingDownloadPlan?.let { pendingPlan ->
            StandardManagedBatchDownloadQualitySurface(
                songs = pendingPlan.eligibleMissingSongs,
                isDownloadRootReady = pendingPlan.isRootReady,
                repository = downloadLibrary.standardDownloadCapabilities,
                onConfirm = { _, quality ->
                    pendingDownloadPlan = null
                    onStateChange(state.exitSelection())
                    scope.launch {
                        downloadNotice = managedDownloadBatchNotice(
                            downloadLibrary.confirmDownloads(pendingPlan, quality),
                        )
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
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(
                    start = if (isPhone) 12.dp else 0.dp,
                    end = if (isPhone) 12.dp else 0.dp,
                    top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else 0.dp,
                    bottom = if (state.selection.isActive) KcpSpacing.sm else miniPlayerScrollClearance(
                        if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp,
                    ),
                ),
            ) {
                item("recent-song-controls") {
                    Column(Modifier.fillMaxWidth()) {
                        when {
                            state.search.isActive -> LibraryScopedSearchBar(
                                state = state.search,
                                onQueryChange = { onStateChange(state.updateSearchQuery(it)) },
                                onCancel = { onStateChange(state.cancelSearch()) },
                                modifier = Modifier.padding(
                                    horizontal = if (isPhone) 4.dp else 0.dp,
                                    vertical = if (isPhone) 4.dp else 0.dp,
                                ),
                            )

                            state.selection.isActive -> LibrarySelectionHeader(
                                selectedCount = state.selection.selectedCount,
                                allSelected = state.selection.isAllSelected(
                                    state.sortedEntries(entries).map(RecentSongEntry::historyEntryId),
                                ),
                                onToggleAll = { onStateChange(state.toggleSelectAll(entries)) },
                                onDone = { onStateChange(state.exitSelection()) },
                                modifier = Modifier.padding(
                                    horizontal = if (isPhone) 4.dp else 0.dp,
                                    vertical = if (isPhone) 4.dp else 0.dp,
                                ),
                            )

                            else -> PadSongListToolbar(
                                songCount = entries.size,
                                onPlayAll = {
                                    displayedQueue.takeIf { it.isNotEmpty() }?.let { onPlayQueue(it, 0) }
                                },
                                onSearchClick = {
                                    onSortExpandedChange(false)
                                    onStateChange(state.activateSearch())
                                },
                                onSortClick = { onSortExpandedChange(!sortExpanded) },
                                onManageClick = {
                                    onSortExpandedChange(false)
                                    onStateChange(state.enterSelection())
                                },
                                sortExpanded = sortExpanded,
                                modifier = Modifier.padding(horizontal = if (isPhone) 4.dp else 0.dp),
                                sortPickerContent = {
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
                                },
                            )
                        }
                    }
                }
                if (showPadSongTableHeader) {
                    stickyHeader("recent-table-header") {
                        PadSongTableHeader(
                            modifier = Modifier.fillMaxWidth().background(KcpTheme.colors.background),
                        )
                    }
                }
                when {
                    entries.isEmpty() -> item("recent-empty") {
                        LibraryEmptyState(
                            title = "暂无最近播放",
                            message = "在当前设备实际播放过的歌曲会显示在这里",
                            modifier = Modifier.fillMaxWidth().padding(horizontal = if (isPhone) 4.dp else 0.dp),
                            graphic = LibraryIconGraphic.HistoryMusic,
                        )
                    }

                    results.isExplicitNoResult -> item("recent-no-results") {
                        LibrarySearchNoResults(
                            query = results.query,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = if (isPhone) 4.dp else 0.dp),
                        )
                    }

                    else -> {
                        // History rows can render without waiting for auxiliary metadata.
                        recentSongRows(
                            state = state,
                            entries = displayedEntries,
                            searchResults = results,
                            playerState = playerState,
                            isPhone = isPhone,
                            columnPolicy = columnPolicy,
                            onStateChange = onStateChange,
                            onPlayQueue = onPlayQueue,
                            onPlayPause = onPlayPause,
                            onSongOverflow = onSongOverflow,
                            productionByKey = productionByKey,
                            providerTruth = providerTruthState.rows,
                            onVideoSelected = onVideoSelected,
                        )
                    }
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
                                    .mapNotNull { productionByKey[it.historyEntryId] }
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
    isPhone: Boolean,
    columnPolicy: CanonicalSongColumnPolicy,
    onStateChange: (RecentSongsCollectionState) -> Unit,
    onPlayQueue: (List<ProductionRecentSongEntry>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongOverflow: (ProductionRecentSongEntry, SongOverflowAnchor?) -> Unit,
    productionByKey: Map<String, ProductionRecentSongEntry>,
    providerTruth: Map<String, ProviderSongRowTruth>,
    onVideoSelected: ((ProductionRecentVideoEntry) -> Unit)?,
) {
    val queue = entries.mapNotNull { productionByKey[it.historyEntryId] }
    itemsIndexed(entries, key = { _, entry -> entry.historyEntryId }) { index, entry ->
                    val production = productionByKey[entry.historyEntryId]
                    val current = selectsCurrentRecentPlayback(playerState.currentOccurrence, production)
                    val result = searchResults.items.first { it.item.id == entry.historyEntryId }
                    val truth = providerTruth[entry.song.id]
                    val truthfulSong = entry.song.copy(
                        quality = truth?.highestKnownQuality ?: entry.song.quality,
                        playbackAccess = truth?.playbackAccess ?: entry.song.playbackAccess,
                    )
                    val presentation = songMetadataPresentation(
                        truthfulSong,
                        qualityEvidence = MetadataQualityEvidence.CatalogWithoutDefaultStandard,
                    )
                    val mvEntry = recentSongRowMvEntry(
                        song = entry.song,
                        production = production,
                        target = truth?.mvTarget,
                    )
                    val titlePresentation = metadataTitlePresentation(entry.song.title, result.titleMatchRanges)
                    val artistPresentation = metadataArtistPresentation(entry.song.artist, result.artistMatchRanges)
                    LibrarySongRow(
                        presentation = if (isPhone) LibrarySongRowPresentation.PhoneCompact else LibrarySongRowPresentation.PadTable,
                        rowNumber = index + 1,
                        title = titlePresentation.label,
                        titleMatchRanges = titlePresentation.matchRanges,
                        isCurrentSong = current,
                        isPlaying = current && playerState.isPlaying,
                        compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                            artist = artistPresentation.label,
                            highestKnownQuality = presentation.highestKnownQuality,
                            vipLabel = presentation.vipLabel,
                            durationLabel = presentation.durationLabel,
                        ),
                        onRowPlayback = {
                            if (current) onPlayPause() else onPlayQueue(queue, index)
                        },
                        onOverflow = { anchor ->
                            productionByKey[entry.historyEntryId]?.let { production ->
                                onSongOverflow(production, anchor)
                            }
                        },
                        onMv = mvEntry?.takeIf { onVideoSelected != null }?.let { videoEntry ->
                            { onVideoSelected?.invoke(videoEntry) }
                        },
                        selection = state.selection.takeIf { it.isActive }?.let { selection ->
                            LibrarySongRowSelection(
                                selected = entry.historyEntryId in selection.selectedIds,
                                onToggle = { onStateChange(state.toggleSelection(entry.historyEntryId)) },
                            )
                        },
                        artwork = {
                            RecentArtwork(
                                identity = entry.artworkIdentity,
                                artworkUrl = presentation.artworkUrl,
                                size = if (isPhone) 48.dp else LibraryDensity.songArtworkSize,
                            )
                        },
                        titleTrailing = {
                            if (columnPolicy.showQualityInTitle) {
                                LibraryQualityBadge(presentation.highestKnownQuality)
                                presentation.vipLabel?.let { LibraryVipBadge(it) }
                            }
                        },
                        metadata = {
                            if (columnPolicy.showArtistColumn) {
                                LibraryHighlightedMatchText(
                                    text = artistPresentation.label,
                                    matchRanges = artistPresentation.matchRanges,
                                    modifier = Modifier.weight(CanonicalSongColumnMetrics.artistWeight).padding(horizontal = KcpSpacing.xs),
                                    color = KcpTheme.colors.textSecondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (columnPolicy.showQualityColumn) {
                                LibraryQualityVipCell(
                                    quality = presentation.highestKnownQuality,
                                    vipLabel = presentation.vipLabel,
                                    modifier = Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                                    showStandard = false,
                                )
                            }
                            LibraryMetadataCell(
                                presentation.durationLabel,
                                Modifier.weight(CanonicalSongColumnMetrics.durationWeight),
                            )
                        },
                    )
    }
}

internal fun recentSongRowMvEntry(
    song: Song,
    production: ProductionRecentSongEntry?,
    target: SongRowMvTarget?,
): ProductionRecentVideoEntry? {
    val recent = production ?: return null
    val mvTarget = target ?: return null
    if (providerSongRowLookup(song)?.relationSongId != mvTarget.songRef.nativeId) return null
    val video = mvTarget.video ?: return null
    return ProductionRecentVideoEntry(
        key = mvTarget.videoRef.canonicalId(),
        relationSongKey = mvTarget.songRef.canonicalId(),
        title = video.title,
        artistDisplayName = video.artistDisplayNames.joinToString("、"),
        artworkUrl = null,
        durationMs = video.durationMs,
        lastPlayedSequence = recent.lastPlayedSequence,
    )
}

internal fun formatRecentDuration(durationMs: Long?): String = metadataDurationLabel(durationMs)
