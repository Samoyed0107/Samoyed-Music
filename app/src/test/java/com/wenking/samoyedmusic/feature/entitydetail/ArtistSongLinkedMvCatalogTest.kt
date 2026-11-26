package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistSongLinkedMvCatalogTest {
    @Test
    fun realSongRelationsDeduplicateVideosAndRetainPlayableCanonicalRoute() = runBlocking {
        val repo = VideoRelationRepository { refs -> RemoteDataResult.Success(
            playableBatch(refs, sameVideo = true)
        ) }
        val result = loadArtistSongLinkedMvs(listOf(song("101"), song("102"), song("101")), repo)
        assertTrue(result is RemoteDataResult.Success)
        val entries = (result as RemoteDataResult.Success).value
        assertEquals(1, entries.size)
        assertEquals(videoRef("shared"), entries.single().video.remoteRef)
        assertEquals(songRef("101"), entries.single().playbackTarget.songRef)
        assertEquals(videoRef("shared"), entries.single().playbackTarget.videoRef)
        assertEquals("真实 MV shared", entries.single().video.title)
    }

    @Test
    fun missingCanonicalSongsCannotProbeAndMissingRenditionsDoNotHideRealVideoMetadata() = runBlocking {
        var calls = 0
        val repo = VideoRelationRepository { refs ->
            calls++
            RemoteDataResult.Success(playableBatch(refs, playable = false))
        }
        val invalid = loadArtistSongLinkedMvs(listOf(song("not-canonical", isCanonical = false)), repo)
        assertEquals(0, calls)
        assertTrue(invalid is RemoteDataResult.Success && invalid.value.isEmpty())

        val unplayable = loadArtistSongLinkedMvs(listOf(song("100")), repo)
        assertEquals(1, calls)
        assertTrue(unplayable is RemoteDataResult.Success)
        assertEquals(videoRef("100"), (unplayable as RemoteDataResult.Success).value.single().video.remoteRef)
    }

    @Test
    fun batchesAreBoundedAndAnyFailureFailsClosed() = runBlocking {
        val calls = mutableListOf<Int>()
        val repo = VideoRelationRepository { refs ->
            calls += refs.size
            if (calls.size == 2) RemoteDataResult.Failure(RemoteDataError.Network)
            else RemoteDataResult.Success(playableBatch(refs))
        }
        val result = loadArtistSongLinkedMvs((1..45).map { song(it.toString()) }, repo)
        assertEquals(listOf(40, 5), calls)
        assertTrue(result is RemoteDataResult.Failure && result.error == RemoteDataError.Network)
    }

    private fun playableBatch(
        refs: List<RemoteCatalogRef>,
        sameVideo: Boolean = false,
        playable: Boolean = true,
    ): VideoRelationBatch {
        val relations = refs.associateWith { song ->
            listOf(SongVideoRelation(song, videoRef(if (sameVideo) "shared" else song.nativeId)))
        }
        val videos = refs.associate { song ->
            val video = videoRef(if (sameVideo) "shared" else song.nativeId)
            video to Video(video, "真实 MV " + video.nativeId, 120_000L, artistDisplayNames = listOf("歌手"))
        }
        val renditions = refs.associate { song ->
            val video = videoRef(if (sameVideo) "shared" else song.nativeId)
            video to if (playable) listOf(
                VideoRendition(videoRef = video, providerFamily = RemoteCatalogProvider.Kugou, providerHash = "VALID_HASH")
            ) else emptyList()
        }
        return VideoRelationBatch(relations, renditions, videos)
    }

    private fun song(value: String, isCanonical: Boolean = true) = Song(
        id = if (isCanonical) songRef(value).canonicalId() else value,
        hash = null,
        title = "歌曲 " + value,
        artist = "歌手",
        album = null,
        artworkUrl = null,
        durationMs = 120_000,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )
    private fun songRef(value: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, value)
    private fun videoRef(value: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, value)
}
