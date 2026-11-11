package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SongRowMvPresentationTest {
    @Test
    fun albumAudioIdsAreDedupedAndResolvedInBoundedBatches() = runBlocking {
        val calls = mutableListOf<List<String>>()
        val repository = VideoRelationRepository { refs ->
            calls += refs.map(RemoteCatalogRef::nativeId)
            RemoteDataResult.Success(batch(refs))
        }
        val ids = (1..101).map(Int::toString) + listOf("1", " 2 ")

        val result = loadSongRowMvTargets(ids, repository)

        assertEquals(listOf(50, 50, 1), calls.map(List<String>::size))
        assertEquals(101, result.size)
        assertEquals("mv-1", result.getValue("1").videoRef.nativeId)
        assertEquals("MV 101", result.getValue("101").video?.title)
    }

    @Test
    fun missingInvalidIdsNeverIssueIdentityOrMvRequests() = runBlocking {
        var calls = 0
        val repository = VideoRelationRepository {
            calls += 1
            RemoteDataResult.Success(VideoRelationBatch(emptyMap(), emptyMap()))
        }

        val result = loadSongRowMvTargets(listOf(null, "", "0", "-1", "mix-song"), repository)

        assertTrue(result.isEmpty())
        assertEquals(0, calls)
    }

    @Test
    fun laterBatchFailurePreservesEarlierVerifiedMvTargets() = runBlocking {
        var calls = 0
        val repository = VideoRelationRepository { refs ->
            calls += 1
            if (calls == 2) {
                RemoteDataResult.Failure(RemoteDataError.Network)
            } else {
                RemoteDataResult.Success(batch(refs))
            }
        }

        val result = loadSongRowMvTargets((1..51).map(Int::toString), repository)

        assertEquals(2, calls)
        assertEquals(50, result.size)
        assertEquals("mv-1", result.getValue("1").videoRef.nativeId)
        assertTrue("failed second batch must stay unknown rather than clearing first batch", "51" !in result)
    }

    private fun batch(refs: List<RemoteCatalogRef>): VideoRelationBatch {
        val relations = refs.associateWith { songRef ->
            listOf(
                SongVideoRelation(
                    songRef = songRef,
                    videoRef = videoRef(songRef.nativeId),
                    isRecommend = true,
                    providerOrder = 0,
                ),
            )
        }
        val videos = refs.associate { songRef ->
            val ref = videoRef(songRef.nativeId)
            ref to Video(
                remoteRef = ref,
                title = "MV ${songRef.nativeId}",
                durationMs = 180_000L,
                artistDisplayNames = listOf("Artist"),
            )
        }
        return VideoRelationBatch(
            relationsBySong = relations,
            renditionsByVideo = emptyMap(),
            videosByRef = videos,
        )
    }

    private fun videoRef(id: String) = RemoteCatalogRef(
        provider = RemoteCatalogProvider.Kugou,
        entityKind = RemoteCatalogEntityKind.Video,
        nativeId = "mv-$id",
    )
}
