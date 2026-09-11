package com.wenking.samoyedmusic.feature.entitydetail

internal sealed interface ArtistDetailRouteSource {
    data class Remote(val canonicalArtistId: String) : ArtistDetailRouteSource
    data class DeferredFake(val detail: ArtistDetail) : ArtistDetailRouteSource
    data object Missing : ArtistDetailRouteSource
}

internal fun resolveArtistDetailRouteSource(artistId: String?): ArtistDetailRouteSource {
    if (artistId == null) return ArtistDetailRouteSource.Missing
    if (artistId.startsWith("remote_")) return ArtistDetailRouteSource.Remote(artistId)
    return FakeEntityDetailCatalog.artist(artistId)
        ?.let(ArtistDetailRouteSource::DeferredFake)
        ?: ArtistDetailRouteSource.Missing
}
