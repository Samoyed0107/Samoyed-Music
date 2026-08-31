package com.kugouconcept.pad.feature.localmusic

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpContentLane
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.entitydetail.FakeEntityDetailCatalog
import com.kugouconcept.pad.feature.library.components.*
import com.kugouconcept.pad.playback.PlayerUiState
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.feature.songaction.SongOverflowAnchor
import com.kugouconcept.pad.feature.playlist.PlaylistAddRequest
import kotlinx.coroutines.delay

@Composable
fun LocalDownloadScreen(
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    externalLibrary: Stage1ExternalLocalLibraryState,
    downloadLibrary: Stage1DownloadLibraryState,
    modifier: Modifier = Modifier,
    onLocalArtistSongs: ((LocalArtistCollection) -> Unit)? = null,
    onLocalAlbumSongs: ((LocalAlbumCollection) -> Unit)? = null,
    onDownloadArtistSongs: ((LocalArtistCollection) -> Unit)? = null,
    onDownloadAlbumSongs: ((LocalAlbumCollection) -> Unit)? = null,
    onVideoClick: (String) -> Unit = {},
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
) {
    var selectedSection by rememberSaveable { mutableStateOf(LocalDownloadSection.Local) }
    var selectedCategory by rememberSaveable { mutableStateOf(LocalMediaCategory.Songs) }
    var searchState by remember { mutableStateOf(CollectionSearchState()) }
    var sortState by remember {
        mutableStateOf(CollectionSortState.create(localTrackSortOptions(LocalDownloadSection.Local)))
    }
    var selectionState by remember { mutableStateOf(CollectionSelectionState<String>()) }
    var sortExpanded by remember { mutableStateOf(false) }
    var pageMoreExpanded by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<LocalConfirmationRequest?>(null) }
    var operationNotice by remember { mutableStateOf<String?>(null) }

    val localTracks = derivedLocalTracks(externalLibrary.externalTracks, downloadLibrary.downloadedTracks)
    val sourceTracks: List<LocalDownloadTrack> = when (selectedSection) {
        LocalDownloadSection.Local -> localTracks
        LocalDownloadSection.Downloaded -> downloadLibrary.downloadedTracks
    }
    val sortOptions = localTrackSortOptions(selectedSection)
    val collection = localTrackCollectionResult(sourceTracks, searchState, sortState, sortOptions)
    val visibleTracks = collection.tracks
    val selectedTracks = visibleTracks.filter { it.id in selectionState.selectedIds }
    val localPlan = localSelectionPlan(selectedTracks)
    val selectionPolicy = when (selectedSection) {
        LocalDownloadSection.Local -> localUnionSelectionPolicy(localPlan)
        LocalDownloadSection.Downloaded -> CollectionSelectionPolicies.download
    }

    LibraryCollectionSearchActivity(
        isActive = selectedCategory == LocalMediaCategory.Songs && searchState.isActive,
        onActiveChange = onCollectionSearchActiveChange,
    )

    fun resetSongModes() {
        searchState = CollectionSearchState()
        selectionState = CollectionSelectionState()
        sortExpanded = false
    }

    fun startScan() {
        externalLibrary.startScan()
    }

    LaunchedEffect(externalLibrary.scanState) {
        if (externalLibrary.scanState == LocalScanState.Scanning) {
            delay(900)
            externalLibrary.completeScan()
        }
    }
    LaunchedEffect(visibleTracks.map { it.id }) {
        selectionState = selectionState.reconcile(visibleTracks.map { it.id })
    }
    LibraryCollectionBackHandler(
        searchActive = searchState.isActive,
        selectionActive = selectionState.isActive,
        onCancelSearch = { searchState = searchState.cancel() },
        onExitSelection = { selectionState = selectionState.exit() },
    )

    BoxWithConstraints(modifier.fillMaxSize()) {
        val presentation = collectionAdaptiveSurfacePresentation(maxWidth.value.toInt())
        val sortPresentation = collectionPickerPresentation(maxWidth.value.toInt())
        LocalBackground(Modifier.fillMaxSize())
        KcpPage(contentLane = KcpContentLane.Library) {
            Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
                LocalHeader(
                    selectedSection = selectedSection,
                    onSectionSelected = { section ->
                        selectedSection = section
                        selectedCategory = LocalMediaCategory.Songs
                        resetSongModes()
                        sortState = CollectionSortState.create(localTrackSortOptions(section))
                    },
                    onBack = onBack,
                    onMore = if (selectedSection == LocalDownloadSection.Local) {
                        { pageMoreExpanded = true }
                    } else null,
                )
                Spacer(Modifier.height(KcpSpacing.sm))
                LibraryCategoryTabs(
                    items = LocalMediaCategory.entries,
                    selectedItem = selectedCategory,
                    label = LocalMediaCategory::label,
                    onItemSelected = { category ->
                        selectedCategory = category
                        resetSongModes()
                    },
                    modifier = Modifier.width(320.dp),
                )
                Spacer(Modifier.height(KcpSpacing.xs))
                when (selectedCategory) {
                    LocalMediaCategory.Songs -> LocalSongsContent(
                        tracks = visibleTracks,
                        collection = collection,
                        playerState = playerState,
                        searchState = searchState,
                        selectionState = selectionState,
                        selectionPolicy = selectionPolicy,
                        sortOptions = sortOptions,
                        sortPresentation = sortPresentation,
                        sortState = sortState,
                        sortExpanded = sortExpanded,
                        onPlayQueue = onPlayQueue,
                        onPlayPause = onPlayPause,
                        onSearchStateChange = {
                            searchState = it
                            if (it.isActive) sortExpanded = false
                        },
                        onSortExpandedChange = { sortExpanded = it },
                        onSortOptionSelected = { option ->
                            sortState = sortState.select(option.id, sortOptions)
                            sortExpanded = false
                        },
                        onSelectionStateChange = { selectionState = it },
                        onRowMore = { track, anchor ->
                            requestLocalTrackSongActions(
                                track = track,
                                context = if (selectedSection == LocalDownloadSection.Local) {
                                    SongActionContext.LocalLibrary
                                } else {
                                    SongActionContext.DownloadCollection
                                },
                                anchor = anchor,
                                onRemoveLocalConfirmed = if (track is LocalExternalTrack) {
                                    {
                                        val removed = externalLibrary.removeTracks(listOf(track.id))
                                        operationNotice = "已从本地音乐移除 $removed 首"
                                    }
                                } else {
                                    null
                                },
                                onSongActionRequest = onSongActionRequest,
                            )
                        },
                        onSelectionAction = { action ->
                            val selected = selectedTracks
                            val plan = localSelectionPlan(selected)
                            when (action) {
                                CollectionSelectionActionId.Play -> plan.playbackSongs.takeIf { it.isNotEmpty() }
                                    ?.let { onPlayQueue(it, 0) }
                                CollectionSelectionActionId.PlayNext -> plan.playbackSongs.takeIf { it.isNotEmpty() }
                                    ?.let(onQueueNext)
                                CollectionSelectionActionId.AddTo -> {
                                    PlaylistAddRequest.of(plan.playlistSongs.takeIf { plan.allPlaylistEligible }.orEmpty())
                                        ?.let(onAddToPlaylist)
                                    selectionState = selectionState.exit()
                                }
                                CollectionSelectionActionId.RemoveLocal -> confirmation = localConfirmationRequest(LocalConfirmationKind.RemoveLocal, selected)
                                CollectionSelectionActionId.DeleteDownload -> confirmation = localConfirmationRequest(LocalConfirmationKind.DeleteDownload, selected)
                                else -> Unit
                            }
                        },
                        onVideoClick = onVideoClick,
                        modifier = Modifier.weight(1f),
                    )
                    LocalMediaCategory.Artists -> LocalArtistsBrowse(
                        artists = when (selectedSection) {
                            LocalDownloadSection.Local -> groupLocalArtists(localTracks)
                            LocalDownloadSection.Downloaded -> groupDownloadedArtists(downloadLibrary.downloadedTracks)
                        },
                        onArtistSelected = when (selectedSection) {
                            LocalDownloadSection.Local -> onLocalArtistSongs
                            LocalDownloadSection.Downloaded -> onDownloadArtistSongs
                        },
                        modifier = Modifier.weight(1f),
                    )
                    LocalMediaCategory.Albums -> LocalAlbumsBrowse(
                        albums = when (selectedSection) {
                            LocalDownloadSection.Local -> groupLocalAlbums(localTracks)
                            LocalDownloadSection.Downloaded -> groupDownloadedAlbums(downloadLibrary.downloadedTracks)
                        },
                        onAlbumSelected = when (selectedSection) {
                            LocalDownloadSection.Local -> onLocalAlbumSongs
                            LocalDownloadSection.Downloaded -> onDownloadAlbumSongs
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (selectedSection == LocalDownloadSection.Local) {
                    Spacer(Modifier.height(KcpSpacing.xs))
                    LocalScanStatus(externalLibrary.scanState, ::startScan)
                }
            }
        }
        LocalPageMoreSurface(
            expanded = pageMoreExpanded,
            presentation = presentation,
            onDismiss = { pageMoreExpanded = false },
            onAction = { action ->
                pageMoreExpanded = false
                when (action.id) {
                    LocalPageActionId.ScanSongs -> startScan()
                }
            },
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 48.dp, end = 24.dp),
        )
        confirmation?.let { request ->
            LocalConfirmationSurface(
                request = request,
                presentation = presentation,
                onDismiss = { confirmation = null },
                onConfirm = {
                    when (request.kind) {
                        LocalConfirmationKind.RemoveLocal -> {
                            val removed = externalLibrary.removeTracks(request.trackIds)
                            operationNotice = "已从本地音乐移除 $removed 首"
                        }
                        LocalConfirmationKind.DeleteDownload -> {
                            val removed = downloadLibrary.removeTracks(request.trackIds)
                            operationNotice = "已从下载列表移除 $removed 首"
                        }
                    }
                    selectionState = selectionState.exit()
                    confirmation = null
                },
            )
        }
        operationNotice?.let { notice ->
            LocalNoticeSurface(notice = notice, onDismiss = { operationNotice = null })
        }
    }
}

