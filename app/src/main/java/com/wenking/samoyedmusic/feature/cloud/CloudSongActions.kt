package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.songaction.SongActionCapabilities
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.remoteSongInformation
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext

fun cloudSongActionRequest(
    song: Song,
    anchor: SongOverflowAnchor? = null,
    playbackEntry: PlaybackQueueEntry? = null,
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
        cloudDownloadToLocalUnavailableReason = cloudDownloadToLocalUnavailableReason,
    ),
    information = remoteSongInformation(song),
    anchor = anchor,
    playbackEntry = playbackEntry?.takeIf { it.song == song && it.source == PlaybackQueueSource.PrivateMusicCloud },
)
