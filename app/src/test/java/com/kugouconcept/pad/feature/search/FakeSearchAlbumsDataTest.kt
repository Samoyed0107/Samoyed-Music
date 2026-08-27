package com.kugouconcept.pad.feature.search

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
        assertTrue(albums.all { it.artist.isNotBlank() })
        assertTrue(albums.all { it.releaseLabel.isNotBlank() })
        assertTrue(albums.all { it.badgeLabel == null || it.badgeLabel.isNotBlank() })
    }
}
