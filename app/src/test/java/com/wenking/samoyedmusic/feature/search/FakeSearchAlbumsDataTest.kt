package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeSearchAlbumsDataTest {
    @Test
    fun knownWhereIStandQuery_resolvesDeterministicNonEmptyAlbums() {
        val first = FakeSearchAlbumsData.resolve("where i stand")
        val second = FakeSearchAlbumsData.resolve("where i stand")

        assertEquals(first, second)
        assertFalse(first.albums.isEmpty())
        assertEquals(23, first.totalCount)
        assertEquals("Where I Stand", first.albums.first().title)
    }

    @Test
    fun knownLatinQuery_isCaseInsensitiveAndWhitespaceNormalized() {
        assertEquals(
            FakeSearchAlbumsData.resolve("where i stand"),
            FakeSearchAlbumsData.resolve("  WHERE   I STAND  "),
        )
    }

    @Test
    fun unknownQuery_resolvesEmptyAlbums() {
        assertEquals(
            SearchAlbumResults.Empty,
            FakeSearchAlbumsData.resolve("unrelated album family"),
        )
    }

    @Test
    fun albumIdsAndArtworkIdentities_areStableAndUnique() {
        val first = FakeSearchAlbumsData.resolve("where i stand").albums
        val second = FakeSearchAlbumsData.resolve("where i stand").albums

        assertEquals(first.map(SearchAlbumResult::id), second.map(SearchAlbumResult::id))
        assertEquals(first.size, first.map(SearchAlbumResult::id).distinct().size)
        assertEquals(first.size, first.map(SearchAlbumResult::artworkIdentity).distinct().size)
        assertEquals("search-album-where-i-stand-01", first.first().id)
        assertEquals("search-album-where-i-stand-15", first.last().id)
    }

    @Test
    fun requiredAlbumMetadata_isNonblank() {
        val albums = FakeSearchAlbumsData.resolve("where i stand").albums

        assertTrue(albums.all { it.id.isNotBlank() })
        assertTrue(albums.all { it.title.isNotBlank() })
        assertTrue(albums.all { !it.artist.isNullOrBlank() })
        assertTrue(albums.all { !it.releaseLabel.isNullOrBlank() })
        assertTrue(albums.all { (it.songCount ?: 0) > 0 })
        assertTrue(albums.all { it.typeLabel == null || it.typeLabel.isNotBlank() })
        assertTrue(albums.none { it.typeLabel in setOf("SQ", "HQ", "Hi-Res") })
    }

    @Test
    fun albumResultsKeepDataSourceOrderAndRouteToCanonicalAlbumDetailWithoutSortUi() {
        val albums = FakeSearchAlbumsData.resolve("where i stand").albums
        val resultIds = albums.map(SearchAlbumResult::id)

        assertEquals(
            (1..15).map { index -> "search-album-where-i-stand-${index.toString().padStart(2, '0')}" },
            resultIds,
        )
        albums.forEach { album ->
            val route = AppDestination.AlbumDetail.routeFor(album.id)
            assertEquals(album.id, AppDestination.AlbumDetail.albumIdFromRoute(route))
            assertEquals(album.id, FakeEntityDetailCatalog.album(album.id)?.id)
            assertEquals(album.songCount, FakeEntityDetailCatalog.album(album.id)?.songs?.size)
        }

        val resultsSource = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchResultsAlbums.kt").readText()
        val searchSource = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchScreen.kt").readText()
        assertFalse(resultsSource.contains("按相关度"))
        assertFalse(resultsSource.contains("AlbumSortChevron"))
        assertFalse(resultsSource.contains("CollectionSortSpec"))
        assertTrue(resultsSource.contains("items = results.albums"))
        assertTrue(resultsSource.contains("onAlbumClick(album)"))
        assertFalse(searchSource.contains("onAlbumClick = onAlbumClick"))
        assertTrue(searchSource.contains("dispatchStandardOnlySearchResultCategory("))
        assertFalse(resultsSource.contains("\"SQ\""))
        assertFalse(resultsSource.contains("\"HQ\""))
        assertFalse(resultsSource.contains("\"Hi-Res\""))
    }
}
