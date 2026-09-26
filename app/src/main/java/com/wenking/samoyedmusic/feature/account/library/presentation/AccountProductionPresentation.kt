package com.wenking.samoyedmusic.feature.account.library.presentation

import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetail
import com.wenking.samoyedmusic.feature.playlist.playlistTrackDownloadCapabilityFor

data class AccountPlaylistDetailProjection(
    val detail: PlaylistDetail,
    val renderedOccurrences: List<AccountPlaylistTrackPresentation>,
    val rawOccurrenceCount: Int,
    val unresolvedOccurrenceCount: Int,
)

fun accountPlaylistDetailProjection(
    playlist: AccountPlaylistPresentation,
    snapshot: AccountPlaylistTrackSnapshot,
): AccountPlaylistDetailProjection {
    require(snapshot.providerListId == playlist.routeRef.providerListId)
    val rendered = snapshot.presentations.filter { it.song != null }
    val songs = rendered.map { requireNotNull(it.song) }
    return AccountPlaylistDetailProjection(
        detail = PlaylistDetail(
            playlist = playlist.summary,
            creator = playlist.creator?.displayName,
            description = playlist.membership.description,
            tags = playlist.membership.tags,
            tracks = songs,
            downloadCapabilities = songs.map(::playlistTrackDownloadCapabilityFor),
            artworkUrl = playlist.membership.artworkUrl,
            creatorId = playlist.creator?.providerUserId,
            sourceTrackCount = snapshot.rawRowCount,
        ),
        renderedOccurrences = rendered,
        rawOccurrenceCount = snapshot.rawRowCount,
        unresolvedOccurrenceCount = snapshot.unresolvedRowCount,
    )
}
