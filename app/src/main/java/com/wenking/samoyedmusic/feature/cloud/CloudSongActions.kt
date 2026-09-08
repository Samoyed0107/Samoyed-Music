package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.songaction.SongActionCapabilities
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.remoteSongInformation

fun cloudSongActionRequest(
    song: Song,
    anchor: SongOverflowAnchor? = null,
): SongActionRequest = SongActionRequest(
    song = song,
    context = SongActionContext.CloudLibrary,
    capabilities = SongActionCapabilities(
        favoriteSong = song,
        playlistSong = song,
        canAddToPlaylist = true,
        canDownload = false,
        cloudDownloadToLocalUnavailableReason = cloudDownloadToLocalUnavailableReason,
    ),
    information = remoteSongInformation(song),
    anchor = anchor,
)
