package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.navigation.AppDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakePlaylistDetailDataTest {
    @Test
    fun everyReachableSharedPlaylistResolvesToOneDetail() {
        assertEquals(
            FakePlaylistCatalog.allPlaylists.map { playlist -> playlist.id }.toSet(),
            FakePlaylistDetailData.allDetails.map { detail -> detail.id }.toSet(),
        )

        FakePlaylistCatalog.allPlaylists.forEach { playlist ->
            val detail = FakePlaylistDetailData.detail(playlist.id)
            assertNotNull(detail)
            assertEquals(playlist, detail?.playlist)
            playlist.songCount?.let { summaryCount -> assertEquals(summaryCount, detail?.tracks?.size) }
        }
        assertNull(FakePlaylistDetailData.detail("missing-playlist"))
    }


    @Test
    fun occurrenceProjectionKeepsDuplicateCanonicalSongsDistinct() {
        val source = requireNotNull(FakePlaylistDetailData.detail("night-cycle"))
        val x = source.tracks.first()
        val y = source.tracks.last()
        val tracks = listOf(x, x, y)
        val detail = source.copy(tracks = tracks, sourceTrackCount = tracks.size)
        val rows = playlistTrackRows(detail.id, tracks)

        assertEquals(listOf(0, 1, 2), rows.map(PlaylistTrackRow::queueIndex))
        assertEquals(3, rows.map(PlaylistTrackRow::occurrenceKey).distinct().size)
        assertEquals(0, detail.playbackSelectionForIndex(rows[0].queueIndex)?.startIndex)
        assertEquals(1, detail.playbackSelectionForIndex(rows[1].queueIndex)?.startIndex)
        assertEquals(tracks, detail.playAllSelection.queue)
    }

    @Test
    fun detailAndTrackIdsAreStableAndUniqueInsideEachPlaylist() {
        FakePlaylistDetailData.allDetails.forEach { detail ->
            assertEquals(detail.playlist.id, detail.id)
            assertTrue(detail.tracks.isNotEmpty())
            assertEquals(detail.tracks.size, detail.tracks.map { track -> track.id }.distinct().size)
            detail.tracks.forEachIndexed { index, track ->
                val trackNumber = (index + 1).toString().padStart(3, '0')
                assertEquals("${detail.id}-track-$trackNumber", track.id)
            }
            assertEquals("${detail.tracks.size}首歌曲", detail.songCountLabel)
        }
    }

    @Test
    fun playAllPreservesCompleteTrackOrderAndStartsAtZero() {
        FakePlaylistDetailData.allDetails.forEach { detail ->
            val selection = detail.playAllSelection

            assertEquals(detail.tracks, selection.queue)
            assertEquals(0, selection.startIndex)
            assertEquals(detail.tracks.first(), selection.queue[selection.startIndex])
        }
    }

    @Test
    fun clickedRowIndexMapsToItsExactQueueIndex() {
        FakePlaylistDetailData.allDetails.forEach { detail ->
            listOf(0, detail.tracks.lastIndex / 2, detail.tracks.lastIndex)
                .distinct()
                .forEach { expectedIndex ->
                    val track = detail.tracks[expectedIndex]
                    val selection = detail.playbackSelectionForIndex(expectedIndex)

                    assertEquals(detail.tracks, selection?.queue)
                    assertEquals(expectedIndex, selection?.startIndex)
                    assertEquals(track, selection?.queue?.get(selection.startIndex))
                }
            assertNull(detail.playbackSelectionForIndex(-1))
            assertNull(detail.playbackSelectionForIndex(detail.tracks.size))
        }
    }

    @Test
    fun everyPlaylistUsesTheSingleSourceNeutralRoute() {
        FakePlaylistCatalog.allPlaylists.forEach { playlist ->
            val route = AppDestination.PlaylistDetail.routeFor(playlist.id)

            assertTrue(route.startsWith("playlist/"))
            assertEquals(playlist.id, AppDestination.PlaylistDetail.playlistIdFromRoute(route))
            assertEquals(AppDestination.PlaylistDetail, AppDestination.fromRoute(route))
        }
        assertNull(AppDestination.fromRoute("my/playlist/favorite-moments"))
        assertNull(AppDestination.fromRoute("discover/playlist/playlist-healing"))
        assertNull(AppDestination.fromRoute("search/playlist/search-playlist-where-i-stand-01"))
    }
}
