package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeSearchResultsDataTest {
    @Test
    fun knownWhereIStandQuery_resolvesDeterministicNonEmptySongs() {
        val first = FakeSearchResultsData.resolve("where i stand")
        val second = FakeSearchResultsData.resolve("where i stand")

        assertEquals(first, second)
        assertFalse(first.songs.isEmpty())
        assertEquals(48, first.totalCount)
        assertEquals("Where I Stand", first.songs.first().song.title)
    }

    @Test
    fun knownLatinQuery_isCaseInsensitiveAndWhitespaceNormalized() {
        assertEquals(
            FakeSearchResultsData.resolve("where i stand"),
            FakeSearchResultsData.resolve("  WHERE   I STAND  "),
        )
    }

    @Test
    fun unknownQuery_resolvesEmptySongs() {
        assertEquals(SearchSongResults.Empty, FakeSearchResultsData.resolve("unknown song family"))
    }

    @Test
    fun resultAndSongIds_areStableAndUnique() {
        val songs = FakeSearchResultsData.resolve("where i stand").songs

        assertEquals(songs.size, songs.map { it.id }.distinct().size)
        assertEquals(songs.size, songs.map { it.song.id }.distinct().size)
        assertTrue(songs.all { it.id.isNotBlank() && it.song.id.isNotBlank() })
        assertEquals("result-where-i-stand-01", songs.first().id)
        assertEquals("search-where-i-stand-09", songs.last().song.id)
    }

    @Test
    fun playbackRequest_preservesOrderAndMapsClickedIndex() {
        val results = FakeSearchResultsData.resolve("where i stand").songs

        val request = searchPlaybackRequest(results, startIndex = 4)

        assertNotNull(request)
        assertEquals(results.map { it.song }, request?.queue)
        assertEquals(4, request?.startIndex)
        assertEquals(results[4].song, request?.queue?.get(request.startIndex))
    }

    @Test
    fun playAllRequest_startsAtIndexZero() {
        val results = FakeSearchResultsData.resolve("where i stand").songs

        val request = searchPlaybackRequest(results, startIndex = 0)

        assertEquals(0, request?.startIndex)
        assertEquals(results.first().song, request?.queue?.first())
    }

    @Test
    fun playAllRequest_keepsUnresolvedCatalogSongsInThePlaybackAttemptQueue() {
        val original = FakeSearchResultsData.resolve("where i stand").songs
        val unresolved = original[1].copy(
            song = original[1].song.copy(playbackAccess = PlaybackAccess.Unresolved),
        )
        val mixed = original.toMutableList().apply { set(1, unresolved) }

        val request = searchPlaybackRequest(mixed, startIndex = 0)

        assertEquals(mixed.map(SearchSongResult::song), request?.queue)
        assertTrue(request?.queue?.get(1)?.playbackAccess is PlaybackAccess.Unresolved)
    }
}
