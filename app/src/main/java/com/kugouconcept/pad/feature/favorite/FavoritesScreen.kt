package com.kugouconcept.pad.feature.favorite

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpContentLane
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.entitydetail.FakeEntityDetailCatalog
import com.kugouconcept.pad.feature.entitydetail.asFavoriteVideo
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
import com.kugouconcept.pad.feature.player.FakeFavoriteUiState
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.feature.songaction.SongDownloadState
import com.kugouconcept.pad.feature.songaction.remoteSongActionRequest
import com.kugouconcept.pad.feature.playlist.PlaylistAddRequest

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
    downloadLibrary: Stage1DownloadLibraryState,
    modifier: Modifier = Modifier,
    onArtistSelected: ((FavoriteArtist) -> Unit)? = null,
    onAlbumSelected: ((FavoriteAlbum) -> Unit)? = null,
    onVideoSelected: ((FavoriteVideo) -> Unit)? = null,
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
) {
    val state = rememberFavoritesUiState()
    var songsState by remember { mutableStateOf(FavoriteSongsCollectionState()) }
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

    Box(modifier = modifier.fillMaxSize()) {
        FavoritesBackground(Modifier.fillMaxSize())
        KcpPage(contentLane = KcpContentLane.Library) {
            Column(Modifier.fillMaxSize().padding(top = KcpSpacing.xs)) {
                FavoritesHeader(
                    selectedCollection = state.selectedCollection,
                    onCollectionSelected = { collection ->
                        sortExpanded = false
                        songsState = songsState.cancelSearch().exitSelection()
                        state.selectCollection(collection)
                    },
                    onBack = onBack,
                )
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
                when {
                    state.selectedCollection == FavoriteCollectionSegment.Purchased -> {
                        PurchasedCollectionEmptyState(
                            category = state.selectedCategory,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }

                    state.selectedCategory == FavoriteContentCategory.Songs -> {
                        FavoriteSongsContent(
                            state = songsState,
                            songs = favoriteState.favoriteSongs,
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
                                FakeEntityDetailCatalog.video(videoId)?.let { onVideoSelected?.invoke(it.asFavoriteVideo()) }
                            },
                            onAddToPlaylist = onAddToPlaylist,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    else -> FavoriteBrowseContent(
                        category = state.selectedCategory,
                        artists = favoriteState.favoriteArtists,
                        albums = favoriteState.favoriteAlbums,
                        videos = favoriteState.favoriteVideos,
                        onArtistSelected = onArtistSelected,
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
    downloadLibrary: Stage1DownloadLibraryState,
    onVideoClick: (String) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDownloadPlan by remember { mutableStateOf<Stage1DownloadPlan?>(null) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val presentation = collectionPickerPresentation(maxWidth.value.toInt())
        val results = state.searchResults(songs)
        val sortedSongs = state.sortedSongs(songs)
        val displayedSongs = state.displayedSongs(songs)
        val selectedIds = state.selection.selectedIds.toSet()
        val selectedSongs = sortedSongs.filter { it.id in selectedIds }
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
                    allSelected = state.selection.isAllSelected(sortedSongs.map(Song::id)),
                    onToggleAll = { onStateChange(state.toggleSelectAll(songs)) },
                    onDone = { onStateChange(state.exitSelection()) },
                )

                else -> LibraryListToolbar(
                    songCount = songs.size,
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

            when {
                songs.isEmpty() -> LibraryEmptyState(
                    title = "暂无收藏的歌曲",
                    message = "收藏歌曲后会显示在这里",
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )

                results.isExplicitNoResult -> com.kugouconcept.pad.feature.library.components.LibrarySearchNoResults(
                    query = results.query,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )

                else -> FavoriteSongRows(
                    state = state,
                    searchResults = results,
                    displayedSongs = displayedSongs,
                    playerState = playerState,
                    onStateChange = onStateChange,
                    onPlayQueue = onPlayQueue,
                    onPlayPause = onPlayPause,
                    onSongActionRequest = onSongActionRequest,
                    onVideoClick = onVideoClick,
                    modifier = Modifier.weight(1f),
                )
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
private fun FavoriteSongRows(
    state: FavoriteSongsCollectionState,
    searchResults: com.kugouconcept.pad.feature.library.components.CollectionSearchResults<Song>,
    displayedSongs: List<Song>,
    playerState: PlayerUiState,
    onStateChange: (FavoriteSongsCollectionState) -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val showArtist = maxWidth >= 760.dp
        val showDuration = maxWidth >= 620.dp
        Column(Modifier.fillMaxSize()) {
            LibrarySongTableHeader {
                LibraryTableHeaderCell("#", Modifier.width(LibraryDensity.indexColumnWidth))
                LibraryTableHeaderCell("歌曲", Modifier.weight(2.2f))
                if (showArtist) LibraryTableHeaderCell("歌手", Modifier.weight(1.35f))
                if (showDuration) LibraryTableHeaderCell("时长", Modifier.width(92.dp))
                LibraryTableHeaderCell("操作", Modifier.width(LibraryDensity.actionsColumnWidth))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(displayedSongs, key = { _, song -> song.id }) { index, song ->
                    val playback = favoriteSongPlaybackState(song, playerState)
                    val result = searchResults.items.first { it.item.id == song.id }
                    LibrarySongRow(
                        rowNumber = index + 1,
                        title = song.title,
                        titleMatchRanges = result.titleMatchRanges,
                        isCurrentSong = playback.isCurrent,
                        isPlaying = playback.isPlaying,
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
                                    canDownload = true,
                                ),
                            )
                        },
                        onMv = FakeEntityDetailCatalog.videoForSong(song.id)
                            ?.let { video -> ({ onVideoClick(video.id) }) },
                        selection = state.selection.takeIf { it.isActive }?.let { selection ->
                            LibrarySongRowSelection(
                                selected = song.id in selection.selectedIds,
                                onToggle = { onStateChange(state.toggleSelection(song.id)) },
                            )
                        },
                        artwork = { FavoriteArtwork(song) },
                        titleTrailing = { LibraryQualityBadge(song.quality) },
                        metadata = {
                            if (showArtist) {
                                LibraryHighlightedMatchText(
                                    text = song.artist,
                                    matchRanges = result.artistMatchRanges,
                                    modifier = Modifier.weight(1.35f).padding(horizontal = KcpSpacing.xs),
                                    color = KcpTheme.colors.textSecondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (showDuration) {
                                LibraryMetadataCell(formatLibraryDuration(song.durationMs), Modifier.width(92.dp))
                            }
                        },
                    )
                }
            }
        }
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
