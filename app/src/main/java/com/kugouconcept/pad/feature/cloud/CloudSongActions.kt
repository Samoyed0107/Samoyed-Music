package com.kugouconcept.pad.feature.cloud

import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.songaction.SongActionCapabilities
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.feature.songaction.SongOverflowAnchor
import com.kugouconcept.pad.feature.songaction.remoteSongInformation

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
