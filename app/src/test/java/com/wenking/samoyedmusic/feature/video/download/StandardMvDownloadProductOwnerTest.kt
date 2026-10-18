package com.wenking.samoyedmusic.feature.video.download

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvClaim
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvDecision
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeGateway
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeResult
import com.wenking.samoyedmusic.feature.video.ResolvedVideoSource
import com.wenking.samoyedmusic.feature.video.StandardMvAuthorizedSourceRepository
import com.wenking.samoyedmusic.feature.video.StandardMvProductRole
import com.wenking.samoyedmusic.feature.video.StandardMvRoleResolution
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import com.wenking.samoyedmusic.feature.video.remote.KugouVideoRelationResponseParser
import com.wenking.samoyedmusic.feature.video.resolveStandardMvRole
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadPlatformRoute
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun completedSdRemainsDownloadedWhileHdCanStillBeChosenAndScheduled() = runBlocking {
        val sd = rendition(StandardMvProductRole.SD, "a".repeat(32))
        val hd = rendition(StandardMvProductRole.HD, "b".repeat(32))
        val runtime = FakeRuntime()
        val completedSd = completedDownload(sd, OPERATION_2)
        runtime.state = VideoDownloadPersistentState(
            completedById = mapOf(completedSd.managedVideoDownloadId to completedSd),
        )
        val gateway = QueueGateway(
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
        )
        val owner = owner(gateway, runtime, listOf(sd, hd))

        owner.open(VIDEO, SONG).join()
        owner.download().join()

        assertEquals(VideoDownloadProductPhase.ChoosingRendition, owner.state.phase)
        val sdOption = owner.state.options.single { it.label == "标清" }
        val hdOption = owner.state.options.single { it.label == "高清" }
        assertFalse(sdOption.enabled)
        assertEquals("已下载", sdOption.disabledReason)
        assertTrue(hdOption.enabled)

        owner.selectRendition(hdOption).join()

        assertEquals(1, runtime.admitCalls)
        assertEquals(1, runtime.scheduleCalls)
        assertEquals("b".repeat(32), runtime.admitted.single().providerHash)
        assertEquals(1, runtime.state.completedById.size)
    }

    @Test
    fun multipleCompletedStandardRenditionsCoexistWithoutBlockingRemainingTier() = runBlocking {
        val sd = rendition(StandardMvProductRole.SD, "a".repeat(32))
        val hd = rendition(StandardMvProductRole.HD, "b".repeat(32))
        val sq = rendition(StandardMvProductRole.SQ, "c".repeat(32))
        val completedSd = completedDownload(sd, OPERATION_2)
        val completedHd = completedDownload(hd, OPERATION_3)
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = listOf(completedSd, completedHd).associateBy { it.managedVideoDownloadId },
            )
        }
        val gateway = QueueGateway(
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
        )
        val owner = owner(gateway, runtime, listOf(sd, hd, sq))

        owner.open(VIDEO, SONG).join()
        owner.download().join()

        assertEquals(VideoDownloadProductPhase.ChoosingRendition, owner.state.phase)
        assertEquals(
            listOf(false, false, true, false),
            owner.state.options.map { it.enabled },
        )
        assertEquals("已下载", owner.state.options.single { it.label == "标清" }.disabledReason)
        assertEquals("已下载", owner.state.options.single { it.label == "高清" }.disabledReason)
        assertTrue(owner.state.options.single { it.label == "超清" }.enabled)
        assertEquals(2, runtime.state.completedById.size)
    }

    @Test
    fun duplicateCompletedExactRenditionRemainsFailClosed() = runBlocking {
        val sd = rendition(StandardMvProductRole.SD, "a".repeat(32))
        val completedA = completedDownload(sd, OPERATION_2, requireNotNull(sd.filesize))
        val completedB = completedDownload(sd, OPERATION_3, requireNotNull(sd.filesize) + 1L)
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = listOf(completedA, completedB).associateBy { it.managedVideoDownloadId },
            )
        }
        val gateway = QueueGateway(StandardMvDecision.GRANTED)
        val owner = owner(gateway, runtime, listOf(sd))

        owner.open(VIDEO, SONG).join()

        assertEquals(VideoDownloadProductPhase.Ambiguous, owner.state.phase)
        assertTrue(owner.state.detail.orEmpty().contains("重复下载操作"))
        assertTrue(gateway.claims.isEmpty())
        assertEquals(0, runtime.admitCalls)
    }

    @Test
    fun realRelationNullContainerMatchesResolvedMp4DurableIdentityWithoutAliasingOtherTier() = runBlocking {
        val batch = parsedFourTierRelationBatch()
        val candidates = batch.renditionCandidatesFor(VIDEO_REF)
        val sd = (resolveStandardMvRole(
            VIDEO_REF,
            StandardMvProductRole.SD,
            candidates,
        ) as StandardMvRoleResolution.Present).rendition
        val hd = (resolveStandardMvRole(
            VIDEO_REF,
            StandardMvProductRole.HD,
            candidates,
        ) as StandardMvRoleResolution.Present).rendition
        assertNull(sd.containerFamily)
        val completedSd = resolvedCompletedDownload(sd, OPERATION_2)
        assertEquals("mp4", completedSd.identity.rendition.containerFamily)
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = mapOf(completedSd.managedVideoDownloadId to completedSd),
            )
        }
        val owner = VideoDownloadProductOwner(
            relationRepository = VideoRelationRepository { RemoteDataResult.Success(batch) },
            runtime = runtime,
            requestScope = this,
            pollingIntervalMillis = null,
            standardPrivileges = AlwaysGrantedGateway(),
        )

        owner.open(VIDEO, SONG).join()

        val sdOption = owner.state.options.single { it.label == "标清" }
        val hdOption = owner.state.options.single { it.label == "高清" }
        assertFalse(sdOption.enabled)
        assertEquals("已下载", sdOption.disabledReason)
        assertTrue(hdOption.enabled)
        owner.download().join()
        owner.selectRendition(sdOption).join()
        assertEquals(0, runtime.admitCalls)
        owner.selectRendition(owner.state.options.single { it.label == "高清" }).join()
        assertEquals(1, runtime.admitCalls)
        assertEquals(hd.providerHash, runtime.admitted.single().providerHash)
    }

    @Test
    fun realRelationNullActiveAndResolvedMp4CompletedSameResourceFailClosed() = runBlocking {
        val batch = parsedFourTierRelationBatch()
        val sd = (resolveStandardMvRole(
            VIDEO_REF,
            StandardMvProductRole.SD,
            batch.renditionCandidatesFor(VIDEO_REF),
        ) as StandardMvRoleResolution.Present).rendition
        val completedSd = resolvedCompletedDownload(sd, OPERATION_2)
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = mapOf(completedSd.managedVideoDownloadId to completedSd),
            )
        }
        runtime.admit(sd, VideoDownloadPresentation(VIDEO.title, VIDEO.durationMs), 1L)
        val owner = VideoDownloadProductOwner(
            relationRepository = VideoRelationRepository { RemoteDataResult.Success(batch) },
            runtime = runtime,
            requestScope = this,
            pollingIntervalMillis = null,
            standardPrivileges = AlwaysGrantedGateway(),
        )

        owner.open(VIDEO, SONG).join()

        assertEquals(VideoDownloadProductPhase.Ambiguous, owner.state.phase)
        assertNull(owner.state.operationId)
    }

    @Test
    fun incompatibleContainerDoesNotAliasRelationNullContainer() = runBlocking {
        val batch = parsedFourTierRelationBatch()
        val sd = (resolveStandardMvRole(
            VIDEO_REF,
            StandardMvProductRole.SD,
            batch.renditionCandidatesFor(VIDEO_REF),
        ) as StandardMvRoleResolution.Present).rendition
        val incompatible = completedDownload(sd.copy(containerFamily = "webm"), OPERATION_2)
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = mapOf(incompatible.managedVideoDownloadId to incompatible),
            )
        }
        val owner = VideoDownloadProductOwner(
            relationRepository = VideoRelationRepository { RemoteDataResult.Success(batch) },
            runtime = runtime,
            requestScope = this,
            pollingIntervalMillis = null,
            standardPrivileges = AlwaysGrantedGateway(),
        )

        owner.open(VIDEO, SONG).join()

        assertTrue(owner.state.options.single { it.label == "标清" }.enabled)
    }

    @Test
    fun allFourCompletedProjectsDownloadedAggregateWithoutAdoptingSiblingOperation() = runBlocking {
        val rows = StandardMvProductRole.entries.mapIndexed { index, role ->
            rendition(role, ('a' + index).toString().repeat(32))
        }
        val completed = rows.mapIndexed { index, row ->
            completedDownload(row, operation(index + 10))
        }
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = completed.associateBy { it.managedVideoDownloadId },
            )
        }
        val owner = owner(AlwaysGrantedGateway(), runtime, rows)

        owner.open(VIDEO, SONG).join()

        assertEquals(VideoDownloadProductPhase.Downloaded, owner.state.phase)
        assertNull(owner.state.operationId)
        assertEquals(4, owner.state.options.count { it.disabledReason == "已下载" && !it.enabled })
        owner.download().join()
        assertEquals(VideoDownloadProductPhase.Downloaded, owner.state.phase)
        assertEquals(0, runtime.admitCalls)
    }

    @Test
    fun partialCompletionKeepsOnlyRemainingAuthorizedTierActionable() = runBlocking {
        val rows = StandardMvProductRole.entries.mapIndexed { index, role ->
            rendition(role, ('a' + index).toString().repeat(32))
        }
        val completed = rows.take(3).mapIndexed { index, row ->
            completedDownload(row, operation(index + 20))
        }
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = completed.associateBy { it.managedVideoDownloadId },
            )
        }
        val owner = owner(AlwaysGrantedGateway(), runtime, rows)

        owner.open(VIDEO, SONG).join()

        assertEquals(VideoDownloadProductPhase.Available, owner.state.phase)
        assertEquals(3, owner.state.options.count { it.disabledReason == "已下载" })
        assertEquals(listOf("蓝光"), owner.state.options.filter { it.enabled }.map { it.label })
    }

    @Test
    fun threeCompletedPlusProviderAbsentDoesNotPretendAllDownloaded() = runBlocking {
        val rows = StandardMvProductRole.entries.take(3).mapIndexed { index, role ->
            rendition(role, ('a' + index).toString().repeat(32))
        }
        val completed = rows.mapIndexed { index, row ->
            completedDownload(row, operation(index + 30))
        }
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = completed.associateBy { it.managedVideoDownloadId },
            )
        }
        val owner = owner(AlwaysGrantedGateway(), runtime, rows)

        owner.open(VIDEO, SONG).join()

        assertEquals(VideoDownloadProductPhase.Unavailable, owner.state.phase)
        assertEquals(3, owner.state.options.count { it.disabledReason == "已下载" })
        assertEquals("该视频不提供此清晰度", owner.state.options.single { it.label == "蓝光" }.disabledReason)
    }

    @Test
    fun threeCompletedPlusDeniedTierDoesNotPretendAllDownloaded() = runBlocking {
        val rows = StandardMvProductRole.entries.mapIndexed { index, role ->
            rendition(role, ('a' + index).toString().repeat(32))
        }
        val completed = rows.take(3).mapIndexed { index, row ->
            completedDownload(row, operation(index + 40))
        }
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = completed.associateBy { it.managedVideoDownloadId },
            )
        }
        val owner = owner(
            QueueGateway(
                StandardMvDecision.GRANTED,
                StandardMvDecision.GRANTED,
                StandardMvDecision.GRANTED,
                StandardMvDecision.DENIED,
            ),
            runtime,
            rows,
        )

        owner.open(VIDEO, SONG).join()

        assertEquals(VideoDownloadProductPhase.Unavailable, owner.state.phase)
        assertEquals(3, owner.state.options.count { it.disabledReason == "已下载" })
        assertEquals(
            "当前账户无此清晰度下载权限",
            owner.state.options.single { it.label == "蓝光" }.disabledReason,
        )
    }

    @Test
    fun authorityDisabledFourRowsAreUnavailableRatherThanDownloaded() = runBlocking {
        val rows = StandardMvProductRole.entries.mapIndexed { index, role ->
            rendition(role, ('a' + index).toString().repeat(32))
        }
        val owner = owner(
            QueueGateway(
                StandardMvDecision.DENIED,
                StandardMvDecision.DENIED,
                StandardMvDecision.DENIED,
                StandardMvDecision.DENIED,
            ),
            FakeRuntime(),
            rows,
        )

        owner.open(VIDEO, SONG).join()

        assertEquals(VideoDownloadProductPhase.Unavailable, owner.state.phase)
        assertTrue(owner.state.options.none { it.enabled })
        assertTrue(owner.state.options.none { it.disabledReason == "已下载" })
    }

    @Test
    fun liteCompletedIdentityCannotMarkStandardTierDownloaded() = runBlocking {
        val sd = rendition(StandardMvProductRole.SD, "a".repeat(32))
        val lite = completedDownload(
            sd.copy(
                backend = KugouBackend.LITE,
                liteSearchMvHash = "lite-search-hash",
            ),
            OPERATION_2,
        )
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = mapOf(lite.managedVideoDownloadId to lite),
            )
        }
        val owner = owner(AlwaysGrantedGateway(), runtime, listOf(sd))

        owner.open(VIDEO, SONG).join()

        assertTrue(owner.state.options.single { it.label == "标清" }.enabled)
    }

    @Test
    fun pollingCompletionFinishesSuspendingRefreshBeforeStoppingFuturePolls() = runBlocking {
        val rows = StandardMvProductRole.entries.mapIndexed { index, role ->
            rendition(role, ('a' + index).toString().repeat(32))
        }
        val sd = rows[0]
        val hd = rows[1]
        val sq = rows[2]
        val completedSd = completedDownload(sd, OPERATION_2)
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = mapOf(completedSd.managedVideoDownloadId to completedSd),
            )
        }
        val activeHd = runtime.admit(
            hd,
            VideoDownloadPresentation(VIDEO.title, VIDEO.durationMs),
            1L,
        )
        val relationEntered = CompletableDeferred<Unit>()
        val releaseRelation = CompletableDeferred<Unit>()
        val relation = relationRepository(rows)
        val owner = VideoDownloadProductOwner(
            relationRepository = VideoRelationRepository { songs ->
                relationEntered.complete(Unit)
                releaseRelation.await()
                relation.loadRelations(songs)
            },
            runtime = runtime,
            requestScope = this,
            pollingIntervalMillis = 10L,
            standardPrivileges = AlwaysGrantedGateway(),
        )
        owner.open(VIDEO, SONG).join()
        assertEquals(activeHd.operationId, owner.state.operationId)
        val completedHd = completedDownload(hd, activeHd.operationId)
        runtime.state = VideoDownloadPersistentState(
            completedById = listOf(completedSd, completedHd).associateBy { it.managedVideoDownloadId },
        )

        withTimeout(1_000L) { relationEntered.await() }
        releaseRelation.complete(Unit)
        withTimeout(1_000L) {
            while (owner.state.operationId != null || owner.state.options.isEmpty()) delay(5L)
        }

        assertNull(owner.state.operationId)
        assertEquals(VideoDownloadProductPhase.Available, owner.state.phase)
        assertEquals("已下载", owner.state.options.single { it.label == "标清" }.disabledReason)
        assertEquals("已下载", owner.state.options.single { it.label == "高清" }.disabledReason)
        assertTrue(owner.state.options.single { it.label == "超清" }.enabled)
        assertTrue(owner.state.options.single { it.label == "蓝光" }.enabled)

        runtime.admittedOperationId = OPERATION_3
        owner.download().join()
        assertEquals(VideoDownloadProductPhase.ChoosingRendition, owner.state.phase)
        owner.selectRendition(owner.state.options.single { it.label == "超清" }).join()
        val activeSq = runtime.state.activeAttemptsById.values.single()
        val completedSq = completedDownload(sq, activeSq.operationId)
        runtime.state = VideoDownloadPersistentState(
            completedById = listOf(completedSd, completedHd, completedSq)
                .associateBy { it.managedVideoDownloadId },
        )
        withTimeout(1_000L) {
            while (owner.state.operationId != null ||
                owner.state.options.singleOrNull { it.label == "超清" }?.disabledReason != "已下载"
            ) delay(5L)
        }
        assertEquals("已下载", owner.state.options.single { it.label == "超清" }.disabledReason)
        assertTrue(owner.state.options.single { it.label == "蓝光" }.enabled)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun externalRefreshBeforeOldPollingTickCannotPoisonNewDownloadPolling() = runTest {
        val rows = StandardMvProductRole.entries.mapIndexed { index, role ->
            rendition(role, ('a' + index).toString().repeat(32))
        }
        val sd = rows[0]
        val hd = rows[1]
        val sq = rows[2]
        val completedSd = completedDownload(sd, OPERATION_2)
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = mapOf(completedSd.managedVideoDownloadId to completedSd),
            )
        }
        val activeHd = runtime.admit(
            hd,
            VideoDownloadPresentation(VIDEO.title, VIDEO.durationMs),
            1L,
        )
        val owner = VideoDownloadProductOwner(
            relationRepository = relationRepository(rows),
            runtime = runtime,
            requestScope = this,
            pollingIntervalMillis = 750L,
            standardPrivileges = AlwaysGrantedGateway(),
        )

        owner.open(VIDEO, SONG).join()
        assertEquals(activeHd.operationId, owner.state.operationId)

        val completedHd = completedDownload(hd, activeHd.operationId)
        runtime.state = VideoDownloadPersistentState(
            completedById = listOf(completedSd, completedHd).associateBy { it.managedVideoDownloadId },
        )

        // External refresh completes HD before the old 750 ms polling delay wakes.
        owner.open(VIDEO, SONG).join()
        assertNull(owner.state.operationId)
        assertEquals("已下载", owner.state.options.single { it.label == "高清" }.disabledReason)
        assertTrue(owner.state.options.single { it.label == "超清" }.enabled)

        // Admit SQ immediately, while the old polling Job is still in its original delay window.
        runtime.admittedOperationId = OPERATION_3
        owner.download().join()
        assertEquals(VideoDownloadProductPhase.ChoosingRendition, owner.state.phase)
        owner.selectRendition(owner.state.options.single { it.label == "超清" }).join()
        val activeSq = runtime.state.activeAttemptsById.values.single()
        assertEquals(OPERATION_3, activeSq.operationId)
        assertEquals(OPERATION_3, owner.state.operationId)

        val completedSq = completedDownload(sq, activeSq.operationId)
        runtime.state = VideoDownloadPersistentState(
            completedById = listOf(completedSd, completedHd, completedSq)
                .associateBy { it.managedVideoDownloadId },
        )

        advanceTimeBy(750L)
        runCurrent()

        assertNull(owner.state.operationId)
        assertEquals(VideoDownloadProductPhase.Available, owner.state.phase)
        assertEquals("已下载", owner.state.options.single { it.label == "标清" }.disabledReason)
        assertEquals("已下载", owner.state.options.single { it.label == "高清" }.disabledReason)
        assertEquals("已下载", owner.state.options.single { it.label == "超清" }.disabledReason)
        assertTrue(owner.state.options.single { it.label == "蓝光" }.enabled)

        // A completed replacement poll must retire rather than schedule duplicate future refreshes.
        advanceTimeBy(1_500L)
        runCurrent()
        assertNull(owner.state.operationId)
        assertEquals("已下载", owner.state.options.single { it.label == "超清" }.disabledReason)
    }

    @Test
    fun pollingCompletionDoesNotPublishGrantedRowsAfterStandardSessionReplacement() = runBlocking {
        val rows = StandardMvProductRole.entries.mapIndexed { index, role ->
            rendition(role, ('a' + index).toString().repeat(32))
        }
        val sd = rows[0]
        val hd = rows[1]
        val completedSd = completedDownload(sd, OPERATION_2)
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = mapOf(completedSd.managedVideoDownloadId to completedSd),
            )
        }
        val activeHd = runtime.admit(hd, VideoDownloadPresentation(VIDEO.title, VIDEO.durationMs), 1L)
        val gateway = QueueGateway(
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
            StandardMvDecision.GRANTED,
        )
        val owner = VideoDownloadProductOwner(
            relationRepository = relationRepository(rows),
            runtime = runtime,
            requestScope = this,
            pollingIntervalMillis = 10L,
            standardPrivileges = gateway,
        )
        owner.open(VIDEO, SONG).join()
        assertEquals(activeHd.operationId, owner.state.operationId)

        gateway.current = false
        val completedHd = completedDownload(hd, activeHd.operationId)
        runtime.state = VideoDownloadPersistentState(
            completedById = listOf(completedSd, completedHd).associateBy { it.managedVideoDownloadId },
        )
        withTimeout(1_000L) {
            while (owner.state.operationId != null || owner.state.options.isEmpty()) delay(5L)
        }

        assertEquals(VideoDownloadProductPhase.Unavailable, owner.state.phase)
        assertTrue(owner.state.options.none { it.enabled })
        assertEquals("已下载", owner.state.options.single { it.label == "标清" }.disabledReason)
        assertEquals("已下载", owner.state.options.single { it.label == "高清" }.disabledReason)
        assertEquals("下载授权状态暂未验证", owner.state.options.single { it.label == "超清" }.disabledReason)
        assertEquals("下载授权状态暂未验证", owner.state.options.single { it.label == "蓝光" }.disabledReason)
    }

    @Test
    fun externalOwnerDisposalCancelsSuspendedPollingRefresh() = runBlocking {
        val rows = StandardMvProductRole.entries.mapIndexed { index, role ->
            rendition(role, ('a' + index).toString().repeat(32))
        }
        val sd = rows[0]
        val hd = rows[1]
        val completedSd = completedDownload(sd, OPERATION_2)
        val runtime = FakeRuntime().apply {
            state = VideoDownloadPersistentState(
                completedById = mapOf(completedSd.managedVideoDownloadId to completedSd),
            )
        }
        val activeHd = runtime.admit(hd, VideoDownloadPresentation(VIDEO.title, VIDEO.durationMs), 1L)
        val relationEntered = CompletableDeferred<Unit>()
        val relationCancelled = CompletableDeferred<Unit>()
        val releaseRelation = CompletableDeferred<Unit>()
        val relation = relationRepository(rows)
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = VideoDownloadProductOwner(
                relationRepository = VideoRelationRepository { songs ->
                    relationEntered.complete(Unit)
                    try {
                        releaseRelation.await()
                    } finally {
                        relationCancelled.complete(Unit)
                    }
                    relation.loadRelations(songs)
                },
                runtime = runtime,
                requestScope = this@runBlocking,
                pollingIntervalMillis = 10L,
                standardPrivileges = AlwaysGrantedGateway(),
            ) as T
        }
        val owner = ViewModelProvider(store, factory)[VideoDownloadProductOwner::class.java]
        owner.open(VIDEO, SONG).join()
        assertEquals(activeHd.operationId, owner.state.operationId)
        val completedHd = completedDownload(hd, activeHd.operationId)
        runtime.state = VideoDownloadPersistentState(
            completedById = listOf(completedSd, completedHd).associateBy { it.managedVideoDownloadId },
        )

        withTimeout(1_000L) { relationEntered.await() }
        store.clear()
        withTimeout(1_000L) { relationCancelled.await() }
        assertEquals(activeHd.operationId, owner.state.operationId)
    }

    @Test
    fun litePollingStillProjectsDurableCompletionAndStops() = runBlocking {
        val wire = LiteVideoDownloadProductionTest.Wire()
        val adapter = wire.adapter(kotlinx.coroutines.Dispatchers.Unconfined)
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val runtime = LiteVideoDownloadProductionTest.Runtime(repository, adapter)
        val rendition = wire.hd(adapter)
        val attempt = runtime.admit(
            rendition,
            VideoDownloadPresentation(LiteVideoDownloadProductionTest.VIDEO.title, 1L),
            1L,
        )
        val owner = VideoDownloadProductOwner(
            relationRepository = VideoRelationRepository { error("Lite polling must not query Standard relations") },
            runtime = runtime,
            requestScope = this,
            pollingIntervalMillis = 10L,
            backend = KugouBackend.LITE,
            liteDownloads = adapter,
            liteSearchMvHash = LiteVideoDownloadProductionTest.SEARCH_HASH,
        )
        owner.open(LiteVideoDownloadProductionTest.VIDEO, null).join()
        assertEquals(attempt.operationId, owner.state.operationId)

        val completed = CompletedVideoDownload(
            operationId = attempt.operationId,
            managedVideoDownloadId = attempt.managedVideoDownloadId,
            identity = attempt.identity,
            presentation = attempt.presentation,
            asset = VideoPublishedAsset(
                volumeName = "external_primary",
                mediaStoreId = 42L,
                contentUri = "content://video/lite-r19a",
                byteSize = requireNotNull(attempt.identity.expectedTotalBytes),
            ),
            completedAtEpochMillis = 2L,
        )
        repository.commitCompleted(attempt.managedVideoDownloadId, completed)
        withTimeout(1_000L) {
            while (owner.state.phase != VideoDownloadProductPhase.Downloaded) delay(5L)
        }
        assertEquals(attempt.operationId, owner.state.operationId)
        assertEquals(1f, owner.state.progress?.fraction)
    }

    private fun owner(
        gateway: StandardMvPrivilegeGateway,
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

    private class AlwaysGrantedGateway : StandardMvPrivilegeGateway {
        override suspend fun check(
            videoId: String,
            level: Int,
            hash: String,
            behavior: StandardMvBehavior,
        ): StandardMvPrivilegeResult = StandardMvPrivilegeResult(
            StandardMvDecision.GRANTED,
            StandardMvClaim(videoId, level, hash, behavior, sessionGeneration = 11L),
        )

        override fun isCurrent(result: StandardMvPrivilegeResult): Boolean =
            result.claim.sessionGeneration == 11L
    }

    private class FakeRuntime : VideoDownloadProductRuntime {
        var state = VideoDownloadPersistentState()
        var admitCalls = 0
        var scheduleCalls = 0
        var admittedOperationId = OPERATION
        val admitted = mutableListOf<VideoRendition>()

        override fun loadState(): VideoDownloadPersistentState = state

        override fun snapshot(operationId: VideoDownloadOperationId): VideoDownloadOperationSnapshot {
            state.activeAttemptsById.values.firstOrNull { it.operationId == operationId }?.let {
                return VideoDownloadOperationSnapshot.Active(it)
            }
            state.completedById.values.firstOrNull { it.operationId == operationId }?.let {
                return VideoDownloadOperationSnapshot.Completed(it)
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
                operationId = admittedOperationId,
                managedVideoDownloadId = identity.managedVideoDownloadId,
                identity = identity,
                presentation = presentation,
                partialPath = "C:/tmp/standard-mv-r17.part",
                phase = VideoDownloadAttemptPhase.Ready,
                updatedAtEpochMillis = nowEpochMillis,
            )
            state = state.copy(activeAttemptsById = mapOf(identity.managedVideoDownloadId to attempt))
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

    private fun completedDownload(
        rendition: VideoRendition,
        operationId: VideoDownloadOperationId,
        expectedTotalBytes: Long = requireNotNull(rendition.filesize),
    ): CompletedVideoDownload {
        val identity = VideoDownloadIdentity.from(rendition, expectedTotalBytes)
        return CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation(VIDEO.title, VIDEO.durationMs),
            asset = VideoPublishedAsset(
                volumeName = "external_primary",
                mediaStoreId = 1L,
                contentUri = "content://video/${operationId.value}",
                byteSize = expectedTotalBytes,
            ),
            completedAtEpochMillis = 100L,
        )
    }

    private fun parsedFourTierRelationBatch(): VideoRelationBatch {
        val fields = listOf("sd", "qhd", "hd", "fhd").mapIndexed { index, tier ->
            "\"${tier}_hash\":\"${('a' + index).toString().repeat(32)}\",\"${tier}_filesize\":${10_000_000L + index}"
        }.joinToString(",")
        val body =
            """{"status":1,"error_code":0,"data":[[{"video_id":"${VIDEO_REF.nativeId}","mv_name":"Target MV","h264":{${fields}}}]]}"""
        return (KugouVideoRelationResponseParser().parse(body, listOf(SONG)) as RemoteDataResult.Success).value
    }

    private suspend fun resolvedCompletedDownload(
        rendition: VideoRendition,
        operationId: VideoDownloadOperationId,
    ): CompletedVideoDownload {
        val sources = StandardMvAuthorizedSourceRepository(
            privileges = AlwaysGrantedGateway(),
            behavior = StandardMvBehavior.DOWNLOAD,
            delegate = VideoSourceRepository {
                VideoSourceResolutionResult.Success(
                    ResolvedVideoSource(
                        videoRef = it.videoRef,
                        rendition = it,
                        primaryUrl = "https://example.invalid/r19a.mp4",
                        backupUrls = emptyList(),
                        expectedFileSize = it.filesize,
                        containerFamily = "mp4",
                    ),
                )
            },
        )
        val transfer = VideoDownloadTransferRuntime(
            sources,
            VideoDownloadTransferEngine(
                ByteRangeTransferTransport { _, _ -> error("R19A regression must never open media") },
            ),
        )
        val descriptor = (transfer.resolveDescriptor(rendition) as VideoDownloadResolvedDescriptorResult.Success).source
        return CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = descriptor.identity.managedVideoDownloadId,
            identity = descriptor.identity,
            presentation = VideoDownloadPresentation(VIDEO.title, VIDEO.durationMs),
            asset = VideoPublishedAsset(
                volumeName = "external_primary",
                mediaStoreId = 1L,
                contentUri = "content://video/${operationId.value}",
                byteSize = requireNotNull(descriptor.expectedTotalBytes),
            ),
            completedAtEpochMillis = 100L,
        )
    }

    private fun operation(index: Int): VideoDownloadOperationId =
        VideoDownloadOperationId("vdo_r19a_test_${index.toString().padStart(4, '0')}")

    private companion object {
        val VIDEO_REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "17737761")
        val SONG = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "951234")
        val VIDEO = Video(VIDEO_REF, "Target MV", 120_000L)
        val OPERATION = VideoDownloadOperationId("vdo_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        val OPERATION_2 = VideoDownloadOperationId("vdo_bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")
        val OPERATION_3 = VideoDownloadOperationId("vdo_cccccccccccccccccccccccccccccccc")
    }
}
