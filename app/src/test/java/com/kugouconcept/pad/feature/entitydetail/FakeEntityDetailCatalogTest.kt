package com.kugouconcept.pad.feature.entitydetail

import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.favorite.FakeFavoritesData
import com.kugouconcept.pad.feature.localmusic.FakeLocalDownloadData
import com.kugouconcept.pad.feature.localmusic.groupLocalAlbums
import com.kugouconcept.pad.feature.localmusic.groupLocalArtists
import com.kugouconcept.pad.feature.recent.FakeRecentPlaybackData
import com.kugouconcept.pad.playback.FakePlayerController
import org.junit.Assert.*
import org.junit.Test

class FakeEntityDetailCatalogTest {
    @Test
    fun knownAndUnknownResolvers_areDeterministicAndSafe() {
        assertEquals("林岚", FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN)?.name)
        assertEquals("潮汐之间", FakeEntityDetailCatalog.album(FakeEntityDetailCatalog.ALBUM_TIDES)?.title)
        assertEquals("夜色漫游", FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL)?.title)
        assertNull(FakeEntityDetailCatalog.artist("missing"))
        assertNull(FakeEntityDetailCatalog.album(null))
        assertNull(FakeEntityDetailCatalog.video("missing"))
    }

    @Test
    fun artistAlbumAndVideoRelationships_resolveWithoutDuplicateLogicalIds() {
        val artist = requireNotNull(FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN))
        assertEquals(artist.albums.size, artist.albums.map { it.id }.distinct().size)
        assertTrue(artist.albums.all { FakeEntityDetailCatalog.album(it.id) != null })
        assertTrue(artist.videos.all { FakeEntityDetailCatalog.video(it.id) === it })
    }

    @Test
    fun localGrouping_preservesDeviceIdentityAcrossArtistAndAlbum() {
        val artist = requireNotNull(FakeEntityDetailCatalog.localArtist(FakeEntityDetailCatalog.LOCAL_ARTIST_JAY))
        val album = requireNotNull(FakeEntityDetailCatalog.localAlbum(FakeEntityDetailCatalog.LOCAL_ALBUM_NOVEMBER_CHOPIN))
        assertTrue(artist.tracks.all { it.artist == artist.artist })
        assertTrue(album.tracks.all { it.album == album.title })
        assertTrue(artist.tracks.any { it.id == "local-external-001" })
        assertTrue(album.tracks.any { it.id == "local-external-001" })
        assertNull(FakeEntityDetailCatalog.localArtist("missing"))
        assertNull(FakeEntityDetailCatalog.localAlbum("missing"))
    }

    @Test
    fun albumPlayAll_andSelectedSongUseCanonicalQueueIndex() {
        val album = requireNotNull(FakeEntityDetailCatalog.album(FakeEntityDetailCatalog.ALBUM_TIDES))
        val controller = FakePlayerController(emptyList())
        controller.playQueue(album.songs, 0)
        assertEquals(album.songs, controller.state.queue)
        assertEquals(0, controller.state.currentQueueIndex)
        controller.playQueue(album.songs, 3)
        assertEquals(album.songs[3], controller.state.currentSong)
        assertEquals(3, controller.state.currentQueueIndex)
        controller.togglePlayPause()
        assertFalse(controller.state.isPlaying)
    }

    @Test
    fun everyExposedMv_resolvesToItsOwnStableVideoIdentity() {
        val album = requireNotNull(FakeEntityDetailCatalog.album(FakeEntityDetailCatalog.ALBUM_TIDES))
        album.songs.filter(Song::hasFakeVideo).forEach { song ->
            val video = requireNotNull(FakeEntityDetailCatalog.videoForSong(song.id))
            assertEquals(song.title, video.title)
            assertSame(video, FakeEntityDetailCatalog.video(video.id))
        }
        val local = requireNotNull(FakeEntityDetailCatalog.localArtist(FakeEntityDetailCatalog.LOCAL_ARTIST_JAY))
        local.tracks.filter { it.kugouSongMapping != null }.forEach { track ->
            val video = requireNotNull(FakeEntityDetailCatalog.videoForLocalTrack(track.id))
            assertEquals(track.title, video.title)
            assertSame(video, FakeEntityDetailCatalog.video(video.id))
        }
    }

    @Test
    fun everyLegitimateBrowseSourceIdResolvesOnCanonicalDetailCatalog() {
        assertTrue(FakeFavoritesData.artists.all { FakeEntityDetailCatalog.artist(it.id)?.id == it.id })
        assertTrue(FakeFavoritesData.albums.all { FakeEntityDetailCatalog.album(it.id)?.id == it.id })
        assertTrue(FakeFavoritesData.videos.all { FakeEntityDetailCatalog.video(it.id)?.id == it.id })
        assertTrue(FakeRecentPlaybackData.albumEntries.all { FakeEntityDetailCatalog.album(it.id)?.id == it.id })
        assertTrue(FakeRecentPlaybackData.videoEntries.all { FakeEntityDetailCatalog.video(it.id)?.id == it.id })
        assertTrue(
            groupLocalArtists(FakeLocalDownloadData.localTracks)
                .all { FakeEntityDetailCatalog.localArtist(it.id)?.id == it.id },
        )
        assertTrue(
            groupLocalAlbums(FakeLocalDownloadData.localTracks)
                .all { FakeEntityDetailCatalog.localAlbum(it.id)?.id == it.id },
        )
    }
}
