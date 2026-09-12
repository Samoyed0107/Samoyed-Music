package com.wenking.samoyedmusic.feature.entitydetail

internal sealed interface AlbumDetailRouteSource {
    data class Remote(val canonicalAlbumId: String) : AlbumDetailRouteSource
    data class DeferredFake(val detail: AlbumDetail) : AlbumDetailRouteSource
    data object Missing : AlbumDetailRouteSource
}

internal fun resolveAlbumDetailRouteSource(albumId: String?): AlbumDetailRouteSource {
    if (albumId == null) return AlbumDetailRouteSource.Missing
    if (albumId.startsWith("remote_")) return AlbumDetailRouteSource.Remote(albumId)
    return FakeEntityDetailCatalog.album(albumId)
        ?.let(AlbumDetailRouteSource::DeferredFake)
        ?: AlbumDetailRouteSource.Missing
}
