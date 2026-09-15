package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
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
        assertEquals(unmappedLocalTrack.id, localPlaybackSong.id)
        assertFalse(localPlaybackSong.id.startsWith("local-playback:"))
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
            val playableTracks = visibleTracks.filter(LocalDownloadTrack::isPlaybackEligible)
            visibleTracks.forEach { selectedTrack ->
                val request = localPlaybackRequest(visibleTracks, selectedTrack.id)
                if (!selectedTrack.isPlaybackEligible()) {
                    assertNull(request)
                    return@forEach
                }

                requireNotNull(request)
                val expectedIndex = playableTracks.indexOfFirst { it.id == selectedTrack.id }
                assertEquals(playableTracks.map { it.asPlaybackSong() }, request.queue)
                assertEquals(expectedIndex, request.startIndex)
                assertEquals(selectedTrack.asPlaybackSong(), request.queue[request.startIndex])
                val entry = request.entries[request.startIndex]
                assertEquals(selectedTrack.asPlaybackSong(), entry.song)
                if (selectedTrack is LocalExternalTrack) {
                    assertEquals(PlaybackQueueSource.LocalLibrary, entry.source)
                    assertEquals(
                        PlaybackSourceContext.LocalMediaLocation(selectedTrack.localLocation),
                        entry.sourceContext,
                    )
                }
            }
        }

        assertNull(localPlaybackRequest(FakeLocalDownloadData.localTracks, "missing-track"))
        assertNull(localPlaybackRequest(emptyList(), "missing-track"))
    }

    @Test
    fun pageActions_exposeScanOnly() {
        assertEquals(
            listOf(LocalPageActionId.ScanSongs),
            LocalPageActionPolicy.actions.map { it.id },
        )
        assertEquals(
            listOf("扫描歌曲"),
            LocalPageActionPolicy.actions.map { it.label },
        )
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
