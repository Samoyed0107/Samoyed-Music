package com.wenking.samoyedmusic.feature.favorite
import com.wenking.samoyedmusic.core.design.tabContentMotion

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import com.wenking.samoyedmusic.feature.entitydetail.asFavoriteVideo
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPlan
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.playlist.StandardManagedBatchDownloadQualitySurface
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.localmusic.managedDownloadBatchNotice
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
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
import com.wenking.samoyedmusic.feature.library.components.LibraryVipBadge
import com.wenking.samoyedmusic.feature.library.components.LibraryScopedSearchBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionActionBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRow
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowSelection
import com.wenking.samoyedmusic.feature.library.components.ResponsiveCanonicalCollectionSongTableHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySortPicker
import com.wenking.samoyedmusic.feature.library.components.rememberCollectionSortPreferenceStore
import com.wenking.samoyedmusic.feature.library.components.LibraryToolbarAction
import com.wenking.samoyedmusic.feature.library.components.collectionPickerPresentation
import com.wenking.samoyedmusic.feature.library.components.canonicalResponsiveSongColumnPolicy
import com.wenking.samoyedmusic.feature.library.components.dispatchCollectionSongRowPlayback
import com.wenking.samoyedmusic.feature.metadata.MetadataQualityEvidence
import com.wenking.samoyedmusic.feature.metadata.metadataArtistPresentation
import com.wenking.samoyedmusic.feature.metadata.metadataTitlePresentation
import com.wenking.samoyedmusic.feature.metadata.songMetadataPresentation
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.player.FakeFavoriteUiState
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import kotlinx.coroutines.launch
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest

internal fun favoriteStage1SelectionPolicy(downloadEnabled: Boolean) = CollectionSelectionPolicies.favorites.copy(
    actions = CollectionSelectionPolicies.favorites.actions.map { action ->
        when (action.id) {
            CollectionSelectionActionId.Download -> action.copy(available = downloadEnabled)

            else -> action
        }
    },
)

@Composable
fun FavoritesScreen(
    playerState: PlayerUiState,
    favoriteState: FakeFavoriteUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    downloadLibrary: ProductionDownloadLibrary,
    modifier: Modifier = Modifier,
    sortPreferenceScope: String? = null,
    onArtistSelected: ((FavoriteArtist) -> Unit)? = null,
    onAlbumSelected: ((FavoriteAlbum) -> Unit)? = null,
    onVideoSelected: ((FavoriteVideo) -> Unit)? = null,
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
) {
    val state = rememberFavoritesUiState()
    val sortPreferences = rememberCollectionSortPreferenceStore()
    var songsState by rememberSaveable(sortPreferenceScope, stateSaver = FavoriteSongsCollectionState.Saver) {
        mutableStateOf(FavoriteSongsCollectionState(
            selectedSortOptionId = sortPreferenceScope?.let {
                sortPreferences.read(it, favoriteSongSortOptions)
            } ?: favoriteSongSortOptions.first().id,
        ))
    }
    var sortExpanded by remember { mutableStateOf(false) }
    val songsVisible = state.selectedCollection == FavoriteCollectionSegment.Favorites &&
        state.selectedCategory == FavoriteContentCategory.Songs

    LibraryCollectionSearchActivity(
        isActive = songsVisible && songsState.search.isActive,
        onActiveChange = onCollectionSearchActiveChange,
    )

    LaunchedEffect(favoriteState.favoriteSongIds, favoriteState.songCatalog) {
        songsState = songsState.reconcileSongs(favoriteState.favoriteSongs)
    }

    LibraryCollectionBackHandler(
        searchActive = songsVisible && songsState.search.isActive,
        selectionActive = songsVisible && songsState.selection.isActive,
        onCancelSearch = { songsState = songsState.cancelSearch() },
        onExitSelection = { songsState = songsState.exitSelection() },
    )

    if (songsState.pendingRemovalIds.isNotEmpty()) {
        LibraryCollectionRemovalConfirmation(
            title = "移出收藏",
            message = "确定移出已选择的 ${songsState.pendingRemovalIds.size} 首歌曲吗？此操作仅影响当前收藏列表。",
            confirmLabel = "移出收藏",
            onConfirm = {
                val removedIds = songsState.pendingRemovalIds
                favoriteState.removeAll(removedIds)
                songsState = songsState.confirmRemoval()
            },
            onDismiss = { songsState = songsState.cancelRemoval() },
        )
    }

    val contentMotion = Modifier.tabContentMotion(FavoriteContentCategory.entries.indexOf(state.selectedCategory))
    Box(modifier = modifier.fillMaxSize()) {
        FavoritesBackground(Modifier.fillMaxSize())
        KcpPage(contentLane = KcpContentLane.Library) {
            val header: @Composable () -> Unit = {
                FavoritesHeader(
                    selectedCollection = state.selectedCollection,
                    onCollectionSelected = { collection ->
                        sortExpanded = false
                        songsState = songsState.cancelSearch().exitSelection()
                        state.selectCollection(collection)
                    },
                    onBack = onBack,
                )
            }
            val categoryTabs: @Composable () -> Unit = {
                LibraryCategoryTabs(
                    items = FavoriteContentCategory.entries,
                    selectedItem = state.selectedCategory,
                    label = FavoriteContentCategory::label,
                    onItemSelected = { category ->
                        sortExpanded = false
                        songsState = songsState.cancelSearch().exitSelection()
                        state.selectCategory(category)
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 48.dp),
                )
            }
            when {
                state.selectedCollection == FavoriteCollectionSegment.Purchased -> {
                    FavoritePurchasedContent(
                        category = state.selectedCategory,
                        header = header,
                        categoryTabs = categoryTabs,
                        modifier = Modifier.fillMaxSize().padding(top = KcpSpacing.xs).then(contentMotion),
                    )
                }

                state.selectedCategory == FavoriteContentCategory.Songs -> {
                    FavoriteSongsContent(
                            state = songsState,
                            songs = favoriteState.favoriteSongs,
                            playerState = playerState,
                            sortExpanded = sortExpanded,
                            onStateChange = { next ->
                                if (sortPreferenceScope != null &&
                                    next.selectedSortOptionId != songsState.selectedSortOptionId
                                ) sortPreferences.write(
                                    sortPreferenceScope, next.selectedSortOptionId, favoriteSongSortOptions,
                                )
                                songsState = next
                            },
                            onSortExpandedChange = { sortExpanded = it },
                            onPlayQueue = onPlayQueue,
                            onQueueNext = onQueueNext,
                            onPlayPause = onPlayPause,
                            onSongActionRequest = onSongActionRequest,
                            downloadLibrary = downloadLibrary,
                            onVideoClick = { videoId ->
                                FakeEntityDetailCatalog.video(videoId)?.let { onVideoSelected?.invoke(it.asFavoriteVideo()) }
                            },
                            onAddToPlaylist = onAddToPlaylist,
                        header = header,
                        categoryTabs = categoryTabs,
                        modifier = Modifier.fillMaxSize().padding(top = KcpSpacing.xs).then(contentMotion),
                    )
                }

                else -> FavoriteBrowseContent(
                    category = state.selectedCategory,
                    artists = favoriteState.favoriteArtists,
                    albums = favoriteState.favoriteAlbums,
                    videos = favoriteState.favoriteVideos,
                    onArtistSelected = onArtistSelected,
                    onAlbumSelected = onAlbumSelected,
                    onVideoSelected = onVideoSelected?.let { callback ->
                        { record ->
                            FakeEntityDetailCatalog.video(record.id)
                                ?.asFavoriteVideo()
                                ?.let(callback)
                        }
                    },
                    header = header,
                    categoryTabs = categoryTabs,
                    modifier = Modifier.fillMaxSize().padding(top = KcpSpacing.xs).then(contentMotion),
                )
            }
        }
    }
}

