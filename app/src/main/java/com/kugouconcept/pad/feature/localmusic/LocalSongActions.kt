package com.kugouconcept.pad.feature.localmusic

import com.kugouconcept.pad.feature.songaction.SongActionCapabilities
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.feature.songaction.SongDownloadState
import com.kugouconcept.pad.feature.songaction.SongMediaOrigin
import com.kugouconcept.pad.feature.songaction.SongOverflowAnchor
import com.kugouconcept.pad.feature.songaction.SongSourceRemoval
import com.kugouconcept.pad.feature.songaction.SongSourceRemovalKind
import com.kugouconcept.pad.feature.songaction.localSongInformation

fun localTrackSongActionRequest(
    track: LocalDownloadTrack,
    context: SongActionContext,
    anchor: SongOverflowAnchor? = null,
    onRemoveLocalConfirmed: (() -> Unit)? = null,
    onDeleteDownloadConfirmed: (() -> Unit)? = null,
): SongActionRequest {
    val playbackSong = track.asPlaybackSong()
    return when (track) {
        is LocalExternalTrack -> SongActionRequest(
            song = playbackSong,
            context = context,
            capabilities = SongActionCapabilities(
                favoriteSong = track.kugouSongMapping,
                playlistSong = track.kugouSongMapping,
                canAddToPlaylist = track.kugouSongMapping != null,
                downloadState = SongDownloadState.Unsupported,
                canShare = true,
            ),
            information = localSongInformation(
                song = playbackSong,
                origin = SongMediaOrigin.LocalFile,
                album = track.album,
                format = track.format,
                fileSize = track.fileSizeLabel,
                addedOrDownloaded = track.addedTimeLabel,
                localPath = track.localLocation,
            ),
            anchor = anchor,
            sourceRemoval = onRemoveLocalConfirmed?.let {
                SongSourceRemoval(SongSourceRemovalKind.LocalLibrary, it)
            },
        )

        is DownloadedKugouTrack -> SongActionRequest(
            song = playbackSong,
            context = SongActionContext.DownloadCollection,
            capabilities = SongActionCapabilities(
                favoriteSong = track.song,
                playlistSong = track.song,
                canAddToPlaylist = true,
                downloadState = onDeleteDownloadConfirmed?.let(SongDownloadState::CompletedManaged)
                    ?: SongDownloadState.Unsupported,
                canShare = true,
            ),
            information = localSongInformation(
                song = playbackSong,
                origin = SongMediaOrigin.ManagedDownload,
                album = track.album,
                format = track.format,
                fileSize = track.fileSizeLabel,
                addedOrDownloaded = track.downloadedTimeLabel,
                localPath = track.localLocation,
            ),
            anchor = anchor,
        )
    }
}

fun requestLocalTrackSongActions(
    track: LocalDownloadTrack,
    context: SongActionContext,
    anchor: SongOverflowAnchor? = null,
    onRemoveLocalConfirmed: (() -> Unit)? = null,
    onDeleteDownloadConfirmed: (() -> Unit)? = null,
    onSongActionRequest: (SongActionRequest) -> Unit,
) {
    onSongActionRequest(
        localTrackSongActionRequest(
            track = track,
            context = context,
            anchor = anchor,
            onRemoveLocalConfirmed = onRemoveLocalConfirmed,
            onDeleteDownloadConfirmed = onDeleteDownloadConfirmed,
        ),
    )
}
