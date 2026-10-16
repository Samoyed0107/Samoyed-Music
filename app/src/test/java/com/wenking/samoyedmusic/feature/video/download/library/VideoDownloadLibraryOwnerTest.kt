package com.wenking.samoyedmusic.feature.video.download.library

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.AtomicFileVideoDownloadRepository
import com.wenking.samoyedmusic.feature.video.download.MemoryVideoDownloadStateFile
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttempt
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadExecutionResult
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPartialDescriptor
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPersistentState
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPresentation
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadStorageException
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadPlatformRoute
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleResult
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleRejection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadLibraryOwnerTest {
    @Test
    fun rejectedResumeStaysPausedWithLocalFeedbackAndSameO1() = runBlocking {
        val completed = completed("vdo_library_manager_resume_rejected_0001")
        val attempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/rejected-resume.part",
            phase = VideoDownloadAttemptPhase.Paused,
            updatedAtEpochMillis = 1L,
        )
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt),
        ))
        val resumed = mutableListOf<VideoDownloadOperationId>()
        val commands = object : VideoDownloadLibraryCommands {
            override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult = error("unexpected pause")
            override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) = error("unexpected unschedule")
            override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
                resumed += operationId
                return VideoDownloadScheduleResult.Rejected(
                    VideoDownloadPlatformRoute.WorkManagerApi33,
                    VideoDownloadScheduleRejection.PlatformRejected,
                )
            }
            override fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult = error("unexpected cancel")
        }
        val owner = VideoDownloadLibraryOwner(runtime, VideoDownloadLibraryProjector(CountingInspector()), commands, Dispatchers.Unconfined)
        owner.refresh()
        owner.resume(completed.operationId)

        assertEquals(listOf(completed.operationId), resumed)
        val row = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
        assertEquals(completed.operationId, row.operationId)
        assertEquals(VideoDownloadAttemptPhase.Paused, row.phase)
        assertEquals("恢复调度失败", row.commandNotice)
        assertTrue(runtime.persistentState.completedById.isEmpty())
    }

    @Test
    fun cleanupRequiredCancellationRemainsAnActiveO1NotACompletedAsset() = runBlocking {
        val completed = completed("vdo_library_manager_cleanup_0001")
        val attempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/cleanup.part",
            phase = VideoDownloadAttemptPhase.FailedTransfer,
            updatedAtEpochMillis = 1L,
        )
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt),
        ))
        val commands = object : VideoDownloadLibraryCommands {
            override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult = error("unexpected pause")
            override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) = error("unexpected unschedule")
            override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult = error("unexpected resume")
            override fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult {
                assertEquals(completed.operationId, operationId)
                runtime.persistentState = runtime.persistentState.copy(
                    activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt.copy(
                        phase = VideoDownloadAttemptPhase.CleanupRequired,
                        failureDetail = "cleanup failed",
                    )),
                )
                return VideoDownloadExecutionResult.CleanupRequired("cleanup failed")
            }
        }
        val owner = VideoDownloadLibraryOwner(runtime, VideoDownloadLibraryProjector(CountingInspector()), commands, Dispatchers.Unconfined)
        owner.refresh()
        owner.cancel(completed.operationId)

        val content = owner.state as VideoDownloadLibraryState.Content
        assertEquals(completed.operationId, content.activeRows.single().operationId)
        assertEquals(VideoDownloadAttemptPhase.CleanupRequired, content.activeRows.single().phase)
        assertEquals("cleanup failed", content.activeRows.single().failureDetail)
        assertTrue(content.rows.isEmpty())
    }
    @Test
    fun failedCancellationKeepsDurableO1VisibleWithManagerLocalFailureNotice() = runBlocking {
        val completed = completed("vdo_library_manager_cancel_failure_0001")
        val attempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/cancel-failure.part",
            phase = VideoDownloadAttemptPhase.TransferInProgress,
            updatedAtEpochMillis = 1L,
        )
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt),
        ))
        val commands = object : VideoDownloadLibraryCommands {
            override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult = error("unexpected pause")
            override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) = error("unexpected unschedule")
            override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult = error("unexpected resume")
            override fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult =
                throw IllegalStateException("cleanup failed")
        }
        val owner = VideoDownloadLibraryOwner(runtime, VideoDownloadLibraryProjector(CountingInspector()), commands, Dispatchers.Unconfined)
        owner.refresh()

        owner.cancel(completed.operationId)

        val row = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
        assertEquals(completed.operationId, row.operationId)
        assertEquals("取消失败", row.commandNotice)
    }
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun visibleActiveRefreshObservesCompletionThenStopsForCompletedOnlyAndHiddenScreen() = runTest {
        val completed = completed("vdo_library_manager_poll_0001")
        val attempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/poll.part",
            phase = VideoDownloadAttemptPhase.TransferInProgress,
            updatedAtEpochMillis = 1L,
        )
        val activeState = VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt),
        )
        val runtime = FakeLibraryRuntime(activeState)
        val owner = VideoDownloadLibraryOwner(
            runtime = runtime,
            projector = VideoDownloadLibraryProjector(CountingInspector()),
            ioDispatcher = Dispatchers.Unconfined,
            refreshIntervalMillis = 100L,
        )
        owner.startVisibleRefresh(backgroundScope)
        owner.refresh()
        assertEquals(1, runtime.loadCount)
        runtime.persistentState = stateOf(completed)
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(listOf(completed.operationId), (owner.state as VideoDownloadLibraryState.Content).rows.map { it.operationId })
        assertEquals(2, runtime.loadCount)
        advanceTimeBy(500L)
        runCurrent()
        assertEquals(2, runtime.loadCount)

        runtime.persistentState = activeState
        owner.refresh()
        owner.stopVisibleRefresh()
        advanceTimeBy(500L)
        runCurrent()
        assertEquals(3, runtime.loadCount)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun visibleActiveRefreshPollsLaterCanonicalProgressForSameO1() = runTest {
        val completed = completed("vdo_library_manager_progress_poll_0001")
        val initialAttempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/progress-poll.part",
            phase = VideoDownloadAttemptPhase.TransferInProgress,
            partial = partial(completed, bytesStored = 2L),
            updatedAtEpochMillis = 1L,
        )
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(initialAttempt.managedVideoDownloadId to initialAttempt),
        ))
        val owner = VideoDownloadLibraryOwner(
            runtime = runtime,
            projector = VideoDownloadLibraryProjector(CountingInspector()),
            ioDispatcher = Dispatchers.Unconfined,
        )

        owner.startVisibleRefresh(backgroundScope)
        owner.refresh()

        val initialRow = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
        assertEquals(completed.operationId, initialRow.operationId)
        assertEquals(VideoDownloadAttemptPhase.TransferInProgress, initialRow.phase)
        assertEquals(2L, initialRow.bytesStored)
        assertEquals(8L, initialRow.totalBytes)
        assertEquals(0.25f, initialRow.fraction)
        assertEquals(1, runtime.loadCount)

        val laterAttempt = initialAttempt.copy(
            partial = partial(completed, bytesStored = 5L),
            updatedAtEpochMillis = 2L,
        )
        runtime.persistentState = VideoDownloadPersistentState(
            activeAttemptsById = mapOf(laterAttempt.managedVideoDownloadId to laterAttempt),
        )
        advanceTimeBy(1_500L)
        runCurrent()

        val laterState = owner.state as VideoDownloadLibraryState.Content
        val laterRow = laterState.activeRows.single()
        assertEquals(completed.operationId, laterRow.operationId)
        assertEquals(VideoDownloadAttemptPhase.TransferInProgress, laterRow.phase)
        assertEquals(5L, laterRow.bytesStored)
        assertEquals(8L, laterRow.totalBytes)
        assertEquals(0.625f, laterRow.fraction)
        assertTrue(laterState.rows.isEmpty())
        assertEquals(2, runtime.loadCount)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun visibleRefreshStopsAndRestartsFromCanonicalSameO1WithoutDuplicateLoops() = runTest {
        val completed = completed("vdo_library_manager_restart_poll_0001")
        val attemptA = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/restart-poll.part",
            phase = VideoDownloadAttemptPhase.TransferInProgress,
            partial = partial(completed, bytesStored = 2L),
            updatedAtEpochMillis = 1L,
        )
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attemptA.managedVideoDownloadId to attemptA),
        ))
        val owner = VideoDownloadLibraryOwner(
            runtime = runtime,
            projector = VideoDownloadLibraryProjector(CountingInspector()),
            ioDispatcher = Dispatchers.Unconfined,
        )

        owner.startVisibleRefresh(backgroundScope)
        owner.refresh()
        assertEquals(1, runtime.loadCount)
        advanceTimeBy(1_500L)
        runCurrent()
        assertEquals(2, runtime.loadCount)

        owner.stopVisibleRefresh()
        val attemptB = attemptA.copy(
            partial = partial(completed, bytesStored = 5L),
            updatedAtEpochMillis = 2L,
        )
        runtime.persistentState = VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attemptB.managedVideoDownloadId to attemptB),
        )
        advanceTimeBy(4_500L)
        runCurrent()

        assertEquals(2, runtime.loadCount)
        assertEquals(2L, (owner.state as VideoDownloadLibraryState.Content).activeRows.single().bytesStored)

        owner.startVisibleRefresh(backgroundScope)
        owner.startVisibleRefresh(backgroundScope)
        owner.refresh()

        assertEquals(3, runtime.loadCount)
        val restartedRow = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
        assertEquals(completed.operationId, restartedRow.operationId)
        assertEquals(5L, restartedRow.bytesStored)

        val attemptC = attemptB.copy(
            partial = partial(completed, bytesStored = 7L),
            updatedAtEpochMillis = 3L,
        )
        runtime.persistentState = VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attemptC.managedVideoDownloadId to attemptC),
        )
        advanceTimeBy(1_500L)
        runCurrent()

        val resumedRow = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
        assertEquals(completed.operationId, resumedRow.operationId)
        assertEquals(VideoDownloadAttemptPhase.TransferInProgress, resumedRow.phase)
        assertEquals(7L, resumedRow.bytesStored)
        assertEquals(4, runtime.loadCount)
        owner.stopVisibleRefresh()
    }

    @Test
    fun pauseThenRefreshKeepsCanonicalPausedSameO1() = runBlocking {
        val completed = completed("vdo_library_manager_pause_refresh_0001")
        val activeAttempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/pause-refresh.part",
            phase = VideoDownloadAttemptPhase.TransferInProgress,
            partial = partial(completed, bytesStored = 3L),
            updatedAtEpochMillis = 1L,
        )
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(activeAttempt.managedVideoDownloadId to activeAttempt),
        ))
        val calls = mutableListOf<String>()
        val commands = object : VideoDownloadLibraryCommands {
            override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult {
                calls += "pause:${operationId.value}"
                assertEquals(completed.operationId, operationId)
                val pausedAttempt = activeAttempt.copy(
                    phase = VideoDownloadAttemptPhase.Paused,
                    updatedAtEpochMillis = 2L,
                )
                runtime.persistentState = VideoDownloadPersistentState(
                    activeAttemptsById = mapOf(pausedAttempt.managedVideoDownloadId to pausedAttempt),
                )
                return VideoDownloadExecutionResult.RequiresExplicitResume
            }

            override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) {
                calls += "unschedule:${operationId.value}"
            }

            override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult = error("unexpected resume")
            override fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult = error("unexpected cancel")
        }
        val owner = VideoDownloadLibraryOwner(
            runtime = runtime,
            projector = VideoDownloadLibraryProjector(CountingInspector()),
            commands = commands,
            ioDispatcher = Dispatchers.Unconfined,
            nowEpochMillis = { 10L },
        )
        owner.refresh()
        assertEquals(VideoDownloadAttemptPhase.TransferInProgress, (owner.state as VideoDownloadLibraryState.Content).activeRows.single().phase)

        owner.pause(completed.operationId)

        assertEquals(listOf(
            "pause:${completed.operationId.value}",
            "unschedule:${completed.operationId.value}",
        ), calls)
        val afterPause = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
        assertEquals(completed.operationId, afterPause.operationId)
        assertEquals(VideoDownloadAttemptPhase.Paused, afterPause.phase)
        assertEquals(3L, afterPause.bytesStored)
        assertEquals(VideoDownloadAttemptPhase.Paused, runtime.persistentState.activeAttemptsById.values.single().phase)

        owner.refresh()

        val afterRefresh = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
        assertEquals(completed.operationId, afterRefresh.operationId)
        assertEquals(VideoDownloadAttemptPhase.Paused, afterRefresh.phase)
        assertEquals(3L, afterRefresh.bytesStored)
        assertEquals(4, runtime.loadCount)
    }

    @Test
    fun resumeThenRefreshKeepsRepositoryPhaseCanonicalUntilSameO1DurablyResumes() = runBlocking {
        val completed = completed("vdo_library_manager_resume_refresh_0001")
        val pausedAttempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/resume-refresh.part",
            phase = VideoDownloadAttemptPhase.Paused,
            partial = partial(completed, bytesStored = 3L),
            updatedAtEpochMillis = 1L,
        )
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(pausedAttempt.managedVideoDownloadId to pausedAttempt),
        ))
        val calls = mutableListOf<String>()
        val commands = object : VideoDownloadLibraryCommands {
            override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult = error("unexpected pause")
            override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) = error("unexpected unschedule")
            override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
                calls += "resume:${operationId.value}"
                return VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.WorkManagerApi33)
            }
            override fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult = error("unexpected cancel")
        }
        val owner = VideoDownloadLibraryOwner(
            runtime = runtime,
            projector = VideoDownloadLibraryProjector(CountingInspector()),
            commands = commands,
            ioDispatcher = Dispatchers.Unconfined,
        )
        owner.refresh()

        owner.resume(completed.operationId)

        assertEquals(listOf("resume:${completed.operationId.value}"), calls)
        val scheduledRow = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
        assertEquals(completed.operationId, scheduledRow.operationId)
        assertEquals(VideoDownloadAttemptPhase.Paused, scheduledRow.phase)
        assertEquals("已安排恢复", scheduledRow.commandNotice)
        assertEquals(VideoDownloadAttemptPhase.Paused, runtime.persistentState.activeAttemptsById.values.single().phase)
        assertTrue(runtime.persistentState.completedById.isEmpty())

        owner.refresh()

        val stillPaused = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
        assertEquals(completed.operationId, stillPaused.operationId)
        assertEquals(VideoDownloadAttemptPhase.Paused, stillPaused.phase)
        assertEquals("已安排恢复", stillPaused.commandNotice)
        assertEquals(1, runtime.persistentState.activeAttemptsById.size)
        assertEquals(listOf("resume:${completed.operationId.value}"), calls)

        val resumedAttempt = pausedAttempt.copy(
            phase = VideoDownloadAttemptPhase.TransferInProgress,
            partial = partial(completed, bytesStored = 5L),
            updatedAtEpochMillis = 2L,
        )
        runtime.persistentState = VideoDownloadPersistentState(
            activeAttemptsById = mapOf(resumedAttempt.managedVideoDownloadId to resumedAttempt),
        )
        owner.refresh()

        val activeAgain = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
        assertEquals(completed.operationId, activeAgain.operationId)
        assertEquals(VideoDownloadAttemptPhase.TransferInProgress, activeAgain.phase)
        assertEquals(5L, activeAgain.bytesStored)
        assertEquals(null, activeAgain.commandNotice)
        assertEquals(1, runtime.persistentState.activeAttemptsById.size)
        assertEquals(listOf("resume:${completed.operationId.value}"), calls)
    }

    @Test
    fun pauseDoesNotUnscheduleWhenDurableStateDidNotBecomePaused() = runBlocking {
        val completed = completed("vdo_library_manager_failed_pause_0001")
        val attempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/failed-pause.part",
            phase = VideoDownloadAttemptPhase.TransferInProgress,
            updatedAtEpochMillis = 1L,
        )
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt),
        ))
        val calls = mutableListOf<String>()
        val commands = object : VideoDownloadLibraryCommands {
            override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult {
                calls += "pause:${operationId.value}"
                return VideoDownloadExecutionResult.TerminalFailure("not paused")
            }
            override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) { calls += "unschedule" }
            override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult = error("unexpected resume")
            override fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult = error("unexpected cancel")
        }
        val owner = VideoDownloadLibraryOwner(runtime, VideoDownloadLibraryProjector(CountingInspector()), commands, Dispatchers.Unconfined)
        owner.refresh()
        owner.pause(completed.operationId)

        assertEquals(listOf("pause:${completed.operationId.value}"), calls)
        assertEquals(VideoDownloadAttemptPhase.TransferInProgress, (owner.state as VideoDownloadLibraryState.Content).activeRows.single().phase)
    }
    @Test
    fun pauseResumeAndCancelTargetSameDurableO1WithoutReadmission() = runBlocking {
        val completed = completed("vdo_library_manager_commands_0001")
        val attempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/manager.part",
            phase = VideoDownloadAttemptPhase.TransferInProgress,
            updatedAtEpochMillis = 1L,
        )
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt),
        ))
        val calls = mutableListOf<String>()
        val commands = object : VideoDownloadLibraryCommands {
            override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult {
                calls += "pause:${operationId.value}"
                runtime.persistentState = runtime.persistentState.copy(
                    activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt.copy(phase = VideoDownloadAttemptPhase.Paused)),
                )
                return VideoDownloadExecutionResult.RequiresExplicitResume
            }
            override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) {
                calls += "unschedule:${operationId.value}"
            }
            override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult {
                calls += "resume:${operationId.value}"
                return VideoDownloadScheduleResult.Scheduled(VideoDownloadPlatformRoute.WorkManagerApi33)
            }
            override fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult {
                calls += "cancel:${operationId.value}"
                runtime.persistentState = VideoDownloadPersistentState()
                return VideoDownloadExecutionResult.Cancelled
            }
        }
        val owner = VideoDownloadLibraryOwner(
            runtime = runtime,
            projector = VideoDownloadLibraryProjector(CountingInspector()),
            commands = commands,
            ioDispatcher = Dispatchers.Unconfined,
            nowEpochMillis = { 5L },
        )
        owner.refresh()
        owner.pause(completed.operationId)
        assertEquals(VideoDownloadAttemptPhase.Paused, (owner.state as VideoDownloadLibraryState.Content).activeRows.single().phase)
        owner.resume(completed.operationId)
        owner.cancel(completed.operationId)

        assertEquals(listOf(
            "pause:${completed.operationId.value}",
            "unschedule:${completed.operationId.value}",
            "resume:${completed.operationId.value}",
            "cancel:${completed.operationId.value}",
        ), calls)
        assertEquals(VideoDownloadLibraryState.Empty, owner.state)
    }
    @Test
    fun initialStateIsLoadingAndExplicitRefreshProjectsEmptyWithoutBackgroundPolling() = runBlocking {
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState())
        val owner = owner(runtime)

        assertEquals(VideoDownloadLibraryState.Loading, owner.state)
        assertEquals(0, runtime.loadCount)

        owner.refresh()

        assertEquals(VideoDownloadLibraryState.Empty, owner.state)
        assertEquals(1, runtime.loadCount)
    }

    @Test
    fun laterDurableCompletionAppearsOnlyAfterExplicitRefresh() = runBlocking {
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState())
        val owner = owner(runtime)
        owner.refresh()
        assertEquals(VideoDownloadLibraryState.Empty, owner.state)

        val completed = completed("vdo_library_owner_refresh_0001")
        runtime.persistentState = stateOf(completed)
        assertEquals(VideoDownloadLibraryState.Empty, owner.state)

        owner.refresh()

        val content = owner.state as VideoDownloadLibraryState.Content
        assertEquals(listOf(completed.operationId), content.rows.map { it.operationId })
        assertEquals(2, runtime.loadCount)
    }

    @Test
    fun authoritativeMissingCompletedAssetIsRetiredBeforeLibraryStateIsPublished() = runBlocking {
        val completed = completed("vdo_library_owner_missing_0001")
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        commit(repository, completed)
        val inspector = VideoDownloadAssetInspector {
            VideoDownloadAssetAvailability.Missing
        }
        val owner = owner(
            runtime = RepositoryVideoDownloadLibraryRuntime(repository),
            inspector = inspector,
        )

        owner.refresh()

        assertEquals(VideoDownloadLibraryState.Empty, owner.state)
        assertTrue(repository.loadState().completedById.isEmpty())
    }

    @Test
    fun competingObserverRetiresMissingBeforeOurCasAndRefreshPublishesCurrentEmptyState() = runBlocking {
        val completed = completed("vdo_library_owner_cas_lost_removed_0001")
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val competingObserver = AtomicFileVideoDownloadRepository(stateFile)
        commit(repository, completed)
        var loadCount = 0
        var staleCasResult: Boolean? = null
        val runtime = object : VideoDownloadLibraryRuntime {
            override fun loadState(): VideoDownloadPersistentState {
                loadCount++
                return repository.loadState()
            }

            override fun retireMissingCompleted(expected: CompletedVideoDownload): Boolean {
                assertEquals(completed, expected)
                assertTrue(competingObserver.removeCompletedIfCurrent(expected))
                return repository.removeCompletedIfCurrent(expected).also { staleCasResult = it }
            }
        }

        val owner = owner(runtime, VideoDownloadAssetInspector { VideoDownloadAssetAvailability.Missing })
        owner.refresh()

        assertEquals(false, staleCasResult)
        assertEquals(2, loadCount) // initial S0 and mandatory post-CAS durable read
        assertEquals(VideoDownloadLibraryState.Empty, owner.state)
        assertTrue(repository.loadState().completedById.isEmpty())
    }

    @Test
    fun competingObserverReplacesMissingBeforeOurCasAndRefreshPreservesNewCompletion() = runBlocking {
        val completed = completed("vdo_library_owner_cas_lost_replaced_0001")
        val replacement = completed.copy(completedAtEpochMillis = 99L)
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val competingObserver = AtomicFileVideoDownloadRepository(stateFile)
        commit(repository, completed)
        var loadCount = 0
        var staleCasResult: Boolean? = null
        val runtime = object : VideoDownloadLibraryRuntime {
            override fun loadState(): VideoDownloadPersistentState {
                loadCount++
                return repository.loadState()
            }

            override fun retireMissingCompleted(expected: CompletedVideoDownload): Boolean {
                assertEquals(completed, expected)
                assertTrue(competingObserver.removeCompletedIfCurrent(expected))
                commit(competingObserver, replacement)
                return repository.removeCompletedIfCurrent(expected).also { staleCasResult = it }
            }
        }
        val inspector = VideoDownloadAssetInspector { candidate ->
            if (candidate == completed) {
                VideoDownloadAssetAvailability.Missing
            } else {
                VideoDownloadAssetAvailability.Available(VideoDownloadCurrentAssetMetadata(
                    mediaStoreId = candidate.asset.mediaStoreId,
                    byteSize = candidate.asset.byteSize,
                    mimeType = "video/mp4",
                    displayName = "replacement.mp4",
                ))
            }
        }

        val owner = owner(runtime, inspector)
        owner.refresh()

        assertEquals(false, staleCasResult)
        assertEquals(2, loadCount)
        val row = (owner.state as VideoDownloadLibraryState.Content).rows.single()
        assertEquals(replacement.operationId, row.operationId)
        assertEquals(99L, row.completedAtEpochMillis)
        assertTrue(row.assetAvailability is VideoDownloadAssetAvailability.Available)
        assertEquals(replacement, repository.loadState().completedById.values.single())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun casLossWithNoActiveAttemptsConvergesWithoutPollingOrAnotherRefresh() = runTest {
        val completed = completed("vdo_library_owner_cas_no_poll_0001")
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val competingObserver = AtomicFileVideoDownloadRepository(stateFile)
        commit(repository, completed)
        var loadCount = 0
        val runtime = object : VideoDownloadLibraryRuntime {
            override fun loadState(): VideoDownloadPersistentState {
                loadCount++
                return repository.loadState()
            }

            override fun retireMissingCompleted(expected: CompletedVideoDownload): Boolean {
                assertTrue(competingObserver.removeCompletedIfCurrent(expected))
                return repository.removeCompletedIfCurrent(expected)
            }
        }
        val owner = VideoDownloadLibraryOwner(
            runtime = runtime,
            projector = VideoDownloadLibraryProjector(VideoDownloadAssetInspector { VideoDownloadAssetAvailability.Missing }),
            ioDispatcher = Dispatchers.Unconfined,
            refreshIntervalMillis = 100L,
        )
        owner.startVisibleRefresh(backgroundScope)
        owner.refresh()
        assertEquals(VideoDownloadLibraryState.Empty, owner.state)
        assertEquals(2, loadCount)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, loadCount) // no active O1: no background polling to repair stale UI
        assertEquals(VideoDownloadLibraryState.Empty, owner.state)
    }

    @Test
    fun nonMissingCompletedAssetFailuresRemainVisibleAndDurable() = runBlocking {
        val unreadable = completed("vdo_library_owner_unreadable_0001")
        val inconsistent = completed("vdo_library_owner_inconsistent_0001")
        val inspectionError = completed("vdo_library_owner_inspection_error_0001")
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        listOf(unreadable, inconsistent, inspectionError).forEach { commit(repository, it) }
        val inspector = VideoDownloadAssetInspector { completed ->
            when (completed.operationId) {
                unreadable.operationId -> VideoDownloadAssetAvailability.Unreadable(
                    metadata = VideoDownloadCurrentAssetMetadata(
                        mediaStoreId = completed.asset.mediaStoreId,
                        byteSize = completed.asset.byteSize,
                        mimeType = "video/mp4",
                        displayName = "unreadable.mp4",
                    ),
                    detail = "cannot open",
                )
                inconsistent.operationId -> VideoDownloadAssetAvailability.Inconsistent("size changed")
                inspectionError.operationId -> VideoDownloadAssetAvailability.InspectionError("query failed")
                else -> error("unexpected operation")
            }
        }
        val owner = owner(
            runtime = RepositoryVideoDownloadLibraryRuntime(repository),
            inspector = inspector,
        )

        owner.refresh()

        val content = owner.state as VideoDownloadLibraryState.Content
        assertEquals(3, content.rows.size)
        assertEquals(3, repository.loadState().completedById.size)
        assertTrue(content.rows.any { it.operationId == unreadable.operationId && it.assetAvailability is VideoDownloadAssetAvailability.Unreadable })
        assertTrue(content.rows.any { it.operationId == inconsistent.operationId && it.assetAvailability is VideoDownloadAssetAvailability.Inconsistent })
        assertTrue(content.rows.any { it.operationId == inspectionError.operationId && it.assetAvailability is VideoDownloadAssetAvailability.InspectionError })
    }

    @Test
    fun repositoryLoadFailureProjectsRepositoryErrorTruthfully() = runBlocking {
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState()).apply {
            failure = VideoDownloadStorageException("synthetic durable read failure")
        }
        val owner = owner(runtime)

        owner.refresh()

        val error = owner.state as VideoDownloadLibraryState.RepositoryError
        assertTrue(error.diagnostic.contains("synthetic durable read failure"))
    }

    @Test
    fun repositoryCancellationPropagatesWithoutFabricatingRepositoryError() = runBlocking {
        val runtime = FakeLibraryRuntime(VideoDownloadPersistentState()).apply {
            failure = CancellationException("surface left")
        }
        val owner = owner(runtime)
        var cancelled = false

        try {
            owner.refresh()
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
        assertEquals(VideoDownloadLibraryState.Loading, owner.state)
    }

    @Test
    fun freshOwnerReconstructsSameRowsOrderingAndReinspectsAssetsFromSameDurableState() = runBlocking {
        val older = completed("vdo_library_owner_rebuild_0002", completedAt = 2L)
        val newer = completed("vdo_library_owner_rebuild_0001", completedAt = 3L)
        val stateFile = MemoryVideoDownloadStateFile()
        val initialRepository = AtomicFileVideoDownloadRepository(stateFile)
        commit(initialRepository, older)
        commit(initialRepository, newer)
        val inspector = CountingInspector()

        val first = owner(RepositoryVideoDownloadLibraryRuntime(initialRepository), inspector)
        first.refresh()
        val firstState = first.state

        val reopenedRepository = AtomicFileVideoDownloadRepository(stateFile)
        val reconstructed = owner(RepositoryVideoDownloadLibraryRuntime(reopenedRepository), inspector)
        reconstructed.refresh()

        assertEquals(firstState, reconstructed.state)
        val content = reconstructed.state as VideoDownloadLibraryState.Content
        assertEquals(listOf(newer.operationId, older.operationId), content.rows.map { it.operationId })
        assertEquals(4, inspector.inspections)
        assertEquals(setOf(newer.operationId, older.operationId), reopenedRepository.loadState().completedById.values.map { it.operationId }.toSet())
    }

    private fun owner(
        runtime: VideoDownloadLibraryRuntime,
        inspector: VideoDownloadAssetInspector = CountingInspector(),
    ) = VideoDownloadLibraryOwner(
        runtime = runtime,
        projector = VideoDownloadLibraryProjector(inspector),
        ioDispatcher = Dispatchers.Unconfined,
    )

    private fun commit(
        repository: AtomicFileVideoDownloadRepository,
        completed: CompletedVideoDownload,
    ) {
        val attempt = VideoDownloadAttempt(
            operationId = completed.operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "/private/${completed.managedVideoDownloadId}.part",
            phase = VideoDownloadAttemptPhase.Ready,
            updatedAtEpochMillis = 1L,
        )
        repository.putAttempt(attempt)
        repository.commitCompleted(attempt.managedVideoDownloadId, completed)
    }

    private class FakeLibraryRuntime(
        var persistentState: VideoDownloadPersistentState,
    ) : VideoDownloadLibraryRuntime {
        var loadCount = 0
        var failure: Throwable? = null

        override fun loadState(): VideoDownloadPersistentState {
            loadCount += 1
            failure?.let { throw it }
            return persistentState
        }
    }

    private class CountingInspector : VideoDownloadAssetInspector {
        var inspections = 0

        override fun inspect(completed: CompletedVideoDownload): VideoDownloadAssetAvailability {
            inspections += 1
            return VideoDownloadAssetAvailability.Available(
                VideoDownloadCurrentAssetMetadata(
                    mediaStoreId = completed.asset.mediaStoreId,
                    byteSize = completed.asset.byteSize,
                    mimeType = "video/mp4",
                    displayName = "asset.mp4",
                ),
            )
        }
    }

    private fun partial(
        completed: CompletedVideoDownload,
        bytesStored: Long,
    ) = VideoDownloadPartialDescriptor(
        identity = completed.identity,
        expectedTotalBytes = completed.identity.expectedTotalBytes,
        bytesStored = bytesStored,
    )

    private fun stateOf(vararg completed: CompletedVideoDownload) = VideoDownloadPersistentState(
        completedById = completed.associateBy(CompletedVideoDownload::managedVideoDownloadId),
    )

    private fun completed(operation: String, completedAt: Long = 10L): CompletedVideoDownload {
        val operationId = VideoDownloadOperationId(operation)
        val rendition = VideoRendition(
            videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "owner-video-$operation"),
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1280,
            height = 720,
            bitrate = 1_000_000L,
            filesize = 8L,
            providerHash = "owner-hash-$operation",
            containerFamily = "mp4",
        )
        val identity = VideoDownloadIdentity.from(rendition, 8L)
        val mediaId = operation.hashCode().toLong().let { if (it < 0L) -it else it } + 1L
        return CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation("Owner Video", 90_000L),
            asset = VideoPublishedAsset(
                volumeName = "external_primary",
                mediaStoreId = mediaId,
                contentUri = "content://media/external_primary/video/media/$mediaId",
                byteSize = 8L,
            ),
            completedAtEpochMillis = completedAt,
        )
    }
}
