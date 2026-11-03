package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderSongRowDurationTruthTest {
    @Test
    fun missingDurationUsesOneBoundedProviderBatchAndProjectsByExactRowIdentity() = runBlocking {
        var durationCalls = 0
        var requestedIds = emptyList<String>()
        val truth = loadProviderSongRowTruth(
            lookups = listOf(
                ProviderSongRowLookup(
                    rowKey = "row-a",
                    baseHash = null,
                    relationSongId = "111",
                    fallbackQuality = AudioQuality.Unknown,
                    fallbackPlaybackAccess = PlaybackAccess.Unresolved,
                    fallbackDurationMs = null,
                ),
                ProviderSongRowLookup(
                    rowKey = "row-b",
                    baseHash = null,
                    relationSongId = "222",
                    fallbackQuality = AudioQuality.Unknown,
                    fallbackPlaybackAccess = PlaybackAccess.Unresolved,
                    fallbackDurationMs = null,
                ),
            ),
            loadPrivileges = { RemoteDataResult.Success(emptyMap<String, KugouPrivilegeEvidence>()) },
            videoRepository = emptyVideoRepository(),
            loadDurations = { ids ->
                durationCalls += 1
                requestedIds = ids
                RemoteDataResult.Success(mapOf("111" to 181_000L, "222" to 242_000L))
            },
        )

        assertEquals(1, durationCalls)
        assertEquals(listOf("111", "222"), requestedIds)
        assertEquals(181_000L, truth.getValue("row-a").durationMs)
        assertEquals(242_000L, truth.getValue("row-b").durationMs)
    }

    @Test
    fun existingDurationNeverTriggersMetadataLookup() = runBlocking {
        var durationCalls = 0
        val truth = loadProviderSongRowTruth(
            lookups = listOf(
                ProviderSongRowLookup(
                    rowKey = "row",
                    baseHash = null,
                    relationSongId = "111",
                    fallbackDurationMs = 199_000L,
                ),
            ),
            loadPrivileges = { RemoteDataResult.Success(emptyMap<String, KugouPrivilegeEvidence>()) },
            videoRepository = emptyVideoRepository(),
            loadDurations = {
                durationCalls += 1
                RemoteDataResult.Success(mapOf("111" to 999_000L))
            },
        )

        assertEquals(0, durationCalls)
        assertEquals(199_000L, truth.getValue("row").durationMs)
    }

    private fun emptyVideoRepository(): VideoRelationRepository = VideoRelationRepository { refs ->
        RemoteDataResult.Success(
            VideoRelationBatch(
                relationsBySong = refs.associateWith { emptyList() },
                renditionsByVideo = emptyMap(),
            ),
        )
    }
}
