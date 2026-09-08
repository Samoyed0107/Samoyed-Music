package com.wenking.samoyedmusic.core.model

import com.wenking.samoyedmusic.feature.discover.FakeDiscoverData
import com.wenking.samoyedmusic.feature.discover.DiscoverTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakePlaylistCatalogTest {
    @Test
    fun personalPlaylistIdsResolveThroughSharedCatalog() {
        FakePlaylistCatalog.personalPlaylists.forEach { playlist ->
            assertEquals(playlist, FakePlaylistCatalog.playlist(playlist.id))
            assertEquals(PlaylistOrigin.PersonalLibrary, playlist.origin)
        }
    }

    @Test
    fun discoverRecommendationIdsAreValidUniqueAndResolveThroughSharedCatalog() {
        val recommendations = FakeDiscoverData.recommendations
        val ids = recommendations.map { it.playlist.id }

        assertTrue(ids.all(String::isNotBlank))
        assertEquals(ids.size, ids.distinct().size)
        recommendations.forEach { recommendation ->
            assertEquals(
                recommendation.playlist,
                FakePlaylistCatalog.playlist(recommendation.playlist.id),
            )
            assertEquals(PlaylistOrigin.DiscoverRecommendation, recommendation.playlist.origin)
        }
    }

    @Test
    fun searchPlaylistIdsHaveExplicitOriginAndResolveThroughSharedCatalog() {
        FakePlaylistCatalog.searchResultPlaylists.forEach { playlist ->
            assertEquals(PlaylistOrigin.SearchResults, playlist.origin)
            assertEquals(playlist, FakePlaylistCatalog.playlist(playlist.id))
        }
    }

    @Test
    fun allPlaylistIdsRemainGloballyUniqueAcrossOrigins() {
        val ids = FakePlaylistCatalog.allPlaylists.map(PlaylistSummary::id)

        assertTrue(ids.all(String::isNotBlank))
        assertEquals(ids.size, ids.distinct().size)
        assertTrue(FakePlaylistCatalog.personalPlaylists.isNotEmpty())
        assertTrue(FakePlaylistCatalog.discoverRecommendations.isNotEmpty())
        assertTrue(FakePlaylistCatalog.searchResultPlaylists.isNotEmpty())
    }

    @Test
    fun promotionalHeroesUseThreeClosedRecommendationTargets() {
        assertEquals(
            listOf(
                DiscoverTarget.PlaylistRecommendations,
                DiscoverTarget.AlbumRecommendations,
                DiscoverTarget.NewSongRecommendations,
            ),
            FakeDiscoverData.heroRecommendations.map { it.target },
        )
    }
}
