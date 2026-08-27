package com.kugouconcept.pad.feature.localmusic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeLocalDownloadDataTest {
    @Test
    fun localAndDownloadedTracks_remainSemanticallyDistinct() {
        assertTrue(
            FakeLocalDownloadData.tracks(LocalDownloadSection.Local)
                .all { it is LocalExternalTrack },
        )
        assertTrue(
            FakeLocalDownloadData.tracks(LocalDownloadSection.Downloaded)
                .all { it is DownloadedKugouTrack },
        )

        val unmappedLocalTrack = FakeLocalDownloadData.localTracks.first { it.kugouSongMapping == null }
        val localPlaybackSong = unmappedLocalTrack.asPlaybackSong()
        assertTrue(localPlaybackSong.id.startsWith("local-playback:"))
        assertNull(localPlaybackSong.hash)

        val downloadedTrack = FakeLocalDownloadData.downloadedTracks.first()
        assertEquals(downloadedTrack.song, downloadedTrack.asPlaybackSong())
        assertTrue(downloadedTrack.song.hash?.isNotBlank() == true)
    }

    @Test
    fun fakeTrackIds_areStableAndUniqueAcrossSources() {
        assertEquals(
            listOf(
                "local-external-001",
                "local-external-002",
                "local-external-003",
                "local-external-004",
            ),
            FakeLocalDownloadData.localTracks.map { it.id },
        )
        assertEquals(
            listOf(
                "downloaded-kugou-001",
                "downloaded-kugou-002",
                "downloaded-kugou-003",
                "downloaded-kugou-004",
            ),
            FakeLocalDownloadData.downloadedTracks.map { it.id },
        )

        val ids = FakeLocalDownloadData.localTracks.map { it.id } +
            FakeLocalDownloadData.downloadedTracks.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        assertTrue(ids.all(String::isNotBlank))
    }

    @Test
    fun playbackRequest_usesCompleteVisibleQueueAndMapsSelectedIndex() {
        LocalDownloadSection.entries.forEach { section ->
            val visibleTracks = FakeLocalDownloadData.tracks(section)
            visibleTracks.forEachIndexed { expectedIndex, selectedTrack ->
                val request = localPlaybackRequest(visibleTracks, selectedTrack.id)

                requireNotNull(request)
                assertEquals(visibleTracks.map { it.asPlaybackSong() }, request.queue)
                assertEquals(expectedIndex, request.startIndex)
                assertEquals(selectedTrack.asPlaybackSong(), request.queue[request.startIndex])
            }
        }

        assertNull(localPlaybackRequest(FakeLocalDownloadData.localTracks, "missing-track"))
        assertNull(localPlaybackRequest(emptyList(), "missing-track"))
    }

    @Test
    fun pageActions_exposeOnlyScanAndRestoreWhileUpgradeQualityRemainsHidden() {
        assertEquals(
            listOf(LocalPageActionId.ScanSongs, LocalPageActionId.RestoreSongs),
            LocalPageActionPolicy.visibleActions.map { it.id },
        )
        assertEquals(
            listOf("扫描歌曲", "恢复歌曲"),
            LocalPageActionPolicy.visibleActions.map { it.label },
        )

        val upgradeQuality = LocalPageActionPolicy.actions.single {
            it.id == LocalPageActionId.UpgradeQuality
        }
        assertEquals(LocalPageActionAvailability.DeferredHidden, upgradeQuality.availability)
        assertFalse(upgradeQuality.isVisible)
    }

    @Test
    fun localPresentationModel_hasNoPhysicalDeleteDefaultState() {
        val forbiddenStateFields = LocalExternalTrack::class.java.declaredFields.filter { field ->
            field.name.contains("delete", ignoreCase = true) ||
                field.name.contains("remove", ignoreCase = true)
        }

        assertTrue(forbiddenStateFields.isEmpty())
    }
}
