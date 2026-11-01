package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudC2LifecycleTargetedRepairTest {
    @Test
    fun failedCloudUrlExplicitRetryResolvesFreshUrlAndRepreparesSameQueueOccurrenceForStandardAndLite() = runBlocking {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val context = context(namespace)
            val urls = ArrayDeque(listOf("https://media.test/a", "https://media.test/b"))
            var resolves = 0
            val cloud = CloudPlaybackSourceStateMachine(
                scope = scope,
                repository = CloudPlaybackSourceRepository { _, _ ->
                    resolves++
                    CloudPlaybackSourceResult.Success(RemotePlayableSource(urls.removeFirst(), null))
                },
                contextProvider = { context },
                sourceContextProvider = { context },
            )
            val registry = DeferredRemoteMediaSourceRegistry()
            val engine = LifecycleEngine()
            val coordinator = ServicePlaybackCoordinator(
                engine = engine,
                remoteMaterializationRegistry = registry,
                cloudSourceStateMachine = cloud,
            )
            try {
                val current = entry(namespace)
                val next = entry(namespace)
                assertTrue(coordinator.replaceQueue(listOf(current, next), 0, true))
                yield()
                val currentId = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
                val oldGeneration = checkNotNull(registry.generationFor(currentId))
                assertEquals(1, resolves)

                val initialDelivery = mutableListOf<RemotePlayableSource>()
                registry.register(recordingHandle(currentId, oldGeneration, initialDelivery))
                assertEquals("https://media.test/a", initialDelivery.single().uri)

                engine.failMediaOpen()
                assertEquals(PlaybackPhase.Error, coordinator.snapshot.phase)
                assertEquals(1, resolves)
                val prepareBeforeRetry = engine.prepareCallCount

                // Mirrors MediaController.play(): an idle/error player may be prepared before the
                // MediaSession callback tells the domain owner that this is an explicit Play.
                engine.prepare(true)
                coordinator.onPlayRequested()
                yield()

                val newGeneration = checkNotNull(registry.generationFor(currentId))
                assertEquals(2, resolves)
                assertNotEquals(oldGeneration, newGeneration)
                assertEquals(newGeneration, engine.descriptors[0].deferredGeneration)
                assertEquals(currentId, coordinator.snapshot.currentOccurrence?.occurrenceId)
                assertEquals(2, coordinator.snapshot.queueEntries.size)
                assertTrue(engine.prepareCallCount >= prepareBeforeRetry + 2)

                val retryDelivery = mutableListOf<RemotePlayableSource>()
                registry.register(recordingHandle(currentId, newGeneration, retryDelivery))
                assertEquals("https://media.test/b", retryDelivery.single().uri)
                assertEquals(cloud.attemptIdFor(currentId), registry.acceptedSourceAttemptIdFor(currentId))
            } finally {
                coordinator.release()
                cloud.release()
                scope.cancel()
            }
        }
    }

    @Test
    fun normalResolvedCloudPlayDoesNotReResolveOrReplaceDeferredGeneration() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var resolves = 0
        val cloud = CloudPlaybackSourceStateMachine(
            scope,
            CloudPlaybackSourceRepository { _, _ ->
                resolves++
                CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/stable", null))
            },
            { cloudTestContext() },
        )
        val registry = DeferredRemoteMediaSourceRegistry()
        val engine = LifecycleEngine()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteMaterializationRegistry = registry,
            cloudSourceStateMachine = cloud,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(cloudTestEntry()), 0, true))
            yield()
            val id = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            val generation = registry.generationFor(id)

            coordinator.onPlayRequested()
            coordinator.onPlayRequested()

            assertEquals(1, resolves)
            assertEquals(generation, registry.generationFor(id))
            assertTrue(cloud.stateFor(id) is CloudPlaybackSourceState.Resolved)
        } finally {
            coordinator.release()
            cloud.release()
            scope.cancel()
        }
    }

    @Test
    fun failedCurrentCloudRowReselectionRefreshesSourceWithoutAdvancingQueue() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var resolves = 0
        val cloud = CloudPlaybackSourceStateMachine(
            scope,
            CloudPlaybackSourceRepository { _, _ ->
                resolves++
                CloudPlaybackSourceResult.Success(
                    RemotePlayableSource("https://media.test/row-$resolves", null),
                )
            },
            { cloudTestContext() },
        )
        val registry = DeferredRemoteMediaSourceRegistry()
        val engine = LifecycleEngine()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteMaterializationRegistry = registry,
            cloudSourceStateMachine = cloud,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(cloudTestEntry(), cloudTestEntry()), 0, true))
            yield()
            val currentId = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            engine.failMediaOpen()
            assertEquals(1, resolves)

            assertTrue(coordinator.playOccurrence(currentId))
            yield()

            assertEquals(2, resolves)
            assertEquals(currentId, coordinator.snapshot.currentOccurrence?.occurrenceId)
            assertEquals(2, coordinator.snapshot.queueEntries.size)
        } finally {
            coordinator.release()
            cloud.release()
            scope.cancel()
        }
    }

    @Test
    fun retryLateResultCannotCrossNewSessionGeneration() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var context: AuthenticatedRequestContext? = cloudTestContext()
        val calls = mutableListOf<CompletableDeferred<CloudPlaybackSourceResult>>()
        val cloud = CloudPlaybackSourceStateMachine(
            scope,
            CloudPlaybackSourceRepository { _, _ ->
                CompletableDeferred<CloudPlaybackSourceResult>().also(calls::add)
                    .let { withContext(NonCancellable) { it.await() } }
            },
            { context },
        )
        val registry = DeferredRemoteMediaSourceRegistry()
        val engine = LifecycleEngine()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteMaterializationRegistry = registry,
            cloudSourceStateMachine = cloud,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(cloudTestEntry()), 0, true))
            val id = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            calls[0].complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/a", null)))
            yield()
            engine.failMediaOpen()
            engine.prepare(true)
            coordinator.onPlayRequested()
            assertEquals(2, calls.size)
            val retryAttempt = cloud.attemptIdFor(id)

            context = cloudTestContext(2)
            cloud.onAuthChanged()
            assertEquals(3, calls.size)
            assertNotEquals(retryAttempt, cloud.attemptIdFor(id))

            calls[1].complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/stale-b", null)))
            yield()
            assertFalse((cloud.stateFor(id) as? CloudPlaybackSourceState.Resolved)?.source?.uri == "https://media.test/stale-b")

            calls[2].complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/current-c", null)))
            yield()
            assertEquals(
                "https://media.test/current-c",
                (cloud.stateFor(id) as CloudPlaybackSourceState.Resolved).source.uri,
            )
        } finally {
            coordinator.release()
            cloud.release()
            scope.cancel()
        }
    }

    private fun entry(namespace: KugouSessionNamespace): PlaybackQueueEntry {
        val base = cloudTestEntry()
        val source = base.sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
        return base.copy(
            sourceContext = source.copy(
                membershipId = source.membershipId.copy(sessionNamespace = namespace),
            ),
        )
    }

    private fun context(namespace: KugouSessionNamespace): AuthenticatedRequestContext =
        cloudTestContext().copy(
            sessionGeneration = SessionGeneration(1, namespace),
            sessionNamespace = namespace,
        )

    private fun recordingHandle(
        occurrenceId: PlaybackQueueEntryId,
        generation: Long,
        delivered: MutableList<RemotePlayableSource>,
    ): DeferredRemoteMediaSourceHandle = object : DeferredRemoteMediaSourceHandle {
        override val occurrenceId = occurrenceId
        override val generation = generation
        override fun materialize(source: RemotePlayableSource): Boolean {
            delivered += source
            return true
        }
        override fun materialize(source: RemotePlayableSource, sourceAttemptId: Long?): Boolean {
            delivered += source
            return true
        }
        override fun invalidate() = Unit
    }
}

