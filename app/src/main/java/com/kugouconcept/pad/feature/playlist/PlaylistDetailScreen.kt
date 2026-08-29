package com.kugouconcept.pad.feature.playlist

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpContentLane
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.*
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun PlaylistDetailScreen(
    detail: PlaylistDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongOverflow: (Song) -> Unit,
    onDownload: (PlaylistDetail) -> Unit = {},
    onShare: (PlaylistDetail) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                top = KcpSpacing.xs,
                bottom = KcpSpacing.xs,
            ),
        ) {
            item(key = "playlist-header") {
                PlaylistHeader(
                    detail = detail,
                    onBack = onBack,
                    onPlayAll = {
                        detail.playAllSelection.let { onPlayQueue(it.queue, it.startIndex) }
                    },
                    onDownload = { onDownload(detail) },
                    onShare = { onShare(detail) },
                )
            }
            item(key = "song-list-header") {
                PlaylistSongListHeader(detail.songCountLabel)
            }
            item(key = "song-columns") {
                PlaylistTableHeader()
            }
            itemsIndexed(detail.tracks, key = { _, track -> track.id }) { index, track ->
                val current = playerState.currentSong?.id == track.id
                LibrarySongRow(
                    rowNumber = index + 1,
                    title = track.title,
                    isCurrentSong = current,
                    isPlaying = current && playerState.isPlaying,
                    onRowPlayback = {
                        dispatchCollectionSongRowPlayback(
                            collectionQueue = detail.tracks,
                            selectedIndex = index,
                            playerState = playerState,
                            onPlayQueue = onPlayQueue,
                            onToggleCurrentSong = onPlayPause,
                        )
                    },
                    onOverflow = { onSongOverflow(track) },
                    artwork = {
                        PlaylistArtwork(
                            identity = track.id,
                            title = track.title,
                            size = LibraryDensity.songArtworkSize,
                        )
                    },
                    metadata = {
                        LibraryMetadataCell(track.artist, Modifier.weight(1.2f))
                        LibraryMetadataCell(track.album ?: "单曲", Modifier.weight(1.5f))
                        LibraryQualityCell(track.quality, Modifier.weight(.72f))
                        LibraryMetadataCell(formatLibraryDuration(track.durationMs), Modifier.weight(.72f))
                    },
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
