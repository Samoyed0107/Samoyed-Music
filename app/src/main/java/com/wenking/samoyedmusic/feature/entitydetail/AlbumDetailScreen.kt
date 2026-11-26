package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.*
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.feature.metadata.MetadataQualityEvidence
import com.wenking.samoyedmusic.feature.metadata.songMetadataPresentation
import com.wenking.samoyedmusic.feature.metadata.rememberProviderSongTruthForSongs
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.core.sharing.launchSystemShare
import com.wenking.samoyedmusic.core.sharing.textSharePayload

@Composable
fun AlbumDetailScreen(
    detail: AlbumDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onEnqueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoteVideoClick: ((SongRowMvTarget) -> Unit)? = null,
    isFavorite: Boolean,
    onFavoriteToggle: (() -> Unit)?,
    favoriteStatusLabel: String? = null,
    onArtistClick: (ArtistRef) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var notice by remember { mutableStateOf<String?>(null) }
    var selectionState by remember(detail.id) { mutableStateOf(CollectionSelectionState<String>()) }
    val capabilities = remoteAlbumCollectionCapabilities()
    // Standard Album has no production download admission callback. Do not expose a fake
    // multi-selection download action or claim that files were downloaded.
    val selectionPolicy = CollectionSelectionPolicies.readOnlyDetail.copy(
        actions = CollectionSelectionPolicies.readOnlyDetail.actions.map { action ->
            if (action.id == CollectionSelectionActionId.Download) action.copy(available = false)
            else action
        },
    )
    val selectedSongs = detail.songs.filter { it.id in selectionState.selectedIds }
    val providerTruthState = rememberProviderSongTruthForSongs(detail.songs)

    LibraryCollectionBackHandler(
        searchActive = false,
        selectionActive = selectionState.isActive,
        onCancelSearch = {},
        onExitSelection = { selectionState = selectionState.exit() },
    )

    SharedAlbumPresentation(
        modifier = modifier,
        identity = detail.id,
        title = detail.title,
        artist = detail.artist,
        metadata = buildList {
            detail.year?.takeIf(String::isNotBlank)?.let(::add)
            add("${detail.songs.size}首歌")
            detail.genre?.takeIf(String::isNotBlank)?.let(::add)
        }.joinToString("  |  "),
        artworkUrl = detail.artworkUrl,
        onBack = onBack,
        onArtistClick = detail.artistRef?.let { artistRef -> { onArtistClick(artistRef) } },
        headerActions = listOf(
            SharedAlbumAction("分享", LibraryIconGraphic.Share, {
                context.launchSystemShare(
                    textSharePayload(detail.title, detail.artist, "分享专辑"),
                )
            }),
            SharedAlbumAction(
                favoriteStatusLabel ?: if (isFavorite) "已收藏" else "收藏",
                LibraryIconGraphic.EmptyCollection,
                onFavoriteToggle,
                emphasized = isFavorite,
            ),
        ),
        headerNotice = notice,
        songCount = detail.songs.size,
        playAllEnabled = detail.songs.isNotEmpty(),
        onPlayAll = { if (detail.songs.isNotEmpty()) onPlayQueue(detail.songs, 0) },
        toolbarActions = listOf(
            LibraryToolbarAction("多选", LibraryIconGraphic.Manage, onClick = {
                selectionState = selectionState.enter()
            }),
        ),
        selection = if (selectionState.isActive) {
            SharedAlbumSelectionPresentation(
                selectedCount = selectionState.selectedCount,
                allSelected = selectionState.isAllSelected(detail.songs.map(Song::id)),
                onToggleAll = {
                    selectionState = if (selectionState.isAllSelected(detail.songs.map(Song::id))) {
                        selectionState.deselectAll()
                    } else {
                        selectionState.selectAll(detail.songs.map(Song::id))
                    }
                },
                onDone = { selectionState = selectionState.exit() },
            )
        } else {
            null
        },
        rows = {
            // Render album members before optional privilege/MV/duration enrichment completes.
                itemsIndexed(detail.songs, key = { _, song -> song.id }) { index, song ->
                    val current = playerState.currentSong?.id == song.id
                    val providerTruth = providerTruthState.rows[song.id]
                    val truthfulSong = song.copy(
                        quality = providerTruth?.highestKnownQuality ?: song.quality,
                        playbackAccess = providerTruth?.playbackAccess ?: song.playbackAccess,
                    )
                    val presentation = songMetadataPresentation(
                        truthfulSong,
                        MetadataQualityEvidence.CatalogWithoutDefaultStandard,
                    )
                    LibrarySongRow(
                        presentation = com.wenking.samoyedmusic.feature.library.components.responsiveLibrarySongRowPresentation(),
                        rowNumber = index + 1,
                        indexWidth = songIndexColumnWidthForTotal(detail.songs.size),
                        title = presentation.title,
                        isCurrentSong = current,
                        isPlaying = current && playerState.isPlaying,
                        onRowPlayback = { dispatchCollectionSongRowPlayback(detail.songs, index, playerState, onPlayQueue, onPlayPause) },
                        onOverflow = { anchor ->
                            onSongActionRequest(
                                remoteSongActionRequest(
                                    song = song,
                                    context = SongActionContext.RemoteAlbum,
                                    anchor = anchor,
                                ),
                            )
                        },
                        artwork = {
                            val isPhone = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp <
                                com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy.PhoneBreakpointDp
                            EntityArtwork(
                                song.id,
                                presentation.title,
                                if (isPhone) 48.dp else LibraryDensity.songArtworkSize,
                                artworkUrl = presentation.artworkUrl,
                                cornerRadius = KcpRadii.sm,
                            )
                        },
                        onMv = providerTruth?.mvTarget
                            ?.takeIf { it.video != null && onRemoteVideoClick != null }
                            ?.let { target -> { onRemoteVideoClick?.invoke(target) } },
                        compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                            artist = presentation.artist,
                            highestKnownQuality = presentation.highestKnownQuality,
                            vipLabel = presentation.vipLabel,
                            durationLabel = presentation.durationLabel,
                        ),
                        selection = if (selectionState.isActive) {
                            LibrarySongRowSelection(
                                selected = song.id in selectionState.selectedIds,
                                onToggle = { selectionState = selectionState.toggle(song.id) },
                            )
                        } else {
                            null
                        },
                        metadata = {
                            LibraryMetadataCell(presentation.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                            LibraryQualityVipCell(
                                quality = presentation.highestKnownQuality,
                                vipLabel = presentation.vipLabel,
                                modifier = Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                                showStandard = false,
                            )
                            LibraryMetadataCell(presentation.durationLabel, Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
                        },
                    )
                }
        },
        bottomBar = {
            if (capabilities.canMultiSelect && selectionState.isActive) {
                LibrarySelectionActionBar(
                    policy = selectionPolicy,
                    selectedCount = selectionState.selectedCount,
                    onAction = { action ->
                        when (action) {
                            CollectionSelectionActionId.PlayNext -> {
                                onEnqueueNext(selectedSongs)
                                notice = "已将 ${selectedSongs.size} 首加入下一首播放"
                            }
                            CollectionSelectionActionId.Download -> Unit // Unavailable until real Standard Album download wiring exists.
                            CollectionSelectionActionId.AddTo -> PlaylistAddRequest.of(selectedSongs)
                                ?.let(onAddToPlaylist)
                            else -> Unit
                        }
                        selectionState = selectionState.exit()
                    },
                )
            }
        },
    )
}
