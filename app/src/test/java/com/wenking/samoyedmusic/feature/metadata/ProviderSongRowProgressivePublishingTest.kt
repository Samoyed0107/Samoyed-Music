package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouQualityPlaybackAccessEvidence
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderSongRowProgressivePublishingTest {
    @Test
    fun privilegePublishesBeforeSlowMvAndDuration() = runBlocking {
        val releaseMv = CompletableDeferred<Unit>()
        val releaseDuration = CompletableDeferred<Unit>()
        val snapshots = mutableListOf<Map<String, ProviderSongRowTruth>>()
        val baseHash = hash(1)
        val qualityHash = hash(2)

        val job = async {
            loadProviderSongRowTruthProgressively(
                lookups = listOf(
                    ProviderSongRowLookup(
                        rowKey = "row",
                        baseHash = baseHash,
                        relationSongId = "123",
                    ),
                ),
                loadPrivileges = { hashes ->
                    assertEquals(listOf(baseHash), hashes)
                    RemoteDataResult.Success(
                        mapOf(
                            baseHash to KugouPrivilegeEvidence(
                                playbackAccess = PlaybackAccess.VipRequired,
                                qualityHashes = mapOf(AudioQuality.HighQuality to qualityHash),
                                qualityPlaybackAccesses = listOf(
                                    KugouQualityPlaybackAccessEvidence(
                                        AudioQuality.HighQuality,
                                        PlaybackAccess.VipRequired,
                                        qualityHash,
                                    ),
                                ),
                            ),
                        ),
                    )
                },
                videoRepository = VideoRelationRepository { refs ->
                    releaseMv.await()
                    RemoteDataResult.Success(
                        VideoRelationBatch(
                            relationsBySong = refs.associateWith { emptyList() },
                            renditionsByVideo = emptyMap(),
                        ),
                    )
                },
                loadDurations = {
                    releaseDuration.await()
                    RemoteDataResult.Success(mapOf("123" to 181_000L))
                },
                onRowsUpdated = { snapshots += it },
            )
        }

        withTimeout(2_000) {
            while (snapshots.none { it["row"]?.playbackAccess == PlaybackAccess.VipRequired }) {
                yield()
            }
        }
        val privilegeSnapshot = snapshots.last { it["row"]?.playbackAccess == PlaybackAccess.VipRequired }
        assertFalse(job.isCompleted)
        assertEquals(AudioQuality.HighQuality, privilegeSnapshot.getValue("row").highestKnownQuality)
        assertNull(privilegeSnapshot.getValue("row").mvTarget)
        assertNull(privilegeSnapshot.getValue("row").durationMs)

        releaseMv.complete(Unit)
        releaseDuration.complete(Unit)
        val final = job.await()
        assertEquals(181_000L, final.getValue("row").durationMs)
        assertEquals(PlaybackAccess.VipRequired, final.getValue("row").playbackAccess)
    }

    @Test
    fun seventyFiveOneFiftyAndThreeHundredRowsPublishEveryPrivilegeBatch() = runBlocking {
        listOf(75, 150, 300).forEach { count ->
            val batchSizes = mutableListOf<Int>()
            val snapshots = mutableListOf<Map<String, ProviderSongRowTruth>>()
            val lookups = (1..count).map { index ->
                ProviderSongRowLookup(
                    rowKey = "row-$index",
                    baseHash = hash(index),
                    relationSongId = null,
                )
            }
            val final = loadProviderSongRowTruthProgressively(
                lookups = lookups,
                loadPrivileges = { hashes ->
                    batchSizes += hashes.size
                    RemoteDataResult.Success(
                        hashes.associateWith { KugouPrivilegeEvidence(PlaybackAccess.Free, emptyMap()) },
                    )
                },
                videoRepository = VideoRelationRepository {
                    error("No relation IDs: MV repository must not be called")
                },
                privilegeBatchSize = 50,
                onRowsUpdated = { snapshots += it },
            )

            val expectedBatchSizes = buildList {
                var remaining = count
                while (remaining > 0) {
                    val size = minOf(50, remaining)
                    add(size)
                    remaining -= size
                }
            }
            assertEquals("count=$count", expectedBatchSizes, batchSizes)
            assertEquals(
                "initial + one publish per completed privilege batch",
                1 + expectedBatchSizes.size,
                snapshots.size,
            )
            assertTrue(snapshots.first().values.all { it.playbackAccess == PlaybackAccess.Unresolved })
            assertEquals(count, final.size)
            assertTrue(final.values.all { it.playbackAccess == PlaybackAccess.Free })
        }
    }

    private fun hash(index: Int): String = index.toString(16).padStart(32, '0')
}
