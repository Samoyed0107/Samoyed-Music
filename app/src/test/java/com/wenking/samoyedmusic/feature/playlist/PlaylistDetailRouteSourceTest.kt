package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistDetailRouteSourceTest {
    @Test
    fun ownedIdAlwaysResolvesLocalBeforeRemoteAuthority() {
        val library = defaultStage1PlaylistLibraryState()
        val ownedId = library.ownedPlaylists.first().id

        val source = resolvePlaylistDetailRouteSource(ownedId, library)

        assertTrue(source is PlaylistDetailRouteSource.Owned)
        assertEquals(library.songs(ownedId), (source as PlaylistDetailRouteSource.Owned).detail.tracks)
    }

    @Test
    fun canonicalRemotePlaylistAndWrongEntityCanonicalIdBothEnterTruthfulRemoteValidationPath() {
        val library = defaultStage1PlaylistLibraryState()
        val playlistId = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Playlist,
            "opaque-playlist",
        ).canonicalId()
        val wrongKind = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "opaque-song",
        ).canonicalId()

        assertEquals(PlaylistDetailRouteSource.Remote(playlistId), resolvePlaylistDetailRouteSource(playlistId, library))
        assertEquals(PlaylistDetailRouteSource.Remote(wrongKind), resolvePlaylistDetailRouteSource(wrongKind, library))
    }

    @Test
    fun malformedRemoteLikeIdDoesNotFallBackToFakeData() {
        val source = resolvePlaylistDetailRouteSource("remote_kugou_playlist_not-valid***", defaultStage1PlaylistLibraryState())

        assertEquals(
            PlaylistDetailRouteSource.Remote("remote_kugou_playlist_not-valid***"),
            source,
        )
    }

    @Test
    fun canonicalLookingWrongProviderEntersFinalRemoteRejectionPath() {
        val wrongProviderId = "remote_other_playlist_bmF0aXZlLTE"

        assertEquals(
            PlaylistDetailRouteSource.Remote(wrongProviderId),
            resolvePlaylistDetailRouteSource(wrongProviderId, defaultStage1PlaylistLibraryState()),
        )
    }

    @Test
    fun deferredNonCanonicalFakeRoutesRemainAvailableUntilTheirStage3OwnerExists() {
        val library = defaultStage1PlaylistLibraryState()
        val fakeId = com.wenking.samoyedmusic.core.model.FakePlaylistCatalog.discoverRecommendations.first().id

        assertTrue(resolvePlaylistDetailRouteSource(fakeId, library) is PlaylistDetailRouteSource.DeferredFake)
    }

    @Test
    fun trustedArtworkHintFillsOnlyMissingArtworkAndPreservesPlaylistIdentity() {
        val source = requireNotNull(
            FakePlaylistDetailData.detail(
                com.wenking.samoyedmusic.core.model.FakePlaylistCatalog.discoverRecommendations.first().id,
            ),
        )
        val withoutArtwork = source.copy(artworkUrl = null)
        val hinted = withoutArtwork.withTrustedArtworkHint("https://c1.kgimg.com/custom/150/cover.jpg")

        assertEquals(withoutArtwork.id, hinted.id)
        assertEquals("https://c1.kgimg.com/custom/150/cover.jpg", hinted.artworkUrl)
    }

    @Test
    fun providerArtworkWinsAndUnsafeHintsFailClosed() {
        val source = requireNotNull(
            FakePlaylistDetailData.detail(
                com.wenking.samoyedmusic.core.model.FakePlaylistCatalog.discoverRecommendations.first().id,
            ),
        )
        val providerArtwork = source.copy(artworkUrl = "https://imge.kugou.com/stdmusic/400/provider.jpg")
        assertEquals(
            providerArtwork.artworkUrl,
            providerArtwork.withTrustedArtworkHint("https://c1.kgimg.com/search.jpg").artworkUrl,
        )

        val withoutArtwork = source.copy(artworkUrl = null)
        assertNull(withoutArtwork.withTrustedArtworkHint("http://c1.kgimg.com/cover.jpg").artworkUrl)
        assertNull(withoutArtwork.withTrustedArtworkHint("not-a-url").artworkUrl)
    }
}
