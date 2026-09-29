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
        assertEquals(first.song.id, second.song.id)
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
    fun `A4-A failure leaves handle unresolved and retry success materializes same handle`() = runBlocking {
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
            assertTrue(coordinator.replaceQueue(listOf(validRemoteEntry("incoming")), 0, true))
            val admittedId = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            val handle = RecordingHandle(admittedId)
            registry.register(handle)
            repository.calls.single().complete(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
            )
            yield()

            assertTrue(handle.sources.isEmpty())
            assertTrue(coordinator.snapshot.error is PlaybackError.SourceUnavailable)
            coordinator.onPlayRequested()
            assertEquals(2, repository.calls.size)
            repository.calls.last().complete(RemotePlaybackSourceResult.Success(playable("retry")))
            yield()

            assertEquals(listOf(playable("retry")), handle.sources)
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
        return remoteEntry(occurrenceId).copy(song = remoteEntry(occurrenceId).song.copy(id = ref.canonicalId()))
    }

    private fun deterministicEntry(occurrenceId: String): PlaybackQueueEntry =
        remoteEntry(occurrenceId).copy(
            sourceContext = PlaybackSourceContext.DeterministicDemo("stage2/$occurrenceId.wav"),
        )

    private class ControlledRepository : RemotePlaybackSourceRepository {
        val calls = mutableListOf<CompletableDeferred<RemotePlaybackSourceResult>>()

        override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult =
            CompletableDeferred<RemotePlaybackSourceResult>().also(calls::add).await()
    }
}
