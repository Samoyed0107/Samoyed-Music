package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.feature.account.auth.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiteCloudAutoAdvanceRecoveryR2Test {
    private fun entry(namespace: KugouSessionNamespace = KugouSessionNamespace.LITE): PlaybackQueueEntry {
        val base = cloudTestEntry()
        val source = base.sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
        return base.copy(sourceContext = source.copy(membershipId = source.membershipId.copy(sessionNamespace = namespace)))
    }
    private fun context(namespace: KugouSessionNamespace = KugouSessionNamespace.LITE, generation: Long = 1) =
        cloudTestContext().copy(sessionNamespace = namespace, sessionGeneration = SessionGeneration(generation, namespace))
    private fun success() = CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/fresh.mp3", null))
    private fun failure(value: CloudPlaybackSourceFailure = CloudPlaybackSourceFailure.Network) = CloudPlaybackSourceResult.Failure(value)

    @Test fun naturalAdvanceRetriesBOnceAndDeliversWithoutExtraGenerationOrPrepare() = runTest {
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ ->
            calls++
            if (calls == 2) failure() else success()
        }, { context() })
        val registry = DeferredRemoteMediaSourceRegistry()
        val engine = RecoveryEngine()
        val coordinator = ServicePlaybackCoordinator(engine = engine, remoteMaterializationRegistry = registry, cloudSourceStateMachine = owner)
        try {
            assertTrue(coordinator.replaceQueue(listOf(entry(), entry()), 0, true))
            runCurrent()
            engine.advanceNaturally()
            runCurrent()
            val id = coordinator.snapshot.currentOccurrence!!.occurrenceId
            val generation = registry.generationFor(id)!!
            val attempt = owner.attemptIdFor(id)
            var attachments = 0
            var attached = false
            registry.register(object : DeferredRemoteMediaSourceHandle {
                override val occurrenceId = id
                override val generation = generation
                override val isAttached get() = attached
                override fun materialize(source: RemotePlayableSource): Boolean {
                    if (!attached) { attached = true; attachments++; engine.attachCurrent() }
                    return true
                }
                override fun invalidate() = Unit
            })
            val replacements = engine.replacements
            val prepares = engine.prepares
            assertEquals(PlaybackPhase.Preparing, coordinator.snapshot.phase)
            assertTrue(engine.playWhenReady)
            advanceTimeBy(499); runCurrent()
            assertEquals(2, calls)
            advanceTimeBy(1); runCurrent()
            assertEquals(3, calls)
            assertEquals(generation, registry.generationFor(id))
            assertEquals(attempt, owner.attemptIdFor(id))
            assertEquals(id, coordinator.snapshot.currentOccurrence!!.occurrenceId)
            assertEquals(PlaybackPhase.Ready, coordinator.snapshot.phase)
            assertTrue(coordinator.snapshot.isPlaying)
            assertEquals(1, attachments)
            assertEquals(replacements, engine.replacements)
            assertEquals(prepares, engine.prepares)
            coordinator.onPlayRequested()
            engine.notifyChanged()
            assertEquals(3, calls)
            assertEquals(1, attachments)
        } finally { coordinator.release(); owner.release() }
    }

    @Test fun exhaustedRetryPublishesErrorAndManualPlayStartsFreshBudget() = runTest {
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ ->
            calls++; if (calls <= 2) failure() else success()
        }, { context() })
        val engine = RecoveryEngine()
        val coordinator = ServicePlaybackCoordinator(engine = engine, remoteMaterializationRegistry = DeferredRemoteMediaSourceRegistry(), cloudSourceStateMachine = owner)
        try {
            coordinator.replaceQueue(listOf(entry()), 0, true)
            advanceUntilIdle()
            assertEquals(2, calls)
            assertEquals(PlaybackPhase.Error, coordinator.snapshot.phase)
            assertNotNull(coordinator.snapshot.error)
            advanceTimeBy(60_000); runCurrent()
            assertEquals(2, calls)
            coordinator.onPlayRequested(); runCurrent()
            assertEquals(3, calls)
            assertTrue(owner.stateFor(coordinator.snapshot.currentOccurrence!!.occurrenceId) is CloudPlaybackSourceState.Resolved)
            assertNull(coordinator.snapshot.error)
        } finally { coordinator.release(); owner.release() }
    }

    @Test fun pauseCancelsScheduledRetryAndManualPlayCanResume() = runTest {
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ -> calls++; if (calls == 1) failure() else success() }, { context() })
        val engine = RecoveryEngine()
        val coordinator = ServicePlaybackCoordinator(engine = engine, remoteMaterializationRegistry = DeferredRemoteMediaSourceRegistry(), cloudSourceStateMachine = owner)
        try {
            coordinator.replaceQueue(listOf(entry()), 0, true); runCurrent()
            engine.pause()
            advanceUntilIdle()
            assertEquals(1, calls)
            assertFalse(engine.playWhenReady)
            assertFalse(coordinator.snapshot.isPlaying)
            engine.prepare(true); coordinator.onPlayRequested(); runCurrent()
            assertEquals(2, calls)
        } finally { coordinator.release(); owner.release() }
    }

    @Test fun pausedManualRecoveryDoesNotRestartPlaybackAfterSessionRefresh() = runTest {
        var auth = context()
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(
            this,
            CloudPlaybackSourceRepository { _, _ ->
                if (++calls == 2) failure() else success()
            },
            { auth },
        )
        val engine = RecoveryEngine()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteMaterializationRegistry = DeferredRemoteMediaSourceRegistry(),
            cloudSourceStateMachine = owner,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(entry()), 0, true))
            runCurrent()
            val id = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            assertTrue(owner.onMediaSourceFailure(id, checkNotNull(owner.attemptIdFor(id))))
            coordinator.onPlayRequested()
            runCurrent()
            assertEquals(2, calls)
            assertTrue(owner.stateFor(id) is CloudPlaybackSourceState.Resolving)

            engine.pause()
            auth = context(generation = 2)
            owner.onAuthChanged()
            advanceUntilIdle()

            assertEquals(3, calls)
            assertTrue(owner.stateFor(id) is CloudPlaybackSourceState.Resolved)
            assertFalse(engine.playWhenReady)
            assertFalse(coordinator.snapshot.isPlaying)
        } finally {
            coordinator.release()
            owner.release()
        }
    }

    @Test fun manualRecoveryReplacesDeferredItemOnceForItsNewGeneration() = runTest {
        val owner = CloudPlaybackSourceStateMachine(
            this, CloudPlaybackSourceRepository { _, _ -> success() }, { context() },
        )
        val engine = RecoveryEngine()
        val registry = DeferredRemoteMediaSourceRegistry()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine, remoteMaterializationRegistry = registry, cloudSourceStateMachine = owner,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(entry()), 0, true))
            runCurrent()
            val id = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            val originalReplacements = engine.replacements
            assertTrue(owner.onMediaSourceFailure(id, checkNotNull(owner.attemptIdFor(id))))
            coordinator.onPlayRequested()
            runCurrent()

            assertEquals(originalReplacements + 1, engine.replacements)
            assertEquals(owner.attemptIdFor(id), registry.acceptedSourceAttemptIdFor(id))
            assertTrue(owner.stateFor(id) is CloudPlaybackSourceState.Resolved)
        } finally {
            coordinator.release()
            owner.release()
        }
    }

    @Test fun pauseDuringInFlightRetryCancelsAndRejectsNonCooperativeLateSuccess() = runTest {
        val pending = CompletableDeferred<CloudPlaybackSourceResult>()
        var cancelled = false
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ ->
            calls++
            if (calls == 1) failure() else try { withContext(NonCancellable) { pending.await() } } finally { cancelled = true }
        }, { context() })
        val current = entry()
        owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(current), current.occurrenceId)
        runCurrent(); advanceTimeBy(500); runCurrent()
        owner.onPlaybackIntentChanged(false)
        pending.complete(success()); runCurrent()
        assertTrue(cancelled)
        assertTrue(owner.stateFor(current.occurrenceId) is CloudPlaybackSourceState.Failed)
        assertEquals(2, calls)
        owner.release()
    }

    @Test fun switchingOccurrenceCancelsRetryDelay() = runTest {
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ -> calls++; if (calls == 1) failure() else success() }, { context() })
        val a = entry(); val b = entry()
        owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(a, b), a.occurrenceId); runCurrent()
        owner.reconcile(listOf(a, b), b.occurrenceId); advanceUntilIdle()
        assertEquals(2, calls)
        assertNull(owner.stateFor(a.occurrenceId))
        assertTrue(owner.stateFor(b.occurrenceId) is CloudPlaybackSourceState.Resolved)
        owner.release()
    }

    @Test fun switchingDuringRetryRejectsOldResult() = runTest {
        val pending = CompletableDeferred<CloudPlaybackSourceResult>()
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ ->
            calls++
            when (calls) { 1 -> failure(); 2 -> withContext(NonCancellable) { pending.await() }; else -> success() }
        }, { context() })
        val a = entry(); val b = entry()
        owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(a, b), a.occurrenceId)
        runCurrent(); advanceTimeBy(500); runCurrent()
        owner.reconcile(listOf(a, b), b.occurrenceId); runCurrent()
        val generation = owner.generationFor(b.occurrenceId)
        pending.complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/stale", null))); runCurrent()
        assertEquals(3, calls)
        assertEquals(generation, owner.generationFor(b.occurrenceId))
        assertEquals("https://media.test/fresh.mp3", (owner.stateFor(b.occurrenceId) as CloudPlaybackSourceState.Resolved).source.uri)
        owner.release()
    }

    @Test fun logoutAndGenerationChangeCancelRetry() = runTest {
        for (logout in listOf(true, false)) {
            var auth: AuthenticatedRequestContext? = context()
            var calls = 0
            val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ -> calls++; if (calls == 1) failure() else success() }, { auth })
            val current = entry()
            owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(current), current.occurrenceId); runCurrent()
            auth = if (logout) null else context(generation = 2)
            owner.onAuthChanged(); advanceUntilIdle()
            assertEquals(if (logout) 1 else 2, calls)
            if (logout) assertEquals(CloudPlaybackSourceState.Failed(CloudPlaybackSourceFailure.AuthRequired), owner.stateFor(current.occurrenceId))
            else assertTrue(owner.stateFor(current.occurrenceId) is CloudPlaybackSourceState.Resolved)
            owner.release()
        }
    }

    @Test fun authorityChangeWithoutNotificationIsCheckedBeforeRetryDispatch() = runTest {
        var auth: AuthenticatedRequestContext? = context()
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ -> calls++; failure() }, { auth })
        val current = entry()
        owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(current), current.occurrenceId); runCurrent()
        auth = context(generation = 2)
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(CloudPlaybackSourceState.Failed(CloudPlaybackSourceFailure.StaleSession), owner.stateFor(current.occurrenceId))
        owner.release()
    }

    @Test fun authProviderAndPolicyFailuresNeverRetry() = runTest {
        for (value in listOf(CloudPlaybackSourceFailure.AuthRequired, CloudPlaybackSourceFailure.StaleSession,
            CloudPlaybackSourceFailure.RateLimited, CloudPlaybackSourceFailure.InvalidResponse,
            CloudPlaybackSourceFailure.ProviderFailure(403), CloudPlaybackSourceFailure.SourceMissing)) {
            var calls = 0
            val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ -> calls++; failure(value) }, { context() })
            val current = entry()
            owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(current), current.occurrenceId)
            advanceUntilIdle()
            assertEquals(value.toString(), 1, calls)
            assertEquals(CloudPlaybackSourceState.Failed(value), owner.stateFor(current.occurrenceId))
            owner.release()
        }
    }

    @Test fun standardDoesNotRetryTransientFailure() = runTest {
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ -> calls++; failure() }, { context(KugouSessionNamespace.STANDARD) })
        val current = entry(KugouSessionNamespace.STANDARD)
        owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(current), current.occurrenceId); advanceUntilIdle()
        assertEquals(1, calls)
        assertTrue(owner.stateFor(current.occurrenceId) is CloudPlaybackSourceState.Failed)
        owner.release()
    }

    @Test fun timeoutRetriesButPausedInitialLookupDoesNot() = runTest {
        for (playing in listOf(true, false)) {
            var calls = 0
            val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ -> calls++; if (calls == 1) failure(CloudPlaybackSourceFailure.Timeout) else success() }, { context() })
            val current = entry()
            owner.onPlaybackIntentChanged(playing); owner.reconcile(listOf(current), current.occurrenceId); advanceUntilIdle()
            assertEquals(if (playing) 2 else 1, calls)
            owner.release()
        }
    }

    @Test fun backendChangeAndQueueClearCancelPendingRetry() = runTest {
        for (clear in listOf(true, false)) {
            var calls = 0
            var auth = context()
            val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ -> calls++; if (calls == 1) failure() else success() }, { auth })
            val current = entry()
            owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(current), current.occurrenceId); runCurrent()
            if (clear) owner.reconcile(emptyList(), null) else {
                auth = context(KugouSessionNamespace.STANDARD)
                val next = entry(KugouSessionNamespace.STANDARD)
                owner.reconcile(listOf(next), next.occurrenceId)
            }
            advanceUntilIdle()
            assertEquals(if (clear) 1 else 2, calls)
            assertNull(owner.stateFor(current.occurrenceId))
            owner.release()
        }
    }

    @Test fun changedSessionRejectsInFlightRetryResult() = runTest {
        val pending = CompletableDeferred<CloudPlaybackSourceResult>()
        var auth = context()
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ ->
            calls++
            when (calls) { 1 -> failure(); 2 -> withContext(NonCancellable) { pending.await() }; else -> success() }
        }, { auth })
        val current = entry()
        owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(current), current.occurrenceId)
        runCurrent(); advanceTimeBy(500); runCurrent()
        auth = context(generation = 2); owner.onAuthChanged(); runCurrent()
        val attempt = owner.attemptIdFor(current.occurrenceId)
        pending.complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/stale", null))); runCurrent()
        assertEquals(3, calls)
        assertEquals(attempt, owner.attemptIdFor(current.occurrenceId))
        assertEquals("https://media.test/fresh.mp3", (owner.stateFor(current.occurrenceId) as CloudPlaybackSourceState.Resolved).source.uri)
        owner.release()
    }

    @Test fun unexpectedLocalExceptionIsNotMisclassifiedAsRetryableNetwork() = runTest {
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ -> calls++; error("fixture local failure") }, { context() })
        val current = entry()
        owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(current), current.occurrenceId); advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(CloudPlaybackSourceState.Failed(CloudPlaybackSourceFailure.InvalidResponse), owner.stateFor(current.occurrenceId))
        owner.release()
    }

    @Test fun manualPlayDuringRetryDoesNotCreateCompetingAttemptAndReleaseCancels() = runTest {
        var calls = 0
        val owner = CloudPlaybackSourceStateMachine(this, CloudPlaybackSourceRepository { _, _ -> calls++; failure() }, { context() })
        val current = entry()
        owner.onPlaybackIntentChanged(true); owner.reconcile(listOf(current), current.occurrenceId); runCurrent()
        val attempt = owner.attemptIdFor(current.occurrenceId)
        repeat(3) { assertFalse(owner.onPlayRequested()) }
        assertEquals(attempt, owner.attemptIdFor(current.occurrenceId))
        owner.release(); advanceUntilIdle()
        assertEquals(1, calls)
        assertNull(owner.stateFor(current.occurrenceId))
    }
}

