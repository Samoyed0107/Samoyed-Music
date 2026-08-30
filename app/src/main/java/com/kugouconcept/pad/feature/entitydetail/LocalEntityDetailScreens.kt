package com.kugouconcept.pad.feature.entitydetail

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.*
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.*
import com.kugouconcept.pad.feature.localmusic.LocalExternalTrack
import com.kugouconcept.pad.feature.localmusic.LocalArtwork
import com.kugouconcept.pad.feature.localmusic.requestLocalTrackSongActions
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.playback.PlayerUiState
import com.kugouconcept.pad.feature.playlist.PlaylistAddRequest

private val localEntityAddSelectionPolicy = CollectionSelectionActionPolicy(
    id = "local_entity_add_to_playlist",
    actions = CollectionSelectionPolicies.local.actions.filter { action ->
        action.id == CollectionSelectionActionId.AddTo
    },
)

private val localArtistSortOptions = listOf(
    CollectionSortOption<LocalExternalTrack>("default", "默认", compareBy { 0 }),
    CollectionSortOption("title_descending", "歌曲 Z-A", compareByDescending(LocalExternalTrack::title)),
)

@Composable
fun LocalArtistSongsScreen(
    detail: LocalArtistDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
) {
    var search by rememberSaveable { mutableStateOf(CollectionSearchState()) }
    var sortState by remember(detail.id) { mutableStateOf(CollectionSortState.create(localArtistSortOptions)) }
    var sortExpanded by remember { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(setOf<String>()) }
    val searchItems = detail.tracks.map { CollectionSearchItem(it.id, it.title, it.artist, it) }
    val filtered = filterCollectionSearchItems(searchItems, search).items.map { it.item.value }
    val visible = sortCollectionItems(filtered, sortState, localArtistSortOptions)
    val sortPresentation = collectionPickerPresentation(LocalConfiguration.current.screenWidthDp)
    LibraryCollectionSearchActivity(search.isActive, onCollectionSearchActiveChange)
    LibraryCollectionBackHandler(
        searchActive = search.isActive,
        selectionActive = managing,
        onCancelSearch = { search = search.cancel() },
        onExitSelection = { managing = false; selectedIds = emptySet() },
    )
    LocalSongsPage(
        title = detail.artist,
        subtitle = "本地歌手 · ${detail.tracks.size}首歌曲",
        tracks = visible,
        queueTracks = detail.tracks,
        playerState = playerState,
        onBack = onBack,
        onPlayQueue = onPlayQueue,
        onPlayPause = onPlayPause,
        onSongActionRequest = onSongActionRequest,
        songActionContext = SongActionContext.LocalArtist,
        onVideoClick = onVideoClick,
        searchState = search,
        onSearch = {
            sortExpanded = false
            search = search.activate()
        },
        onSearchChange = { search = search.updateQuery(it) },
        onSearchCancel = { search = search.cancel() },
        managing = managing,
        selectedIds = selectedIds,
        onManage = {
            sortExpanded = false
            managing = !managing
            if (!managing) selectedIds = emptySet()
        },
        onToggleAll = {
            selectedIds = if (selectedIds.containsAll(visible.map(LocalExternalTrack::id))) {
                emptySet()
            } else {
                visible.mapTo(linkedSetOf(), LocalExternalTrack::id)
            }
        },
        onSelectionToggle = { id -> selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id },
        showSearch = true,
        sortAction = LibraryToolbarAction(
            label = localArtistSortOptions.single { it.id == sortState.selectedOptionId }.label,
            graphic = LibraryIconGraphic.Sort,
            onClick = { sortExpanded = !sortExpanded },
            triggerAnchoredContent = {
                LibrarySortPicker(
                    expanded = sortExpanded && !search.isActive && !managing,
                    presentation = sortPresentation,
                    state = sortState,
                    options = localArtistSortOptions,
                    onOptionSelected = { option ->
                        sortState = sortState.select(option.id, localArtistSortOptions)
                        sortExpanded = false
                    },
                    onDismissRequest = { sortExpanded = false },
                )
            },
        ),
        onAddToPlaylist = onAddToPlaylist,
        modifier = modifier,
    )
}

@Composable
fun LocalAlbumSongsScreen(
    detail: LocalAlbumDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var managing by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(setOf<String>()) }
    LibraryCollectionBackHandler(
        searchActive = false,
        selectionActive = managing,
        onCancelSearch = {},
        onExitSelection = { managing = false; selectedIds = emptySet() },
    )
    LocalSongsPage(
        title = detail.title,
        subtitle = "${detail.artist} · ${detail.year} · ${detail.tracks.size}首 · 本地",
        tracks = detail.tracks,
        queueTracks = detail.tracks,
        playerState = playerState,
        onBack = onBack,
        onPlayQueue = onPlayQueue,
        onPlayPause = onPlayPause,
        onSongActionRequest = onSongActionRequest,
        songActionContext = SongActionContext.LocalAlbum,
        onVideoClick = onVideoClick,
        searchState = CollectionSearchState(), onSearch = {}, onSearchChange = {}, onSearchCancel = {},
        managing = managing,
        selectedIds = selectedIds,
        onManage = { managing = !managing; if (!managing) selectedIds = emptySet() },
        onToggleAll = {
            selectedIds = if (selectedIds.containsAll(detail.tracks.map(LocalExternalTrack::id))) {
                emptySet()
            } else {
                detail.tracks.mapTo(linkedSetOf(), LocalExternalTrack::id)
            }
        },
        onSelectionToggle = { id -> selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id },
        showSearch = false,
        sortAction = null,
        onAddToPlaylist = onAddToPlaylist,
        heroArtwork = true,
        modifier = modifier,
    )
}

