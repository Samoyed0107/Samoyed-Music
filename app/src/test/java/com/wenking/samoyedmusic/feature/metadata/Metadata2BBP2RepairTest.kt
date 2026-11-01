package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.download.downloadRequestFor
import com.wenking.samoyedmusic.feature.download.requestedDownloadQualityFor
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouAlbumSongsResponseParser
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.isDownloadStructurallyRequestable
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Metadata2BBP2RepairTest {
    @Test
    fun standardAlbumUnknownMetadataStillReachesExplicitDownloadRequestBoundary() {
        val parsed = KugouAlbumSongsResponseParser().parse(
            """{"status":1,"error_code":0,"data":{"total":1,"data":[{"base":{"album_audio_id":"22","audio_name":"Valid track"},"audio_info":{"hash":"0123456789abcdef0123456789abcdef","duration":185000}}]}}""",
            pageSize = 30,
        )
        val song = (parsed as com.wenking.samoyedmusic.core.remote.RemoteDataResult.Success)
            .value.songs.single().song

        assertEquals(AudioQuality.Unknown, song.quality)
        assertEquals("0123456789abcdef0123456789abcdef", song.hash)

        val action = remoteSongActionRequest(song, SongActionContext.RemoteAlbum)
        assertTrue(action.capabilities.canDownload)
        assertTrue(isDownloadStructurallyRequestable(song))
        assertNull(requestedDownloadQualityFor(action))

        val explicitStandard = downloadRequestFor(song, AudioQuality.Standard)
        assertEquals(AudioQuality.Standard, requireNotNull(explicitStandard).requestedQuality)
        assertEquals(AudioQuality.Unknown, song.quality)
    }

    @Test
    fun explicitInvalidRequestedQualityStillFailsWithoutMutatingMetadataTruth() {
        val parsed = KugouAlbumSongsResponseParser().parse(
            """{"status":1,"error_code":0,"data":{"total":1,"data":[{"base":{"album_audio_id":"22","audio_name":"Valid track"},"audio_info":{"hash":"0123456789abcdef0123456789abcdef","duration":185000}}]}}""",
            pageSize = 30,
        )
        val song = (parsed as com.wenking.samoyedmusic.core.remote.RemoteDataResult.Success)
            .value.songs.single().song

        assertFalse(isDownloadStructurallyRequestable(song, AudioQuality.Unknown))
        assertNull(downloadRequestFor(song, AudioQuality.Unknown))
        assertEquals(AudioQuality.Unknown, song.quality)
    }
}
