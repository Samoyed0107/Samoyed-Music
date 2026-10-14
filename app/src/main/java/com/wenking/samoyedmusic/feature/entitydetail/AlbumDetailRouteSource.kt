package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId

internal sealed interface AlbumDetailRouteSource {
    data class Remote(val canonicalAlbumId: String) : AlbumDetailRouteSource
    data class Lite(val albumId: LiteAlbumId) : AlbumDetailRouteSource
    data class DeferredFake(val detail: AlbumDetail) : AlbumDetailRouteSource
    data object Missing : AlbumDetailRouteSource
}

private const val LITE_ALBUM_ROUTE_PREFIX = "lite_kugou_album_"

internal fun liteAlbumDetailRouteId(nativeAlbumId: String): String {
    val value = nativeAlbumId.toLongOrNull()?.takeIf { it > 0L }
        ?: error("Lite Album route requires a positive native album_id.")
    return "$LITE_ALBUM_ROUTE_PREFIX$value"
}

internal fun resolveAlbumDetailRouteSource(albumId: String?): AlbumDetailRouteSource {
    if (albumId == null) return AlbumDetailRouteSource.Missing
    if (albumId.startsWith(LITE_ALBUM_ROUTE_PREFIX)) {
        val native = albumId.removePrefix(LITE_ALBUM_ROUTE_PREFIX)
        val value = native.toLongOrNull()?.takeIf { it > 0L }
            ?: return AlbumDetailRouteSource.Missing
        if (liteAlbumDetailRouteId(native) != albumId) return AlbumDetailRouteSource.Missing
        return AlbumDetailRouteSource.Lite(LiteAlbumId.of(value))
    }
    if (albumId.startsWith("remote_")) return AlbumDetailRouteSource.Remote(albumId)
    return FakeEntityDetailCatalog.album(albumId)
        ?.let(AlbumDetailRouteSource::DeferredFake)
        ?: AlbumDetailRouteSource.Missing
}