@Composable
private fun LocalSongsContent(
    tracks: List<LocalDownloadTrack>,
    collection: LocalTrackCollectionResult,
    playerState: PlayerUiState,
    searchState: CollectionSearchState,
    selectionState: CollectionSelectionState<String>,
    selectionPolicy: CollectionSelectionActionPolicy,
    sortOptions: List<CollectionSortOption<LocalDownloadTrack>>,
    sortPresentation: CollectionPickerPresentation,
    sortState: CollectionSortState,
    sortExpanded: Boolean,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSearchStateChange: (CollectionSearchState) -> Unit,
    onSortExpandedChange: (Boolean) -> Unit,
    onSortOptionSelected: (CollectionSortOption<LocalDownloadTrack>) -> Unit,
    onSelectionStateChange: (CollectionSelectionState<String>) -> Unit,
    onRowMore: (LocalDownloadTrack, SongOverflowAnchor?) -> Unit,
    onSelectionAction: (CollectionSelectionActionId) -> Unit,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        when {
            searchState.isActive -> LibraryScopedSearchBar(
                state = searchState,
                onQueryChange = { onSearchStateChange(searchState.updateQuery(it)) },
                onCancel = { onSearchStateChange(searchState.cancel()) },
            )

            selectionState.isActive -> LibrarySelectionHeader(
                selectedCount = selectionState.selectedCount,
                allSelected = selectionState.isAllSelected(tracks.map { it.id }),
                onToggleAll = {
                    onSelectionStateChange(
                        if (selectionState.isAllSelected(tracks.map { it.id })) selectionState.deselectAll()
                        else selectionState.selectAll(tracks.map { it.id }),
                    )
                },
                onDone = { onSelectionStateChange(selectionState.exit()) },
            )

            else -> LibraryListToolbar(
                songCount = tracks.size,
                onPlayAll = { if (tracks.isNotEmpty()) onPlayQueue(tracks.map(LocalDownloadTrack::asPlaybackSong), 0) },
                actions = listOf(
                    LibraryToolbarAction("搜索", LibraryIconGraphic.Search, { onSearchStateChange(searchState.activate()) }),
                    LibraryToolbarAction(
                        "排序",
                        LibraryIconGraphic.Sort,
                        { onSortExpandedChange(!sortExpanded) },
                        triggerAnchoredContent = {
                            LibrarySortPicker(
                                expanded = sortExpanded,
                                presentation = sortPresentation,
                                state = sortState,
                                options = sortOptions,
                                onOptionSelected = onSortOptionSelected,
                                onDismissRequest = { onSortExpandedChange(false) },
                            )
                        },
                    ),
                    LibraryToolbarAction("管理", LibraryIconGraphic.Manage, { onSelectionStateChange(selectionState.enter()) }),
                ),
                playAllContentDescription = "播放当前本地或下载歌曲",
            )
        }
        if (collection.isExplicitNoResult) {
            LibrarySearchNoResults(searchState.query, Modifier.fillMaxWidth().weight(1f))
        } else {
            LocalTrackTable(
                tracks = tracks,
                collection = collection,
                playerState = playerState,
                selectionState = selectionState,
                onPlayTrack = { track ->
                    dispatchCollectionSongRowPlayback(
                        collectionQueue = tracks.map(LocalDownloadTrack::asPlaybackSong),
                        selectedIndex = tracks.indexOfFirst { it.id == track.id },
                        playerState = playerState,
                        onPlayQueue = onPlayQueue,
                        onToggleCurrentSong = onPlayPause,
                    )
                },
                onToggleSelection = { onSelectionStateChange(selectionState.toggle(it.id)) },
                onTrackOverflow = onRowMore,
                onVideoClick = onVideoClick,
                modifier = Modifier.weight(1f),
            )
        }
        if (selectionState.isActive) {
            LibrarySelectionActionBar(
                policy = selectionPolicy,
                selectedCount = selectionState.selectedCount,
                onAction = onSelectionAction,
            )
        }
    }
}

