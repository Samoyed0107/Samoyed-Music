package com.wenking.samoyedmusic.feature.account.library.presentation

import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetail
import com.wenking.samoyedmusic.feature.playlist.liteEmptySavedPlaylistSourceOrNull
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
    // Root Saved relationship may be real but its newly created membership
    // shell empty. Describe this truth; never put public source songs in the
    // account membership or pretend a bulk copy happened.
    val emptySavedShell = if (snapshot.providerTotalCount == 0 &&
        snapshot.rawRowCount == 0 && snapshot.unresolvedRowCount == 0 &&
        snapshot.items.isEmpty()
    ) liteEmptySavedPlaylistSourceOrNull(playlist.membership) else null
    val transparentDescription = if (emptySavedShell != null) {
        listOfNotNull(
            "当前账号收藏副本实际为 0 首；原始公开歌单的歌曲尚未复制到收藏副本。",
            playlist.membership.description?.takeIf(String::isNotBlank),
        ).joinToString("\n")
    } else playlist.membership.description
    return AccountPlaylistDetailProjection(
        detail = PlaylistDetail(
            playlist = playlist.summary,
            creator = playlist.creator?.displayName,
            description = transparentDescription,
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
