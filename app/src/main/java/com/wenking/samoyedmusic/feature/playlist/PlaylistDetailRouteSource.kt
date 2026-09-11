package com.wenking.samoyedmusic.feature.playlist

internal sealed interface PlaylistDetailRouteSource {
    data class Owned(val detail: PlaylistDetail) : PlaylistDetailRouteSource
    data class Remote(val canonicalPlaylistId: String) : PlaylistDetailRouteSource
    data class DeferredFake(val detail: PlaylistDetail) : PlaylistDetailRouteSource
    data object Missing : PlaylistDetailRouteSource
}

internal fun resolvePlaylistDetailRouteSource(
    playlistId: String?,
    playlistLibrary: Stage1PlaylistLibraryState,
): PlaylistDetailRouteSource {
    if (playlistId == null) return PlaylistDetailRouteSource.Missing
    val ownedSummary = playlistLibrary.summary(playlistId)
    if (ownedSummary != null) {
        return PlaylistDetailRouteSource.Owned(
            FakePlaylistDetailData.ownedDetail(ownedSummary, playlistLibrary.songs(ownedSummary.id)),
        )
    }
    if (playlistId.startsWith("remote_")) {
        return PlaylistDetailRouteSource.Remote(playlistId)
    }
    return FakePlaylistDetailData.detail(playlistId)
        ?.let(PlaylistDetailRouteSource::DeferredFake)
        ?: PlaylistDetailRouteSource.Missing
}