@Composable
private fun LocalTrackTable(
    tracks: List<LocalDownloadTrack>,
    collection: LocalTrackCollectionResult,
    playerState: PlayerUiState,
    selectionState: CollectionSelectionState<String>,
    onPlayTrack: (LocalDownloadTrack) -> Unit,
    onToggleSelection: (LocalDownloadTrack) -> Unit,
    onTrackOverflow: (LocalDownloadTrack, SongOverflowAnchor?) -> Unit,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxWidth < 780.dp
        val medium = maxWidth < 1_040.dp
        Column(Modifier.fillMaxSize()) {
            LibrarySongTableHeader {
                LibraryTableHeaderCell("#", Modifier.width(LibraryDensity.indexColumnWidth))
                LibraryTableHeaderCell("歌曲", Modifier.weight(2.2f))
                if (!compact) LibraryTableHeaderCell("歌手", Modifier.weight(1.2f))
                if (!medium) LibraryTableHeaderCell("专辑", Modifier.weight(1.5f))
                if (!compact) LibraryTableHeaderCell("音质", Modifier.weight(.7f))
                LibraryTableHeaderCell("时长", Modifier.weight(.7f))
                LibraryTableHeaderCell("操作", Modifier.width(LibraryDensity.actionsColumnWidth))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                    val song = track.asPlaybackSong()
                    val current = playerState.currentSong?.id == song.id
                    LibrarySongRow(
                        rowNumber = index + 1,
                        title = track.title,
                        titleMatchRanges = collection.titleMatches[track.id].orEmpty(),
                        isCurrentSong = current,
                        isPlaying = current && playerState.isPlaying,
                        onRowPlayback = { onPlayTrack(track) },
                        onOverflow = { anchor -> onTrackOverflow(track, anchor) },
                        artwork = { LocalArtwork(track) },
                        onMv = FakeEntityDetailCatalog.videoForSong(song.id)
                            ?.let { video -> ({ onVideoClick(video.id) }) },
                        selection = if (selectionState.isActive) LibrarySongRowSelection(
                            selected = track.id in selectionState.selectedIds,
                            onToggle = { onToggleSelection(track) },
                        ) else null,
                        metadata = {
                            if (!compact) LibraryHighlightedMatchText(
                                track.artist,
                                collection.artistMatches[track.id].orEmpty(),
                                Modifier.weight(1.2f).padding(horizontal = KcpSpacing.xs),
                                color = KcpTheme.colors.textSecondary,
                            )
                            if (!medium) LibraryMetadataCell(track.album, Modifier.weight(1.5f))
                            if (!compact) LibraryQualityCell(track.quality, Modifier.weight(.7f))
                            LibraryMetadataCell(formatLibraryDuration(track.durationMs), Modifier.weight(.7f))
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalArtistsBrowse(
    artists: List<LocalArtistCollection>,
    onArtistSelected: ((LocalArtistCollection) -> Unit)?,
    modifier: Modifier = Modifier,
) = LocalBrowseList(artists.size, modifier) { index ->
    val artist = artists[index]
    LocalBrowseRow(
        title = artist.artist,
        subtitle = "${artist.songCount} 首歌曲",
        artworkStyle = artist.artworkStyle,
        onClick = onArtistSelected?.let { callback -> { callback(artist) } },
    )
}

@Composable
private fun LocalAlbumsBrowse(
    albums: List<LocalAlbumCollection>,
    onAlbumSelected: ((LocalAlbumCollection) -> Unit)?,
    modifier: Modifier = Modifier,
) = LocalBrowseList(albums.size, modifier) { index ->
    val album = albums[index]
    LocalBrowseRow(
        title = album.album,
        subtitle = "${album.artist} · ${album.songCount} 首歌曲",
        artworkStyle = album.artworkStyle,
        onClick = onAlbumSelected?.let { callback -> { callback(album) } },
    )
}

@Composable
private fun LocalBrowseList(itemCount: Int, modifier: Modifier, item: @Composable (Int) -> Unit) {
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(itemCount) { index -> item(index) }
    }
}

@Composable
private fun LocalBrowseRow(
    title: String,
    subtitle: String,
    artworkStyle: LocalArtworkStyle,
    onClick: (() -> Unit)?,
) {
    val interaction = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(
        Modifier.fillMaxWidth().height(64.dp).then(interaction).padding(horizontal = KcpSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        LocalGroupArtwork(artworkStyle)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = KcpTheme.colors.textSecondary)
        }
        if (onClick != null) Text("›", style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textSecondary)
    }
}
