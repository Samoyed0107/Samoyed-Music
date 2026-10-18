package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvClaim
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvDecision
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeGateway
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeResult
import com.wenking.samoyedmusic.feature.video.StandardMvProductRole
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadPlatformRoute
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardMvDownloadProductOwnerTest {
    @Test
    fun failedRelationRefreshCannotRepublishOldGrantedRows() = runBlocking {
        var failRelation = false
        val gateway = QueueGateway(StandardMvDecision.GRANTED)
        val successful = relationRepository(listOf(rendition(StandardMvProductRole.SD, "a".repeat(32))))
        val owner = VideoDownloadProductOwner(
            relationRepository = VideoRelationRepository { songs ->
                if (failRelation) RemoteDataResult.Failure(RemoteDataError.Network) else successful.loadRelations(songs)
            },
            runtime = FakeRuntime(), requestScope = this, pollingIntervalMillis = null,
            standardPrivileges = gateway,
        )
        owner.open(VIDEO, SONG).join()
        assertTrue(owner.state.options.first().enabled)
        failRelation = true
        owner.download().join()
        assertEquals(VideoDownloadProductPhase.Error, owner.state.phase)
        assertTrue(owner.state.options.none { it.enabled })
        assertEquals(1, gateway.claims.size)
    }

    @Test
    fun transientStandardAuthorityCanBeRetriedWithoutRecreatingOwner() = runBlocking {
        val gateway = QueueGateway(StandardMvDecision.TRANSPORT_ERROR, StandardMvDecision.GRANTED)
        val owner = owner(gateway, FakeRuntime(), listOf(rendition(StandardMvProductRole.SD, "a".repeat(32))))
        owner.open(VIDEO, SONG).join()
        assertFalse(owner.state.options.first().enabled)
        assertTrue(owner.canRetryOptions)
        owner.refresh().join()
        assertTrue(owner.state.options.first().enabled)
        assertEquals(2, gateway.claims.size)
    }

    @Test
    fun laterSessionReplacementInvalidatesEarlierChooserGrant() = runBlocking {
        val gateway = QueueGateway(StandardMvDecision.GRANTED, StandardMvDecision.STALE_SESSION).apply {
            revokeOnCheck = 2
        }
        val owner = owner(gateway, FakeRuntime(), listOf(
            rendition(StandardMvProductRole.SD, "a".repeat(32)),
            rendition(StandardMvProductRole.HD, "b".repeat(32)),
        ))
        owner.open(VIDEO, SONG).join()
        assertTrue(owner.state.options.none { it.enabled })
        assertEquals("下载授权状态暂未验证", owner.state.options.first().disabledReason)
    }

    @Test
    fun fixedFourRowsReflectIndependentDownloadAuthority() = runBlocking {
        val gateway = QueueGateway(
            StandardMvDecision.GRANTED,
            StandardMvDecision.DENIED,
            StandardMvDecision.UNKNOWN,
        )
        val runtime = FakeRuntime()
        val owner = VideoDownloadProductOwner(
            relationRepository = relationRepository(
                listOf(
                    rendition(StandardMvProductRole.SD, "a".repeat(32)),
                    rendition(StandardMvProductRole.HD, "b".repeat(32)),
                    rendition(StandardMvProductRole.SQ, "c".repeat(32)),
                ),
            ),
            runtime = runtime,
            requestScope = this,
            pollingIntervalMillis = null,
            backend = KugouBackend.STANDARD,
            standardPrivileges = gateway,
        )

        owner.open(VIDEO, SONG).join()

        assertEquals(listOf("标清", "高清", "超清", "蓝光"), owner.state.options.map { it.label })
        assertEquals(listOf(true, false, false, false), owner.state.options.map { it.enabled })
        assertEquals(null, owner.state.options[0].disabledReason)
        assertEquals("当前账户无此清晰度下载权限", owner.state.options[1].disabledReason)
        assertEquals("下载授权状态暂未验证", owner.state.options[2].disabledReason)
        assertEquals("该视频不提供此清晰度", owner.state.options[3].disabledReason)
        assertEquals(listOf(2, 3, 4), gateway.claims.map { it.level })
        assertTrue(gateway.claims.all { it.behavior == StandardMvBehavior.DOWNLOAD })
        assertEquals(0, runtime.admitCalls)
    }

    @Test
    fun selectionRechecksDownloadAuthorityAndRefusesStaleGrant() = runBlocking {
        val gateway = QueueGateway(StandardMvDecision.GRANTED, StandardMvDecision.GRANTED, StandardMvDecision.DENIED)
        val runtime = FakeRuntime()
        val owner = owner(gateway, runtime, listOf(rendition(StandardMvProductRole.SD, "a".repeat(32))))

        owner.open(VIDEO, SONG).join()
        owner.download().join()
        val standard = owner.state.options.first()
        assertTrue(standard.enabled)

        owner.selectRendition(standard).join()

        assertEquals(3, gateway.claims.size)
        assertTrue(gateway.claims.all { it.behavior == StandardMvBehavior.DOWNLOAD })
        assertEquals(0, runtime.admitCalls)
        assertEquals(0, runtime.scheduleCalls)
        assertFalse(owner.state.options.first().enabled)
        assertEquals("当前账户无此清晰度下载权限", owner.state.options.first().disabledReason)
    }

    @Test
    fun successfulSelectionRecheckAdmitsExactRoleAndSchedulesSharedRuntime() = runBlocking {
        val gateway = QueueGateway(StandardMvDecision.GRANTED, StandardMvDecision.GRANTED, StandardMvDecision.GRANTED)
        val runtime = FakeRuntime()
        val sd = rendition(StandardMvProductRole.SD, "a".repeat(32))
        val owner = owner(gateway, runtime, listOf(sd))

        owner.open(VIDEO, SONG).join()
        owner.download().join()
        owner.selectRendition(owner.state.options.first()).join()

        assertEquals(3, gateway.claims.size)
        assertEquals(listOf(2, 2, 2), gateway.claims.map { it.level })
        assertEquals(1, runtime.admitCalls)
        assertEquals(1, runtime.scheduleCalls)
        assertEquals("a".repeat(32), runtime.admitted.single().providerHash)
    }

    private fun owner(
        gateway: QueueGateway,
        runtime: FakeRuntime,
        candidates: List<VideoRendition>,
    ) = VideoDownloadProductOwner(
        relationRepository = relationRepository(candidates),
        runtime = runtime,
        requestScope = null,
        pollingIntervalMillis = null,
        backend = KugouBackend.STANDARD,
        standardPrivileges = gateway,
    )

    private fun relationRepository(candidates: List<VideoRendition>) = VideoRelationRepository { songRefs ->
        assertEquals(listOf(SONG), songRefs)
        RemoteDataResult.Success(
            VideoRelationBatch(
                relationsBySong = mapOf(SONG to listOf(SongVideoRelation(SONG, VIDEO_REF, providerOrder = 0))),
                renditionsByVideo = mapOf(VIDEO_REF to candidates),
                videosByRef = mapOf(VIDEO_REF to VIDEO),
            ),
        )
    }

    private class QueueGateway(vararg decisions: StandardMvDecision) : StandardMvPrivilegeGateway {
        private val decisions = ArrayDeque(decisions.toList())
        val claims = mutableListOf<StandardMvClaim>()
        var revokeOnCheck = Int.MAX_VALUE
        var current = true

        override suspend fun check(
            videoId: String,
            level: Int,
            hash: String,
            behavior: StandardMvBehavior,
        ): StandardMvPrivilegeResult {
            val claim = StandardMvClaim(videoId, level, hash, behavior, sessionGeneration = 11L)
            claims += claim
            if (claims.size >= revokeOnCheck) current = false
            return StandardMvPrivilegeResult(
                decision = decisions.removeFirstOrNull() ?: StandardMvDecision.UNKNOWN,
                claim = claim,
            )
        }

        override fun isCurrent(result: StandardMvPrivilegeResult): Boolean =
            current && result.claim.sessionGeneration == 11L
    }

    private class FakeRuntime : VideoDownloadProductRuntime {
        var state = VideoDownloadPersistentState()
        var admitCalls = 0
        var scheduleCalls = 0
        val admitted = mutableListOf<VideoRendition>()

        override fun loadState(): VideoDownloadPersistentState = state

        override fun snapshot(operationId: VideoDownloadOperationId): VideoDownloadOperationSnapshot {
            state.activeAttemptsById.values.firstOrNull { it.operationId == operationId }?.let {
                return VideoDownloadOperationSnapshot.Active(it)
            }
            return VideoDownloadOperationSnapshot.Missing
        }

        override fun admit(
            rendition: VideoRendition,
            presentation: VideoDownloadPresentation,
            nowEpochMillis: Long,
        ): VideoDownloadAttempt {
            admitCalls += 1
            admitted += rendition
            val identity = VideoDownloadIdentity.from(rendition, rendition.filesize)
            val attempt = VideoDownloadAttempt(
                operationId = OPERATION,
                managedVideoDownloadId = identity.managedVideoDownloadId,
                identity = identity,
                presentation = presentation,
                partialPath = "C:/tmp/standard-mv-r17.part",
                phase = VideoDownloadAttemptPhase.Ready,
                updatedAtEpochMillis = nowEpochMillis,
            )
            state = VideoDownloadPersistentState(activeAttemptsById = mapOf(identity.managedVideoDownloadId to attempt))
            return attempt
        }

        override fun schedule(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
            scheduleCalls += 1
            return VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.UserInitiatedJob)
        }

        override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult =
            error("unused")

        override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult =
            error("unused")

        override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) = Unit

        override fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult =
            error("unused")
    }

    private fun rendition(role: StandardMvProductRole, hash: String) = VideoRendition(
        videoRef = VIDEO_REF,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = role.providerTier,
        width = when (role) {
            StandardMvProductRole.SD -> 640
            StandardMvProductRole.HD -> 960
            StandardMvProductRole.SQ -> 1280
            StandardMvProductRole.RQ -> 1920
        },
        height = when (role) {
            StandardMvProductRole.SD -> 360
            StandardMvProductRole.HD -> 540
            StandardMvProductRole.SQ -> 720
            StandardMvProductRole.RQ -> 1080
        },
        bitrate = 1_000_000L + role.level,
        filesize = 10_000_000L + role.level,
        providerHash = hash,
        containerFamily = "mp4",
        backend = KugouBackend.STANDARD,
    )

    private companion object {
        val VIDEO_REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "17737761")
        val SONG = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "951234")
        val VIDEO = Video(VIDEO_REF, "Target MV", 120_000L)
        val OPERATION = VideoDownloadOperationId("vdo_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
    }
}
