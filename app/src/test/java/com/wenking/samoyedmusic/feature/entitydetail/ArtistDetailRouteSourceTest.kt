package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistDetailRouteSourceTest {
    @Test
    fun canonicalKugouArtist_routesToRealA5() {
        val id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "6539").canonicalId()

        assertEquals(ArtistDetailRouteSource.Remote(id), resolveArtistDetailRouteSource(id))
    }

    @Test
    fun remoteLikeWrongKindMalformedAndWrongProvider_stayOnTruthfulRemoteValidationPath() {
        val wrongKind = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "194920827").canonicalId()
        val ids = listOf(wrongKind, "remote_kugou_artist_not-valid***", "remote_other_artist_NjUzOQ")

        ids.forEach { id -> assertEquals(ArtistDetailRouteSource.Remote(id), resolveArtistDetailRouteSource(id)) }
    }

    @Test
    fun existingFakeArtist_remainsDeferredFakeAndUnknownNonRemoteIsMissing() {
        assertTrue(resolveArtistDetailRouteSource(FakeEntityDetailCatalog.ARTIST_LIN_LAN) is ArtistDetailRouteSource.DeferredFake)
        assertEquals(ArtistDetailRouteSource.Missing, resolveArtistDetailRouteSource("not-an-artist"))
        assertEquals(ArtistDetailRouteSource.Missing, resolveArtistDetailRouteSource(null))
    }
}
