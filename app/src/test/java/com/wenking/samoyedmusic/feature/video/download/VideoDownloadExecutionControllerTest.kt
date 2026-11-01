package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport
import com.wenking.samoyedmusic.core.transfer.ByteTransferCommand
import com.wenking.samoyedmusic.core.transfer.ByteTransferControl
import com.wenking.samoyedmusic.feature.video.ResolvedVideoSource
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadExecutionControllerTest {
    @Test
    fun readyExecutionUsesDurableIdentityAndCompletedInvocationIsIdempotentNoOp() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()

        val first = fixture.reopen().controller.execute(attempt.operationId, 10L)

        assertTrue(first is VideoDownloadExecutionResult.Completed)
        assertEquals(1, fixture.source.resolveCount)
        assertEquals(1, fixture.publisher.createCount)
        assertEquals(1, fixture.publisher.copyCount)
        assertEquals(1, fixture.publisher.finalizeCount)
        val afterFirst = fixture.reopen()
        assertNull(afterFirst.repository.getAttempt(attempt.managedVideoDownloadId))
        assertTrue(afterFirst.repository.getCompleted(attempt.managedVideoDownloadId) != null)

        val second = fixture.reopen().controller.execute(attempt.operationId, 11L)

        assertTrue(second is VideoDownloadExecutionResult.Completed)
        assertEquals(1, fixture.source.resolveCount)
        assertEquals(1, fixture.publisher.createCount)
        assertEquals(1, fixture.publisher.copyCount)
        assertEquals(1, fixture.publisher.finalizeCount)
    }

    @Test
    fun stableOperationIdSurvivesManagedRekeyAndReconstructedControllerFindsCompletedTruth() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit(rendition(filesize = null, containerFamily = null))
        val originalManagedId = attempt.managedVideoDownloadId

        val first = fixture.reopen().controller.execute(attempt.operationId, 12L)

        assertTrue(first is VideoDownloadExecutionResult.Completed)
        val completed = requireNotNull(fixture.reopen().repository.getCompletedByOperationId(attempt.operationId))
        assertNotEquals(originalManagedId, completed.managedVideoDownloadId)
        assertEquals(attempt.operationId, completed.operationId)
        assertNull(fixture.reopen().repository.getAttempt(originalManagedId))
        assertEquals(1, fixture.source.resolveCount)

        val second = fixture.reopen().controller.execute(attempt.operationId, 13L)
        assertTrue(second is VideoDownloadExecutionResult.Completed)
        assertEquals(1, fixture.source.resolveCount)
        assertEquals(1, fixture.publisher.createCount)
    }

    @Test
    fun transferBytesCompleteCrashWindowBypassesNetworkAndPublishesFromDurableEvidence() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcdefgh")
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferBytesComplete,
                partial = fixture.checkpoint(attempt, 8L),
            ),
        )

        val result = fixture.reopen().controller.execute(attempt.operationId, 20L)

        assertTrue(result is VideoDownloadExecutionResult.Completed)
        assertEquals(0, fixture.source.resolveCount)
        assertEquals(0, fixture.transport.openCount)
        assertEquals(1, fixture.publisher.createCount)
    }

    @Test
    fun staleActivePhasesRecoverVerifiedCheckpointAndReResolveFreshRangeSource() = runBlocking {
        listOf(
            VideoDownloadAttemptPhase.Resolving,
            VideoDownloadAttemptPhase.TransferInProgress,
        ).forEachIndexed { index, phase ->
            val fixture = Fixture()
            val attempt = fixture.admit()
            fixture.writePartial(attempt, "abcd")
            fixture.putAttempt(
                attempt.copy(
                    phase = phase,
                    partial = fixture.checkpoint(attempt, 4L),
                ),
            )
            assertFalse(requireNotNull(fixture.stateFile.committed).contains("https://"))
            fixture.source.primaryUrl = "https://cdn.example/fresh-$index.mp4"

            val result = fixture.reopen().controller.execute(attempt.operationId, 30L + index)

            assertTrue("$phase must recover automatically", result is VideoDownloadExecutionResult.Completed)
            assertEquals(1, fixture.source.resolveCount)
            assertEquals(listOf(4L), fixture.transport.startBytes)
            assertEquals(listOf("https://cdn.example/fresh-$index.mp4"), fixture.transport.urls)
        }
    }

    @Test
    fun pausedIsExplicitResumeOnlyAndResumeReResolvesSource() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcd")
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.Paused,
                partial = fixture.checkpoint(attempt, 4L),
            ),
        )

        val paused = fixture.reopen().controller.execute(attempt.operationId, 40L)
        assertTrue(paused is VideoDownloadExecutionResult.RequiresExplicitResume)
        assertEquals(0, fixture.source.resolveCount)

        assertEquals(attempt.operationId, fixture.reopen().repository.getAttemptByOperationId(attempt.operationId)?.operationId)
        val resumed = fixture.reopen().controller.resume(attempt.operationId, 41L)
        assertTrue(resumed is VideoDownloadExecutionResult.Completed)
        assertEquals(1, fixture.source.resolveCount)
        assertEquals(listOf(4L), fixture.transport.startBytes)
        assertEquals(attempt.operationId, fixture.reopen().repository.getCompletedByOperationId(attempt.operationId)?.operationId)
    }

    @Test
    fun resumeIsSafeToReenterAfterImmediateRetryAndControllerReconstruction() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.putAttempt(attempt.copy(phase = VideoDownloadAttemptPhase.Paused))
        fixture.source.failure = VideoSourceResolutionFailure.Transport(RemoteDataError.Network)

        val first = fixture.reopen().controller.resume(attempt.operationId, 41L)

        assertTrue(first is VideoDownloadExecutionResult.Retryable)
        first as VideoDownloadExecutionResult.Retryable
        assertEquals(VideoDownloadRetryScheduling.ImmediateEligible, first.policy.scheduling)
        assertEquals(
            VideoDownloadAttemptPhase.Ready,
            fixture.reopen().repository.getAttemptByOperationId(attempt.operationId)?.phase,
        )

        fixture.source.failure = null
        val reconstructed = fixture.reopen()
        val second = reconstructed.controller.resume(attempt.operationId, 42L)

        assertTrue(second is VideoDownloadExecutionResult.Completed)
        assertEquals(2, fixture.source.resolveCount)
        assertEquals(1, fixture.publisher.createCount)
    }

    @Test
    fun resumeIsSafeToReenterAfterDeferredRetryAndControllerReconstruction() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.putAttempt(attempt.copy(phase = VideoDownloadAttemptPhase.Paused))
        fixture.source.failure = VideoSourceResolutionFailure.Transport(RemoteDataError.RateLimited)

        val first = fixture.reopen().controller.resume(attempt.operationId, 43L)

        assertTrue(first is VideoDownloadExecutionResult.Retryable)
        first as VideoDownloadExecutionResult.Retryable
        assertEquals(VideoDownloadRetryScheduling.DeferredBackoffRequired, first.policy.scheduling)
        assertEquals(
            VideoDownloadAttemptPhase.Ready,
            fixture.reopen().repository.getAttemptByOperationId(attempt.operationId)?.phase,
        )

        fixture.source.failure = null
        val second = fixture.reopen().controller.resume(attempt.operationId, 44L)

        assertTrue(second is VideoDownloadExecutionResult.Completed)
        assertEquals(2, fixture.source.resolveCount)
        assertEquals(1, fixture.publisher.createCount)
    }

    @Test
    fun staleExecuteAndResumeForPausedO1RemainSingleFlightInEitherOrdering() = runBlocking {
        val executeFirstFixture = Fixture()
        val executeFirstAttempt = executeFirstFixture.admit()
        executeFirstFixture.putAttempt(executeFirstAttempt.copy(phase = VideoDownloadAttemptPhase.Paused))

        val stale = executeFirstFixture.reopen().controller.execute(executeFirstAttempt.operationId, 45L)
        val resumed = executeFirstFixture.reopen().controller.resume(executeFirstAttempt.operationId, 46L)

        assertTrue(stale is VideoDownloadExecutionResult.RequiresExplicitResume)
        assertTrue(resumed is VideoDownloadExecutionResult.Completed)
        assertEquals(1, executeFirstFixture.source.resolveCount)
        assertEquals(1, executeFirstFixture.publisher.createCount)

        val resumeFirstFixture = Fixture()
        val resumeFirstAttempt = resumeFirstFixture.admit()
        resumeFirstFixture.putAttempt(resumeFirstAttempt.copy(phase = VideoDownloadAttemptPhase.Paused))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        resumeFirstFixture.source.resolveEntered = entered
        resumeFirstFixture.source.releaseResolve = release
        val resumeRuntime = resumeFirstFixture.reopen()
        val staleRuntime = resumeFirstFixture.reopen()

        val resumeExecution = async(start = CoroutineStart.UNDISPATCHED) {
            resumeRuntime.controller.resume(resumeFirstAttempt.operationId, 47L)
        }
        entered.await()
        val staleExecution = async(start = CoroutineStart.UNDISPATCHED) {
            staleRuntime.controller.execute(resumeFirstAttempt.operationId, 48L)
        }
        yield()
        assertEquals(1, resumeFirstFixture.source.resolveCount)
        release.complete(Unit)

        assertTrue(resumeExecution.await() is VideoDownloadExecutionResult.Completed)
        assertTrue(staleExecution.await() is VideoDownloadExecutionResult.Completed)
        assertEquals(1, resumeFirstFixture.source.resolveCount)
        assertEquals(1, resumeFirstFixture.publisher.createCount)
    }

    @Test
    fun explicitStopPausePreservesTransferBytesCompleteAcrossResumeWithoutNetwork() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcdefgh")
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferBytesComplete,
                partial = fixture.checkpoint(attempt, 8L),
            ),
        )

        val paused = fixture.reopen().controller.pause(attempt.operationId, 42L)
        assertTrue(paused is VideoDownloadExecutionResult.RequiresExplicitResume)
        assertEquals(VideoDownloadAttemptPhase.Paused, fixture.reopen().repository.getAttempt(attempt.managedVideoDownloadId)?.phase)

        val resumed = fixture.reopen().controller.resume(attempt.operationId, 43L)
        assertTrue(resumed is VideoDownloadExecutionResult.Completed)
        assertEquals(0, fixture.source.resolveCount)
        assertEquals(0, fixture.transport.openCount)
    }

    @Test
    fun explicitStopPausePreservesPublicationSubphaseAcrossResume() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcdefgh")
        fixture.publisher.state = FakePublicationState.Pending
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.MediaStorePending,
                partial = fixture.checkpoint(attempt, 8L),
                publicationIntent = fixture.intent(attempt),
                ownedMediaStoreAsset = fixture.publisher.owned,
            ),
        )

        val paused = fixture.reopen().controller.pause(attempt.operationId, 44L)
        assertTrue(paused is VideoDownloadExecutionResult.RequiresExplicitResume)
        val durablePaused = requireNotNull(fixture.reopen().repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.Paused, durablePaused.phase)
        assertEquals(fixture.publisher.owned, durablePaused.ownedMediaStoreAsset)

        val resumed = fixture.reopen().controller.resume(attempt.operationId, 45L)
        assertTrue(resumed is VideoDownloadExecutionResult.Completed)
        assertEquals(0, fixture.source.resolveCount)
        assertEquals(0, fixture.publisher.createCount)
        assertEquals(1, fixture.publisher.inspectCount)
    }

    @Test
    fun publishingIntentCrashWindowRecoversSamePendingRowWithoutSecondInsert() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcdefgh")
        fixture.publisher.state = FakePublicationState.Pending
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.PublishingIntent,
                partial = fixture.checkpoint(attempt, 8L),
                publicationIntent = fixture.intent(attempt),
            ),
        )

        val result = fixture.reopen().controller.execute(attempt.operationId, 50L)

        assertTrue(result is VideoDownloadExecutionResult.Completed)
        assertEquals(0, fixture.publisher.createCount)
        assertEquals(1, fixture.publisher.findCount)
        assertEquals(1, fixture.publisher.copyCount)
        assertEquals(1, fixture.publisher.finalizeCount)
    }

    @Test
    fun mediaStorePendingCrashWindowInspectsAndContinuesExactOwnedRow() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcdefgh")
        fixture.publisher.state = FakePublicationState.Pending
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.MediaStorePending,
                partial = fixture.checkpoint(attempt, 8L),
                publicationIntent = fixture.intent(attempt),
                ownedMediaStoreAsset = fixture.publisher.owned,
            ),
        )

        val result = fixture.reopen().controller.execute(attempt.operationId, 60L)

        assertTrue(result is VideoDownloadExecutionResult.Completed)
        assertEquals(0, fixture.publisher.createCount)
        assertEquals(1, fixture.publisher.inspectCount)
        assertEquals(1, fixture.publisher.copyCount)
        assertEquals(1, fixture.publisher.finalizeCount)
    }

    @Test
    fun mediaStorePendingAlreadyFinalizedRecoversWithoutRecopyOrRefinalize() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcdefgh")
        fixture.publisher.state = FakePublicationState.Published
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.MediaStorePending,
                partial = fixture.checkpoint(attempt, 8L),
                publicationIntent = fixture.intent(attempt),
                ownedMediaStoreAsset = fixture.publisher.owned,
            ),
        )

        val result = fixture.reopen().controller.execute(attempt.operationId, 70L)

        assertTrue(result is VideoDownloadExecutionResult.Completed)
        assertEquals(1, fixture.publisher.inspectCount)
        assertEquals(0, fixture.publisher.createCount)
        assertEquals(0, fixture.publisher.copyCount)
        assertEquals(0, fixture.publisher.finalizeCount)
        assertEquals(0, fixture.source.resolveCount)
    }

    @Test
    fun mediaStorePendingMissingOwnedRowFailsTerminalWithoutRepublishing() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcdefgh")
        fixture.publisher.state = FakePublicationState.Missing
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.MediaStorePending,
                partial = fixture.checkpoint(attempt, 8L),
                publicationIntent = fixture.intent(attempt),
                ownedMediaStoreAsset = fixture.publisher.owned,
            ),
        )

        val result = fixture.reopen().controller.execute(attempt.operationId, 71L)

        assertTrue(result is VideoDownloadExecutionResult.TerminalFailure)
        assertEquals(VideoDownloadAttemptPhase.FailedPublish, fixture.reopen().repository.getAttempt(attempt.managedVideoDownloadId)?.phase)
        assertEquals(1, fixture.publisher.inspectCount)
        assertEquals(0, fixture.publisher.createCount)
        assertEquals(0, fixture.publisher.copyCount)
        assertEquals(0, fixture.publisher.finalizeCount)
    }

    @Test
    fun publishedAwaitingDurableCommitCrashWindowCommitsWithoutNetworkOrPublication() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcdefgh")
        fixture.publisher.state = FakePublicationState.Published
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit,
                partial = fixture.checkpoint(attempt, 8L),
                publicationIntent = fixture.intent(attempt),
                ownedMediaStoreAsset = fixture.publisher.owned,
                publishedAsset = fixture.publisher.published,
            ),
        )

        val result = fixture.reopen().controller.execute(attempt.operationId, 80L)

        assertTrue(result is VideoDownloadExecutionResult.Completed)
        assertEquals(0, fixture.source.resolveCount)
        assertEquals(0, fixture.publisher.createCount)
        assertEquals(0, fixture.publisher.copyCount)
        assertEquals(0, fixture.publisher.finalizeCount)
        assertTrue(fixture.reopen().repository.getCompleted(attempt.managedVideoDownloadId) != null)
    }

    @Test
    fun terminalAuthFailureDoesNotBecomeAutomaticRetry() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.source.failure = VideoSourceResolutionFailure.Transport(RemoteDataError.AuthRequired)

        val first = fixture.reopen().controller.execute(attempt.operationId, 90L)

        assertTrue(first is VideoDownloadExecutionResult.TerminalFailure)
        assertEquals(VideoDownloadAttemptPhase.FailedSource, fixture.reopen().repository.getAttempt(attempt.managedVideoDownloadId)?.phase)
        assertEquals(1, fixture.source.resolveCount)

        val second = fixture.reopen().controller.execute(attempt.operationId, 91L)
        assertTrue(second is VideoDownloadExecutionResult.TerminalFailure)
        assertEquals(1, fixture.source.resolveCount)
    }

    @Test
    fun transientNetworkFailureRemainsRecoverableAndNewControllerReResolves() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.source.failure = VideoSourceResolutionFailure.Transport(RemoteDataError.Network)

        val first = fixture.reopen().controller.execute(attempt.operationId, 100L)

        assertTrue(first is VideoDownloadExecutionResult.Retryable)
        first as VideoDownloadExecutionResult.Retryable
        assertEquals(VideoDownloadRetryReason.Network, first.policy.reason)
        assertEquals(VideoDownloadRetryScheduling.ImmediateEligible, first.policy.scheduling)
        assertEquals(VideoDownloadAttemptPhase.Ready, fixture.reopen().repository.getAttempt(attempt.managedVideoDownloadId)?.phase)
        assertEquals(attempt.operationId, fixture.reopen().repository.getAttemptByOperationId(attempt.operationId)?.operationId)
        assertEquals(1, fixture.source.resolveCount)

        fixture.source.failure = null
        fixture.source.primaryUrl = "https://cdn.example/retry-fresh.mp4"
        val second = fixture.reopen().controller.execute(attempt.operationId, 101L)

        assertTrue(second is VideoDownloadExecutionResult.Completed)
        assertEquals(2, fixture.source.resolveCount)
        assertTrue(fixture.transport.urls.contains("https://cdn.example/retry-fresh.mp4"))
        assertEquals(attempt.operationId, fixture.reopen().repository.getCompletedByOperationId(attempt.operationId)?.operationId)
    }

    @Test
    fun timeoutTransportFailureUsesTypedImmediateRetryPolicy() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.source.failure = VideoSourceResolutionFailure.Transport(RemoteDataError.Timeout)

        val result = fixture.reopen().controller.execute(attempt.operationId, 101L)

        assertTrue(result is VideoDownloadExecutionResult.Retryable)
        result as VideoDownloadExecutionResult.Retryable
        assertEquals(VideoDownloadRetryReason.Timeout, result.policy.reason)
        assertEquals(VideoDownloadRetryScheduling.ImmediateEligible, result.policy.scheduling)
        assertEquals(VideoDownloadAttemptPhase.Ready, fixture.reopen().repository.getAttempt(attempt.managedVideoDownloadId)?.phase)
        assertEquals(1, fixture.source.resolveCount)
    }

    @Test
    fun rateLimitIsRetryableButRequiresDeferredBackoffAndNeverRecursesInsideR1() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.source.failure = VideoSourceResolutionFailure.Transport(RemoteDataError.RateLimited)

        val result = fixture.reopen().controller.execute(attempt.operationId, 102L)

        assertTrue(result is VideoDownloadExecutionResult.Retryable)
        result as VideoDownloadExecutionResult.Retryable
        assertEquals(VideoDownloadRetryReason.RateLimited, result.policy.reason)
        assertEquals(VideoDownloadRetryScheduling.DeferredBackoffRequired, result.policy.scheduling)
        assertNull(result.policy.retryAfterMillis)
        assertEquals(1, fixture.source.resolveCount)
        assertEquals(VideoDownloadAttemptPhase.Ready, fixture.reopen().repository.getAttempt(attempt.managedVideoDownloadId)?.phase)
    }

    @Test
    fun transientServerStatusesAreRetryableWithoutCollapsingIntoUnknown() = runBlocking {
        listOf(500, 502, 503, 504).forEachIndexed { index, status ->
            val fixture = Fixture()
            val attempt = fixture.admit()
            fixture.source.failure = VideoSourceResolutionFailure.Transport(RemoteDataError.ProviderFailure(status, null))

            val result = fixture.reopen().controller.execute(attempt.operationId, 103L + index)

            assertTrue("HTTP $status must be retryable", result is VideoDownloadExecutionResult.Retryable)
            result as VideoDownloadExecutionResult.Retryable
            assertEquals(VideoDownloadRetryReason.TransientServerFailure, result.policy.reason)
            assertEquals(VideoDownloadRetryScheduling.ImmediateEligible, result.policy.scheduling)
            assertEquals(1, fixture.source.resolveCount)
        }
    }

    @Test
    fun cancelDuringSourceResolutionRemainsFinalAndLateResolverCannotResurrectOperation() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.source.resolveEntered = entered
        fixture.source.releaseResolve = release
        val runtime = fixture.reopen()

        val execution = async(start = CoroutineStart.UNDISPATCHED) {
            runtime.controller.execute(attempt.operationId, 150L)
        }
        entered.await()
        val cancelled = runtime.controller.cancel(attempt.operationId, 151L)
        release.complete(Unit)
        val late = execution.await()

        assertTrue(cancelled is VideoDownloadExecutionResult.Cancelled)
        assertTrue("late execution was $late", late is VideoDownloadExecutionResult.Cancelled)
        assertEquals(VideoDownloadOperationSnapshot.Missing, runtime.repository.getOperationSnapshot(attempt.operationId))
        assertEquals(1, fixture.source.resolveCount)
    }

    @Test
    fun pauseDuringSourceResolutionRemainsAuthoritativeAndLateResolverCannotOverwriteIt() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.source.resolveEntered = entered
        fixture.source.releaseResolve = release
        val runtime = fixture.reopen()

        val execution = async(start = CoroutineStart.UNDISPATCHED) {
            runtime.controller.execute(attempt.operationId, 160L)
        }
        entered.await()
        val paused = runtime.controller.pause(attempt.operationId, 161L)
        release.complete(Unit)
        val late = execution.await()

        assertTrue(paused is VideoDownloadExecutionResult.RequiresExplicitResume)
        assertTrue(late is VideoDownloadExecutionResult.RequiresExplicitResume)
        val durable = (runtime.repository.getOperationSnapshot(attempt.operationId) as VideoDownloadOperationSnapshot.Active).attempt
        assertEquals(VideoDownloadAttemptPhase.Paused, durable.phase)
        assertEquals(1, fixture.source.resolveCount)
    }

    @Test
    fun cancelDuringActiveTransferSignalsControlAndLateTransferCannotResurrect() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.transport.blockTransfer = true
        val runtime = fixture.reopen()

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 170L) }
        val input = fixture.transport.blockingOpened.await()
        check(input.entered.await(3, TimeUnit.SECONDS)) { "Transfer never reached blocking read." }
        val cancelled = runtime.controller.cancel(attempt.operationId, 171L)
        val late = execution.await()
        val durable = runtime.repository.getOperationSnapshot(attempt.operationId)
        val partialExists = File(attempt.partialPath).exists()
        val finalState = runtime.repository.loadState()
        val activeForOperation = finalState.activeAttemptsById.values.any { it.operationId == attempt.operationId }
        val completedForOperation = finalState.completedById.values.any { it.operationId == attempt.operationId }
        val diagnostic = "late=${late::class.qualifiedName} $late; cancelResult=${cancelled::class.qualifiedName} $cancelled; " +
            "durableSnapshot=$durable; partialExists=$partialExists; activeForOperation=$activeForOperation; " +
            "completedForOperation=$completedForOperation"

        assertEquals(diagnostic, ByteTransferCommand.Cancel, fixture.transport.lastControl?.requestedCommand())
        assertTrue(diagnostic, input.closed)
        assertTrue(
            diagnostic,
            cancelled is VideoDownloadExecutionResult.Cancelled ||
                cancelled is VideoDownloadExecutionResult.CleanupRequired,
        )
        assertTrue(diagnostic,
            late is VideoDownloadExecutionResult.Cancelled ||
                (late is VideoDownloadExecutionResult.CleanupRequired &&
                    cancelled is VideoDownloadExecutionResult.Cancelled))
        assertEquals(diagnostic, VideoDownloadOperationSnapshot.Missing, durable)
        assertFalse(diagnostic, partialExists)
        assertFalse(diagnostic, activeForOperation)
        assertFalse(diagnostic, completedForOperation)
    }

    @Test
    fun physicalCancellationSettlesBeforeExternalDurableCancellation() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.transport.blockTransfer = true
        val gate = CancelSnapshotBarrierRepository(AtomicFileVideoDownloadRepository(fixture.stateFile))
        val runtime = fixture.runtime(gate)

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 172L) }
        val input = fixture.transport.blockingOpened.await()
        check(input.entered.await(3, TimeUnit.SECONDS)) { "Transfer never reached blocking read." }
        // Sample before signalling cancellation: physical cleanup may already advance to
        // CleanupRequired/Missing while the external snapshot barrier is being reached.
        val beforeTerminal = gate.currentSnapshot(attempt.operationId)
        val cancellation = async(Dispatchers.IO) {
            gate.cancelThread = Thread.currentThread()
            runtime.controller.cancel(attempt.operationId, 173L)
        }
        gate.awaitCancelSnapshot()
        val late = try {
            execution.await()
        } finally {
            gate.releaseCancelSnapshot()
        }
        val cancelled = cancellation.await()
        val durable = gate.currentSnapshot(attempt.operationId)
        val diagnostic = "late=${late::class.qualifiedName} $late; cancelResult=${cancelled::class.qualifiedName} $cancelled; beforeTerminal=$beforeTerminal; durable=$durable"

        assertEquals(diagnostic, VideoDownloadAttemptPhase.TransferInProgress,
            (beforeTerminal as VideoDownloadOperationSnapshot.Active).attempt.phase)
        assertTrue(diagnostic, input.closed)
        assertTrue(diagnostic, late is VideoDownloadExecutionResult.Cancelled)
        assertTrue(diagnostic, cancelled is VideoDownloadExecutionResult.Cancelled)
        assertEquals(diagnostic, VideoDownloadOperationSnapshot.Missing, durable)
    }

    @Test
    fun terminalCancellationConvergesWhenExternalCleanupFailureChangesClaim() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.transport.blockTransfer = true
        fixture.transport.holdAfterClose = true
        val store = ExternalDeleteFailureStore()
        val repository = TerminalRemovalBarrierRepository(AtomicFileVideoDownloadRepository(fixture.stateFile))
        val runtime = fixture.runtime(repository, store)

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 174L) }
        val input = fixture.transport.blockingOpened.await()
        check(input.entered.await(3, TimeUnit.SECONDS)) { "Transfer never reached blocking read." }
        val cancellation = async(Dispatchers.IO) {
            store.externalThread = Thread.currentThread()
            repository.externalThread = Thread.currentThread()
            runtime.controller.cancel(attempt.operationId, 175L)
        }
        store.awaitExternalDelete()
        input.releaseRead()
        repository.awaitTerminalRemoval()
        store.releaseExternalDelete()
        val cancelled = cancellation.await()
        val failedClaim = repository.getOperationSnapshot(attempt.operationId)
        repository.releaseTerminalRemoval()
        val late = execution.await()
        val durable = repository.getOperationSnapshot(attempt.operationId)
        val diagnostic = "late=${late::class.qualifiedName} $late; cancelResult=${cancelled::class.qualifiedName} $cancelled; failedClaim=$failedClaim; durable=$durable"

        assertTrue(diagnostic, cancelled is VideoDownloadExecutionResult.CleanupRequired)
        assertEquals(diagnostic, VideoDownloadAttemptPhase.CleanupRequired,
            (failedClaim as VideoDownloadOperationSnapshot.Active).attempt.phase)
        assertTrue(diagnostic, late is VideoDownloadExecutionResult.Cancelled)
        assertEquals(diagnostic, VideoDownloadOperationSnapshot.Missing, durable)
        assertFalse(diagnostic, File(attempt.partialPath).exists())
    }

    @Test
    fun externalDurableCancellationSettlesBeforePhysicalTransfer() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.transport.blockTransfer = true
        fixture.transport.holdAfterClose = true
        val runtime = fixture.reopen()

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 176L) }
        val input = fixture.transport.blockingOpened.await()
        check(input.entered.await(3, TimeUnit.SECONDS)) { "Transfer never reached blocking read." }
        val cancelled = runtime.controller.cancel(attempt.operationId, 177L)
        val afterExternal = runtime.repository.getOperationSnapshot(attempt.operationId)
        input.releaseRead()
        val late = execution.await()
        val durable = runtime.repository.getOperationSnapshot(attempt.operationId)
        val diagnostic = "late=${late::class.qualifiedName} $late; cancelResult=${cancelled::class.qualifiedName} $cancelled; afterExternal=$afterExternal; durable=$durable"

        assertTrue(diagnostic, cancelled is VideoDownloadExecutionResult.Cancelled ||
            cancelled is VideoDownloadExecutionResult.CleanupRequired)
        assertTrue(diagnostic, afterExternal == VideoDownloadOperationSnapshot.Missing ||
            (afterExternal as? VideoDownloadOperationSnapshot.Active)?.attempt?.phase ==
                VideoDownloadAttemptPhase.CleanupRequired)
        assertTrue(diagnostic, late is VideoDownloadExecutionResult.Cancelled)
        assertEquals(diagnostic, VideoDownloadOperationSnapshot.Missing, durable)
    }

    @Test
    fun failedCleanupStaysDurableAndExecutionReportsCleanupRequired() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.transport.blockTransfer = true
        fixture.transport.holdAfterClose = true
        val refusingStore = object : VideoDownloadPartialStore by SystemVideoDownloadPartialStore {
            override fun delete(file: File): Boolean = false
        }
        val runtime = fixture.runtime(AtomicFileVideoDownloadRepository(fixture.stateFile), refusingStore)

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 178L) }
        val input = fixture.transport.blockingOpened.await()
        check(input.entered.await(3, TimeUnit.SECONDS)) { "Transfer never reached blocking read." }
        val cancelled = runtime.controller.cancel(attempt.operationId, 179L)
        input.releaseRead()
        val late = execution.await()
        val durable = runtime.repository.getOperationSnapshot(attempt.operationId)
        val diagnostic = "late=${late::class.qualifiedName} $late; cancelResult=${cancelled::class.qualifiedName} $cancelled; durable=$durable"

        assertTrue(diagnostic, cancelled is VideoDownloadExecutionResult.CleanupRequired)
        assertTrue(diagnostic, late is VideoDownloadExecutionResult.CleanupRequired)
        assertEquals(diagnostic, VideoDownloadAttemptPhase.CleanupRequired,
            (durable as VideoDownloadOperationSnapshot.Active).attempt.phase)
        assertTrue(diagnostic, File(attempt.partialPath).exists())
    }

    @Test
    fun cancelAfterDurablePauseOverridesPausedTerminalMapping() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.transport.blockTransfer = true
        fixture.transport.holdAfterClose = true
        val gate = CancelSnapshotBarrierRepository(AtomicFileVideoDownloadRepository(fixture.stateFile))
        val runtime = fixture.runtime(gate)

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 180L) }
        val input = fixture.transport.blockingOpened.await()
        check(input.entered.await(3, TimeUnit.SECONDS)) { "Transfer never reached blocking read." }
        val paused = runtime.controller.pause(attempt.operationId, 181L)
        val cancellation = async(Dispatchers.IO) {
            gate.cancelThread = Thread.currentThread()
            runtime.controller.cancel(attempt.operationId, 182L)
        }
        gate.awaitCancelSnapshot()
        val beforeTerminal = gate.currentSnapshot(attempt.operationId)
        input.releaseRead()
        val late = try {
            execution.await()
        } finally {
            gate.releaseCancelSnapshot()
        }
        val cancelled = cancellation.await()
        val durable = gate.currentSnapshot(attempt.operationId)
        val diagnostic = "late=${late::class.qualifiedName} $late; pause=$paused; cancelResult=$cancelled; beforeTerminal=$beforeTerminal; durable=$durable"

        assertTrue(diagnostic, paused is VideoDownloadExecutionResult.RequiresExplicitResume)
        assertEquals(diagnostic, VideoDownloadAttemptPhase.Paused,
            (beforeTerminal as VideoDownloadOperationSnapshot.Active).attempt.phase)
        assertTrue(diagnostic, late is VideoDownloadExecutionResult.Cancelled)
        assertTrue(diagnostic, cancelled is VideoDownloadExecutionResult.Cancelled)
        assertEquals(diagnostic, VideoDownloadOperationSnapshot.Missing, durable)
    }

    @Test
    fun pauseDuringActiveTransferSignalsControlAndDurablePauseSurvivesLateTransferSettlement() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.transport.blockTransfer = true
        val runtime = fixture.reopen()

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 180L) }
        val input = fixture.transport.blockingOpened.await()
        check(input.entered.await(3, TimeUnit.SECONDS)) { "Transfer never reached blocking read." }
        val paused = runtime.controller.pause(attempt.operationId, 181L)
        val late = execution.await()

        assertEquals(ByteTransferCommand.Pause, fixture.transport.lastControl?.requestedCommand())
        assertTrue(input.closed)
        assertTrue(paused is VideoDownloadExecutionResult.RequiresExplicitResume)
        assertTrue(late is VideoDownloadExecutionResult.RequiresExplicitResume)
        val durable = (runtime.repository.getOperationSnapshot(attempt.operationId) as VideoDownloadOperationSnapshot.Active).attempt
        assertEquals(VideoDownloadAttemptPhase.Paused, durable.phase)
    }

    @Test
    fun activePauseRefinesDurableCheckpointWithBytesWrittenBeforePauseSettlement() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.transport.blockTransfer = true
        fixture.transport.prefixBeforeBlock = "ab"
        fixture.transport.holdAfterClose = true
        val runtime = fixture.reopen()

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 180L) }
        val input = fixture.transport.blockingOpened.await()
        check(input.entered.await(3, TimeUnit.SECONDS)) { "Transfer never reached blocking read." }
        assertEquals(2L, File(attempt.partialPath).length())
        val paused = runtime.controller.pause(attempt.operationId, 181L)
        val beforeSettlement = (runtime.repository.getOperationSnapshot(attempt.operationId) as VideoDownloadOperationSnapshot.Active).attempt
        assertEquals(VideoDownloadAttemptPhase.Paused, beforeSettlement.phase)
        assertTrue((beforeSettlement.partial?.bytesStored ?: 0L) < 2L)
        input.releaseRead()
        val late = execution.await()

        assertTrue(paused is VideoDownloadExecutionResult.RequiresExplicitResume)
        assertTrue(late is VideoDownloadExecutionResult.RequiresExplicitResume)
        val durable = (runtime.repository.getOperationSnapshot(attempt.operationId) as VideoDownloadOperationSnapshot.Active).attempt
        assertEquals(attempt.operationId, durable.operationId)
        assertEquals(VideoDownloadAttemptPhase.Paused, durable.phase)
        assertEquals(2L, durable.partial?.bytesStored)
    }

    @Test
    fun resumedSameOperationPublishesRealProgressBeforeCompletion() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        val runtime = fixture.reopen()
        val first = runtime.controller.execute(attempt.operationId, 190L,
            command = {
                if (File(attempt.partialPath).length() >= 4L) ByteTransferCommand.Pause else ByteTransferCommand.Continue
            })
        assertTrue(first is VideoDownloadExecutionResult.RequiresExplicitResume)
        val paused = (runtime.repository.getOperationSnapshot(attempt.operationId) as VideoDownloadOperationSnapshot.Active).attempt
        assertEquals(VideoDownloadAttemptPhase.Paused, paused.phase)
        assertEquals(4L, paused.partial?.bytesStored)

        var observedResumedProgress = false
        val resumed = runtime.controller.resume(attempt.operationId, 191L,
            onProgress = { state ->
                if (!observedResumedProgress) {
                    val active = (runtime.repository.getOperationSnapshot(attempt.operationId) as VideoDownloadOperationSnapshot.Active).attempt
                    assertEquals(VideoDownloadAttemptPhase.TransferInProgress, active.phase)
                    assertEquals(attempt.operationId, active.operationId)
                    assertTrue((active.partial?.bytesStored ?: 0L) > 4L)
                    assertEquals(state.partial?.bytesStored, active.partial?.bytesStored)
                    observedResumedProgress = true
                }
            })

        assertTrue(observedResumedProgress)
        assertTrue(resumed is VideoDownloadExecutionResult.Completed)
        assertEquals(VideoDownloadOperationSnapshot.Completed(
            (resumed as VideoDownloadExecutionResult.Completed).completed),
            runtime.repository.getOperationSnapshot(attempt.operationId))
        assertEquals(1, runtime.repository.loadState().completedById.size)
        assertTrue(runtime.repository.loadState().activeAttemptsById.isEmpty())
    }

    @Test
    fun concurrentExecuteForSameOperationIsSingleFlightWithOneResolutionAndPublication() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.source.resolveEntered = entered
        fixture.source.releaseResolve = release
        val runtime = fixture.reopen()

        val first = async(start = CoroutineStart.UNDISPATCHED) { runtime.controller.execute(attempt.operationId, 190L) }
        entered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { runtime.controller.execute(attempt.operationId, 191L) }
        yield()
        assertEquals(1, fixture.source.resolveCount)
        assertEquals(0, fixture.publisher.createCount)
        release.complete(Unit)

        assertTrue(first.await() is VideoDownloadExecutionResult.Completed)
        assertTrue(second.await() is VideoDownloadExecutionResult.Completed)
        assertEquals(1, fixture.source.resolveCount)
        assertEquals(1, fixture.publisher.createCount)
        assertEquals(1, fixture.publisher.copyCount)
        assertEquals(1, fixture.publisher.finalizeCount)
    }

    @Test
    fun executionGateRegistryReclaimsFinalReferenceAndLaterAcquireGetsFreshGate() {
        val registry = VideoDownloadOperationExecutionGateRegistry()
        val operationId = VideoDownloadOperationId("vdo_gate_single_reclaim_0001")

        val first = registry.acquire(operationId)
        val firstMutex = first.mutex
        assertEquals(1, registry.retainedGateCount())

        first.release()
        assertEquals(0, registry.retainedGateCount())

        val second = registry.acquire(operationId)
        assertFalse(firstMutex === second.mutex)
        assertEquals(1, registry.retainedGateCount())
        second.release()

        assertEquals(0, registry.retainedGateCount())
    }

    @Test
    fun executionGateRegistryRetainsOneIdentityAcrossHolderWaiterAndThirdAcquireUntilFinalRelease() = runBlocking {
        val registry = VideoDownloadOperationExecutionGateRegistry()
        val operationId = VideoDownloadOperationId("vdo_gate_waiter_race_0001")
        val holder = registry.acquire(operationId)
        holder.mutex.lock()
        val waiterReferenceReady = CompletableDeferred<Unit>()
        val waiterEntered = CompletableDeferred<Unit>()
        val releaseWaiter = CompletableDeferred<Unit>()

        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            val lease = registry.acquire(operationId)
            try {
                assertTrue(holder.mutex === lease.mutex)
                waiterReferenceReady.complete(Unit)
                lease.mutex.withLock {
                    waiterEntered.complete(Unit)
                    releaseWaiter.await()
                }
            } finally {
                lease.release()
            }
        }
        waiterReferenceReady.await()

        holder.mutex.unlock()
        holder.release()
        assertEquals(1, registry.retainedGateCount())
        waiterEntered.await()

        val third = registry.acquire(operationId)
        try {
            assertTrue(holder.mutex === third.mutex)
            assertEquals(1, registry.retainedGateCount())
            val thirdEntered = CompletableDeferred<Unit>()
            val thirdExecution = async(start = CoroutineStart.UNDISPATCHED) {
                third.mutex.withLock { thirdEntered.complete(Unit) }
            }
            yield()
            assertFalse(thirdEntered.isCompleted)

            releaseWaiter.complete(Unit)
            waiter.await()
            thirdExecution.await()
        } finally {
            third.release()
        }

        assertEquals(0, registry.retainedGateCount())
    }

    @Test
    fun cancelledWaiterReleasesRetainedGateReferenceAfterHolderExit() = runBlocking {
        val registry = VideoDownloadOperationExecutionGateRegistry()
        val operationId = VideoDownloadOperationId("vdo_gate_waiter_cancel_0001")
        val holder = registry.acquire(operationId)
        holder.mutex.lock()
        val waiterReferenceReady = CompletableDeferred<Unit>()

        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            val lease = registry.acquire(operationId)
            try {
                assertTrue(holder.mutex === lease.mutex)
                waiterReferenceReady.complete(Unit)
                lease.mutex.withLock {
                    error("Cancelled waiter must not enter the held execution gate.")
                }
            } finally {
                lease.release()
            }
        }
        waiterReferenceReady.await()
        assertEquals(1, registry.retainedGateCount())

        waiter.cancel()
        waiter.join()
        assertTrue(waiter.isCancelled)
        assertEquals(1, registry.retainedGateCount())

        holder.mutex.unlock()
        holder.release()
        assertEquals(0, registry.retainedGateCount())
    }

    @Test
    fun executionGateRegistryKeepsDifferentOperationsIndependent() {
        val registry = VideoDownloadOperationExecutionGateRegistry()
        val first = registry.acquire(VideoDownloadOperationId("vdo_gate_independent_0001"))
        val second = registry.acquire(VideoDownloadOperationId("vdo_gate_independent_0002"))
        try {
            assertFalse(first.mutex === second.mutex)
            assertTrue(first.mutex.tryLock())
            assertTrue(second.mutex.tryLock())
            second.mutex.unlock()
            first.mutex.unlock()
        } finally {
            first.release()
            second.release()
        }
        assertEquals(0, registry.retainedGateCount())
    }

    @Test
    fun processSharedGateSerializesSameOperationAcrossControllerInstancesAndReclaimsAfterBothExit() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.source.resolveEntered = entered
        fixture.source.releaseResolve = release
        val firstRuntime = fixture.reopen()
        val secondRuntime = fixture.reopen()
        val baseline = retainedVideoDownloadExecutionGateCountForTest()

        val first = async(start = CoroutineStart.UNDISPATCHED) {
            firstRuntime.controller.execute(attempt.operationId, 192L)
        }
        entered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            secondRuntime.controller.execute(attempt.operationId, 193L)
        }
        yield()

        assertEquals(1, fixture.source.resolveCount)
        assertEquals(baseline + 1, retainedVideoDownloadExecutionGateCountForTest())
        release.complete(Unit)
        assertTrue(first.await() is VideoDownloadExecutionResult.Completed)
        assertTrue(second.await() is VideoDownloadExecutionResult.Completed)
        assertEquals(1, fixture.source.resolveCount)
        assertEquals(1, fixture.publisher.createCount)
        assertEquals(baseline, retainedVideoDownloadExecutionGateCountForTest())
    }

    @Test
    fun manyDistinctMissingOperationsDoNotAccumulateProcessExecutionGates() = runBlocking {
        val fixture = Fixture()
        val runtime = fixture.reopen()
        val baseline = retainedVideoDownloadExecutionGateCountForTest()

        repeat(128) { index ->
            val operationId = VideoDownloadOperationId("vdo_gate_missing_${index.toString().padStart(4, '0')}")
            val result = runtime.controller.execute(operationId, 300L + index)
            assertTrue(result is VideoDownloadExecutionResult.TerminalFailure)
        }

        assertEquals(baseline, retainedVideoDownloadExecutionGateCountForTest())
    }

    @Test
    fun completionAfterCoherentLookupNeverDegradesToFalseUnknown() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        val base = AtomicFileVideoDownloadRepository(fixture.stateFile)
        val barrier = SnapshotBarrierRepository(base)
        val runtime = fixture.runtime(barrier)

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 200L) }
        barrier.awaitFirstSnapshot()
        val completed = CompletedVideoDownload(
            operationId = attempt.operationId,
            managedVideoDownloadId = attempt.managedVideoDownloadId,
            identity = attempt.identity,
            presentation = attempt.presentation,
            asset = VideoPublishedAsset("external_primary", 99L, "content://media/external_primary/video/media/99", 8L),
            completedAtEpochMillis = 201L,
        )
        base.commitCompleted(attempt.managedVideoDownloadId, completed)
        barrier.releaseFirstSnapshot()

        val result = execution.await()
        assertTrue(result is VideoDownloadExecutionResult.Completed)
        assertEquals(completed, (result as VideoDownloadExecutionResult.Completed).completed)
    }

    @Test
    fun staleM1CleanupPreservesRealAuthoritativeM2BytesAndCheckpoint() = runBlocking {
        val fixture = Fixture()
        val unresolved = rendition(filesize = null, containerFamily = null)
        val attempt = fixture.admit(unresolved)
        fixture.writePartial(attempt, "abcd")
        fixture.putAttempt(attempt.copy(partial = VideoDownloadPartialDescriptor(attempt.identity, null, 4L)))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.source.resolveEntered = entered
        fixture.source.releaseResolve = release
        val baseRepository = AtomicFileVideoDownloadRepository(fixture.stateFile)
        val runtime = fixture.runtime(
            RekeyAdoptingRepository(baseRepository) { preparedM2 ->
                val authoritativeBytes = "M2!!"
                File(preparedM2.partialPath).writeText(authoritativeBytes)
                preparedM2.copy(
                    phase = VideoDownloadAttemptPhase.Paused,
                    partial = requireNotNull(preparedM2.partial).copy(bytesStored = authoritativeBytes.length.toLong()),
                    updatedAtEpochMillis = 211L,
                )
            },
        )

        val execution = async(start = CoroutineStart.UNDISPATCHED) {
            runtime.controller.execute(attempt.operationId, 210L)
        }
        entered.await()
        val m1 = requireNotNull(runtime.repository.getAttemptByOperationId(attempt.operationId))
        assertEquals(VideoDownloadAttemptPhase.Resolving, m1.phase)
        val m2Identity = VideoDownloadIdentity.from(unresolved.copy(containerFamily = "mp4"), expectedTotalBytes = 8L)
        val m2File = VideoDownloadStorageLayout(fixture.root).partialFile(m2Identity.managedVideoDownloadId)
        assertFalse(m2File.exists())
        release.complete(Unit)

        assertTrue(execution.await() is VideoDownloadExecutionResult.RequiresExplicitResume)
        val final = (runtime.repository.getOperationSnapshot(attempt.operationId) as VideoDownloadOperationSnapshot.Active).attempt
        assertEquals(m2Identity.managedVideoDownloadId, final.managedVideoDownloadId)
        assertEquals(m2Identity, final.identity)
        assertEquals(VideoDownloadAttemptPhase.Paused, final.phase)
        assertEquals(4L, final.partial?.bytesStored)
        assertEquals(final.partialPath, m2File.absolutePath)
        assertTrue(m2File.exists())
        assertEquals("M2!!", m2File.readText())
        assertEquals(m2File.length(), final.partial?.bytesStored)
        assertNull(runtime.repository.getAttempt(attempt.managedVideoDownloadId))
    }

    @Test
    fun cancelDuringPublicationFinalizationClaimsDurableCleanupBeforeDeletingOwnedAsset() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        val finalizeEntered = CountDownLatch(1)
        val releaseFinalize = CountDownLatch(1)
        fixture.publisher.finalizeEntered = finalizeEntered
        fixture.publisher.releaseFinalize = releaseFinalize
        val runtime = fixture.reopen()

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 220L) }
        check(finalizeEntered.await(3, TimeUnit.SECONDS)) { "Publication never reached finalization." }
        val cancelled = runtime.controller.cancel(attempt.operationId, 221L)
        releaseFinalize.countDown()
        val late = execution.await()

        assertTrue(cancelled is VideoDownloadExecutionResult.Cancelled)
        assertTrue(late is VideoDownloadExecutionResult.Cancelled)
        assertEquals(VideoDownloadOperationSnapshot.Missing, runtime.repository.getOperationSnapshot(attempt.operationId))
        assertEquals(FakePublicationState.Missing, fixture.publisher.state)
        assertEquals(1, fixture.publisher.createCount)
        assertEquals(1, fixture.publisher.copyCount)
        assertEquals(1, fixture.publisher.finalizeCount)
        assertEquals(1, fixture.publisher.deleteCount)
        assertNull(runtime.repository.getCompletedByOperationId(attempt.operationId))
    }

    @Test
    fun pauseDuringPublicationFinalizationPreservesOwnedTruthAndResumeCompletesExactlyOnce() = runBlocking {
        val fixture = Fixture()
        val attempt = fixture.admit()
        val finalizeEntered = CountDownLatch(1)
        val releaseFinalize = CountDownLatch(1)
        fixture.publisher.finalizeEntered = finalizeEntered
        fixture.publisher.releaseFinalize = releaseFinalize
        val runtime = fixture.reopen()

        val execution = async(Dispatchers.IO) { runtime.controller.execute(attempt.operationId, 230L) }
        check(finalizeEntered.await(3, TimeUnit.SECONDS)) { "Publication never reached finalization." }
        val paused = runtime.controller.pause(attempt.operationId, 231L)
        releaseFinalize.countDown()
        val late = execution.await()

        assertTrue(paused is VideoDownloadExecutionResult.RequiresExplicitResume)
        assertTrue(late is VideoDownloadExecutionResult.RequiresExplicitResume)
        val pausedAttempt = (runtime.repository.getOperationSnapshot(attempt.operationId) as VideoDownloadOperationSnapshot.Active).attempt
        assertEquals(VideoDownloadAttemptPhase.Paused, pausedAttempt.phase)
        assertEquals(fixture.publisher.owned, pausedAttempt.ownedMediaStoreAsset)
        assertEquals(FakePublicationState.Published, fixture.publisher.state)

        val resumed = runtime.controller.resume(attempt.operationId, 232L)
        assertTrue(resumed is VideoDownloadExecutionResult.Completed)
        assertEquals(1, fixture.publisher.createCount)
        assertEquals(1, fixture.publisher.copyCount)
        assertEquals(1, fixture.publisher.finalizeCount)
        assertEquals(0, fixture.publisher.deleteCount)
        assertTrue(runtime.repository.getOperationSnapshot(attempt.operationId) is VideoDownloadOperationSnapshot.Completed)
    }

    @Test
    fun explicitCancelDeletesOwnedPartialAndNeverBecomesRetryable() {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcd")
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.Ready,
                partial = fixture.checkpoint(attempt, 4L),
            ),
        )

        val result = fixture.reopen().controller.cancel(attempt.operationId, 110L)

        assertTrue(result is VideoDownloadExecutionResult.Cancelled)
        assertNull(fixture.reopen().repository.getAttempt(attempt.managedVideoDownloadId))
        assertFalse(File(attempt.partialPath).exists())
        assertNull(fixture.reopen().repository.getAttemptByOperationId(attempt.operationId))
        assertNull(fixture.reopen().repository.getCurrentManagedVideoDownloadId(attempt.operationId))
        assertEquals(0, fixture.source.resolveCount)
    }

    @Test
    fun publishingIntentCancelReconcilesPendingPublicationBeforeRemovingAttempt() {
        val fixture = Fixture()
        val attempt = fixture.admit()
        fixture.writePartial(attempt, "abcdefgh")
        fixture.publisher.state = FakePublicationState.Pending
        fixture.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.PublishingIntent,
                partial = fixture.checkpoint(attempt, 8L),
                publicationIntent = fixture.intent(attempt),
            ),
        )

        val result = fixture.reopen().controller.cancel(attempt.operationId, 120L)

        assertTrue(result is VideoDownloadExecutionResult.Cancelled)
        assertEquals(1, fixture.publisher.findCount)
        assertEquals(1, fixture.publisher.deleteCount)
        assertEquals(FakePublicationState.Missing, fixture.publisher.state)
        assertNull(fixture.reopen().repository.getAttempt(attempt.managedVideoDownloadId))
        assertNull(fixture.reopen().repository.getAttemptByOperationId(attempt.operationId))
        assertNull(fixture.reopen().repository.getCurrentManagedVideoDownloadId(attempt.operationId))
    }

    @Test
    fun durableTerminalAndCleanupPhasesDispatchWithoutSideEffects() = runBlocking {
        val terminal = listOf(
            VideoDownloadAttemptPhase.FailedSource,
            VideoDownloadAttemptPhase.FailedTransfer,
            VideoDownloadAttemptPhase.FailedPublish,
        )
        terminal.forEachIndexed { index, phase ->
            val fixture = Fixture()
            val attempt = fixture.admit()
            fixture.putAttempt(attempt.copy(phase = phase, failureDetail = "terminal-$index"))

            val result = fixture.reopen().controller.execute(attempt.operationId, 130L + index)

            assertTrue("$phase must be terminal", result is VideoDownloadExecutionResult.TerminalFailure)
            assertEquals(0, fixture.source.resolveCount)
            assertEquals(0, fixture.publisher.createCount)
        }

        val cleanupFixture = Fixture()
        val cleanupAttempt = cleanupFixture.admit()
        cleanupFixture.putAttempt(
            cleanupAttempt.copy(
                phase = VideoDownloadAttemptPhase.CleanupRequired,
                failureDetail = "cleanup",
            ),
        )
        val cleanup = cleanupFixture.reopen().controller.execute(cleanupAttempt.operationId, 140L)
        assertTrue(cleanup is VideoDownloadExecutionResult.CleanupRequired)
        assertEquals(0, cleanupFixture.source.resolveCount)
    }

    private class Fixture {
        val root: File = Files.createTempDirectory("video-download-execution").toFile().apply { deleteOnExit() }
        val stateFile = MemoryVideoDownloadStateFile()
        val source = MutableSourceRepository()
        val transport = RecordingTransport()
        val publisher = StatefulPublisher()

        fun admit(rendition: VideoRendition = rendition()): VideoDownloadAttempt {
            val runtime = reopen()
            return runtime.lifecycle.admit(rendition, presentation(), 1L)
        }

        fun putAttempt(attempt: VideoDownloadAttempt) {
            AtomicFileVideoDownloadRepository(stateFile).putAttempt(attempt)
        }

        fun writePartial(attempt: VideoDownloadAttempt, content: String) {
            File(attempt.partialPath).apply {
                parentFile?.mkdirs()
                writeText(content)
            }
        }

        fun checkpoint(attempt: VideoDownloadAttempt, bytes: Long) = VideoDownloadPartialDescriptor(
            identity = attempt.identity,
            expectedTotalBytes = attempt.identity.expectedTotalBytes,
            bytesStored = bytes,
        )

        fun intent(attempt: VideoDownloadAttempt) = VideoDownloadPublicationIntent(
            managedVideoDownloadId = attempt.managedVideoDownloadId,
            publicationToken = PUBLICATION_TOKEN,
            collectionUri = VIDEO_DOWNLOAD_MEDIASTORE_COLLECTION_URI,
            volumeName = VIDEO_DOWNLOAD_MEDIASTORE_VOLUME_NAME,
            relativePath = VIDEO_DOWNLOAD_MEDIASTORE_RELATIVE_PATH,
            pendingDisplayName = ".samoyed_pending_$PUBLICATION_TOKEN.mp4",
            finalDisplayName = "Execution MV.mp4",
            containerFamily = "mp4",
            extension = "mp4",
            mimeType = "video/mp4",
            presentation = attempt.presentation,
            expectedTotalBytes = requireNotNull(attempt.identity.expectedTotalBytes),
        )

        fun reopen(): Runtime {
            val repository = AtomicFileVideoDownloadRepository(stateFile)
            return runtime(repository)
        }

        fun runtime(
            repository: VideoDownloadRepository,
            partialStore: VideoDownloadPartialStore = SystemVideoDownloadPartialStore,
        ): Runtime {
            val lifecycle = VideoDownloadLifecycleCoordinator(
                repository = repository,
                storageLayout = VideoDownloadStorageLayout(root),
                sourceRepository = source,
                transferEngine = VideoDownloadTransferEngine(transport, bufferSize = 1),
                partialStore = partialStore,
            )
            val completion = VideoDownloadCoordinator(repository, publisher) { PUBLICATION_TOKEN }
            return Runtime(
                repository = repository,
                lifecycle = lifecycle,
                controller = VideoDownloadExecutionController(repository, lifecycle, completion),
            )
        }
    }

    private data class Runtime(
        val repository: VideoDownloadRepository,
        val lifecycle: VideoDownloadLifecycleCoordinator,
        val controller: VideoDownloadExecutionController,
    )

    private class MutableSourceRepository : VideoSourceRepository {
        private val resolves = AtomicInteger(0)
        val resolveCount: Int get() = resolves.get()
        var failure: VideoSourceResolutionFailure? = null
        var primaryUrl: String = "https://cdn.example/video.mp4"
        var resolveEntered: CompletableDeferred<Unit>? = null
        var releaseResolve: CompletableDeferred<Unit>? = null

        override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult {
            resolves.incrementAndGet()
            resolveEntered?.complete(Unit)
            releaseResolve?.await()
            failure?.let { return VideoSourceResolutionResult.Failure(it) }
            return VideoSourceResolutionResult.Success(
                ResolvedVideoSource(
                    videoRef = rendition.videoRef,
                    rendition = rendition,
                    primaryUrl = primaryUrl,
                    backupUrls = emptyList(),
                    expectedFileSize = 8L,
                    containerFamily = "mp4",
                ),
            )
        }
    }

    private class RecordingTransport : ByteRangeTransferTransport {
        val startBytes = mutableListOf<Long>()
        val urls = mutableListOf<String>()
        val openCount: Int get() = startBytes.size
        var blockTransfer: Boolean = false
        var prefixBeforeBlock: String = ""
        var holdAfterClose: Boolean = false
        var blockingInput: BlockingInputStream? = null
        var lastControl: ByteTransferControl? = null
        val blockingOpened = CompletableDeferred<BlockingInputStream>()

        override fun open(url: String, startByte: Long): ByteRangeTransferResponse {
            urls += url
            startBytes += startByte
            if (blockTransfer) {
                val input = BlockingInputStream(prefixBeforeBlock, holdAfterClose).also { blockingInput = it }
                blockingOpened.complete(input)
                return ByteRangeTransferResponse(
                    statusCode = 200,
                    input = input,
                    contentLength = 8L,
                    contentRangeStart = null,
                    cancelAction = input::cancelTransport,
                )
            }
            return if (startByte == 0L) {
                response(status = 200, body = "abcdefgh", length = 8L)
            } else {
                response(
                    status = 206,
                    body = "efgh",
                    length = 4L,
                    rangeStart = 4L,
                    rangeEnd = 7L,
                    rangeTotal = 8L,
                )
            }
        }

        override fun openCancellable(
            url: String,
            startByte: Long,
            control: ByteTransferControl,
        ): ByteRangeTransferResponse {
            lastControl = control
            return open(url, startByte)
        }
    }

    private class BlockingInputStream(
        private val prefix: String = "",
        private val holdAfterClose: Boolean = false,
    ) : InputStream() {
        val entered = CountDownLatch(1)
        private val release = CountDownLatch(1)
        private var prefixOffset = 0
        @Volatile private var transportCancelled: Boolean = false
        @Volatile var closed: Boolean = false
            private set

        override fun read(): Int {
            val buffer = ByteArray(1)
            val count = read(buffer, 0, 1)
            return if (count < 0) -1 else buffer[0].toInt() and 0xff
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (prefixOffset < prefix.length) {
                buffer[offset] = prefix[prefixOffset++].code.toByte()
                return 1
            }
            entered.countDown()
            check(release.await(3, TimeUnit.SECONDS)) { "Timed out waiting for transfer control." }
            if (transportCancelled || closed) throw IOException("transfer cancelled")
            return -1
        }

        fun cancelTransport() {
            transportCancelled = true
            if (!holdAfterClose) releaseRead()
        }

        override fun close() {
            closed = true
            if (!holdAfterClose) releaseRead()
        }

        fun releaseRead() { release.countDown() }
    }

    private class SnapshotBarrierRepository(
        private val delegate: VideoDownloadRepository,
    ) : VideoDownloadRepository by delegate {
        private val snapshots = AtomicInteger(0)
        private val firstSnapshotCaptured = CountDownLatch(1)
        private val releaseFirst = CountDownLatch(1)

        override fun getOperationSnapshot(operationId: VideoDownloadOperationId): VideoDownloadOperationSnapshot {
            val snapshot = delegate.getOperationSnapshot(operationId)
            if (snapshots.incrementAndGet() == 1) {
                firstSnapshotCaptured.countDown()
                check(releaseFirst.await(3, TimeUnit.SECONDS)) { "Timed out waiting to release coherent operation snapshot." }
            }
            return snapshot
        }

        fun awaitFirstSnapshot() {
            check(firstSnapshotCaptured.await(3, TimeUnit.SECONDS)) { "Operation snapshot was not captured." }
        }

        fun releaseFirstSnapshot() {
            releaseFirst.countDown()
        }
    }

    private class CancelSnapshotBarrierRepository(
        private val delegate: VideoDownloadRepository,
    ) : VideoDownloadRepository by delegate {
        @Volatile var cancelThread: Thread? = null
        private val captured = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun getOperationSnapshot(operationId: VideoDownloadOperationId): VideoDownloadOperationSnapshot {
            val snapshot = delegate.getOperationSnapshot(operationId)
            if (Thread.currentThread() == cancelThread) {
                captured.countDown()
                check(release.await(3, TimeUnit.SECONDS)) { "Timed out waiting to release external cancellation." }
            }
            return snapshot
        }

        fun currentSnapshot(operationId: VideoDownloadOperationId) = delegate.getOperationSnapshot(operationId)
        fun awaitCancelSnapshot() {
            check(captured.await(3, TimeUnit.SECONDS)) { "Controller did not capture cancellation snapshot." }
        }
        fun releaseCancelSnapshot() { release.countDown() }
    }

    private class ExternalDeleteFailureStore : VideoDownloadPartialStore by SystemVideoDownloadPartialStore {
        @Volatile var externalThread: Thread? = null
        private val entered = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun delete(file: File): Boolean {
            if (Thread.currentThread() == externalThread) {
                entered.countDown()
                check(release.await(3, TimeUnit.SECONDS)) { "Timed out waiting to release external delete." }
                return false
            }
            return SystemVideoDownloadPartialStore.delete(file)
        }

        fun awaitExternalDelete() {
            check(entered.await(3, TimeUnit.SECONDS)) { "External cleanup did not reach delete." }
        }
        fun releaseExternalDelete() { release.countDown() }
    }

    private class TerminalRemovalBarrierRepository(
        private val delegate: VideoDownloadRepository,
    ) : VideoDownloadRepository by delegate {
        @Volatile var externalThread: Thread? = null
        private val entered = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun removeAttemptIfCurrent(expected: VideoDownloadAttempt): Boolean {
            if (expected.phase == VideoDownloadAttemptPhase.CleanupRequired &&
                Thread.currentThread() != externalThread
            ) {
                entered.countDown()
                check(release.await(3, TimeUnit.SECONDS)) { "Timed out waiting to release terminal removal." }
            }
            return delegate.removeAttemptIfCurrent(expected)
        }

        fun awaitTerminalRemoval() {
            check(entered.await(3, TimeUnit.SECONDS)) { "Terminal cleanup did not reach removal." }
        }
        fun releaseTerminalRemoval() { release.countDown() }
    }

    private class RekeyAdoptingRepository(
        private val delegate: VideoDownloadRepository,
        private val adoptAuthoritativeM2: (VideoDownloadAttempt) -> VideoDownloadAttempt,
    ) : VideoDownloadRepository by delegate {
        override fun replaceAttemptIfCurrent(
            expected: VideoDownloadAttempt,
            attempt: VideoDownloadAttempt,
        ): Boolean {
            if (expected.managedVideoDownloadId == attempt.managedVideoDownloadId) {
                return delegate.replaceAttemptIfCurrent(expected, attempt)
            }
            delegate.replaceAttempt(expected.managedVideoDownloadId, adoptAuthoritativeM2(attempt))
            return false
        }
    }

    private enum class FakePublicationState { Missing, Pending, Published }

    private class StatefulPublisher : VideoDownloadPublisher {
        val owned = VideoOwnedMediaStoreAsset(
            volumeName = "external_primary",
            mediaStoreId = 42L,
            contentUri = "content://media/external_primary/video/media/42",
        )
        val published = VideoPublishedAsset(
            volumeName = owned.volumeName,
            mediaStoreId = requireNotNull(owned.mediaStoreId),
            contentUri = owned.contentUri,
            byteSize = 8L,
        )
        @Volatile var state = FakePublicationState.Missing
        var createCount = 0
        var findCount = 0
        var inspectCount = 0
        var copyCount = 0
        var finalizeCount = 0
        var deleteCount = 0
        var finalizeEntered: CountDownLatch? = null
        var releaseFinalize: CountDownLatch? = null

        override fun createPending(intent: VideoDownloadPublicationIntent): VideoOwnedMediaStoreAsset {
            createCount += 1
            state = FakePublicationState.Pending
            return owned
        }

        override fun findPending(intent: VideoDownloadPublicationIntent): VideoDownloadPendingLookup {
            findCount += 1
            return if (state == FakePublicationState.Pending) {
                VideoDownloadPendingLookup.One(owned)
            } else {
                VideoDownloadPendingLookup.None
            }
        }

        override fun inspectOwned(
            asset: VideoOwnedMediaStoreAsset,
            intent: VideoDownloadPublicationIntent,
        ): VideoOwnedPublicationLookup {
            inspectCount += 1
            assertEquals(owned, asset)
            return when (state) {
                FakePublicationState.Missing -> VideoOwnedPublicationLookup.Missing
                FakePublicationState.Pending -> VideoOwnedPublicationLookup.Pending(owned)
                FakePublicationState.Published -> VideoOwnedPublicationLookup.Published(published)
            }
        }

        override fun copyIntoPending(asset: VideoOwnedMediaStoreAsset, privatePartial: File): Long {
            copyCount += 1
            assertEquals(owned, asset)
            return privatePartial.length()
        }

        override fun finalizePending(
            asset: VideoOwnedMediaStoreAsset,
            intent: VideoDownloadPublicationIntent,
            byteSize: Long,
        ): VideoPublishedAsset {
            finalizeCount += 1
            finalizeEntered?.countDown()
            releaseFinalize?.let { release ->
                check(release.await(3, TimeUnit.SECONDS)) { "Timed out waiting to release publication finalization." }
            }
            if (state == FakePublicationState.Missing) {
                throw IllegalStateException("Pending publication was removed before finalization completed.")
            }
            state = FakePublicationState.Published
            return published.copy(byteSize = byteSize)
        }

        override fun delete(asset: VideoOwnedMediaStoreAsset): Boolean {
            deleteCount += 1
            if (state == FakePublicationState.Missing) return false
            state = FakePublicationState.Missing
            return true
        }
    }

    private companion object {
        const val PUBLICATION_TOKEN = "0123456789abcdef0123456789abcdef"

        fun rendition(
            filesize: Long? = 8L,
            containerFamily: String? = "mp4",
        ) = VideoRendition(
            videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "video-execution"),
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1280,
            height = 720,
            bitrate = 1_000_000L,
            filesize = filesize,
            providerHash = "execution-hash",
            containerFamily = containerFamily,
        )

        fun presentation() = VideoDownloadPresentation("Execution MV", 120_000L)

        fun response(
            status: Int,
            body: String,
            length: Long,
            rangeStart: Long? = null,
            rangeEnd: Long? = null,
            rangeTotal: Long? = null,
        ) = ByteRangeTransferResponse(
            statusCode = status,
            input = ByteArrayInputStream(body.toByteArray()),
            contentLength = length,
            contentRangeStart = rangeStart,
            contentRangeEnd = rangeEnd,
            contentRangeTotal = rangeTotal,
        )
    }
}
