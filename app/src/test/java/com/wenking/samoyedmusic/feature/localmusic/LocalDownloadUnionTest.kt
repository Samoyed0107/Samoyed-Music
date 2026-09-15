package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalDownloadUnionTest {
    @Test
    fun initialManagedDownloadsAreInDownloadAndDerivedLocalWhileExternalAssetsStayLocalOnly() {
        val external = defaultStage1ExternalLocalLibraryState()
        val downloads = defaultStage1DownloadLibraryState()
        val local = derivedLocalTracks(external.externalTracks, downloads.downloadedTracks)

        downloads.downloadedTracks.forEach { managed ->
            assertTrue(local.any { it.id == managed.id && it is DownloadedKugouTrack })
        }
        external.externalTracks.forEach { asset ->
            assertTrue(local.any { it.id == asset.id && it is LocalExternalTrack })
            assertFalse(downloads.downloadedTracks.any { it.id == asset.id })
        }
        assertEquals(external.externalTracks.size + downloads.downloadedTracks.size, local.size)
    }

    @Test
    fun managedDownloadEntersAndLeavesBothViewsWithoutMutatingExternalScanState() {
        val external = defaultStage1ExternalLocalLibraryState()
        val downloads = Stage1DownloadLibraryState(emptyList())
        val scanBefore = external.scanState
        val externalBefore = external.externalTracks
        val song = song("union-live", "Union Artist", "Union Album")

        downloads.completeDownload(song)
        assertTrue(downloads.isDownloaded(song.id))
        assertTrue(derivedLocalTracks(external.externalTracks, downloads.downloadedTracks).any {
            it is DownloadedKugouTrack && it.song.id == song.id
        })
        assertEquals(scanBefore, external.scanState)
        assertEquals(externalBefore, external.externalTracks)

        downloads.removeSongs(listOf(song.id))
        assertFalse(downloads.isDownloaded(song.id))
        assertFalse(derivedLocalTracks(external.externalTracks, downloads.downloadedTracks).any {
            it is DownloadedKugouTrack && it.song.id == song.id
        })
        assertEquals(externalBefore, external.externalTracks)
    }

    @Test
    fun scanLifecycleNeverRemovesOrCountsManagedDownloadsAsExternalDiscoveries() {
        val external = defaultStage1ExternalLocalLibraryState()
        val downloads = Stage1DownloadLibraryState(emptyList())
        downloads.completeDownload(song("scan-independent", "Scanner", "Managed"))
        val managedBefore = downloads.downloadedTracks

        external.startScan()
        assertEquals(LocalScanState.Scanning, external.scanState)
        external.completeScan()

        assertEquals(LocalScanState.Completed(), external.scanState)
        assertEquals(managedBefore, downloads.downloadedTracks)
        assertEquals(6, (external.scanState as LocalScanState.Completed).discoveredSongCount)
        downloads.completeDownload(song("scan-independent-2", "Scanner", "Managed"))
        assertEquals(6, (external.scanState as LocalScanState.Completed).discoveredSongCount)
    }

    @Test
    fun liveManagedMutationUpdatesLocalAndDownloadGroupsButDownloadGroupsNeverContainExternalOnlyTracks() {
        val external = Stage1ExternalLocalLibraryState(FakeLocalDownloadData.localTracks)
        val downloads = Stage1DownloadLibraryState(emptyList())
        val song = song("group-live", "Brand New Artist", "Brand New Album")

        downloads.completeDownload(song)
        val local = derivedLocalTracks(external.externalTracks, downloads.downloadedTracks)
        assertTrue(groupLocalArtists(local).any { it.artist == song.artist })
        assertTrue(groupLocalAlbums(local).any { it.album == song.album })
        assertTrue(groupDownloadedArtists(downloads.downloadedTracks).any { it.artist == song.artist })
        assertTrue(groupDownloadedAlbums(downloads.downloadedTracks).any { it.album == song.album })
        assertFalse(groupDownloadedArtists(downloads.downloadedTracks).any { it.artist == external.externalTracks.first().artist })

        downloads.removeSongs(listOf(song.id))
        val localAfter = derivedLocalTracks(external.externalTracks, downloads.downloadedTracks)
        assertFalse(groupLocalArtists(localAfter).any { it.artist == song.artist })
        assertFalse(groupLocalAlbums(localAfter).any { it.album == song.album })
        assertFalse(groupDownloadedArtists(downloads.downloadedTracks).any { it.artist == song.artist })
        assertFalse(groupDownloadedAlbums(downloads.downloadedTracks).any { it.album == song.album })
    }

    @Test
    fun sameTextExternalAndManagedAssetsRemainSourceDistinct() {
        val original = FakeLocalDownloadData.localTracks.first()
        val downloads = Stage1DownloadLibraryState(emptyList())
        downloads.completeDownload(
            song("same-text-managed", original.artist, original.album).copy(title = original.title),
        )

        val local = derivedLocalTracks(listOf(original), downloads.downloadedTracks)
        assertEquals(2, local.size)
        assertTrue(local.any { it is LocalExternalTrack })
        assertTrue(local.any { it is DownloadedKugouTrack })
        assertNotEquals(local[0].id, local[1].id)
        assertEquals(2, local.map(LocalDownloadTrack::sourceAwareAssetId).distinct().size)
    }

    @Test
    fun externalRemovalNeverMutatesDownloadOwner() {
        val external = Stage1ExternalLocalLibraryState(FakeLocalDownloadData.localTracks)
        val downloads = defaultStage1DownloadLibraryState()
        val downloadBefore = downloads.downloadedTracks

        assertEquals(1, external.removeTracks(listOf(external.externalTracks.first().id)))

        assertEquals(downloadBefore, downloads.downloadedTracks)
    }

    private fun song(id: String, artist: String, album: String) = Song(
        id = id,
        hash = "hash-$id",
        title = "Song $id",
        artist = artist,
        album = album,
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.HighQuality,
        playbackAccess = PlaybackAccess.Free,
    )
}