@Composable
private fun LocalSongsPage(
    title: String,
    subtitle: String,
    tracks: List<LocalExternalTrack>,
    queueTracks: List<LocalExternalTrack>,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    songActionContext: SongActionContext,
    onVideoClick: (String) -> Unit,
    searchState: CollectionSearchState,
    onSearch: () -> Unit,
    onSearchChange: (String) -> Unit,
    onSearchCancel: () -> Unit,
    managing: Boolean,
    selectedIds: Set<String>,
    onManage: () -> Unit,
    onToggleAll: () -> Unit,
    onSelectionToggle: (String) -> Unit,
    showSearch: Boolean,
    sortAction: LibraryToolbarAction?,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    modifier: Modifier,
    heroArtwork: Boolean = false,
) {
    val queue = queueTracks.map(LocalExternalTrack::asPlaybackSong)
    KcpPage(modifier, KcpContentLane.Library) {
        DetailAtmosphere(Modifier.matchParentSize())
        Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(vertical = KcpSpacing.xs)) {
            item("local-header") {
                Row(Modifier.fillMaxWidth().heightIn(min = if (heroArtwork) 184.dp else 112.dp), verticalAlignment = Alignment.CenterVertically) {
                    LibraryCircleAction(LibraryIconGraphic.Back, "返回本地音乐", onBack)
                    Spacer(Modifier.width(KcpSpacing.xl))
                    if (heroArtwork) { EntityArtwork(title, title, 148.dp); Spacer(Modifier.width(KcpSpacing.xxl)) }
                    Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.displaySmall, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Bold); Text(subtitle, style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textSecondary) }
                    LibraryCircleAction(LibraryIconGraphic.More, "本地详情更多操作", onManage, glass = false)
                }
            }
            item("local-toolbar") {
                when {
                    searchState.isActive -> LibraryScopedSearchBar(searchState, onSearchChange, onSearchCancel)
                    managing -> LibrarySelectionHeader(
                        selectedCount = selectedIds.size,
                        allSelected = tracks.isNotEmpty() && selectedIds.containsAll(tracks.map(LocalExternalTrack::id)),
                        onToggleAll = onToggleAll,
                        onDone = onManage,
                    )
                    else -> LibraryListToolbar(
                        queue.size,
                        { if (queue.isNotEmpty()) onPlayQueue(queue, 0) },
                        buildList {
                            if (showSearch) {
                                add(LibraryToolbarAction("搜索", LibraryIconGraphic.Search, onSearch))
                            }
                            sortAction?.let(::add)
                            add(LibraryToolbarAction("列表管理", LibraryIconGraphic.Manage, onManage))
                        },
                    )
                }
            }
            item("local-columns") { DetailSongTableHeader() }
            itemsIndexed(tracks, key = { _, track -> track.id }) { _, track ->
                val queueIndex = queueTracks.indexOfFirst { it.id == track.id }
                val song = track.asPlaybackSong()
                val current = playerState.currentSong?.id == song.id
                LibrarySongRow(
                    rowNumber = queueIndex + 1,
                    title = track.title,
                    isCurrentSong = current,
                    isPlaying = current && playerState.isPlaying,
                    onRowPlayback = { if (queueIndex >= 0) dispatchCollectionSongRowPlayback(queue, queueIndex, playerState, onPlayQueue, onPlayPause) },
                    onOverflow = { anchor ->
                        requestLocalTrackSongActions(
                            track = track,
                            context = songActionContext,
                            anchor = anchor,
                            onSongActionRequest = onSongActionRequest,
                        )
                    },
                    artwork = { LocalArtwork(track) },
                    onMv = FakeEntityDetailCatalog.videoForLocalTrack(track.id)?.let { video -> ({ onVideoClick(video.id) }) },
                    selection = if (managing) LibrarySongRowSelection(track.id in selectedIds) { onSelectionToggle(track.id) } else null,
                    metadata = {
                        LibraryMetadataCell(track.artist, Modifier.weight(1.2f))
                        LibraryMetadataCell(track.album, Modifier.weight(1.5f))
                        LibraryMetadataCell(formatLibraryDuration(track.durationMs), Modifier.weight(.72f))
                    },
                )
            }
        }
        if (managing) {
            LibrarySelectionActionBar(
                policy = localEntityAddSelectionPolicy,
                selectedCount = selectedIds.size,
                onAction = { action ->
                    if (action == CollectionSelectionActionId.AddTo) {
                        PlaylistAddRequest.of(
                            tracks.filter { it.id in selectedIds }.map(LocalExternalTrack::asPlaybackSong),
                        )?.let {
                            onAddToPlaylist(it)
                            onManage()
                        }
                    }
                },
            )
        }
        }
    }
}