@Composable
private fun FavoriteSongsContent(
    state: FavoriteSongsCollectionState,
    songs: List<Song>,
    playerState: PlayerUiState,
    sortExpanded: Boolean,
    onStateChange: (FavoriteSongsCollectionState) -> Unit,
    onSortExpandedChange: (Boolean) -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    downloadLibrary: ProductionDownloadLibrary,
    onVideoClick: (String) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var pendingDownloadPlan by remember { mutableStateOf<ManagedDownloadPlan?>(null) }
    var downloadNotice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val presentation = collectionPickerPresentation(maxWidth.value.toInt())
        val results = state.searchResults(songs)
        val sortedSongs = state.sortedSongs(songs)
        val displayedSongs = state.displayedSongs(songs)
        val selectedIds = state.selection.selectedIds.toSet()
        val selectedSongs = sortedSongs.filter { it.id in selectedIds }
        val downloadPlan = downloadLibrary.planDownloads(selectedSongs)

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
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState) {
                item("favorites-header") { header() }
                stickyHeader("favorites-song-controls") {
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
                    allSelected = state.selection.isAllSelected(sortedSongs.map(Song::id)),
                    onToggleAll = { onStateChange(state.toggleSelectAll(songs)) },
                    onDone = { onStateChange(state.exitSelection()) },
                )

                            else -> LibraryListToolbar(
                    songCount = songs.size,
                    raisedMaterial = true,
                    onPlayAll = {
                        displayedSongs.takeIf { it.isNotEmpty() }?.let { onPlayQueue(it, 0) }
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
                                options = favoriteSongSortOptions,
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
                    playAllContentDescription = "播放全部收藏歌曲",
                            )
                        }
                        if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600) com.wenking.samoyedmusic.feature.library.components.CanonicalCompactSongTableHeader()
                    }
                }
                when {
                    songs.isEmpty() -> item("favorites-empty") {
                        LibraryEmptyState(
                            title = "暂无收藏的歌曲",
                            message = "收藏歌曲后会显示在这里",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    results.isExplicitNoResult -> item("favorites-no-results") {
                        com.wenking.samoyedmusic.feature.library.components.LibrarySearchNoResults(
                            query = results.query,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    else -> favoriteSongRows(
                        state = state,
                        searchResults = results,
                        displayedSongs = displayedSongs,
                        playerState = playerState,
                        columnPolicy = columnPolicy,
                        onStateChange = onStateChange,
                        onPlayQueue = onPlayQueue,
                        onPlayPause = onPlayPause,
                        onSongActionRequest = onSongActionRequest,
                        onVideoClick = onVideoClick,
                    )
                }
            }

            if (state.selection.isActive) {
                LibrarySelectionActionBar(
                    policy = favoriteStage1SelectionPolicy(downloadPlan.selectedCount > 0),
                    selectedCount = state.selection.selectedCount,
                    onAction = { action ->
                        when (action) {
                            CollectionSelectionActionId.PlayNext -> {
                                val selected = sortedSongs.filter { it.id in selectedIds }
                                onQueueNext(selected)
                                onStateChange(state.exitSelection())
                            }

                            CollectionSelectionActionId.RemoveFavorite -> onStateChange(state.requestRemoval())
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
private fun FavoritePurchasedContent(
    category: FavoriteContentCategory,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier) {
        item("favorites-header") { header() }
        stickyHeader("favorites-categories") {
            Box(Modifier.fillMaxWidth().background(KcpTheme.colors.background)) { categoryTabs() }
        }
        item("favorites-purchased-empty") {
            PurchasedCollectionEmptyState(category = category, modifier = Modifier.fillMaxWidth())
        }
    }
}

private fun LazyListScope.favoriteSongRows(
    state: FavoriteSongsCollectionState,
    searchResults: com.wenking.samoyedmusic.feature.library.components.CollectionSearchResults<Song>,
    displayedSongs: List<Song>,
    playerState: PlayerUiState,
    columnPolicy: CanonicalSongColumnPolicy,
    onStateChange: (FavoriteSongsCollectionState) -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
) {
    itemsIndexed(displayedSongs, key = { _, song -> song.id }) { index, song ->
                    val playback = favoriteSongPlaybackState(song, playerState)
                    val result = searchResults.items.first { it.item.id == song.id }
                    val presentation = songMetadataPresentation(
                        song,
                        MetadataQualityEvidence.CatalogWithoutDefaultStandard,
                    )
                    val titlePresentation = metadataTitlePresentation(song.title, result.titleMatchRanges)
                    val artistPresentation = metadataArtistPresentation(song.artist, result.artistMatchRanges)
                    LibrarySongRow(
                        presentation = com.wenking.samoyedmusic.feature.library.components.responsiveLibrarySongRowPresentation(),
                        rowNumber = index + 1,
                        title = titlePresentation.label,
                        titleMatchRanges = titlePresentation.matchRanges,
                        isCurrentSong = playback.isCurrent,
                        isPlaying = playback.isPlaying,
                        compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                            artist = artistPresentation.label,
                            highestKnownQuality = presentation.highestKnownQuality,
                            vipLabel = presentation.vipLabel,
                            durationLabel = presentation.durationLabel,
                        ),
                        onRowPlayback = {
                            dispatchCollectionSongRowPlayback(
                                collectionQueue = displayedSongs,
                                selectedIndex = index,
                                playerState = playerState,
                                onPlayQueue = onPlayQueue,
                                onToggleCurrentSong = onPlayPause,
                            )
                        },
                        onOverflow = { anchor ->
                            onSongActionRequest(
                                remoteSongActionRequest(
                                    song = song,
                                    context = SongActionContext.Favorites,
                                    anchor = anchor,
                                ),
                            )
                        },
                        onMv = null,
                        selection = state.selection.takeIf { it.isActive }?.let { selection ->
                            LibrarySongRowSelection(
                                selected = song.id in selection.selectedIds,
                                onToggle = { onStateChange(state.toggleSelection(song.id)) },
                            )
                        },
                        artwork = { FavoriteArtwork(song) },
                        titleTrailing = {
                            if (columnPolicy.showQualityInTitle) {
                                LibraryQualityBadge(presentation.highestKnownQuality)
                            }
                            presentation.vipLabel?.let { LibraryVipBadge(it) }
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
                                LibraryQualityCell(
                                    presentation.highestKnownQuality,
                                    Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                                )
                            }
                            if (columnPolicy.showDurationColumn) {
                                LibraryMetadataCell(
                                    presentation.durationLabel,
                                    Modifier.weight(CanonicalSongColumnMetrics.durationWeight),
                                )
                            }
                        },
                    )
    }
}

@Composable
private fun PurchasedCollectionEmptyState(
    category: FavoriteContentCategory,
    modifier: Modifier = Modifier,
) {
    LibraryEmptyState(
        title = "暂无已购${category.label}",
        message = "当前批准数据未提供已购目录，本页不会复制收藏内容填充",
        modifier = modifier,
    )
}
