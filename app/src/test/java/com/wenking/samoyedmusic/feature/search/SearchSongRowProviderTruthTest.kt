package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.KugouQualityPlaybackAccessEvidence
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class SearchSongRowProviderTruthTest {
    @Test
    fun privilegeTruthCanPromoteHiResMarkVipAndResolveMvOnlyAfterAlbumAudioIdHydration() = runBlocking {
        val mixSongId = "32100650"
        val albumAudioId = "654321"
        val baseHash = "0123456789abcdef0123456789abcdef"
        val hiResHash = "33333333333333333333333333333333"
        val songRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            mixSongId,
        )
        val result = SearchSongResult(
            id = songRef.canonicalId(),
            song = Song(
                id = songRef.canonicalId(),
                hash = baseHash,
                title = "晴天",
                artist = "周杰伦",
                album = null,
                artworkUrl = null,
                durationMs = 269_000L,
                quality = AudioQuality.Unknown,
                playbackAccess = PlaybackAccess.Unresolved,
            ),
            albumTitle = null,
            qualityLabel = null,
            artworkIdentity = songRef.canonicalId(),
            providerMetadata = SearchSongProviderMetadata(
                mixSongId = mixSongId,
                providerSongId = null,
                albumId = null,
                fileHash = baseHash,
                highQualityFileHash = null,
                superQualityFileHash = null,
                privilege = null,
            ),
        )
        var privilegeCalls = 0
        var relationCalls = 0
        val videoRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Video,
            "mv-1001",
        )
        val truth = loadSearchSongRowProviderTruth(
            results = SearchSongResults(1, listOf(result)),
            loadPrivileges = { hashes ->
                privilegeCalls += 1
                assertEquals(listOf(baseHash), hashes)
                RemoteDataResult.Success(
                    mapOf(
                        baseHash to KugouPrivilegeEvidence(
                            playbackAccess = PlaybackAccess.Free,
                            qualityHashes = mapOf(AudioQuality.HiRes to hiResHash),
                            qualityPlaybackAccesses = listOf(
                                KugouQualityPlaybackAccessEvidence(
                                    quality = AudioQuality.HiRes,
                                    playbackAccess = PlaybackAccess.VipRequired,
                                    hash = hiResHash,
                                ),
                            ),
                        ),
                    ),
                )
            },
            resolveAlbumAudioIds = { lookups ->
                assertEquals(listOf(mixSongId), lookups.map(KugouAudioIdentityLookup::mixSongId))
                RemoteDataResult.Success(mapOf(mixSongId to albumAudioId))
            },
            videoRepository = VideoRelationRepository { refs ->
                relationCalls += 1
                assertEquals(listOf(albumAudioId), refs.map(RemoteCatalogRef::nativeId))
                val relationSong = refs.single()
                RemoteDataResult.Success(
                    VideoRelationBatch(
                        relationsBySong = mapOf(
                            relationSong to listOf(
                                SongVideoRelation(
                                    songRef = relationSong,
                                    videoRef = videoRef,
                                    isRecommend = true,
                                    providerOrder = 0,
                                ),
                            ),
                        ),
                        renditionsByVideo = emptyMap(),
                        videosByRef = mapOf(
                            videoRef to Video(
                                remoteRef = videoRef,
                                title = "晴天 MV",
                                durationMs = 269_000L,
                                artistDisplayNames = listOf("周杰伦"),
                            ),
                        ),
                    ),
                )
            },
        ).getValue(result.song.id)

        assertEquals(1, privilegeCalls)
        assertEquals(1, relationCalls)
        assertEquals(AudioQuality.HiRes, truth.highestKnownQuality)
        assertEquals(PlaybackAccess.VipRequired, truth.playbackAccess)
        assertNotNull(truth.mvTarget)
        assertEquals(albumAudioId, truth.mvTarget?.songRef?.nativeId)
        assertEquals(videoRef, truth.mvTarget?.videoRef)
    }


    @Test
    fun unresolvedAlbumAudioIdHidesMvWithoutCallingRelationRepository() = runBlocking {
        val mixSongId = "32100650"
        val baseHash = "0123456789abcdef0123456789abcdef"
        val songRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            mixSongId,
        )
        val result = SearchSongResult(
            id = songRef.canonicalId(),
            song = Song(
                id = songRef.canonicalId(),
                hash = baseHash,
                title = "晴天",
                artist = "周杰伦",
                album = null,
                artworkUrl = null,
                durationMs = 269_000L,
                quality = AudioQuality.Unknown,
                playbackAccess = PlaybackAccess.Unresolved,
            ),
            albumTitle = null,
            qualityLabel = null,
            artworkIdentity = songRef.canonicalId(),
            providerMetadata = SearchSongProviderMetadata(
                mixSongId = mixSongId,
                providerSongId = null,
                albumId = null,
                fileHash = baseHash,
                highQualityFileHash = null,
                superQualityFileHash = null,
                privilege = null,
            ),
        )
        var relationCalls = 0
        val truth = loadSearchSongRowProviderTruth(
            results = SearchSongResults(1, listOf(result)),
            loadPrivileges = { RemoteDataResult.Success(emptyMap()) },
            resolveAlbumAudioIds = { RemoteDataResult.Success(emptyMap()) },
            videoRepository = VideoRelationRepository {
                relationCalls += 1
                error("MV relation must not be called without a resolved AlbumAudioID.")
            },
        ).getValue(result.song.id)

        assertEquals(0, relationCalls)
        assertEquals(null, truth.mvTarget)
    }

}
