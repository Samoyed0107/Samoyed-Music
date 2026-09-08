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
    fun indexProjectionMapsEveryTrackOnceWithoutPerRowLinearSearch() {
        val tracks = requireNotNull(FakePlaylistDetailData.detail("night-cycle")).tracks
        val indexById = playlistTrackIndexById(tracks)

        assertEquals(tracks.size, indexById.size)
        tracks.forEachIndexed { index, song -> assertEquals(index, indexById[song.id]) }
        assertNull(indexById["missing-track"])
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
    fun clickedTrackMapsToItsExactQueueIndex() {
        FakePlaylistDetailData.allDetails.forEach { detail ->
            listOf(0, detail.tracks.lastIndex / 2, detail.tracks.lastIndex)
                .distinct()
                .forEach { expectedIndex ->
                    val track = detail.tracks[expectedIndex]
                    val selection = detail.playbackSelectionFor(track.id)

                    assertEquals(detail.tracks, selection?.queue)
                    assertEquals(expectedIndex, selection?.startIndex)
                    assertEquals(track, selection?.queue?.get(selection.startIndex))
                }
            assertNull(detail.playbackSelectionFor("missing-track"))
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
