package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumDetailRouteSourceTest {
    @Test
    fun canonicalKugouAlbum_routesToRealA6() {
        val id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "194920827").canonicalId()
        assertEquals(AlbumDetailRouteSource.Remote(id), resolveAlbumDetailRouteSource(id))
    }

    @Test
    fun malformedOrWrongKindRemoteLikeIds_stayOnTruthfulRemoteValidationPath() {
        val wrongKind = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "6539").canonicalId()
        listOf(wrongKind, "remote_kugou_album_not-valid***", "remote_other_album_MQ").forEach { id ->
            assertEquals(AlbumDetailRouteSource.Remote(id), resolveAlbumDetailRouteSource(id))
        }
    }

    @Test
    fun existingDemoAlbum_remainsDeferredFakeAndUnknownNonRemoteIsMissing() {
        assertTrue(resolveAlbumDetailRouteSource(FakeEntityDetailCatalog.ALBUM_TIDES) is AlbumDetailRouteSource.DeferredFake)
        assertEquals(AlbumDetailRouteSource.Missing, resolveAlbumDetailRouteSource("not-an-album"))
        assertEquals(AlbumDetailRouteSource.Missing, resolveAlbumDetailRouteSource(null))
    }
}
