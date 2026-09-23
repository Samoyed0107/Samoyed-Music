package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport
import com.wenking.samoyedmusic.core.transfer.ByteTransferCommand
import com.wenking.samoyedmusic.feature.video.ResolvedVideoSource
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import com.wenking.samoyedmusic.feature.video.download.library.RepositoryVideoDownloadLibraryRuntime
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryOwner
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryProjector
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryState
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.io.InputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadLifecycleTest {
    @Test
    fun realTransferProgressAdvancesDurableActiveAttemptBeforeTerminalSettlement() = runBlocking {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        var observedDuringTransfer = false

        val result = fixture.coordinator.execute(
            attempt.managedVideoDownloadId,
            rendition(),
            2L,
            onProgress = { state ->
                if (!observedDuringTransfer) {
                    val active = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
                    assertEquals(attempt.operationId, active.operationId)
                    assertEquals(VideoDownloadAttemptPhase.TransferInProgress, active.phase)
                    assertEquals(state.partial?.bytesStored, active.partial?.bytesStored)
                    assertTrue(fixture.repository.loadState().completedById.isEmpty())
                    observedDuringTransfer = true
                }
            },
        )

        assertTrue(observedDuringTransfer)
        assertTrue(result is VideoDownloadTransferAttemptResult.Transfer)
        assertEquals(VideoDownloadAttemptPhase.TransferBytesComplete,
            fixture.repository.getAttempt(attempt.managedVideoDownloadId)?.phase)
    }

    @Test
    fun progressUsesOneSecondWindowsAndLatestDurableCasBasis() = runBlocking {
        var clock = 0L
        val fixture = fixture(bufferSize = 1, monotonicMillis = { clock })
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val observed = mutableListOf<Long?>()

        val result = fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L,
            onProgress = { state ->
                observed += fixture.repository.getAttempt(attempt.managedVideoDownloadId)?.partial?.bytesStored
                if (state.bytesTransferred == 3L) clock = 1_000L
                if (state.bytesTransferred == 6L) clock = 2_000L
            })

        assertTrue(result is VideoDownloadTransferAttemptResult.Transfer)
        assertEquals(listOf(1L, 1L, 1L, 4L, 4L, 4L, 7L, 7L), observed)
        assertEquals(8L, fixture.repository.getAttempt(attempt.managedVideoDownloadId)?.partial?.bytesStored)
        assertEquals(7, fixture.stateFile.writeCount)
        assertEquals(setOf(attempt.managedVideoDownloadId), fixture.repository.loadState().activeAttemptsById.keys)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun pendingProgressFlushesAtDeadlineWithoutLaterCallback() = runTest {
        var readCount = 0
        var durableBytesAtDeadline: Long? = null
        var readDurableBytes: (() -> Long?)? = null
        val transport = object : ByteRangeTransferTransport {
            override fun open(url: String, startByte: Long) = ByteRangeTransferResponse(
                statusCode = 200,
                input = object : InputStream() {
                    override fun read(): Int {
                        val buffer = ByteArray(1)
                        return if (read(buffer, 0, 1) < 0) -1 else buffer[0].toInt() and 0xff
                    }

                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        readCount += 1
                        if (readCount <= 2) {
                            buffer[offset] = 'a'.code.toByte()
                            return 1
                        }
                        testScheduler.advanceTimeBy(1_000L)
                        testScheduler.runCurrent()
                        durableBytesAtDeadline = readDurableBytes?.invoke()
                        throw IOException("synthetic stop after deadline observation")
                    }
                },
                contentLength = 8L,
                contentRangeStart = null,
            )
        }
        val fixture = fixture(
            bufferSize = 1,
            monotonicMillis = { testScheduler.currentTime },
            transport = transport,
            checkpointDispatcher = StandardTestDispatcher(testScheduler),
        )
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        readDurableBytes = {
            fixture.repository.getAttempt(attempt.managedVideoDownloadId)?.partial?.bytesStored
        }

        fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L)

        assertEquals(2L, durableBytesAtDeadline)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun sameWindowProgressCoalescesToOneDeadlineFlushOfLatestCandidate() = runTest {
        val fixture = fixture(
            bufferSize = 1,
            monotonicMillis = { testScheduler.currentTime },
            checkpointDispatcher = StandardTestDispatcher(testScheduler),
        )
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        var durableAtDeadline: Long? = null
        var writesAtDeadline = -1

        val interrupted = runCatching {
            fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L,
                onProgress = { state ->
                    if (state.bytesTransferred == 4L) {
                        val writesBefore = fixture.stateFile.writeCount
                        testScheduler.advanceTimeBy(1_000L)
                        testScheduler.runCurrent()
                        durableAtDeadline = fixture.repository.getAttempt(attempt.managedVideoDownloadId)
                            ?.partial?.bytesStored
                        writesAtDeadline = fixture.stateFile.writeCount - writesBefore
                        error("synthetic stop after coalesced deadline")
                    }
                })
        }

        assertTrue(interrupted.isFailure)
        assertEquals(4L, durableAtDeadline)
        assertEquals(1, writesAtDeadline)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun timerCheckpointBeforeTerminalSettlementStillAllowsTerminalTruth() = runTest {
        val fixture = fixture(
            bufferSize = 1,
            monotonicMillis = { testScheduler.currentTime },
            checkpointDispatcher = StandardTestDispatcher(testScheduler),
        )
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        var timerCheckpointObserved = false

        val result = fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L,
            onProgress = { state ->
                if (state.bytesTransferred == 2L) {
                    val beforeDeadline = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
                    assertEquals(attempt.operationId, beforeDeadline.operationId)
                    assertEquals(VideoDownloadAttemptPhase.TransferInProgress, beforeDeadline.phase)
                    assertEquals(1L, beforeDeadline.partial?.bytesStored)
                    val writesBeforeDeadline = fixture.stateFile.writeCount

                    testScheduler.advanceTimeBy(1_000L)
                    testScheduler.runCurrent()

                    val timerCheckpoint = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
                    assertEquals(attempt.operationId, timerCheckpoint.operationId)
                    assertEquals(VideoDownloadAttemptPhase.TransferInProgress, timerCheckpoint.phase)
                    assertEquals(2L, timerCheckpoint.partial?.bytesStored)
                    assertEquals(writesBeforeDeadline + 1, fixture.stateFile.writeCount)
                    assertEquals(setOf(attempt.managedVideoDownloadId), fixture.repository.loadState().activeAttemptsById.keys)
                    assertTrue(fixture.repository.loadState().completedById.isEmpty())
                    timerCheckpointObserved = true
                }
            })

        assertTrue(timerCheckpointObserved)
        assertTrue(result is VideoDownloadTransferAttemptResult.Transfer)
        assertTrue((result as VideoDownloadTransferAttemptResult.Transfer).result is VideoDownloadTransferResult.BytesComplete)
        val terminal = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(attempt.operationId, terminal.operationId)
        assertEquals(VideoDownloadAttemptPhase.TransferBytesComplete, terminal.phase)
        assertEquals(8L, terminal.partial?.bytesStored)
        assertEquals(setOf(attempt.managedVideoDownloadId), fixture.repository.loadState().activeAttemptsById.keys)
        assertTrue(fixture.repository.loadState().completedById.isEmpty())
        val writesAfterTerminal = fixture.stateFile.writeCount

        testScheduler.advanceTimeBy(1_000L)
        testScheduler.runCurrent()

        assertEquals(terminal, fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(writesAfterTerminal, fixture.stateFile.writeCount)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun delayedCheckpointStartsNextWindowWithoutTerminalSettlement() = runTest {
        val fixture = fixture(
            bufferSize = 1,
            monotonicMillis = { testScheduler.currentTime },
            checkpointDispatcher = StandardTestDispatcher(testScheduler),
        )
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        var firstDeadlineBytes: Long? = null
        var secondDeadlineBytes: Long? = null

        val interrupted = runCatching {
            fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L,
                onProgress = { state ->
                    when (state.bytesTransferred) {
                        4L -> {
                            testScheduler.advanceTimeBy(1_000L)
                            testScheduler.runCurrent()
                            firstDeadlineBytes = fixture.repository.getAttempt(attempt.managedVideoDownloadId)
                                ?.partial?.bytesStored
                        }
                        7L -> {
                            testScheduler.advanceTimeBy(1_000L)
                            testScheduler.runCurrent()
                            secondDeadlineBytes = fixture.repository.getAttempt(attempt.managedVideoDownloadId)
                                ?.partial?.bytesStored
                            error("synthetic stop after second deadline")
                        }
                    }
                })
        }

        assertTrue(interrupted.isFailure)
        assertEquals(4L, firstDeadlineBytes)
        assertEquals(7L, secondDeadlineBytes)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun terminalSettlementBeforePendingDeadlinePreventsDelayedOverwrite() = runTest {
        val fixture = fixture(
            bufferSize = 1,
            monotonicMillis = { testScheduler.currentTime },
            checkpointDispatcher = StandardTestDispatcher(testScheduler),
        )
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)

        val result = fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L)
        assertTrue(result is VideoDownloadTransferAttemptResult.Transfer)
        val terminal = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        val writesAfterTerminal = fixture.stateFile.writeCount

        testScheduler.advanceTimeBy(1_000L)
        testScheduler.runCurrent()

        val afterDeadline = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.TransferBytesComplete, terminal.phase)
        assertEquals(8L, terminal.partial?.bytesStored)
        assertEquals(terminal, afterDeadline)
        assertEquals(writesAfterTerminal, fixture.stateFile.writeCount)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun pauseSettlementBeforePendingDeadlineRemainsFinal() = runTest {
        val fixture = fixture(
            bufferSize = 1,
            monotonicMillis = { testScheduler.currentTime },
            checkpointDispatcher = StandardTestDispatcher(testScheduler),
        )
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val pauseRequested = AtomicBoolean(false)

        val result = fixture.coordinator.execute(
            attempt.managedVideoDownloadId,
            rendition(),
            2L,
            command = { if (pauseRequested.get()) ByteTransferCommand.Pause else ByteTransferCommand.Continue },
            onProgress = { state ->
                if (state.bytesTransferred == 2L) {
                    pauseRequested.set(true)
                    fixture.coordinator.pause(attempt.managedVideoDownloadId, 3L)
                }
            },
        )
        assertTrue(result is VideoDownloadTransferAttemptResult.Transfer)
        val paused = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        val writesAfterPause = fixture.stateFile.writeCount

        testScheduler.advanceTimeBy(1_000L)
        testScheduler.runCurrent()

        val afterDeadline = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.Paused, paused.phase)
        assertEquals(2L, paused.partial?.bytesStored)
        assertEquals(paused, afterDeadline)
        assertEquals(writesAfterPause, fixture.stateFile.writeCount)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun processDeathAfterDelayedCheckpointTruncatesOnlyBytesAfterThatCheckpoint() = runTest {
        val fixture = fixture(
            bufferSize = 1,
            monotonicMillis = { testScheduler.currentTime },
            checkpointDispatcher = StandardTestDispatcher(testScheduler),
        )
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)

        val interrupted = runCatching {
            fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L,
                onProgress = { state ->
                    if (state.bytesTransferred == 4L) {
                        testScheduler.advanceTimeBy(1_000L)
                        testScheduler.runCurrent()
                        assertEquals(4L, fixture.repository.getAttempt(attempt.managedVideoDownloadId)
                            ?.partial?.bytesStored)
                    }
                    if (state.bytesTransferred == 6L) error("synthetic process death after delayed checkpoint")
                })
        }

        assertTrue(interrupted.isFailure)
        assertEquals(4L, fixture.repository.getAttempt(attempt.managedVideoDownloadId)?.partial?.bytesStored)
        assertEquals(6L, File(attempt.partialPath).length())
        val reconstructed = VideoDownloadLifecycleCoordinator(
            AtomicFileVideoDownloadRepository(fixture.stateFile),
            VideoDownloadStorageLayout(fixture.root),
            successfulSourceRepository(),
            VideoDownloadTransferEngine(),
        )
        val recovered = reconstructed.reconcile(attempt.managedVideoDownloadId, 3L)
        assertEquals(attempt.operationId, recovered?.operationId)
        assertEquals(4L, recovered?.partial?.bytesStored)
        assertEquals(4L, File(attempt.partialPath).length())
        assertEquals(VideoDownloadAttemptPhase.Ready, recovered?.phase)
    }

    @Test
    fun recoverableReadFailureSettlesLatestPhysicalBytesWithoutWaitingForCadence() = runBlocking {
        val transport = object : ByteRangeTransferTransport {
            override fun open(url: String, startByte: Long) = ByteRangeTransferResponse(
                statusCode = 200,
                input = object : InputStream() {
                    private var emitted = 0
                    override fun read(): Int = if (emitted++ < 3) 'a'.code else throw IOException("read failed")
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        buffer[offset] = read().toByte()
                        return 1
                    }
                },
                contentLength = 8L,
                contentRangeStart = null,
            )
        }
        val fixture = fixture(bufferSize = 1, monotonicMillis = { 0L }, transport = transport)
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val result = fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L)

        assertTrue(result is VideoDownloadTransferAttemptResult.Transfer)
        val failure = (result as VideoDownloadTransferAttemptResult.Transfer).result
        assertTrue(failure is VideoDownloadTransferResult.Failed)
        assertTrue((failure as VideoDownloadTransferResult.Failed).failure is VideoDownloadTransferFailure.Network)
        val durable = fixture.repository.getAttempt(attempt.managedVideoDownloadId)
        assertEquals(VideoDownloadAttemptPhase.Ready, durable?.phase)
        assertEquals(3L, durable?.partial?.bytesStored)
        assertEquals(3L, File(attempt.partialPath).length())
        assertEquals(attempt.operationId, durable?.operationId)
    }

    @Test
    fun reconcileTruncatesOnlyBytesAfterLatestRealProgressCheckpoint() = runBlocking {
        var clock = 0L
        val fixture = fixture(bufferSize = 1, monotonicMillis = { clock })
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)

        val interrupted = runCatching {
            fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L,
                onProgress = { state ->
                    if (state.bytesTransferred == 3L) clock = 1_000L
                    if (state.bytesTransferred == 6L) error("synthetic process death")
                })
        }

        assertTrue(interrupted.isFailure)
        assertEquals(4L, fixture.repository.getAttempt(attempt.managedVideoDownloadId)?.partial?.bytesStored)
        assertEquals(6L, File(attempt.partialPath).length())
        val reconstructed = VideoDownloadLifecycleCoordinator(
            AtomicFileVideoDownloadRepository(fixture.stateFile),
            VideoDownloadStorageLayout(fixture.root),
            successfulSourceRepository(),
            VideoDownloadTransferEngine(),
        )
        val recovered = reconstructed.reconcile(attempt.managedVideoDownloadId, 3L)
        assertEquals(attempt.operationId, recovered?.operationId)
        assertEquals(4L, recovered?.partial?.bytesStored)
        assertEquals(4L, File(attempt.partialPath).length())
        assertEquals(VideoDownloadAttemptPhase.Ready, recovered?.phase)
    }

    @Test
    fun lateProgressDoesNotResurrectPausedAttempt() = runBlocking {
        val fixture = fixture(bufferSize = 1)
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val result = fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L,
            onProgress = { state ->
                if (state.bytesTransferred == 1L) fixture.coordinator.pause(attempt.managedVideoDownloadId, 3L)
            })

        assertEquals(VideoDownloadTransferAttemptResult.Superseded, result)
        val durable = fixture.repository.getAttempt(attempt.managedVideoDownloadId)
        assertEquals(VideoDownloadAttemptPhase.Paused, durable?.phase)
        assertEquals(1L, durable?.partial?.bytesStored)
        assertEquals(attempt.operationId, durable?.operationId)
    }

    @Test
    fun lateOldTransferCannotAdvanceReplacementOperationAtSameManagedIdentity() = runBlocking {
        val fixture = fixture(bufferSize = 1)
        val old = fixture.coordinator.admit(rendition(), presentation(), 1L)
        var replacementId: VideoDownloadOperationId? = null
        val result = fixture.coordinator.execute(old.managedVideoDownloadId, rendition(), 2L,
            onProgress = { state ->
                if (state.bytesTransferred == 1L) {
                    val current = requireNotNull(fixture.repository.getAttempt(old.managedVideoDownloadId))
                    assertTrue(fixture.repository.removeAttemptIfCurrent(current))
                    val replacement = current.copy(
                        operationId = VideoDownloadOperationId.new(),
                        phase = VideoDownloadAttemptPhase.Paused,
                    )
                    replacementId = replacement.operationId
                    fixture.repository.putAttempt(replacement)
                }
            })

        assertEquals(VideoDownloadTransferAttemptResult.Superseded, result)
        val survivor = fixture.repository.getAttempt(old.managedVideoDownloadId)
        assertEquals(replacementId, survivor?.operationId)
        assertEquals(1L, survivor?.partial?.bytesStored)
        assertEquals(VideoDownloadAttemptPhase.Paused, survivor?.phase)
        assertEquals(VideoDownloadOperationSnapshot.Missing, fixture.repository.getOperationSnapshot(old.operationId))
    }

    @Test
    fun stalePausedSettlementCannotRegressNewerPausedCheckpoint() {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("ab")
        }
        fixture.repository.putAttempt(attempt.copy(
            phase = VideoDownloadAttemptPhase.Paused,
            partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 2L),
        ))
        val olderState = VideoDownloadTransferState(
            attempt.identity, 1L, 8L,
            VideoDownloadPartialDescriptor(attempt.identity, 8L, 1L),
        )
        val result = fixture.coordinator.persistTransferResult(
            attempt.copy(phase = VideoDownloadAttemptPhase.TransferInProgress),
            partialFile,
            VideoDownloadTransferResult.Paused(olderState),
            3L,
        )

        assertEquals(VideoDownloadTransferAttemptResult.Superseded, result)
        val durable = fixture.repository.getAttempt(attempt.managedVideoDownloadId)
        assertEquals(VideoDownloadAttemptPhase.Paused, durable?.phase)
        assertEquals(2L, durable?.partial?.bytesStored)
        assertEquals(attempt.operationId, durable?.operationId)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun visibleManagerNextRefreshReadsRealLifecycleDurableProgress() = runTest {
        val secondReadEntered = CountDownLatch(1)
        val releaseSecondRead = CountDownLatch(1)
        val pauseRequested = AtomicBoolean(false)
        val transport = object : ByteRangeTransferTransport {
            override fun open(url: String, startByte: Long) = ByteRangeTransferResponse(
                statusCode = 200,
                input = object : InputStream() {
                    private var first = true
                    override fun read(): Int {
                        val buffer = ByteArray(1)
                        return if (read(buffer, 0, 1) < 0) -1 else buffer[0].toInt() and 0xff
                    }
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        if (first) {
                            first = false
                            buffer[offset] = 'a'.code.toByte()
                            return 1
                        }
                        secondReadEntered.countDown()
                        check(releaseSecondRead.await(3, TimeUnit.SECONDS))
                        return -1
                    }
                },
                contentLength = 8L,
                contentRangeStart = null,
            )
        }
        val fixture = fixture(transport = transport, bufferSize = 1)
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val owner = VideoDownloadLibraryOwner(
            RepositoryVideoDownloadLibraryRuntime(fixture.repository),
            VideoDownloadLibraryProjector { error("No completed asset expected") },
            ioDispatcher = Dispatchers.Unconfined,
        )
        owner.refresh()
        owner.startVisibleRefresh(backgroundScope)
        runCurrent()
        val execution = async(Dispatchers.IO) {
            fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L,
                command = { if (pauseRequested.get()) ByteTransferCommand.Pause else ByteTransferCommand.Continue })
        }
        try {
            check(secondReadEntered.await(3, TimeUnit.SECONDS))
            assertEquals(1L, fixture.repository.getAttempt(attempt.managedVideoDownloadId)?.partial?.bytesStored)
            advanceTimeBy(1_500L)
            runCurrent()
            val row = (owner.state as VideoDownloadLibraryState.Content).activeRows.single()
            assertEquals(attempt.operationId, row.operationId)
            assertEquals(VideoDownloadAttemptPhase.TransferInProgress, row.phase)
            assertEquals(1L, row.bytesStored)
            assertEquals(1f / 8f, row.fraction)
        } finally {
            pauseRequested.set(true)
            releaseSecondRead.countDown()
            owner.stopVisibleRefresh()
            execution.await()
        }
    }

    @Test
    fun sourceResolutionFailureIsPersistedAsRetryableDurableState() = runBlocking {
        val fixture = fixture(
            sourceRepository = VideoSourceRepository {
                VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
            },
        )
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)

        val result = fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L)

        assertTrue(result is VideoDownloadTransferAttemptResult.SourceFailure)
        val stored = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.FailedSource, stored.phase)
        assertNull(stored.partial)
        assertTrue(stored.failureDetail?.isNotBlank() == true)
    }

    @Test
    fun pausePersistsVerifiedCheckpointAndSurvivesRepositoryReload() = runBlocking {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        fixture.coordinator.execute(
            attempt.managedVideoDownloadId,
            rendition(),
            2L,
            command = { ByteTransferCommand.Pause },
        )

        val reopened = AtomicFileVideoDownloadRepository(fixture.stateFile)
            .getAttempt(attempt.managedVideoDownloadId)
        assertEquals(VideoDownloadAttemptPhase.Paused, reopened?.phase)
        assertEquals(4L, reopened?.partial?.bytesStored)
        assertEquals(4L, partialFile.length())
    }

    @Test
    fun cancelRemovesAttemptOnlyAfterOwnedPartialCleanupSucceeds() = runBlocking {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        fixture.coordinator.execute(
            attempt.managedVideoDownloadId,
            rendition(),
            2L,
            command = { ByteTransferCommand.Cancel },
        )

        assertNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        assertFalse(partialFile.exists())
    }

    @Test
    fun cancelCleanupFailureRetainsCleanupRequiredDurableTruth() = runBlocking {
        val fixture = fixture(partialStore = FailingDeletePartialStore)
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        fixture.coordinator.execute(
            attempt.managedVideoDownloadId,
            rendition(),
            2L,
            command = { ByteTransferCommand.Cancel },
        )

        val stored = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.CleanupRequired, stored.phase)
        assertEquals(4L, stored.partial?.bytesStored)
        assertTrue(partialFile.exists())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cancelRetriesAfterRealDelayedProgressCheckpointWinsItsStaleCas() = runTest {
        var interleavingRepository: InterleavingCancellationRepository? = null
        val fixture = fixture(
            bufferSize = 1,
            monotonicMillis = { testScheduler.currentTime },
            checkpointDispatcher = StandardTestDispatcher(testScheduler),
            repositoryDecorator = { delegate ->
                InterleavingCancellationRepository(delegate).also { interleavingRepository = it }
            },
        )
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val gate = requireNotNull(interleavingRepository)
        var staleCasLost = false
        var refinedCasWon = false
        var checkpointAtConflict: VideoDownloadAttempt? = null
        var cancellation: VideoDownloadCancellationResult? = null
        gate.beforeCancelCas = { expected ->
            assertEquals(attempt.operationId, expected.operationId)
            assertEquals(VideoDownloadAttemptPhase.TransferInProgress, expected.phase)
            assertEquals(1L, expected.partial?.bytesStored)
            testScheduler.advanceTimeBy(1_000L)
            testScheduler.runCurrent()
            checkpointAtConflict = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
            assertEquals(2L, checkpointAtConflict?.partial?.bytesStored)
        }
        gate.afterCancelCas = { expected, replaced ->
            if (expected.partial?.bytesStored == 1L) staleCasLost = !replaced
            if (expected.partial?.bytesStored == 2L) refinedCasWon = replaced
        }

        val interrupted = runCatching {
            fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L,
                onProgress = { state ->
                    if (state.bytesTransferred == 2L) {
                        cancellation = fixture.coordinator.cancel(attempt.managedVideoDownloadId, 3L)
                        error("synthetic stop after cancellation")
                    }
                })
        }

        assertTrue(interrupted.isFailure)
        assertTrue(staleCasLost)
        assertTrue(refinedCasWon)
        val refined = requireNotNull(checkpointAtConflict)
        assertEquals(attempt.operationId, refined.operationId)
        assertEquals(attempt.managedVideoDownloadId, refined.managedVideoDownloadId)
        assertEquals(attempt.identity, refined.identity)
        assertEquals(attempt.partialPath, refined.partialPath)
        assertEquals(VideoDownloadAttemptPhase.TransferInProgress, refined.phase)
        assertTrue(cancellation is VideoDownloadCancellationResult.Cancelled ||
            cancellation is VideoDownloadCancellationResult.CleanupRequired)
        val afterCancel = fixture.repository.getOperationSnapshot(attempt.operationId)
        assertTrue(afterCancel == VideoDownloadOperationSnapshot.Missing ||
            (afterCancel as? VideoDownloadOperationSnapshot.Active)?.attempt?.phase ==
                VideoDownloadAttemptPhase.CleanupRequired)
        if (afterCancel is VideoDownloadOperationSnapshot.Active) {
            assertEquals(2L, afterCancel.attempt.partial?.bytesStored)
        }
        testScheduler.advanceTimeBy(1_000L)
        testScheduler.runCurrent()
        assertEquals(afterCancel, fixture.repository.getOperationSnapshot(attempt.operationId))
        if (afterCancel is VideoDownloadOperationSnapshot.Active) {
            assertEquals(VideoDownloadCancellationResult.Cancelled,
                fixture.coordinator.cancel(attempt.managedVideoDownloadId, 4L))
        }
        assertEquals(VideoDownloadOperationSnapshot.Missing,
            fixture.repository.getOperationSnapshot(attempt.operationId))
        assertFalse(File(attempt.partialPath).exists())
    }

    @Test
    fun cancelConflictDoesNotOverwriteNewerTerminalTruth() {
        var interleavingRepository: InterleavingCancellationRepository? = null
        val fixture = fixture(repositoryDecorator = { delegate ->
            InterleavingCancellationRepository(delegate).also { interleavingRepository = it }
        })
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val transferring = attempt.copy(
            phase = VideoDownloadAttemptPhase.TransferInProgress,
            partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 1L),
        )
        fixture.repository.putAttempt(transferring)
        val failed = transferring.copy(phase = VideoDownloadAttemptPhase.FailedTransfer,
            failureDetail = "newer transfer failure")
        val gate = requireNotNull(interleavingRepository)
        gate.beforeCancelCas = { expected ->
            assertEquals(transferring, expected)
            assertTrue(fixture.repository.replaceAttemptIfCurrent(transferring, failed))
        }

        val result = fixture.coordinator.cancel(attempt.managedVideoDownloadId, 2L)

        assertEquals(VideoDownloadCancellationResult.NotFound, result)
        assertEquals(failed, fixture.repository.getAttempt(attempt.managedVideoDownloadId))
    }

    @Test
    fun reconcileNeverPromotesPhysicalBytesBeyondDurableVerifiedOffset() {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcdef")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        val reconciled = requireNotNull(fixture.coordinator.reconcile(attempt.managedVideoDownloadId, 2L))

        assertEquals(4L, reconciled.partial?.bytesStored)
        assertEquals(4L, partialFile.length())
        assertEquals(VideoDownloadAttemptPhase.Ready, reconciled.phase)
    }

    @Test
    fun reconcileShorterOrMissingPartialFailsClosedWithoutResumableBytes() {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("ab")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        val shorter = requireNotNull(fixture.coordinator.reconcile(attempt.managedVideoDownloadId, 2L))
        assertNull(shorter.partial)
        assertEquals(VideoDownloadAttemptPhase.FailedTransfer, shorter.phase)
        assertFalse(partialFile.exists())

        val second = fixture.coordinator.admit(rendition(providerHash = "hash-b"), presentation(), 3L)
        fixture.repository.putAttempt(
            second.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(second.identity, 8L, 4L),
            ),
        )
        val missing = requireNotNull(fixture.coordinator.reconcile(second.managedVideoDownloadId, 4L))
        assertNull(missing.partial)
        assertEquals(VideoDownloadAttemptPhase.FailedTransfer, missing.phase)
    }

    @Test
    fun staleTransferringReloadConvergesToReadyWhenVerifiedPartialMatches() {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        val reconciled = requireNotNull(fixture.coordinator.reconcile(attempt.managedVideoDownloadId, 2L))

        assertEquals(VideoDownloadAttemptPhase.Ready, reconciled.phase)
        assertEquals(4L, reconciled.partial?.bytesStored)
        assertEquals(4L, partialFile.length())
    }

    @Test
    fun activePublicationOwnershipCannotBeOverwrittenByTransferExecution() = runBlocking {
        var resolutionCount = 0
        val fixture = fixture(
            sourceRepository = VideoSourceRepository {
                resolutionCount += 1
                VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
            },
        )
        val admitted = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val owned = VideoOwnedMediaStoreAsset(
            volumeName = "external_primary",
            mediaStoreId = 42L,
            contentUri = "content://media/external_primary/video/media/42",
        )
        val pending = admitted.copy(
            phase = VideoDownloadAttemptPhase.MediaStorePending,
            publicationIntent = VideoDownloadPublicationIntent(
                managedVideoDownloadId = admitted.managedVideoDownloadId,
                publicationToken = "0123456789abcdef0123456789abcdef",
                collectionUri = VIDEO_DOWNLOAD_MEDIASTORE_COLLECTION_URI,
                volumeName = VIDEO_DOWNLOAD_MEDIASTORE_VOLUME_NAME,
                relativePath = VIDEO_DOWNLOAD_MEDIASTORE_RELATIVE_PATH,
                pendingDisplayName = ".samoyed_pending_0123456789abcdef0123456789abcdef.mp4",
                finalDisplayName = "Lifecycle MV.mp4",
                containerFamily = "mp4",
                extension = "mp4",
                mimeType = "video/mp4",
                presentation = admitted.presentation,
                expectedTotalBytes = requireNotNull(admitted.identity.expectedTotalBytes),
            ),
            ownedMediaStoreAsset = owned,
        )
        fixture.repository.putAttempt(pending)

        val result = fixture.coordinator.execute(admitted.managedVideoDownloadId, rendition(), 2L)

        assertTrue(result is VideoDownloadTransferAttemptResult.InvalidResolvedSource)
        assertEquals(0, resolutionCount)
        assertEquals(pending, fixture.repository.getAttempt(admitted.managedVideoDownloadId))
    }

    @Test
    fun transferBytesCompleteCannotBeReenteredThroughLowerLevelTransferExecution() = runBlocking {
        var resolutionCount = 0
        val fixture = fixture(
            sourceRepository = VideoSourceRepository { requested ->
                resolutionCount += 1
                successfulSourceRepository().resolve(requested)
            },
        )
        val admitted = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(admitted.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcdefgh")
        }
        val bytesComplete = admitted.copy(
            phase = VideoDownloadAttemptPhase.TransferBytesComplete,
            partial = VideoDownloadPartialDescriptor(admitted.identity, 8L, 8L),
        )
        fixture.repository.putAttempt(bytesComplete)

        val result = fixture.coordinator.execute(admitted.managedVideoDownloadId, rendition(), 2L)

        assertTrue(result is VideoDownloadTransferAttemptResult.InvalidResolvedSource)
        assertEquals(0, resolutionCount)
        assertEquals(bytesComplete, fixture.repository.getAttempt(admitted.managedVideoDownloadId))
        assertEquals(8L, partialFile.length())
    }

    @Test
    fun resolvedExpectedTotalRekeysUnknownIdentityThroughExistingReplaceAttemptPath() = runBlocking {
        val fixture = fixture()
        val unresolvedRendition = rendition(filesize = null)
        val admitted = fixture.coordinator.admit(unresolvedRendition, presentation(), 1L)
        val oldPartial = File(admitted.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            admitted.copy(
                phase = VideoDownloadAttemptPhase.Ready,
                partial = VideoDownloadPartialDescriptor(admitted.identity, expectedTotalBytes = null, bytesStored = 4L),
            ),
        )

        val result = fixture.coordinator.execute(admitted.managedVideoDownloadId, unresolvedRendition, 2L)

        assertTrue(result is VideoDownloadTransferAttemptResult.Transfer)
        val resolvedIdentity = VideoDownloadIdentity.from(
            unresolvedRendition.copy(containerFamily = "mp4"),
            expectedTotalBytes = 8L,
        )
        assertNotEquals(admitted.managedVideoDownloadId, resolvedIdentity.managedVideoDownloadId)
        assertNull(fixture.repository.getAttempt(admitted.managedVideoDownloadId))
        assertFalse(oldPartial.exists())
        val migrated = requireNotNull(fixture.repository.getAttempt(resolvedIdentity.managedVideoDownloadId))
        assertEquals(admitted.operationId, migrated.operationId)
        assertEquals(resolvedIdentity, migrated.identity)
        assertEquals(VideoDownloadAttemptPhase.TransferBytesComplete, migrated.phase)
        assertEquals(resolvedIdentity.managedVideoDownloadId, File(migrated.partialPath).nameWithoutExtension)
        assertEquals(setOf(resolvedIdentity.managedVideoDownloadId), fixture.repository.loadState().activeAttemptsById.keys)
    }

    @Test
    fun failedDurableRekeyPreservesOldVerifiedBytesAndRetryMovesExactCheckpoint() = runBlocking {
        val fixture = fixture()
        val unresolved = rendition(filesize = null, containerFamily = null)
        val admitted = fixture.coordinator.admit(unresolved, presentation(), 1L)
        val oldPartial = File(admitted.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            admitted.copy(
                partial = VideoDownloadPartialDescriptor(admitted.identity, null, 4L),
            ),
        )
        fixture.stateFile.failOnWriteNumber = fixture.stateFile.writeCount + 2

        val failed = runCatching {
            fixture.coordinator.execute(
                admitted.managedVideoDownloadId,
                unresolved,
                2L,
                command = { ByteTransferCommand.Pause },
            )
        }

        assertTrue(failed.exceptionOrNull() is VideoDownloadStorageException)
        val reopenedAfterFailure = AtomicFileVideoDownloadRepository(fixture.stateFile)
        val reopenedCoordinator = VideoDownloadLifecycleCoordinator(
            repository = reopenedAfterFailure,
            storageLayout = VideoDownloadStorageLayout(fixture.root),
            sourceRepository = successfulSourceRepository(),
            transferEngine = VideoDownloadTransferEngine(
                object : ByteRangeTransferTransport {
                    override fun open(url: String, startByte: Long): ByteRangeTransferResponse =
                        response(
                            status = if (startByte == 0L) 200 else 206,
                            body = if (startByte == 0L) "abcdefgh" else "efgh",
                            contentLength = if (startByte == 0L) 8L else 4L,
                            rangeStart = startByte.takeIf { it > 0L },
                            rangeEnd = 7L.takeIf { startByte > 0L },
                            rangeTotal = 8L.takeIf { startByte > 0L },
                        )
                },
            ),
        )
        val oldTruth = requireNotNull(reopenedAfterFailure.getAttemptByOperationId(admitted.operationId))
        assertEquals(admitted.managedVideoDownloadId, oldTruth.managedVideoDownloadId)
        assertEquals(4L, oldTruth.partial?.bytesStored)
        assertEquals("abcd", oldPartial.readText())

        fixture.stateFile.failOnWriteNumber = null
        val recovered = requireNotNull(reopenedCoordinator.reconcile(admitted.managedVideoDownloadId, 3L))
        assertEquals(VideoDownloadAttemptPhase.Ready, recovered.phase)
        assertEquals(4L, recovered.partial?.bytesStored)
        val retry = reopenedCoordinator.execute(
            admitted.managedVideoDownloadId,
            unresolved,
            4L,
            command = { ByteTransferCommand.Pause },
        )
        assertTrue(retry is VideoDownloadTransferAttemptResult.Transfer)

        val resolvedIdentity = VideoDownloadIdentity.from(
            unresolved.copy(containerFamily = "mp4"),
            expectedTotalBytes = 8L,
        )
        val reopenedAfterRetry = AtomicFileVideoDownloadRepository(fixture.stateFile)
        assertNull(reopenedAfterRetry.getAttempt(admitted.managedVideoDownloadId))
        val migrated = requireNotNull(reopenedAfterRetry.getAttempt(resolvedIdentity.managedVideoDownloadId))
        assertEquals(admitted.operationId, migrated.operationId)
        assertEquals(VideoDownloadAttemptPhase.Paused, migrated.phase)
        assertEquals(4L, migrated.partial?.bytesStored)
        assertEquals("abcd", File(migrated.partialPath).readText())
        assertFalse(oldPartial.exists())
    }

    @Test
    fun existingPreparedTargetFailsClosedWithoutChangingM1OrTargetBytes() = runBlocking {
        val fixture = fixture()
        val unresolved = rendition(filesize = null, containerFamily = null)
        val admitted = fixture.coordinator.admit(unresolved, presentation(), 1L)
        val oldPartial = File(admitted.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            admitted.copy(partial = VideoDownloadPartialDescriptor(admitted.identity, null, 4L)),
        )
        val resolvedIdentity = VideoDownloadIdentity.from(
            unresolved.copy(containerFamily = "mp4"),
            expectedTotalBytes = 8L,
        )
        val target = VideoDownloadStorageLayout(fixture.root).partialFile(resolvedIdentity.managedVideoDownloadId).apply {
            parentFile?.mkdirs()
            writeText("foreign-m2")
        }

        val result = fixture.coordinator.execute(
            admitted.managedVideoDownloadId,
            unresolved,
            2L,
            command = { ByteTransferCommand.Pause },
        )

        assertTrue(result is VideoDownloadTransferAttemptResult.InvalidResolvedSource)
        val current = requireNotNull(fixture.repository.getAttemptByOperationId(admitted.operationId))
        assertEquals(admitted.managedVideoDownloadId, current.managedVideoDownloadId)
        assertEquals(VideoDownloadAttemptPhase.Resolving, current.phase)
        assertEquals(4L, current.partial?.bytesStored)
        assertEquals("abcd", oldPartial.readText())
        assertEquals("foreign-m2", target.readText())
        assertNull(fixture.repository.getAttempt(resolvedIdentity.managedVideoDownloadId))
    }

    @Test
    fun successfulRekeyRetainsNewTruthWhenOldPhysicalCleanupFails() = runBlocking {
        val partialStore = SelectiveFailDeletePartialStore()
        val fixture = fixture(partialStore = partialStore)
        val unresolved = rendition(filesize = null, containerFamily = null)
        val admitted = fixture.coordinator.admit(unresolved, presentation(), 1L)
        val oldPartial = File(admitted.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        partialStore.failDeletePath = oldPartial.absolutePath
        fixture.repository.putAttempt(
            admitted.copy(partial = VideoDownloadPartialDescriptor(admitted.identity, null, 4L)),
        )

        val result = fixture.coordinator.execute(
            admitted.managedVideoDownloadId,
            unresolved,
            2L,
            command = { ByteTransferCommand.Pause },
        )

        assertTrue(result is VideoDownloadTransferAttemptResult.Transfer)
        val snapshot = fixture.repository.getOperationSnapshot(admitted.operationId)
        assertTrue(snapshot is VideoDownloadOperationSnapshot.Active)
        val migrated = (snapshot as VideoDownloadOperationSnapshot.Active).attempt
        assertNotEquals(admitted.managedVideoDownloadId, migrated.managedVideoDownloadId)
        assertEquals(VideoDownloadAttemptPhase.Paused, migrated.phase)
        assertEquals("abcd", File(migrated.partialPath).readText())
        assertTrue(oldPartial.exists())
        assertNull(fixture.repository.getAttempt(admitted.managedVideoDownloadId))
        assertEquals(setOf(migrated.managedVideoDownloadId), fixture.repository.loadState().activeAttemptsById.keys)
    }

    private fun fixture(
        sourceRepository: VideoSourceRepository = successfulSourceRepository(),
        partialStore: VideoDownloadPartialStore = SystemVideoDownloadPartialStore,
        bufferSize: Int = DEFAULT_BUFFER_SIZE,
        monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000L },
        transport: ByteRangeTransferTransport? = null,
        checkpointDispatcher: CoroutineDispatcher = Dispatchers.IO,
        repositoryDecorator: (VideoDownloadRepository) -> VideoDownloadRepository = { it },
    ): Fixture {
        val root = Files.createTempDirectory("video-download-lifecycle").toFile().apply { deleteOnExit() }
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val coordinator = VideoDownloadLifecycleCoordinator(
            repository = repositoryDecorator(repository),
            storageLayout = VideoDownloadStorageLayout(root),
            sourceRepository = sourceRepository,
            transferEngine = VideoDownloadTransferEngine(
                transport ?: object : ByteRangeTransferTransport {
                    override fun open(url: String, startByte: Long): ByteRangeTransferResponse =
                        response(
                            status = if (startByte == 0L) 200 else 206,
                            body = if (startByte == 0L) "abcdefgh" else "efgh",
                            contentLength = if (startByte == 0L) 8L else 4L,
                            rangeStart = startByte.takeIf { it > 0L },
                            rangeEnd = 7L.takeIf { startByte > 0L },
                            rangeTotal = 8L.takeIf { startByte > 0L },
                        )
                },
                bufferSize = bufferSize,
            ),
            partialStore = partialStore,
            monotonicMillis = monotonicMillis,
            checkpointDispatcher = checkpointDispatcher,
        )
        return Fixture(root, stateFile, repository, coordinator)
    }

    private fun successfulSourceRepository() = VideoSourceRepository { requested ->
        VideoSourceResolutionResult.Success(
            ResolvedVideoSource(
                videoRef = requested.videoRef,
                rendition = requested,
                primaryUrl = "https://cdn.example/v.mp4",
                backupUrls = emptyList(),
                expectedFileSize = 8L,
                containerFamily = "mp4",
            ),
        )
    }

    private fun presentation() = VideoDownloadPresentation("Lifecycle MV", 120_000L)

    private fun rendition(
        providerHash: String = "hash-a",
        containerFamily: String? = "mp4",
        filesize: Long? = 8L,
    ) = VideoRendition(
        videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "video-$providerHash"),
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "hd",
        width = 1280,
        height = 720,
        bitrate = 1_000_000L,
        filesize = filesize,
        providerHash = providerHash,
        containerFamily = containerFamily,
    )

    private fun response(
        status: Int,
        body: String,
        contentLength: Long?,
        rangeStart: Long? = null,
        rangeEnd: Long? = null,
        rangeTotal: Long? = null,
    ) = ByteRangeTransferResponse(
        statusCode = status,
        input = ByteArrayInputStream(body.toByteArray()),
        contentLength = contentLength,
        contentRangeStart = rangeStart,
        contentRangeEnd = rangeEnd,
        contentRangeTotal = rangeTotal,
    )

    private data class Fixture(
        val root: File,
        val stateFile: MemoryVideoDownloadStateFile,
        val repository: AtomicFileVideoDownloadRepository,
        val coordinator: VideoDownloadLifecycleCoordinator,
    )

    private class InterleavingCancellationRepository(
        private val delegate: VideoDownloadRepository,
    ) : VideoDownloadRepository by delegate {
        var beforeCancelCas: ((VideoDownloadAttempt) -> Unit)? = null
        var afterCancelCas: ((VideoDownloadAttempt, Boolean) -> Unit)? = null

        override fun replaceAttemptIfCurrent(expected: VideoDownloadAttempt, attempt: VideoDownloadAttempt): Boolean {
            if (attempt.phase == VideoDownloadAttemptPhase.CleanupRequired &&
                expected.phase == VideoDownloadAttemptPhase.TransferInProgress
            ) {
                beforeCancelCas?.also { hook ->
                    beforeCancelCas = null
                    hook(expected)
                }
            }
            val replaced = delegate.replaceAttemptIfCurrent(expected, attempt)
            if (attempt.phase == VideoDownloadAttemptPhase.CleanupRequired) afterCancelCas?.invoke(expected, replaced)
            return replaced
        }
    }

    private object FailingDeletePartialStore : VideoDownloadPartialStore by SystemVideoDownloadPartialStore {
        override fun delete(file: File): Boolean = false
    }

    private class SelectiveFailDeletePartialStore : VideoDownloadPartialStore by SystemVideoDownloadPartialStore {
        var failDeletePath: String? = null

        override fun delete(file: File): Boolean =
            if (file.absolutePath == failDeletePath) false else SystemVideoDownloadPartialStore.delete(file)
    }
}
