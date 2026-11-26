package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSourceOpenRecoveryTest {
    @Test
    fun playAfterMidstreamErrorRestoresResolvedOccurrences() = runBlocking {
        for (backend in listOf(KugouBackend.STANDARD, KugouBackend.LITE)) {
            Harness().use { h ->
                val engine = RecoveryEngine()
                val registry = DeferredRemoteMediaSourceRegistry()
                val coordinator = ServicePlaybackCoordinator(
                    engine = engine,
                    remoteSourceStateMachine = h.owner,
                    remoteMaterializationRegistry = registry,
                )
                try {
                    val entry = liteEntry("interrupted-$backend").let {
                        it.copy(remoteBinding = checkNotNull(it.remoteBinding).copy(provenance = KugouBackendProvenance.Known(backend)))
                    }
                    assertTrue(coordinator.replaceQueue(listOf(entry, liteEntry("next")), 0, true))
                    val playingQueue = coordinator.snapshot.queueEntries
                    val id = playingQueue.first().occurrenceId
                    val source = if (backend == KugouBackend.LITE) guardedSuccess("interrupted")
                    else RemotePlaybackSourceResult.Success(RemotePlayableSource("https://media.test/interrupted.mp3", AudioQuality.HighQuality))
                    h.repository.calls.single().result.complete(source)
                    yield()
                    engine.reportPosition(24_000L)
                    engine.reportMidstreamError()
                    assertTrue(h.owner.stateFor(id) is RemotePlaybackSourceState.Resolved)

                    coordinator.onPlayRequested()

                    assertEquals(1L, registry.generationFor(id))
                    assertEquals(playingQueue, coordinator.snapshot.queueEntries)
                    assertEquals(id, coordinator.snapshot.currentOccurrence?.occurrenceId)
                    assertEquals(24_000L, engine.positionMs)
                    assertTrue(engine.playIntent)
                    assertEquals(if (backend == KugouBackend.LITE) 2 else 1, h.repository.calls.size)
                } finally {
                    coordinator.release()
                }
            }
        }
    }

    @Test
    fun automaticRecoveryUsesOneBudgetUntilPlaybackProgressAndManualPlayStillWorks() = runBlocking {
        withInterruptedLite { h, coordinator, engine, registry, id, post ->
            assertEquals(1, h.repository.calls.size)
            assertEquals(1, post.size)
            post.single().invoke() // Network became usable before the failed state was published.
            assertEquals(2, h.repository.calls.size)
            assertEquals(1L, registry.generationFor(id))
            h.repository.calls[1].result.complete(guardedSuccess("automatic"))
            yield()

            engine.reportMidstreamError()
            repeat(5) { coordinator.onValidatedNetworkAvailable() }
            assertEquals(2, h.repository.calls.size)
            assertEquals(1, post.size)

            repeat(5) { coordinator.onPlayRequested() }
            assertEquals(3, h.repository.calls.size)
            assertEquals(2L, registry.generationFor(id))
            h.repository.calls[2].result.complete(guardedSuccess("manual"))
            yield()
            engine.reportPosition(26_000L)
            engine.reportMidstreamError()
            coordinator.onValidatedNetworkAvailable()
            assertEquals(4, h.repository.calls.size)
            assertEquals(26_000L, engine.positionMs)
        }
    }

    @Test
    fun explicitPausePreventsRegainAndStaysPausedAfterManualRefreshCompletes() = runBlocking {
        withInterruptedLite { h, coordinator, engine, registry, id, post ->
            engine.setPlayIntent(false)
            coordinator.onPauseRequested()
            post.single().invoke()
            coordinator.onValidatedNetworkAvailable()
            assertEquals(1, h.repository.calls.size)

            coordinator.onPlayRequested()
            assertEquals(2, h.repository.calls.size)
            assertEquals(24_000L, engine.positionMs)
            engine.setPlayIntent(false)
            coordinator.onPauseRequested()
            h.repository.calls[1].result.complete(guardedSuccess("paused"))
            yield()
            assertEquals(2L, registry.acceptedSourceAttemptIdFor(id))
            assertFalse(engine.playIntent)
            assertEquals(24_000L, engine.positionMs)
        }
    }

    @Test
    fun nextAndClearFenceTheDelayedRecoveryAndResolverResult() = runBlocking {
        for (clear in listOf(false, true)) {
            withInterruptedLite { h, coordinator, engine, registry, id, post ->
                coordinator.onPlayRequested()
                assertEquals(2, h.repository.calls.size)
                if (clear) assertTrue(coordinator.clearQueue())
                else assertTrue(coordinator.playOccurrence(coordinator.snapshot.queueEntries[1].occurrenceId))

                post.single().invoke()
                coordinator.onValidatedNetworkAvailable()
                h.repository.calls[1].result.complete(guardedSuccess("retired"))
                yield()
                assertEquals(if (clear) 2 else 3, h.repository.calls.size)
                assertEquals(null, registry.acceptedSourceAttemptIdFor(id))
                assertTrue(engine.currentMediaId != id.value)
            }
        }
    }

    @Test
    fun expiredUrlAndStaleGuardRefreshOnlyOnPlayAndKeepTheOriginalQualityRequest() = runBlocking {
        for (failure in listOf(
            RemoteMediaLoadFailure.ExpiredUrl, RemoteMediaLoadFailure.StaleGuard, RemoteMediaLoadFailure.HttpAccessRejected,
        )) {
            withInterruptedLite(failure) { h, coordinator, engine, registry, id, post ->
                h.preferredQuality = AudioQuality.Standard
                coordinator.onValidatedNetworkAvailable()
                assertTrue(post.isEmpty())
                assertEquals(1, h.repository.calls.size)

                assertTrue(coordinator.playOccurrence(id))
                assertEquals(2, h.repository.calls.size)
                assertEquals(h.repository.calls[0].request, h.repository.calls[1].request)
                assertEquals(24_000L, engine.positionMs)
                assertEquals(1L, registry.generationFor(id))
            }
        }
    }

    @Test
    fun explicitPlayOnlyNeedsOneClickWhenAReopenedUrlProvesExpired() = runBlocking {
        Harness().use { h ->
            val engine = RecoveryEngine()
            val registry = DeferredRemoteMediaSourceRegistry()
            val post = mutableListOf<() -> Unit>()
            val coordinator = ServicePlaybackCoordinator(
                engine, remoteSourceStateMachine = h.owner, remoteMaterializationRegistry = registry,
                postRemoteRecovery = { post += it },
            )
            try {
                val entry = liteEntry("expired-reopen").let {
                    it.copy(remoteBinding = checkNotNull(it.remoteBinding).copy(
                        provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
                    ))
                }
                assertTrue(coordinator.replaceQueue(listOf(entry), 0, true))
                h.repository.calls.single().result.complete(
                    RemotePlaybackSourceResult.Success(RemotePlayableSource("https://media.test/original.mp3", AudioQuality.Standard)),
                )
                yield()
                val id = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
                engine.reportPosition(24_000L)
                engine.reportMidstreamError()
                post.removeFirst().invoke() // No Android validation.
                coordinator.onPlayRequested()
                assertEquals(1, h.repository.calls.size)
                assertEquals(1L, registry.generationFor(id))

                engine.reportMidstreamError(RemoteMediaLoadFailure.ExpiredUrl)
                post.removeFirst().invoke()
                assertEquals(2, h.repository.calls.size)
                assertEquals(AudioQuality.Standard, h.repository.calls[1].request.requestedQuality)
                assertEquals(2L, registry.generationFor(id))
                assertEquals(24_000L, engine.positionMs)
                h.repository.calls[1].result.complete(
                    RemotePlaybackSourceResult.Success(RemotePlayableSource("https://media.test/fresh.mp3", AudioQuality.Standard)),
                )
                yield()
                engine.reportMidstreamError(RemoteMediaLoadFailure.ExpiredUrl)
                assertTrue(post.isEmpty())
                assertEquals(2, h.repository.calls.size)

                assertTrue(coordinator.requestPlaybackQuality(id, AudioQuality.HighQuality))
                h.repository.calls[2].result.complete(
                    RemotePlaybackSourceResult.Success(RemotePlayableSource("https://media.test/hq.mp3", AudioQuality.HighQuality)),
                )
                yield()
                assertEquals(3L, registry.generationFor(id))
            } finally {
                coordinator.release()
            }
        }
    }

    @Test
    fun permanentMediaErrorKeepsErrorWithoutPreparingTheRetiredSource() = runBlocking {
        withInterruptedLite(null) { h, coordinator, engine, registry, id, post ->
            assertTrue(coordinator.shouldDeferNativePrepare())
            repeat(3) {
                coordinator.onValidatedNetworkAvailable()
                coordinator.onPlayRequested()
            }
            assertTrue(post.isEmpty())
            assertEquals(1, h.repository.calls.size)
            assertEquals(0L, registry.generationFor(id))
            assertEquals(PlaybackPhase.Error, engine.phase)
        }
    }

    @Test
    fun expirySamplingDoesNotStealTheTerminalErrorWhenThePlaybackThreadReleasesItsGuard() = runBlocking {
        Harness().use { h ->
            val engine = RecoveryEngine()
            val registry = DeferredRemoteMediaSourceRegistry()
            val coordinator = ServicePlaybackCoordinator(
                engine, remoteSourceStateMachine = h.owner, remoteMaterializationRegistry = registry,
            )
            try {
                assertTrue(coordinator.replaceQueue(listOf(liteEntry("guard-release")), 0, true))
                val id = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
                val handle = object : DeferredRemoteMediaSourceHandle {
                    override val occurrenceId = id
                    override fun invalidate() = Unit
                    override fun materialize(source: RemotePlayableSource) = true
                }
                registry.register(handle)
                var releaseOnGuardCheck = false
                val uri = "https://media.test/guarded.mp3"
                val guard = object : RemotePlaybackSourceGuard {
                    override val exactUri = uri
                    override fun isCurrent(): Boolean {
                        if (releaseOnGuardCheck) registry.unregister(handle)
                        return !releaseOnGuardCheck
                    }
                }
                h.repository.calls[0].result.complete(
                    RemotePlaybackSourceResult.Success(RemotePlayableSource(uri, AudioQuality.HiRes, guard = guard)),
                )
                yield()
                engine.reportPosition(24_000L)
                releaseOnGuardCheck = true

                coordinator.sampleAndExpireRemoteSources()
                assertTrue(h.owner.stateFor(id) is RemotePlaybackSourceState.Resolved)
                assertEquals(0L, registry.generationFor(id))
                assertTrue(engine.playIntent)

                engine.reportMidstreamError()
                coordinator.onValidatedNetworkAvailable()
                assertEquals(2, h.repository.calls.size)
                assertEquals(24_000L, engine.positionMs)
            } finally {
                coordinator.release()
            }
        }
    }

    @Test
    fun nativeStopLeavesGuardedPlaybackPausedUntilExplicitPlayCreatesAFreshGeneration() = runBlocking {
        Harness().use { h ->
            val engine = RecoveryEngine()
            val registry = DeferredRemoteMediaSourceRegistry()
            val coordinator = ServicePlaybackCoordinator(
                engine, remoteSourceStateMachine = h.owner, remoteMaterializationRegistry = registry,
            )
            try {
                assertTrue(coordinator.replaceQueue(listOf(liteEntry("stopped")), 0, true))
                h.repository.calls[0].result.complete(guardedSuccess("before-stop"))
                yield()
                val id = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
                engine.reportStopped()
                coordinator.onValidatedNetworkAvailable()
                assertEquals(1, h.repository.calls.size)
                assertFalse(engine.playIntent)
                assertTrue(coordinator.shouldDeferNativePrepare())

                coordinator.onPlayRequested()
                assertEquals(2, h.repository.calls.size)
                assertEquals(1L, registry.generationFor(id))
                assertTrue(engine.playIntent)
            } finally {
                coordinator.release()
            }
        }
    }

    private suspend fun withInterruptedLite(
        failure: RemoteMediaLoadFailure? = RemoteMediaLoadFailure.Network,
        test: suspend (
            Harness,
            ServicePlaybackCoordinator,
            RecoveryEngine,
            DeferredRemoteMediaSourceRegistry,
            PlaybackQueueEntryId,
            List<() -> Unit>,
        ) -> Unit,
    ) {
        Harness().use { h ->
            val engine = RecoveryEngine()
            val registry = DeferredRemoteMediaSourceRegistry()
            val post = mutableListOf<() -> Unit>()
            val coordinator = ServicePlaybackCoordinator(
                engine = engine,
                remoteSourceStateMachine = h.owner,
                remoteMaterializationRegistry = registry,
                postRemoteRecovery = { post += it },
                hasValidatedNetwork = { true },
            )
            try {
                assertTrue(coordinator.replaceQueue(listOf(liteEntry("current"), liteEntry("other")), 0, true))
                h.repository.calls.single().result.complete(guardedSuccess("initial"))
                yield()
                val id = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
                engine.reportPosition(24_000L)
                engine.reportMidstreamError(failure)
                test(h, coordinator, engine, registry, id, post)
            } finally {
                coordinator.release()
            }
        }
    }

    @Test
    fun primaryPreResponseEofConsumesExactlyOneFreshResolutionBudget() = runBlocking {
        Harness().use { h ->
            val entry = liteEntry("primary")
            h.owner.reconcile(listOf(entry), entry.occurrenceId)
            h.repository.calls.single().result.complete(guardedSuccess("source-a"))
            yield()

            val admission = h.owner.admitFreshSourceOpenFailure(
                entry.occurrenceId,
                expectedAttemptId = 1L,
                failureKind = RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
            )
            assertTrue(admission is FreshSourceRecoveryAdmission.Accepted)
            assertTrue(h.owner.startAdmittedFreshSourceRetry(entry.occurrenceId, 1L))
            assertEquals(2, h.repository.calls.size)
            assertEquals(1, h.owner.automaticFreshSourceRetryCountFor(entry.occurrenceId))
        }
    }

    @Test
    fun secondPreResponseEofExhaustsBudgetAndManualPlayStartsNewCycle() = runBlocking {
        Harness().use { h ->
            val entry = liteEntry("double")
            h.owner.reconcile(listOf(entry), entry.occurrenceId)
            h.repository.calls.single().result.complete(guardedSuccess("source-a"))
            yield()
            assertTrue(
                h.owner.admitFreshSourceOpenFailure(
                    entry.occurrenceId,
                    1L,
                    RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                ) is FreshSourceRecoveryAdmission.Accepted,
            )
            assertTrue(h.owner.startAdmittedFreshSourceRetry(entry.occurrenceId, 1L))
            h.repository.calls[1].result.complete(guardedSuccess("source-b"))
            yield()

            assertTrue(
                h.owner.admitFreshSourceOpenFailure(
                    entry.occurrenceId,
                    2L,
                    RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                ) is FreshSourceRecoveryAdmission.Exhausted,
            )
            assertEquals(2, h.repository.calls.size)
            assertTrue(h.owner.onPlayRequested())
            assertEquals(3, h.repository.calls.size)
            assertEquals(0, h.owner.automaticFreshSourceRetryCountFor(entry.occurrenceId))
        }
    }

    @Test
    fun staleOccurrenceAttemptAndQualitySwitchCannotAdmitOldFailure() = runBlocking {
        Harness().use { h ->
            val first = liteEntry("first")
            val second = liteEntry("second")
            h.owner.reconcile(listOf(first, second), first.occurrenceId)
            h.repository.calls.single().result.complete(guardedSuccess("source-a"))
            yield()
            h.owner.reconcile(listOf(first, second), second.occurrenceId)
            assertTrue(
                h.owner.admitFreshSourceOpenFailure(
                    first.occurrenceId,
                    1L,
                    RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                ) is FreshSourceRecoveryAdmission.Rejected,
            )

            h.owner.reconcile(listOf(first, second), first.occurrenceId)
            h.repository.calls.last().result.complete(guardedSuccess("source-current"))
            yield()
            val currentAttempt = checkNotNull(h.owner.attemptIdFor(first.occurrenceId))
            assertFalse(
                h.owner.admitFreshSourceOpenFailure(
                    first.occurrenceId,
                    currentAttempt - 1L,
                    RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                ) is FreshSourceRecoveryAdmission.Accepted,
            )
            assertTrue(h.owner.requestQualitySwitch(first.occurrenceId, AudioQuality.HighQuality))
            assertTrue(
                h.owner.admitFreshSourceOpenFailure(
                    first.occurrenceId,
                    currentAttempt,
                    RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                ) is FreshSourceRecoveryAdmission.Rejected,
            )
        }
    }

    @Test
    fun coordinatorRecoveryPreservesOccurrenceGenerationAndPlayWhenReady() = runBlocking {
        listOf(true, false).forEach { intendedPlayWhenReady ->
            Harness().use { h ->
                val entry = liteEntry("coordinator-$intendedPlayWhenReady")
                val registry = DeferredRemoteMediaSourceRegistry()
                val engine = RecoveryEngine()
                val coordinator = ServicePlaybackCoordinator(
                    engine = engine,
                    remoteSourceStateMachine = h.owner,
                    remoteMaterializationRegistry = registry,
                )
                try {
                    assertTrue(coordinator.replaceQueue(listOf(entry), 0, intendedPlayWhenReady))
                    h.repository.calls.single().result.complete(guardedSuccess("source-a"))
                    yield()
                    val occurrence = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
                    val initialGeneration = checkNotNull(registry.generationFor(occurrence))
                    assertEquals(0L, initialGeneration)
                    assertEquals(intendedPlayWhenReady, engine.playIntent)
                    val prepareCallsBeforeFailure = engine.prepareCallCount

                    registry.reportSourceOpenFailure(
                        RemoteSourceOpenFailureEvent(
                            RemoteSourceOpenAttemptContext(occurrence, 1L, initialGeneration),
                            RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                        ),
                    )

                    assertEquals(occurrence, coordinator.snapshot.currentOccurrence?.occurrenceId)
                    assertEquals(0, coordinator.snapshot.currentQueueIndex)
                    assertEquals(1L, registry.generationFor(occurrence))
                    assertEquals(2, h.repository.calls.size)
                    assertEquals(1L, engine.items.single().deferredGeneration)
                    assertEquals(prepareCallsBeforeFailure, engine.prepareCallCount)
                    assertEquals(1, h.owner.automaticFreshSourceRetryCountFor(occurrence))

                    engine.simulateLateSourceFailure()
                    h.repository.calls[1].result.complete(guardedSuccess("source-b"))
                    yield()
                    assertTrue(h.owner.stateFor(occurrence) is RemotePlaybackSourceState.Resolved)
                    assertEquals(prepareCallsBeforeFailure + 1, engine.prepareCallCount)
                    assertEquals(intendedPlayWhenReady, engine.playIntent)
                } finally {
                    coordinator.release()
                }
            }
        }
    }


    @Test
    fun acceptedHeaderEofDeliveryCannotActAfterSelectingAnotherOccurrenceOrLeavingTheQueue() = runBlocking {
        for (departure in listOf("select", "remove", "clear")) {
            Harness().use { h ->
                val registry = DeferredRemoteMediaSourceRegistry()
                val engine = RecoveryEngine().apply { deferTimelineUpdates = true }
                val coordinator = ServicePlaybackCoordinator(
                    engine = engine,
                    remoteSourceStateMachine = h.owner,
                    remoteMaterializationRegistry = registry,
                )
                try {
                    assertTrue(coordinator.replaceQueue(listOf(liteEntry("current"), liteEntry("next")), 0, true))
                    val (current, next) = coordinator.snapshot.queueEntries
                    val id = current.occurrenceId
                    h.repository.calls[0].result.complete(guardedSuccess("before"))
                    yield()
                    registry.reportSourceOpenFailure(
                        RemoteSourceOpenFailureEvent(
                            RemoteSourceOpenAttemptContext(id, 1L, 0L),
                            RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                        ),
                    )
                    h.repository.calls[1].result.complete(guardedSuccess("late"))
                    yield()
                    assertEquals(1, engine.pendingTimelineUpdates.size)
                    assertFalse(coordinator.snapshot.qualitySwitchAvailable)
                    assertFalse(coordinator.requestPlaybackQuality(id, AudioQuality.HighQuality))
                    assertTrue(when (departure) {
                        "select" -> coordinator.playOccurrence(next.occurrenceId)
                        "remove" -> coordinator.removeOccurrence(id)
                        else -> coordinator.clearQueue()
                    })
                    val prepareCalls = engine.prepareCallCount
                    engine.pendingTimelineUpdates.removeAt(0).invoke()
                    val expected = next.occurrenceId.takeUnless { departure == "clear" }
                    assertEquals(expected, coordinator.snapshot.currentOccurrence?.occurrenceId)
                    assertEquals(null, registry.acceptedSourceAttemptIdFor(id))
                    assertEquals(prepareCalls, engine.prepareCallCount)
                } finally {
                    coordinator.release()
                }
            }
        }
    }

    @Test
    fun sourceOpenFailureIsMarshaledToEngineApplicationThreadBeforePlayerAccess() = runBlocking {
        Harness().use { h ->
            val entry = liteEntry("thread-handoff")
            val registry = DeferredRemoteMediaSourceRegistry()
            val engine = RecoveryEngine()
            val coordinator = ServicePlaybackCoordinator(
                engine = engine,
                remoteSourceStateMachine = h.owner,
                remoteMaterializationRegistry = registry,
            )
            try {
                assertTrue(coordinator.replaceQueue(listOf(entry), 0, true))
                h.repository.calls.single().result.complete(guardedSuccess("source-a"))
                yield()
                val occurrence = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
                val generation = checkNotNull(registry.generationFor(occurrence))

                engine.onApplicationThread = false
                registry.reportSourceOpenFailure(
                    RemoteSourceOpenFailureEvent(
                        RemoteSourceOpenAttemptContext(occurrence, 1L, generation),
                        RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                    ),
                )

                assertEquals(1, engine.applicationDispatchCount)
                assertEquals(2, h.repository.calls.size)
                assertEquals(1L, registry.generationFor(occurrence))
                assertFalse(engine.onApplicationThread)
            } finally {
                engine.onApplicationThread = true
                coordinator.release()
            }
        }
    }


    @Test
    fun registryAcceptedHeaderEofSurvivesGuardRetirementBeforeApplicationDispatch() = runBlocking {
        Harness().use { h ->
            val current = java.util.concurrent.atomic.AtomicBoolean(true)
            val entry = liteEntry("retire-race")
            val registry = DeferredRemoteMediaSourceRegistry()
            val engine = RecoveryEngine()
            val coordinator = ServicePlaybackCoordinator(
                engine = engine,
                remoteSourceStateMachine = h.owner,
                remoteMaterializationRegistry = registry,
            )
            try {
                assertTrue(coordinator.replaceQueue(listOf(entry), 0, true))
                h.repository.calls.single().result.complete(guardedSuccess("source-a", current = current))
                yield()
                val occurrence = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
                val generation = checkNotNull(registry.generationFor(occurrence))

                engine.deferApplicationDispatch = true
                engine.onApplicationThread = false
                registry.reportSourceOpenFailure(
                    RemoteSourceOpenFailureEvent(
                        RemoteSourceOpenAttemptContext(occurrence, 1L, generation),
                        RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                    ),
                )
                assertEquals(1, engine.pendingApplicationActionCount)

                current.set(false)
                engine.drainApplicationActions()

                assertEquals(2, h.repository.calls.size)
                assertEquals(1L, registry.generationFor(occurrence))
                assertEquals(1, h.owner.automaticFreshSourceRetryCountFor(occurrence))
            } finally {
                engine.onApplicationThread = true
                coordinator.release()
            }
        }
    }

    @Test
    fun manualPlayAfterRetiredSourceUsesFreshGenerationAndReprepares() = runBlocking {
        Harness().use { h ->
            val current = java.util.concurrent.atomic.AtomicBoolean(true)
            val entry = liteEntry("manual-retry")
            val registry = DeferredRemoteMediaSourceRegistry()
            val engine = RecoveryEngine()
            val coordinator = ServicePlaybackCoordinator(
                engine = engine,
                remoteSourceStateMachine = h.owner,
                remoteMaterializationRegistry = registry,
            )
            try {
                assertTrue(coordinator.replaceQueue(listOf(entry), 0, true))
                h.repository.calls.single().result.complete(guardedSuccess("source-a", current = current))
                yield()
                val occurrence = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId

                current.set(false)
                h.owner.expireInvalidSources()
                assertTrue(h.owner.stateFor(occurrence) is RemotePlaybackSourceState.Failed)
                val retiredGeneration = checkNotNull(registry.generationFor(occurrence))
                assertFalse(engine.playIntent)
                val prepareCallsAfterRetire = engine.prepareCallCount

                coordinator.onPlayRequested()

                assertEquals(2, h.repository.calls.size)
                assertEquals(retiredGeneration + 1L, registry.generationFor(occurrence))
                assertEquals(retiredGeneration + 1L, engine.items.single().deferredGeneration)
                assertTrue(engine.playIntent)
                assertTrue(engine.prepareCallCount > prepareCallsAfterRetire)

                h.repository.calls[1].result.complete(guardedSuccess("source-b"))
                yield()
                assertTrue(h.owner.stateFor(occurrence) is RemotePlaybackSourceState.Resolved)
                assertEquals(2L, registry.acceptedSourceAttemptIdFor(occurrence))
            } finally {
                coordinator.release()
            }
        }
    }

    @Test
    fun coordinatorDropsStaleGenerationAndStopsAfterOneAutomaticRefresh() = runBlocking {
        Harness().use { h ->
            val entry = liteEntry("coordinator-double")
            val registry = DeferredRemoteMediaSourceRegistry()
            val engine = RecoveryEngine()
            val coordinator = ServicePlaybackCoordinator(
                engine = engine,
                remoteSourceStateMachine = h.owner,
                remoteMaterializationRegistry = registry,
            )
            try {
                assertTrue(coordinator.replaceQueue(listOf(entry), 0, true))
                h.repository.calls.single().result.complete(guardedSuccess("source-a"))
                yield()
                val id = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
                assertTrue(h.owner.stateFor(id) is RemotePlaybackSourceState.Resolved)
                assertEquals(1L, h.owner.attemptIdFor(id))
                assertEquals(1, registry.acceptedDeliveryCount())
                val staleEvent = RemoteSourceOpenFailureEvent(
                    RemoteSourceOpenAttemptContext(id, 1L, 0L),
                    RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                )
                assertEquals(1L, registry.acceptedSourceAttemptIdFor(id))
                assertTrue(registry.hasSourceOpenFailureObserver())
                registry.reportSourceOpenFailure(staleEvent)
                assertEquals(1L, registry.generationFor(id))
                assertEquals(1, h.owner.automaticFreshSourceRetryCountFor(id))
                assertEquals(2, h.repository.calls.size)

                registry.reportSourceOpenFailure(staleEvent)
                assertEquals(2, h.repository.calls.size)

                h.repository.calls[1].result.complete(guardedSuccess("source-b"))
                yield()
                registry.reportSourceOpenFailure(
                    RemoteSourceOpenFailureEvent(
                        RemoteSourceOpenAttemptContext(id, 2L, 1L),
                        RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                    ),
                )
                assertEquals(2, h.repository.calls.size)
                assertTrue(h.owner.stateFor(id) is RemotePlaybackSourceState.Failed)

                coordinator.onPlayRequested()
                assertEquals(3, h.repository.calls.size)
                assertEquals(0, h.owner.automaticFreshSourceRetryCountFor(id))
            } finally {
                coordinator.release()
            }
        }
    }

    @Test
    fun exactManualQualityIntentSurvivesLaterFreshSourceRetry() = runBlocking {
        Harness().use { h ->
            val entry = liteEntry("exact-quality")
            h.owner.reconcile(listOf(entry), entry.occurrenceId)
            h.repository.calls.single().result.complete(guardedSuccess("initial"))
            yield()

            assertTrue(h.owner.requestQualitySwitch(entry.occurrenceId, AudioQuality.HighQuality))
            assertEquals(RemotePlaybackQualityIntent.EXACT_MANUAL, h.repository.calls[1].request.qualityIntent)
            h.repository.calls[1].result.complete(guardedSuccess("hq", AudioQuality.HighQuality))
            yield()
            val candidate = checkNotNull(h.owner.pendingQualitySwitchCandidateFor(entry.occurrenceId))
            assertTrue(h.owner.commitQualitySwitch(entry.occurrenceId, candidate.attemptId))

            assertTrue(
                h.owner.admitFreshSourceOpenFailure(
                    entry.occurrenceId,
                    candidate.attemptId,
                    RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                ) is FreshSourceRecoveryAdmission.Accepted,
            )
            assertTrue(h.owner.startAdmittedFreshSourceRetry(entry.occurrenceId, candidate.attemptId))
            assertEquals(3, h.repository.calls.size)
            assertEquals(AudioQuality.HighQuality, h.repository.calls[2].request.requestedQuality)
            assertEquals(RemotePlaybackQualityIntent.EXACT_MANUAL, h.repository.calls[2].request.qualityIntent)
        }
    }

    @Test
    fun remoteAuthorityChangeRejectsCapturedFailure() = runBlocking {
        Harness().use { h ->
            val entry = liteEntry("authority")
            h.owner.reconcile(listOf(entry), entry.occurrenceId)
            h.repository.calls.single().result.complete(guardedSuccess("authority-a"))
            yield()

            val replacement = liteEntry("replacement-authority").copy(occurrenceId = entry.occurrenceId)
            h.owner.reconcile(listOf(replacement), replacement.occurrenceId)
            assertTrue(
                h.owner.admitFreshSourceOpenFailure(
                    replacement.occurrenceId,
                    1L,
                    RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                ) is FreshSourceRecoveryAdmission.Rejected,
            )
        }
    }

    private class Harness : AutoCloseable {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repository = ControlledRepository()
        var preferredQuality = AudioQuality.HiRes
        val owner = RemotePlaybackSourceStateMachine(scope, repository) { preferredQuality }
        override fun close() {
            owner.release()
            scope.cancel()
        }
    }

    private class ControlledRepository : RemotePlaybackSourceRepository {
        data class Call(
            val request: RemotePlaybackSourceRequest,
            val result: CompletableDeferred<RemotePlaybackSourceResult> = CompletableDeferred(),
        )
        val calls = mutableListOf<Call>()
        override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult {
            val call = Call(request)
            calls += call
            return call.result.await()
        }
    }

    private fun liteEntry(id: String): PlaybackQueueEntry {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id)
        return PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(id),
            song = Song(
                id = ref.canonicalId(),
                hash = "0123456789abcdef0123456789abcdef",
                title = id,
                artist = "Samoyed",
                album = null,
                artworkUrl = null,
                durationMs = 60_000L,
                quality = AudioQuality.HiRes,
                playbackAccess = PlaybackAccess.VipRequired,
                providerAlbumAudioId = "album-audio-$id",
                providerAlbumId = "album-$id",
            ),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            remoteBinding = KugouRemoteBinding(
                KugouBackendProvenance.Known(KugouBackend.LITE),
                KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, id),
            ),
        )
    }

    private fun guardedSuccess(
        tag: String,
        quality: AudioQuality = AudioQuality.HiRes,
        current: java.util.concurrent.atomic.AtomicBoolean = java.util.concurrent.atomic.AtomicBoolean(true),
    ): RemotePlaybackSourceResult {
        val uri = "https://fsandroid.kugou.com/$tag.flac"
        return RemotePlaybackSourceResult.Success(
            RemotePlayableSource(
                uri = uri,
                resolvedQuality = quality,
                guard = object : RemotePlaybackSourceGuard {
                    override val exactUri: String = uri
                    override fun isCurrent(): Boolean = current.get()
                },
            ),
        )
    }

    private class RecoveryEngine : PlaybackEngine {
        var items = mutableListOf<MediaItemDescriptor>()
            private set
        private var observer: (() -> Unit)? = null
        private var currentIndex = -1
        var playIntent = false
            private set
        var onApplicationThread = true
        var applicationDispatchCount = 0
            private set
        var deferApplicationDispatch = false
        var deferTimelineUpdates = false
        val pendingTimelineUpdates = mutableListOf<() -> Unit>()
        private val pendingApplicationActions = mutableListOf<() -> Unit>()
        val pendingApplicationActionCount: Int
            get() = pendingApplicationActions.size
        var prepareCallCount = 0
            private set

        override val currentMediaItemIndex: Int get() = currentIndex
        override val currentMediaId: String? get() = items.getOrNull(currentIndex)?.occurrenceId?.value
        override val isPlaying: Boolean get() = playIntent
        override val playWhenReady: Boolean
            get() {
                check(onApplicationThread) { "Player accessed off application thread" }
                return playIntent
            }
        override var positionMs: Long = 0L
            private set
        override val durationMs: Long = 60_000L
        override val bufferedPositionMs: Long = 0L
        private var stopped = false
        override val phase: PlaybackPhase
            get() = when {
                error != null -> PlaybackPhase.Error
                stopped || items.isEmpty() -> PlaybackPhase.Idle
                else -> PlaybackPhase.Ready
            }
        override var error: PlaybackError.EngineFailure? = null
            private set
        override val errorDeferredGeneration: Long? get() =
            items.getOrNull(currentIndex)?.deferredGeneration?.takeIf { error != null }
        override var remoteMediaLoadFailure: RemoteMediaLoadFailure? = null
            private set

        fun reportPosition(positionMs: Long) {
            this.positionMs = positionMs
            observer?.invoke()
        }

        fun reportMidstreamError(failure: RemoteMediaLoadFailure? = RemoteMediaLoadFailure.Network) {
            positionMs = 0L
            remoteMediaLoadFailure = failure
            error = PlaybackError.EngineFailure("Synthetic source failure")
            observer?.invoke()
        }

        override fun applyPlayWhenReady(playWhenReady: Boolean) = setPlayIntent(playWhenReady)

        fun setPlayIntent(playWhenReady: Boolean) {
            playIntent = playWhenReady
            observer?.invoke()
        }

        fun reportStopped() {
            stopped = true
            setPlayIntent(false)
        }

        override fun setObserver(observer: (() -> Unit)?) { this.observer = observer }
        override fun afterTimelineUpdate(action: () -> Unit) {
            if (deferTimelineUpdates) pendingTimelineUpdates += action else action()
        }
        override fun executeOnApplicationThread(action: () -> Unit) {
            applicationDispatchCount += 1
            if (deferApplicationDispatch) {
                pendingApplicationActions += action
                return
            }
            runOnApplicationThread(action)
        }

        fun drainApplicationActions() {
            val actions = pendingApplicationActions.toList()
            pendingApplicationActions.clear()
            actions.forEach(::runOnApplicationThread)
        }

        private fun runOnApplicationThread(action: () -> Unit) {
            val previous = onApplicationThread
            onApplicationThread = true
            try {
                action()
            } finally {
                onApplicationThread = previous
            }
        }
        fun simulateLateSourceFailure() {
            error = PlaybackError.EngineFailure("Late failure from the replaced source")
            observer?.invoke()
        }

        override fun preflightItems(items: List<MediaItemDescriptor>) = Unit
        override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) {
            this.items = items.toMutableList()
            currentIndex = startIndex
            observer?.invoke()
        }
        override fun addItems(index: Int, items: List<MediaItemDescriptor>) {
            this.items.addAll(index, items)
            if (index <= currentIndex) currentIndex += items.size
            observer?.invoke()
        }
        override fun removeItem(index: Int) {
            items.removeAt(index)
            currentIndex = if (items.isEmpty()) -1 else currentIndex.coerceAtMost(items.lastIndex)
            observer?.invoke()
        }
        override fun replaceItem(index: Int, item: MediaItemDescriptor) {
            items[index] = item
            observer?.invoke()
        }
        override fun clearItems() {
            items.clear()
            currentIndex = -1
            playIntent = false
            observer?.invoke()
        }
        override fun applyTimelinePolicy(policy: Media3TimelinePolicy) = Unit
        override fun prepare(playWhenReady: Boolean) {
            prepareCallCount += 1
            playIntent = playWhenReady
            error = null
            remoteMediaLoadFailure = null
            stopped = false
            observer?.invoke()
        }
        override fun seekToItem(index: Int, playWhenReady: Boolean) {
            currentIndex = index
            playIntent = playWhenReady
            observer?.invoke()
        }

        override fun seekToItem(index: Int, positionMs: Long, playWhenReady: Boolean) {
            this.positionMs = positionMs
            seekToItem(index, playWhenReady)
        }
    }
}
