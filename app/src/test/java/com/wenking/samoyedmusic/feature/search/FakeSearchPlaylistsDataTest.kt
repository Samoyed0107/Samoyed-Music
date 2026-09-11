package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.navigation.AppDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeSearchPlaylistsDataTest {
    @Test
    fun knownQuery_resolvesDeterministicNonEmptyResults() {
        val first = FakeSearchPlaylistsData.resolve("where i stand")
        val second = FakeSearchPlaylistsData.resolve("where i stand")

        assertTrue(first.isNotEmpty())
        assertEquals(first, second)
    }

    @Test
    fun knownQuery_isCaseInsensitiveAndWhitespaceNormalized() {
        assertEquals(
            FakeSearchPlaylistsData.resolve("where i stand"),
            FakeSearchPlaylistsData.resolve("  WhErE   I\tStAnD  "),
        )
    }

    @Test
    fun unknownQuery_resolvesCleanEmptyResults() {
        assertTrue(FakeSearchPlaylistsData.resolve("日落前告别").isEmpty())
        assertTrue(FakeSearchPlaylistsData.resolve("").isEmpty())
    }

    @Test
    fun resultMetadataIsValidAndArtworkIdentityIsDeterministic() {
        val results = FakeSearchPlaylistsData.resolve("where i stand")

        assertTrue(results.all { it.playlist.id.isNotBlank() })
        assertTrue(results.all { it.playlist.title.isNotBlank() })
        assertTrue(results.all { (it.playlist.songCount ?: 0) > 0 })
        assertTrue(results.all { !it.creator.isNullOrBlank() })
        assertTrue(results.all { (it.playCount ?: 0L) > 0L })
        assertTrue(results.all { !it.artworkIdentity.isNullOrBlank() })
        assertEquals(
            results.size,
            results.map(SearchPlaylistResult::artworkIdentity).distinct().size,
        )
    }

    @Test
    fun everyResultUsesSearchOriginAndSourceNeutralDetailRoute() {
        FakeSearchPlaylistsData.resolve("where i stand").forEach { result ->
            assertEquals(PlaylistOrigin.SearchResults, result.playlist.origin)
            assertEquals(result.playlist, FakePlaylistCatalog.playlist(result.playlist.id))

            val route = AppDestination.PlaylistDetail.routeFor(result.playlist.id)
            assertEquals(result.playlist.id, AppDestination.PlaylistDetail.playlistIdFromRoute(route))
            assertEquals(AppDestination.PlaylistDetail, AppDestination.fromRoute(route))
        }
    }

    @Test
    fun playCountsUseFinalArtworkMetricStyle() {
        assertEquals("3.2万", formatPlaylistPlayCount(32_000L))
        assertEquals("2.0万", formatPlaylistPlayCount(20_000L))
        assertEquals("9999", formatPlaylistPlayCount(9_999L))
    }
}
