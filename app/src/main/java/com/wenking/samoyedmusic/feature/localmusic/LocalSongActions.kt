package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.feature.songaction.SongActionCapabilities
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.SongMediaOrigin
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.SongSourceRemoval
import com.wenking.samoyedmusic.feature.songaction.SongSourceRemovalKind
import com.wenking.samoyedmusic.feature.songaction.localSongInformation

fun localTrackSongActionRequest(
    track: LocalDownloadTrack,
    context: SongActionContext,
    anchor: SongOverflowAnchor? = null,
    onRemoveLocalConfirmed: (() -> Unit)? = null,
): SongActionRequest {
    val playbackSong = track.asPlaybackSong()
    return when (track) {
        is LocalExternalTrack -> SongActionRequest(
            song = playbackSong,
            context = context,
            capabilities = SongActionCapabilities(
                canPlayNext = track.isPlaybackEligible(),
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
            playbackEntry = track.takeIf(LocalDownloadTrack::isPlaybackEligible)?.asPlaybackQueueEntry(),
        )

        is DownloadedKugouTrack -> SongActionRequest(
            song = playbackSong,
            context = SongActionContext.DownloadCollection,
            capabilities = SongActionCapabilities(
                favoriteSong = track.song,
                playlistSong = track.song,
                canAddToPlaylist = true,
                canDownload = true,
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
    onSongActionRequest: (SongActionRequest) -> Unit,
) {
    onSongActionRequest(
        localTrackSongActionRequest(
            track = track,
            context = context,
            anchor = anchor,
            onRemoveLocalConfirmed = onRemoveLocalConfirmed,
        ),
    )
}