private class RecoveryEngine : PlaybackEngine {
    private val items = mutableListOf<MediaItemDescriptor>()
    private var index = -1
    private var observer: (() -> Unit)? = null
    private var requested = false
    private var attached = false
    var replacements = 0; private set
    var prepares = 0; private set
    override val currentMediaItemIndex get() = index
    override val currentMediaId get() = items.getOrNull(index)?.occurrenceId?.value
    override val playWhenReady get() = requested
    override val isPlaying get() = requested && attached
    override val positionMs = 0L
    override val durationMs = 1000L
    override val bufferedPositionMs get() = if (attached) 1000L else 0L
    override val phase get() = if (items.isEmpty()) PlaybackPhase.Idle else if (attached) PlaybackPhase.Ready else PlaybackPhase.Buffering
    override val error: PlaybackError.EngineFailure? = null
    override fun setObserver(observer: (() -> Unit)?) { this.observer = observer }
    override fun preflightItems(items: List<MediaItemDescriptor>) = Unit
    override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) { this.items.clear(); this.items.addAll(items); index = startIndex }
    override fun addItems(index: Int, items: List<MediaItemDescriptor>) { this.items.addAll(index, items) }
    override fun removeItem(index: Int) { items.removeAt(index) }
    override fun replaceItem(index: Int, item: MediaItemDescriptor) { items[index] = item; replacements++; if (index == this.index) attached = false; notifyChanged() }
    override fun clearItems() { items.clear(); index = -1 }
    override fun applyTimelinePolicy(policy: Media3TimelinePolicy) = Unit
    override fun prepare(playWhenReady: Boolean) { prepares++; requested = playWhenReady; notifyChanged() }
    override fun seekToItem(index: Int, playWhenReady: Boolean) { this.index = index; attached = false; requested = playWhenReady; notifyChanged() }
    fun advanceNaturally() { index++; attached = false; notifyChanged() }
    fun attachCurrent() { attached = true; notifyChanged() }
    fun pause() { requested = false; notifyChanged() }
    fun notifyChanged() { observer?.invoke() }
}
