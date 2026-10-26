package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttemptRegistry
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeferredRemoteMediaSourceRegistryTest {
    @Test
    fun `register before occurrence activation stays pending until reconcile then materializes`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val activeA = remoteEntry("occurrence-a")
        val incomingB = remoteEntry("occurrence-b")
        registry.reconcile(listOf(activeA))
        val handleA = RecordingHandle(activeA.occurrenceId)
        registry.register(handleA)
        registry.unregister(handleA)

        val handleB = RecordingHandle(incomingB.occurrenceId, generation = 0L)
        registry.register(handleB)

        assertFalse(handleB.invalidated)
        assertEquals(0, registry.activeHandleCount())
        assertFalse(registry.materialize(incomingB.occurrenceId, playable("too-early")))

        registry.reconcile(listOf(incomingB))
        val source = playable("promoted")

        assertTrue(registry.materialize(incomingB.occurrenceId, source))
        assertEquals(listOf(source), handleB.sources)
        assertEquals(1, registry.activeHandleCount())
    }

    @Test
    fun `late handle for retired occurrence is rejected instead of becoming pending`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val retiredA = remoteEntry("retired-a")
        val activeB = remoteEntry("active-b")
        registry.reconcile(listOf(retiredA))
        registry.reconcile(listOf(activeB))

        val lateA = RecordingHandle(retiredA.occurrenceId, generation = 0L)
        registry.register(lateA)

        assertTrue(lateA.invalidated)
        assertEquals(0, registry.activeHandleCount())
        assertFalse(registry.materialize(retiredA.occurrenceId, playable("late-a")))
    }

    @Test
    fun `pending occurrence excluded by reconcile is invalidated and cannot become pending again`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val abandoned = remoteEntry("abandoned")
        val pending = RecordingHandle(abandoned.occurrenceId, generation = 0L)
        registry.register(pending)

        assertFalse(pending.invalidated)
        registry.reconcile(listOf(remoteEntry("different")))

        assertTrue(pending.invalidated)
        assertFalse(registry.materialize(abandoned.occurrenceId, playable("late")))
        val retry = RecordingHandle(abandoned.occurrenceId, generation = 0L)
        registry.register(retry)
        assertTrue(retry.invalidated)
    }

    @Test
    fun `inactive noninitial generation is rejected and active generation must match exactly`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("generation-fence")
        val inactiveGenerationThree = RecordingHandle(entry.occurrenceId, generation = 3L)
        registry.register(inactiveGenerationThree)
        assertTrue(inactiveGenerationThree.invalidated)

        registry.reconcile(listOf(entry))
        assertEquals(0L, registry.resetGeneration(entry.occurrenceId, 4L))
        val staleGenerationThree = RecordingHandle(entry.occurrenceId, generation = 3L)
        registry.register(staleGenerationThree)
        val currentGenerationFour = RecordingHandle(entry.occurrenceId, generation = 4L)
        registry.register(currentGenerationFour)

        assertTrue(staleGenerationThree.invalidated)
        assertFalse(currentGenerationFour.invalidated)
        val source = playable("generation-four")
        assertTrue(registry.materialize(entry.occurrenceId, 4L, source))
        assertEquals(listOf(source), currentGenerationFour.sources)
    }

    @Test
    fun `unregister of replaced pending handle cannot remove newer pending handle`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("pending-replacement")
        val old = RecordingHandle(entry.occurrenceId)
        val newer = RecordingHandle(entry.occurrenceId)
        registry.register(old)
        registry.register(newer)

        assertTrue(old.invalidated)
        registry.unregister(old)
        registry.reconcile(listOf(entry))
        val source = playable("newer-pending")

        assertTrue(registry.materialize(entry.occurrenceId, source))
        assertEquals(listOf(source), newer.sources)
        assertEquals(1, registry.activeHandleCount())
    }

    @Test
    fun `rapid A to B to C cannot cross wire abandoned occurrences`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entryA = remoteEntry("rapid-a")
        val entryB = remoteEntry("rapid-b")
        val entryC = remoteEntry("rapid-c")
        registry.reconcile(listOf(entryA))
        val handleA = RecordingHandle(entryA.occurrenceId)
        registry.register(handleA)

        registry.reconcile(emptyList())
        val handleB = RecordingHandle(entryB.occurrenceId)
        registry.register(handleB)
        registry.reconcile(listOf(entryC))
        val handleC = RecordingHandle(entryC.occurrenceId)
        registry.register(handleC)

        assertTrue(handleA.invalidated)
        assertTrue(handleB.invalidated)
        assertFalse(registry.materialize(entryA.occurrenceId, playable("late-a")))
        assertFalse(registry.materialize(entryB.occurrenceId, playable("late-b")))
        val sourceC = playable("current-c")
        assertTrue(registry.materialize(entryC.occurrenceId, sourceC))
        assertEquals(listOf(sourceC), handleC.sources)

        val lateA = RecordingHandle(entryA.occurrenceId)
        val lateB = RecordingHandle(entryB.occurrenceId)
        registry.register(lateA)
        registry.register(lateB)
        assertTrue(lateA.invalidated)
        assertTrue(lateB.invalidated)
    }

    @Test
    fun `registry release invalidates pending handle and rejects later resurrection`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("pending-release")
        val pending = RecordingHandle(entry.occurrenceId)
        registry.register(pending)

        registry.release()

        assertTrue(pending.invalidated)
        val afterRelease = RecordingHandle(entry.occurrenceId)
        registry.register(afterRelease)
        registry.reconcile(listOf(entry))
        assertTrue(afterRelease.invalidated)
        assertFalse(registry.materialize(entry.occurrenceId, playable("after-release")))
        assertEquals(0, registry.activeHandleCount())
        assertEquals(0, registry.acceptedDeliveryCount())
    }

    @Test
    fun `duplicate same generation delivery does not materialize handle twice`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("idempotent")
        val handle = RecordingHandle(entry.occurrenceId)
        val source = playable("same")
        registry.reconcile(listOf(entry))
        registry.register(handle)

        assertTrue(registry.materialize(entry.occurrenceId, 0L, source))
        assertTrue(registry.materialize(entry.occurrenceId, 0L, source))

        assertEquals(listOf(source), handle.sources)
        assertEquals(1, registry.acceptedDeliveryCount())
    }

    @Test
    fun `accepted result before source registration remains sticky and replays to replacement handle`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("occurrence-a")
        val source = playable("a")

        registry.reconcile(listOf(entry))
        assertTrue(registry.materialize(entry.occurrenceId, source))
        assertEquals(1, registry.acceptedDeliveryCount())

        val firstHandle = RecordingHandle(entry.occurrenceId)
        registry.register(firstHandle)
        val replacementHandle = RecordingHandle(entry.occurrenceId)
        registry.register(replacementHandle)

        assertEquals(listOf(source), firstHandle.sources)
        assertTrue(firstHandle.invalidated)
        assertEquals(listOf(source), replacementHandle.sources)
        assertEquals(1, registry.acceptedDeliveryCount())
        assertFalse(registry.materialize(entry.occurrenceId, playable("second")))
    }

    @Test
    fun `materialize racing handle replacement cannot lose accepted source`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("occurrence")
        val first = BlockingHandle(entry.occurrenceId)
        val second = RecordingHandle(entry.occurrenceId)
        registry.reconcile(listOf(entry))
        registry.register(first)
        val source = playable("accepted")
        val materialize = FutureTask { registry.materialize(entry.occurrenceId, source) }
        Thread(materialize, "a4-b-materialize-race").start()

        assertTrue(first.materializeEntered.await(5, TimeUnit.SECONDS))
        registry.register(second)
        first.allowMaterialize.countDown()

        assertTrue(materialize.get(5, TimeUnit.SECONDS))
        assertTrue(first.invalidated)
        assertTrue(first.sources.isEmpty())
        assertEquals(listOf(source), second.sources)
        assertEquals(1, registry.acceptedDeliveryCount())
    }

    @Test
    fun `register replay racing handle replacement cannot destructively remove accepted source`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("occurrence")
        val source = playable("accepted")
        registry.reconcile(listOf(entry))
        assertTrue(registry.materialize(entry.occurrenceId, source))
        val first = BlockingHandle(entry.occurrenceId)
        val second = RecordingHandle(entry.occurrenceId)
        val firstRegistration = FutureTask {
            registry.register(first)
            true
        }
        Thread(firstRegistration, "a4-b-register-race").start()

        assertTrue(first.materializeEntered.await(5, TimeUnit.SECONDS))
        registry.register(second)
        first.allowMaterialize.countDown()

        assertTrue(firstRegistration.get(5, TimeUnit.SECONDS))
        assertTrue(first.invalidated)
        assertTrue(first.sources.isEmpty())
        assertEquals(listOf(source), second.sources)
        assertEquals(1, registry.acceptedDeliveryCount())
    }

    @Test
    fun `duplicate canonical songs retain independent occurrence handles`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val first = remoteEntry("occurrence-1")
        val second = remoteEntry("occurrence-2")
        val firstHandle = RecordingHandle(first.occurrenceId)
        val secondHandle = RecordingHandle(second.occurrenceId)
        registry.reconcile(listOf(first, second))
        registry.register(firstHandle)
        registry.register(secondHandle)

        assertTrue(registry.materialize(first.occurrenceId, playable("same-song-first")))

        assertEquals(1, firstHandle.sources.size)
        assertTrue(secondHandle.sources.isEmpty())
        assertEquals(first.song!!.id, second.song!!.id)
    }

    @Test
    fun `old handle release cannot unregister or overwrite newer handle`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("occurrence")
        val old = RecordingHandle(entry.occurrenceId)
        val newer = RecordingHandle(entry.occurrenceId)
        registry.reconcile(listOf(entry))
        registry.register(old)
        registry.register(newer)

        registry.unregister(old)
        assertTrue(registry.materialize(entry.occurrenceId, playable("new")))

        assertTrue(old.invalidated)
        assertEquals(1, newer.sources.size)
        assertEquals(1, registry.activeHandleCount())
    }

    @Test
    fun `remove clear and replacement clean sticky accepted deliveries without resurrection`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val first = remoteEntry("first")
        val second = remoteEntry("second")
        val firstHandle = RecordingHandle(first.occurrenceId)
        registry.reconcile(listOf(first, second))
        registry.register(firstHandle)
        assertTrue(registry.materialize(first.occurrenceId, playable("first")))
        assertTrue(registry.materialize(second.occurrenceId, playable("second")))
        assertEquals(2, registry.acceptedDeliveryCount())

        registry.reconcile(listOf(second))
        assertTrue(firstHandle.invalidated)
        assertEquals(1, registry.acceptedDeliveryCount())
        assertFalse(registry.materialize(first.occurrenceId, playable("late")))
        val staleFirst = RecordingHandle(first.occurrenceId)
        registry.register(staleFirst)
        assertTrue(staleFirst.sources.isEmpty())

        registry.reconcile(emptyList())
        assertEquals(0, registry.acceptedDeliveryCount())
        assertFalse(registry.materialize(second.occurrenceId, playable("after-clear")))

        val replacement = remoteEntry("replacement")
        registry.reconcile(listOf(replacement))
        assertTrue(registry.materialize(replacement.occurrenceId, playable("replacement")))
        assertEquals(1, registry.acceptedDeliveryCount())
        registry.reconcile(listOf(remoteEntry("new-occurrence")))
        assertEquals(0, registry.acceptedDeliveryCount())
        val staleReplacement = RecordingHandle(replacement.occurrenceId)
        registry.register(staleReplacement)
        assertTrue(staleReplacement.sources.isEmpty())
    }

    @Test
    fun `service release invalidates every handle and rejects resurrection`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("occurrence")
        val handle = RecordingHandle(entry.occurrenceId)
        registry.reconcile(listOf(entry))
        registry.register(handle)

        registry.release()

        assertTrue(handle.invalidated)
        assertEquals(0, registry.activeHandleCount())
        assertEquals(0, registry.acceptedDeliveryCount())
        assertFalse(registry.materialize(entry.occurrenceId, playable("late")))
    }

    @Test
    fun `generation reset invalidates old deferred child and rejects stale attempt materialization`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("generation-occurrence")
        registry.reconcile(listOf(entry))
        val base = RecordingHandle(entry.occurrenceId, generation = 0L)
        registry.register(base)
        assertTrue(registry.materialize(entry.occurrenceId, 0L, playable("base")))

        assertEquals(0L, registry.resetGeneration(entry.occurrenceId, 4L))
        assertTrue(base.invalidated)

        val stale = RecordingHandle(entry.occurrenceId, generation = 0L)
        registry.register(stale)
        assertTrue(stale.invalidated)
        val current = RecordingHandle(entry.occurrenceId, generation = 4L)
        registry.register(current)

        assertFalse(registry.materialize(entry.occurrenceId, 3L, playable("stale-attempt")))
        val accepted = playable("generation-four")
        assertTrue(registry.materialize(entry.occurrenceId, 4L, accepted))
        assertEquals(listOf(accepted), current.sources)

        assertEquals(4L, registry.resetGeneration(entry.occurrenceId, 5L))
        assertTrue(current.invalidated)
        assertFalse(registry.materialize(entry.occurrenceId, 4L, playable("late-four")))
    }

    @Test
    fun `source open failure observer accepts only current generation and source attempt`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("failure-fence")
        val observed = mutableListOf<RemoteSourceOpenFailureEvent>()
        registry.reconcile(listOf(entry))
        registry.setSourceOpenFailureObserver(observed::add)
        assertTrue(registry.materialize(entry.occurrenceId, 0L, 7L, playable("current")))

        val current = RemoteSourceOpenFailureEvent(
            RemoteSourceOpenAttemptContext(entry.occurrenceId, 7L, 0L),
            RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
        )
        registry.reportSourceOpenFailure(current)
        assertEquals(listOf(current), observed)

        registry.reportSourceOpenFailure(current.copy(context = current.context.copy(sourceAttemptId = 6L)))
        registry.reportSourceOpenFailure(current.copy(context = current.context.copy(deferredGeneration = 1L)))
        assertEquals(1, observed.size)

        assertEquals(0L, registry.resetGeneration(entry.occurrenceId, 1L))
        registry.reportSourceOpenFailure(current)
        assertEquals(1, observed.size)
    }

    @Test
    fun `coordinator replays accepted A4-A result when source registers after completion`() = runBlocking {
        val repository = ControlledRepository()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stateMachine = RemotePlaybackSourceStateMachine(scope, repository)
        val registry = DeferredRemoteMediaSourceRegistry()
        val engine = TestPlaybackEngine()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteSourceStateMachine = stateMachine,
            remoteMaterializationRegistry = registry,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(validRemoteEntry("incoming")), 0, true))
            val playlistMutations = engine.playlistMutationCount
            val policyApplications = engine.timelinePolicyApplicationCount
            val admittedId = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            repository.calls.single().complete(RemotePlaybackSourceResult.Success(playable("accepted")))
            yield()

            assertEquals(1, registry.acceptedDeliveryCount())
            val lateHandle = RecordingHandle(admittedId)
            registry.register(lateHandle)

            assertEquals(listOf(playable("accepted")), lateHandle.sources)
            assertEquals(1, registry.acceptedDeliveryCount())
            assertEquals(playlistMutations, engine.playlistMutationCount)
            assertEquals(policyApplications, engine.timelinePolicyApplicationCount)
        } finally {
            coordinator.release()
            stateMachine.release()
            scope.cancel()
        }
    }

    @Test
    fun `resolved source materializes controlled deferred handle and media3 attach reports attached true`() = runBlocking {
        val repository = ControlledRepository()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stateMachine = RemotePlaybackSourceStateMachine(scope, repository)
        val registry = DeferredRemoteMediaSourceRegistry()
        val coordinator = ServicePlaybackCoordinator(
            engine = TestPlaybackEngine(),
            remoteSourceStateMachine = stateMachine,
            remoteMaterializationRegistry = registry,
        )
        val lines = mutableListOf<String>()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        try {
            assertTrue(coordinator.replaceQueue(listOf(validRemoteEntry("attached-occurrence")), 0, true))
            val occurrenceId = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            val handle = RecordingHandle(occurrenceId)
            registry.register(handle)

            repository.calls.single().complete(RemotePlaybackSourceResult.Success(playable("attached")))
            yield()

            assertTrue(handle.isAttached)
            assertTrue(registry.isAttached(occurrenceId))
            assertTrue(
                lines.any {
                    it.contains("event=MEDIA3_ATTACH") &&
                        it.contains("attempted=true") &&
                        it.contains("attached=true")
                },
            )
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
            PlaybackDiagnosticAttemptRegistry.clear()
            coordinator.release()
            stateMachine.release()
            scope.cancel()
        }
    }

    @Test
    fun `A4-A failure manual retry replaces generation and materializes retry into fresh handle`() = runBlocking {
        val repository = ControlledRepository()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stateMachine = RemotePlaybackSourceStateMachine(scope, repository)
        val registry = DeferredRemoteMediaSourceRegistry()
        var replacement: MediaItemDescriptor? = null
        val engine = object : PlaybackEngine by TestPlaybackEngine() {
            override fun replaceItem(index: Int, item: MediaItemDescriptor) {
                assertEquals(0, index)
                replacement = item
            }
        }
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteSourceStateMachine = stateMachine,
            remoteMaterializationRegistry = registry,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(validRemoteEntry("incoming")), 0, true))
            val admittedId = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            assertEquals(0L, registry.generationFor(admittedId))
            val oldHandle = RecordingHandle(admittedId, generation = 0L)
            registry.register(oldHandle)
            repository.calls.single().complete(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
            )
            yield()

            assertTrue(oldHandle.sources.isEmpty())
            assertTrue(coordinator.snapshot.error is PlaybackError.SourceUnavailable)
            assertEquals(admittedId, coordinator.snapshot.currentOccurrence?.occurrenceId)
            coordinator.onPlayRequested()
            assertEquals(2, repository.calls.size)
            assertEquals(1L, registry.generationFor(admittedId))
            assertEquals(1L, checkNotNull(replacement).deferredGeneration)
            assertEquals(admittedId, checkNotNull(replacement).occurrenceId)
            assertEquals(admittedId, coordinator.snapshot.currentOccurrence?.occurrenceId)
            assertTrue(oldHandle.invalidated)
            assertTrue(oldHandle.sources.isEmpty())

            val newHandle = RecordingHandle(admittedId, generation = 1L)
            registry.register(newHandle)
            assertFalse(registry.materialize(admittedId, 0L, 2L, playable("stale")))
            repository.calls.last().complete(RemotePlaybackSourceResult.Success(playable("retry")))
            yield()

            assertTrue(oldHandle.sources.isEmpty())
            assertTrue(oldHandle.invalidated)
            assertFalse(newHandle.invalidated)
            assertEquals(listOf(playable("retry")), newHandle.sources)
            assertEquals(1L, registry.generationFor(admittedId))
            assertEquals(2L, registry.acceptedSourceAttemptIdFor(admittedId))
            assertEquals(2, repository.calls.size)
            assertEquals(admittedId, coordinator.snapshot.currentOccurrence?.occurrenceId)
        } finally {
            coordinator.release()
            stateMachine.release()
            scope.cancel()
        }
    }

    @Test
    fun `accepted non-current occurrence replays later without another A3 resolution`() = runBlocking {
        val repository = ControlledRepository()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stateMachine = RemotePlaybackSourceStateMachine(scope, repository)
        val registry = DeferredRemoteMediaSourceRegistry()
        val coordinator = ServicePlaybackCoordinator(
            engine = TestPlaybackEngine(),
            remoteSourceStateMachine = stateMachine,
            remoteMaterializationRegistry = registry,
        )
        try {
            assertTrue(
                coordinator.replaceQueue(
                    listOf(validRemoteEntry("remote"), deterministicEntry("local-next")),
                    0,
                    true,
                ),
            )
            val acceptedOccurrence = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            val nextOccurrence = coordinator.snapshot.queueEntries[1].occurrenceId
            val source = playable("accepted")
            repository.calls.single().complete(RemotePlaybackSourceResult.Success(source))
            yield()

            assertEquals(1, registry.acceptedDeliveryCount())
            assertEquals(1, repository.calls.size)
            assertTrue(coordinator.playOccurrence(nextOccurrence))
            assertEquals(nextOccurrence, coordinator.snapshot.currentOccurrence?.occurrenceId)
            assertEquals(1, repository.calls.size)

            val lateHandle = RecordingHandle(acceptedOccurrence)
            registry.register(lateHandle)

            assertEquals(listOf(source), lateHandle.sources)
            assertEquals(1, registry.acceptedDeliveryCount())
            assertEquals(1, repository.calls.size)
        } finally {
            coordinator.release()
            stateMachine.release()
            scope.cancel()
        }
    }

    private class RecordingHandle(
        override val occurrenceId: PlaybackQueueEntryId,
        override val generation: Long = 0L,
    ) : DeferredRemoteMediaSourceHandle {
        val sources = mutableListOf<RemotePlayableSource>()
        var invalidated = false

        override val isAttached: Boolean
            get() = !invalidated && sources.isNotEmpty()

        override fun materialize(source: RemotePlayableSource): Boolean {
            if (invalidated || sources.isNotEmpty()) return false
            sources += source
            return true
        }

        override fun invalidate() {
            invalidated = true
        }
    }

    private class BlockingHandle(
        override val occurrenceId: PlaybackQueueEntryId,
    ) : DeferredRemoteMediaSourceHandle {
        val materializeEntered = CountDownLatch(1)
        val allowMaterialize = CountDownLatch(1)
        val sources = mutableListOf<RemotePlayableSource>()

        @Volatile
        var invalidated = false

        override fun materialize(source: RemotePlayableSource): Boolean {
            materializeEntered.countDown()
            check(allowMaterialize.await(5, TimeUnit.SECONDS)) { "Timed out waiting to complete deterministic handoff" }
            synchronized(this) {
                if (invalidated || sources.isNotEmpty()) return false
                sources += source
                return true
            }
        }

        override fun invalidate() {
            invalidated = true
        }
    }

    private fun playable(suffix: String) = RemotePlayableSource(
        uri = "https://example.test/$suffix.mp3",
        resolvedQuality = null,
    )

    private fun remoteEntry(occurrenceId: String) = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(occurrenceId),
        song = Song(
            id = "remote-song",
            hash = "hash",
            title = "Remote",
            artist = "Samoyed",
            album = null,
            artworkUrl = null,
            durationMs = 10_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Free,
        ),
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
    )

    private fun validRemoteEntry(occurrenceId: String): PlaybackQueueEntry {
        val ref = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Song,
            nativeId = "native-song",
        )
        val song = remoteEntry(occurrenceId).song!!.copy(id = ref.canonicalId())
        return PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(occurrenceId),
            song = song,
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
    }

    private fun deterministicEntry(occurrenceId: String): PlaybackQueueEntry =
        remoteEntry(occurrenceId).copy(
            sourceContext = PlaybackSourceContext.DeterministicDemo("stage2/$occurrenceId.wav"),
            remoteBinding = null,
        )

    private class ControlledRepository : RemotePlaybackSourceRepository {
        val calls = mutableListOf<CompletableDeferred<RemotePlaybackSourceResult>>()

        override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult =
            CompletableDeferred<RemotePlaybackSourceResult>().also(calls::add).await()
    }
}