private class LifecycleEngine : PlaybackEngine {
    private val items = mutableListOf<MediaItemDescriptor>()
    val descriptors: List<MediaItemDescriptor> get() = items.toList()
    var prepareCallCount = 0
        private set
    private var index = -1
    private var observer: (() -> Unit)? = null
    private var failure: PlaybackError.EngineFailure? = null
    private var playing = false

    override val currentMediaItemIndex get() = index
    override val currentMediaId get() = items.getOrNull(index)?.occurrenceId?.value
    override val isPlaying get() = playing && failure == null
    override val playWhenReady get() = playing
    override val positionMs = 0L
    override val durationMs = 0L
    override val bufferedPositionMs = 0L
    override val phase get() = when {
        failure != null -> PlaybackPhase.Error
        items.isEmpty() -> PlaybackPhase.Idle
        else -> PlaybackPhase.Ready
    }
    override val error get() = failure

    override fun setObserver(observer: (() -> Unit)?) { this.observer = observer }
    override fun preflightItems(items: List<MediaItemDescriptor>) = Unit
    override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) {
        this.items.clear()
        this.items.addAll(items)
        index = startIndex
        failure = null
        observer?.invoke()
    }
    override fun addItems(index: Int, items: List<MediaItemDescriptor>) {
        this.items.addAll(index, items)
        observer?.invoke()
    }
    override fun removeItem(index: Int) {
        items.removeAt(index)
        observer?.invoke()
    }
    override fun replaceItem(index: Int, item: MediaItemDescriptor) {
        items[index] = item
        failure = null
        observer?.invoke()
    }
    override fun clearItems() {
        items.clear()
        index = -1
        observer?.invoke()
    }
    override fun applyTimelinePolicy(policy: Media3TimelinePolicy) = Unit
    override fun prepare(playWhenReady: Boolean) {
        prepareCallCount++
        playing = playWhenReady
        observer?.invoke()
    }
    override fun seekToItem(index: Int, playWhenReady: Boolean) {
        this.index = index
        playing = playWhenReady
        observer?.invoke()
    }

    fun failMediaOpen() {
        failure = PlaybackError.EngineFailure("HTTP 403 expired Cloud URL")
        playing = false
        observer?.invoke()
    }
}
