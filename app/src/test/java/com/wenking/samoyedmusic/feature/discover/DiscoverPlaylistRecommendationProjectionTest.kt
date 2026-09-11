package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.navigation.AppDestination
import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoverPlaylistRecommendationProjectionTest {
    @Test
    fun landingProjection_takesExactlyFirstSixAndPreservesProviderOrder() {
        val providerItems = (0 until 9).map { item("native-$it", "P$it") }

        val landing = landingDiscoverPlaylistRecommendations(providerItems)

        assertEquals(DISCOVER_LANDING_PLAYLIST_LIMIT, landing.size)
        assertEquals((0 until 6).map { "P$it" }, landing.map { it.title })
    }

    @Test
    fun providerNativePlaylistIdentity_routesThroughExistingA7PlaylistRoute() {
        val nativeId = "collection_3_509004397_35_0"
        val item = item(nativeId, "Real")
        val canonicalId = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Playlist,
            nativeId,
        ).canonicalId()

        assertEquals(canonicalId, item.playlist.id)
        val route = AppDestination.PlaylistDetail.routeFor(item.playlist.id)
        assertEquals(item.playlist.id, AppDestination.PlaylistDetail.playlistIdFromRoute(route))
    }

    private fun item(nativeId: String, title: String): DiscoverPlaylistRecommendation {
        val id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Playlist,
            nativeId,
        ).canonicalId()
        return DiscoverPlaylistRecommendation(
            playlist = PlaylistSummary(
                id = id,
                title = title,
                songCount = null,
                description = null,
                origin = PlaylistOrigin.RemoteCatalog,
                writeOwnership = PlaylistWriteOwnership.ReadOnly,
            ),
            artworkUrl = null,
            creatorName = null,
            creatorId = null,
            playCount = null,
        )
    }
}
