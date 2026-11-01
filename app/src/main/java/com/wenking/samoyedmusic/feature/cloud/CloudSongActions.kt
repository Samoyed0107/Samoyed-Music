package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.songaction.PlayerMoreActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionCapabilities
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.playbackPresentationInformation
import com.wenking.samoyedmusic.feature.songaction.remoteSongInformation
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext

fun cloudSongActionRequest(
    song: Song,
    anchor: SongOverflowAnchor? = null,
    playbackEntry: PlaybackQueueEntry? = null,
    onCloudDownload: (() -> Unit)? = null,
    onCloudRemove: (() -> Unit)? = null,
): SongActionRequest = SongActionRequest(
    song = song,
    context = SongActionContext.CloudLibrary,
    capabilities = SongActionCapabilities(
        canPlayNext = playbackEntry?.source == PlaybackQueueSource.PrivateMusicCloud &&
            playbackEntry.sourceContext is PlaybackSourceContext.PrivateMusicCloudResolution && playbackEntry.song == song,
        favoriteSong = song,
        playlistSong = song,
        canAddToPlaylist = true,
        canDownload = false,
        canShare = false,
    ),
    information = remoteSongInformation(song),
    anchor = anchor,
    playbackEntry = playbackEntry?.takeIf { it.song == song && it.source == PlaybackQueueSource.PrivateMusicCloud },
    cloudOriginalDownload = onCloudDownload,
    cloudRemove = onCloudRemove,
)

fun cloudPlayerMoreActionRequest(
    playbackEntry: PlaybackQueueEntry,
    anchor: SongOverflowAnchor? = null,
): PlayerMoreActionRequest? {
    if (playbackEntry.source != PlaybackQueueSource.PrivateMusicCloud) return null
    if (playbackEntry.sourceContext !is PlaybackSourceContext.PrivateMusicCloudResolution) return null
    val canonicalSong = playbackEntry.song
    return PlayerMoreActionRequest(
        song = canonicalSong,
        title = canonicalSong?.title ?: playbackEntry.presentation.title,
        context = SongActionContext.CloudLibrary,
        capabilities = SongActionCapabilities(
            canPlayNext = true,
            favoriteSong = canonicalSong,
            playlistSong = canonicalSong,
            canAddToPlaylist = canonicalSong != null,
            canDownload = false,
            canShare = canonicalSong != null,
            canShowInformation = true,
        ),
        information = canonicalSong?.let(::remoteSongInformation)
            ?: playbackPresentationInformation(playbackEntry.presentation),
        anchor = anchor,
        playbackEntry = playbackEntry,
    )
}
