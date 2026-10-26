package com.wenking.samoyedmusic.playback

import androidx.media3.common.C
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import kotlinx.coroutines.CancellationException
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQualityOccurrenceSwitchTest {
    @Test
    fun `occurrence override is isolated from duplicate song identity and falls back to global after current changes`() = runBlocking {
        Harness(globalQuality = AudioQuality.HighQuality).use { harness ->
            val song = remoteSong("same-song")
            val first = remoteEntry("first-occurrence", song)
            val second = remoteEntry("second-occurrence", song)

            harness.owner.reconcile(listOf(first, second), first.occurrenceId)
            harness.repository.calls.single().result.complete(success("first", AudioQuality.HighQuality))
            yield()

            assertTrue(harness.owner.requestQualitySwitch(first.occurrenceId, AudioQuality.HiRes))
            val switch = harness.repository.calls.last()
            assertEquals(AudioQuality.HiRes, switch.request.requestedQuality)
            switch.result.complete(success("first-hires", AudioQuality.HiRes))
            yield()
            val candidate = checkNotNull(harness.owner.pendingQualitySwitchCandidateFor(first.occurrenceId))
            assertTrue(harness.owner.commitQualitySwitch(first.occurrenceId, candidate.attemptId))

            assertEquals(
                OccurrencePlaybackQualityOverride(first.occurrenceId, AudioQuality.HiRes),
                harness.owner.overrideFor(first.occurrenceId),
            )
            assertNull(harness.owner.overrideFor(second.occurrenceId))

            harness.owner.reconcile(listOf(first, second), second.occurrenceId)

            assertNull(harness.owner.overrideFor(first.occurrenceId))
            assertEquals(AudioQuality.HighQuality, harness.owner.effectiveRequestedQualityFor(second.occurrenceId))
        }
    }

    @Test
    fun `manual switch keeps factual source until commit and failed candidate restores prior override`() = runBlocking {
        Harness(globalQuality = AudioQuality.Standard).use { harness ->
            val entry = remoteEntry("current", remoteSong("current"))
            harness.owner.reconcile(listOf(entry), entry.occurrenceId)
            harness.repository.calls.single().result.complete(success("source-a", AudioQuality.Standard))
            yield()
            val sourceA = (harness.owner.stateFor(entry.occurrenceId) as RemotePlaybackSourceState.Resolved).source

            assertTrue(harness.owner.requestQualitySwitch(entry.occurrenceId, AudioQuality.SuperQuality))
            assertEquals(sourceA, (harness.owner.stateFor(entry.occurrenceId) as RemotePlaybackSourceState.Resolved).source)
            harness.repository.calls.last().result.complete(success("source-b", AudioQuality.Standard))
            yield()
            val candidate = checkNotNull(harness.owner.pendingQualitySwitchCandidateFor(entry.occurrenceId))

            assertEquals(AudioQuality.SuperQuality, candidate.requestedQuality)
            assertEquals(AudioQuality.Standard, candidate.source.resolvedQuality)
            assertEquals(sourceA, (harness.owner.stateFor(entry.occurrenceId) as RemotePlaybackSourceState.Resolved).source)
            assertTrue(harness.owner.commitQualitySwitch(entry.occurrenceId, candidate.attemptId))
            assertEquals(candidate.source, (harness.owner.stateFor(entry.occurrenceId) as RemotePlaybackSourceState.Resolved).source)
            assertEquals(AudioQuality.SuperQuality, harness.owner.overrideFor(entry.occurrenceId)?.requestedQuality)

            assertTrue(harness.owner.requestQualitySwitch(entry.occurrenceId, AudioQuality.HiRes))
            harness.repository.calls.last().result.complete(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
            )
            yield()

            assertNull(harness.owner.pendingQualitySwitchCandidateFor(entry.occurrenceId))
            assertEquals(candidate.source, (harness.owner.stateFor(entry.occurrenceId) as RemotePlaybackSourceState.Resolved).source)
            assertEquals(AudioQuality.SuperQuality, harness.owner.overrideFor(entry.occurrenceId)?.requestedQuality)
        }
    }

    @Test
    fun `newer manual switch attempt fences stale older completion for the same occurrence`() = runBlocking {
        Harness(repository = ControlledRepository(ignoreCancellation = true)).use { harness ->
            val entry = remoteEntry("current", remoteSong("current"))
            harness.owner.reconcile(listOf(entry), entry.occurrenceId)
            harness.repository.calls.single().result.complete(success("source-a", AudioQuality.Standard))
            yield()

            assertTrue(harness.owner.requestQualitySwitch(entry.occurrenceId, AudioQuality.SuperQuality))
            val stale = harness.repository.calls.last()
            assertTrue(harness.owner.requestQualitySwitch(entry.occurrenceId, AudioQuality.HiRes))
            val latest = harness.repository.calls.last()

            latest.result.complete(success("latest", AudioQuality.HiRes))
            yield()
            val accepted = checkNotNull(harness.owner.pendingQualitySwitchCandidateFor(entry.occurrenceId))
            assertEquals(AudioQuality.HiRes, accepted.requestedQuality)

            stale.result.complete(success("stale", AudioQuality.SuperQuality))
            yield()

            assertEquals(accepted, harness.owner.pendingQualitySwitchCandidateFor(entry.occurrenceId))
            assertEquals(latest.request.requestedQuality, accepted.requestedQuality)
        }
    }

    @Test
    fun `manual quality switch rejects non current non remote and unknown quality requests`() = runBlocking {
        Harness().use { harness ->
            val current = remoteEntry("current", remoteSong("current"))
            val other = remoteEntry("other", remoteSong("other"))
            val local = PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("local"),
                song = localSong("local"),
                source = PlaybackQueueSource.LocalLibrary,
                sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/audio/local"),
            )
            val managed = PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("managed"),
                song = localSong("managed"),
                source = PlaybackQueueSource.ManagedDownload,
                sourceContext = PlaybackSourceContext.LocalMediaLocation("file:///managed/audio.mp3"),
            )
            val cloud = PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("cloud"),
                song = remoteSong("cloud"),
                source = PlaybackQueueSource.PrivateMusicCloud,
                sourceContext = cloudCanonicalTestEntry(remoteSong("cloud")).sourceContext,
            )
            val demo = PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("demo"),
                song = localSong("demo"),
                source = PlaybackQueueSource.RemoteCatalog,
                sourceContext = PlaybackSourceContext.DeterministicDemo("stage2/demo.wav"),
            )

            val queue = listOf(current, other, local, managed, cloud, demo)
            harness.owner.reconcile(queue, current.occurrenceId)
            harness.repository.calls.single().result.complete(success("ready", AudioQuality.Standard))
            yield()

            assertFalse(harness.owner.requestQualitySwitch(other.occurrenceId, AudioQuality.HiRes))
            assertFalse(harness.owner.requestQualitySwitch(current.occurrenceId, AudioQuality.Unknown))
            listOf(local, managed, cloud, demo).forEach { nonRemote ->
                harness.owner.reconcile(queue, nonRemote.occurrenceId)
                assertFalse(harness.owner.requestQualitySwitch(nonRemote.occurrenceId, AudioQuality.HiRes))
            }
            assertEquals(1, harness.repository.calls.size)
        }
    }

    @Test
    fun `override lifecycle clears on removal clear replacement and new runtime but not unrelated queue edits`() = runBlocking {
        Harness(globalQuality = AudioQuality.HighQuality).use { harness ->
            val current = remoteEntry("current", remoteSong("current"))
            val unrelated = remoteEntry("unrelated", remoteSong("unrelated"))
            harness.owner.reconcile(listOf(current, unrelated), current.occurrenceId)
            harness.repository.calls.single().result.complete(success("base", AudioQuality.HighQuality))
            yield()
            assertTrue(harness.owner.requestQualitySwitch(current.occurrenceId, AudioQuality.HiRes))
            harness.repository.calls.last().result.complete(success("override", AudioQuality.HiRes))
            yield()
            val candidate = checkNotNull(harness.owner.pendingQualitySwitchCandidateFor(current.occurrenceId))
            assertTrue(harness.owner.commitQualitySwitch(current.occurrenceId, candidate.attemptId))

            harness.owner.reconcile(listOf(current), current.occurrenceId)
            assertEquals(AudioQuality.HiRes, harness.owner.overrideFor(current.occurrenceId)?.requestedQuality)

            harness.owner.reconcile(emptyList(), null)
            assertNull(harness.owner.overrideFor(current.occurrenceId))
            assertEquals(AudioQuality.HighQuality, harness.owner.effectiveRequestedQualityFor(current.occurrenceId))

            val replacement = remoteEntry("replacement", remoteSong("current"))
            harness.owner.reconcile(listOf(replacement), replacement.occurrenceId)
            assertNull(harness.owner.overrideFor(replacement.occurrenceId))
        }

        val reconstructed = Harness(globalQuality = AudioQuality.Standard)
        try {
            val oldId = PlaybackQueueEntryId("current")
            assertNull(reconstructed.owner.overrideFor(oldId))
            assertEquals(AudioQuality.Standard, reconstructed.owner.effectiveRequestedQualityFor(oldId))
        } finally {
            reconstructed.close()
        }
    }

    @Test
    fun `coordinator installs fallback transaction on same occurrence using latest position and true play intent`() = runBlocking {
        CoordinatorHarness().use { harness ->
            assertTrue(harness.coordinator.replaceQueue(listOf(remoteEntry("seed", remoteSong("seed"))), 0, true))
            val occurrenceId = checkNotNull(harness.coordinator.snapshot.currentOccurrence).occurrenceId
            harness.repository.calls.single().result.complete(success("source-a", AudioQuality.Standard))
            yield()
            val queueBefore = harness.coordinator.snapshot.queueEntries.map(PlaybackQueueEntry::occurrenceId)

            harness.engine.position = 42_000L
            harness.engine.playIntent = true
            harness.engine.playing = false
            harness.engine.enginePhase = PlaybackPhase.Buffering
            assertTrue(harness.coordinator.requestPlaybackQuality(occurrenceId, AudioQuality.HiRes))
            harness.engine.position = 47_000L
            val candidateCall = harness.repository.calls.last()
            assertEquals(AudioQuality.HiRes, candidateCall.request.requestedQuality)
            candidateCall.result.complete(success("source-b", AudioQuality.Standard))
            yield()

            assertEquals(queueBefore, harness.coordinator.snapshot.queueEntries.map(PlaybackQueueEntry::occurrenceId))
            assertEquals(occurrenceId, harness.coordinator.snapshot.currentOccurrence?.occurrenceId)
            assertEquals(1, harness.engine.replaceCount)
            assertEquals(47_000L, harness.engine.lastSeekPosition)
            assertTrue(harness.engine.lastSeekPlayWhenReady)
            assertFalse(harness.engine.isPlaying)
            assertEquals(AudioQuality.Standard, harness.coordinator.snapshot.resolvedPlaybackQuality)
            assertEquals(AudioQuality.HiRes, harness.stateMachine.overrideFor(occurrenceId)?.requestedQuality)

            val replacementsBeforeFailure = harness.engine.replaceCount
            assertTrue(harness.coordinator.requestPlaybackQuality(occurrenceId, AudioQuality.SuperQuality))
            harness.repository.calls.last().result.complete(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
            )
            yield()

            assertEquals(replacementsBeforeFailure, harness.engine.replaceCount)
            assertEquals(AudioQuality.Standard, harness.coordinator.snapshot.resolvedPlaybackQuality)
            assertEquals(AudioQuality.HiRes, harness.stateMachine.overrideFor(occurrenceId)?.requestedQuality)

            assertTrue(harness.coordinator.requestPlaybackQuality(occurrenceId, AudioQuality.HighQuality))
            harness.repository.calls.last().result.complete(success("unknown-factual-quality", null))
            yield()
            assertNull(harness.coordinator.snapshot.resolvedPlaybackQuality)
            assertEquals(AudioQuality.HighQuality, harness.stateMachine.overrideFor(occurrenceId)?.requestedQuality)
        }
    }

    @Test
    fun `quality generation fences old favorite metadata until a new source commits`() = runBlocking {
        CoordinatorHarness().use { harness ->
            assertTrue(harness.coordinator.replaceQueue(listOf(remoteEntry("write-seed", remoteSong("write-seed"))), 0, true))
            val occurrenceId = checkNotNull(harness.coordinator.snapshot.currentOccurrence).occurrenceId
            harness.repository.calls.single().result.complete(success("source-a", AudioQuality.Standard, writeTag = "a"))
            yield()
            assertEquals("hash-a", harness.coordinator.snapshot.favoriteWriteMetadata?.providerHash)

            assertTrue(harness.coordinator.requestPlaybackQuality(occurrenceId, AudioQuality.HiRes))
            assertNull(harness.coordinator.snapshot.favoriteWriteMetadata)
            harness.repository.calls.last().result.complete(success("source-b", AudioQuality.HiRes, writeTag = "b"))
            yield()
            assertEquals("hash-b", harness.coordinator.snapshot.favoriteWriteMetadata?.providerHash)

            assertTrue(harness.coordinator.requestPlaybackQuality(occurrenceId, AudioQuality.SuperQuality))
            assertNull(harness.coordinator.snapshot.favoriteWriteMetadata)
            harness.repository.calls.last().result.complete(
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing),
            )
            yield()
            assertNull(harness.coordinator.snapshot.favoriteWriteMetadata)
        }
    }

    @Test
    fun `quality replacement clamps known duration and settles pending target when duration becomes known`() = runBlocking {
        CoordinatorHarness().use { harness ->
            assertTrue(harness.coordinator.replaceQueue(listOf(remoteEntry("seed", remoteSong("seed"))), 0, false))
            val occurrenceId = checkNotNull(harness.coordinator.snapshot.currentOccurrence).occurrenceId
            harness.repository.calls.single().result.complete(success("source-a", AudioQuality.Standard))
            yield()

            harness.engine.position = 90_000L
            harness.engine.duration = 120_000L
            harness.engine.nextReplacementDuration = 60_000L
            assertTrue(harness.coordinator.requestPlaybackQuality(occurrenceId, AudioQuality.HighQuality))
            harness.repository.calls.last().result.complete(success("known-duration", AudioQuality.HighQuality))
            yield()
            assertEquals(60_000L, harness.engine.lastSeekPosition)
            assertFalse(harness.engine.lastSeekPlayWhenReady)

            harness.engine.position = 25_000L
            harness.engine.duration = 60_000L
            harness.engine.nextReplacementDuration = C.TIME_UNSET
            assertTrue(harness.coordinator.requestPlaybackQuality(occurrenceId, AudioQuality.SuperQuality))
            harness.repository.calls.last().result.complete(success("unknown-duration", AudioQuality.SuperQuality))
            yield()
            assertEquals(25_000L, harness.engine.lastSeekPosition)
            assertEquals(C.TIME_UNSET, harness.engine.duration)

            harness.engine.duration = 20_000L
            harness.engine.notifyChanged()
            assertEquals(20_000L, harness.engine.lastSeekPosition)
            assertFalse(harness.engine.lastSeekPlayWhenReady)
        }
    }

    @Test
    fun `position zero is preserved and ended occurrence never restarts from a quality switch`() = runBlocking {
        CoordinatorHarness().use { harness ->
            assertTrue(harness.coordinator.replaceQueue(listOf(remoteEntry("seed", remoteSong("seed"))), 0, true))
            val occurrenceId = checkNotNull(harness.coordinator.snapshot.currentOccurrence).occurrenceId
            harness.repository.calls.single().result.complete(success("source-a", AudioQuality.Standard))
            yield()

            harness.engine.position = 0L
            harness.engine.playIntent = true
            harness.engine.enginePhase = PlaybackPhase.Ended
            assertTrue(harness.coordinator.requestPlaybackQuality(occurrenceId, AudioQuality.HighQuality))
            harness.repository.calls.last().result.complete(success("ended-replacement", AudioQuality.HighQuality))
            yield()

            assertEquals(0L, harness.engine.lastSeekPosition)
            assertFalse(harness.engine.lastSeekPlayWhenReady)
        }
    }

    @Test
    fun `candidate install failure rolls engine and factual source back to prior occurrence state`() = runBlocking {
        CoordinatorHarness().use { harness ->
            assertTrue(harness.coordinator.replaceQueue(listOf(remoteEntry("seed", remoteSong("seed"))), 0, true))
            val occurrenceId = checkNotNull(harness.coordinator.snapshot.currentOccurrence).occurrenceId
            harness.repository.calls.single().result.complete(success("source-a", AudioQuality.Standard))
            yield()
            val factualBefore = (harness.stateMachine.stateFor(occurrenceId) as RemotePlaybackSourceState.Resolved).source

            harness.engine.position = 17_000L
            harness.engine.failNextReplace = true
            assertTrue(harness.coordinator.requestPlaybackQuality(occurrenceId, AudioQuality.HiRes))
            harness.repository.calls.last().result.complete(success("candidate", AudioQuality.HiRes))
            yield()

            val factualAfter = (harness.stateMachine.stateFor(occurrenceId) as RemotePlaybackSourceState.Resolved).source
            assertEquals(factualBefore, factualAfter)
            assertNull(harness.stateMachine.overrideFor(occurrenceId))
            assertEquals(occurrenceId, harness.coordinator.snapshot.currentOccurrence?.occurrenceId)
            assertEquals(17_000L, harness.engine.lastSeekPosition)
            assertEquals(1L, harness.registry.acceptedSourceAttemptIdFor(occurrenceId))
        }
    }

    @Test
    fun `stale selector occurrence cannot modify newly current non remote entry and old override is cleared`() = runBlocking {
        CoordinatorHarness().use { harness ->
            val remote = remoteEntry("remote-seed", remoteSong("remote-seed"))
            val local = PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("local-seed"),
                song = localSong("local-seed"),
                source = PlaybackQueueSource.LocalLibrary,
                sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/audio/local-seed"),
            )
            assertTrue(harness.coordinator.replaceQueue(listOf(remote, local), 0, true))
            val remoteOccurrence = checkNotNull(harness.coordinator.snapshot.currentOccurrence).occurrenceId
            harness.repository.calls.single().result.complete(success("source-a", AudioQuality.Standard))
            yield()

            assertTrue(harness.coordinator.requestPlaybackQuality(remoteOccurrence, AudioQuality.HiRes))
            harness.repository.calls.last().result.complete(success("source-hires", AudioQuality.HiRes))
            yield()
            assertEquals(AudioQuality.HiRes, harness.stateMachine.overrideFor(remoteOccurrence)?.requestedQuality)

            val localOccurrence = harness.coordinator.snapshot.queueEntries[1].occurrenceId
            assertTrue(harness.coordinator.playOccurrence(localOccurrence))
            assertNull(harness.stateMachine.overrideFor(remoteOccurrence))
            val providerCallsBeforeStaleCommand = harness.repository.calls.size

            assertFalse(harness.coordinator.requestPlaybackQuality(remoteOccurrence, AudioQuality.SuperQuality))
            assertFalse(harness.coordinator.requestPlaybackQuality(localOccurrence, AudioQuality.SuperQuality))
            assertEquals(providerCallsBeforeStaleCommand, harness.repository.calls.size)
            assertEquals(localOccurrence, harness.coordinator.snapshot.currentOccurrence?.occurrenceId)
        }
    }

    private class CoordinatorHarness : AutoCloseable {
        val repository = ControlledRepository()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stateMachine = RemotePlaybackSourceStateMachine(scope, repository) { AudioQuality.Standard }
        val registry = DeferredRemoteMediaSourceRegistry()
        val engine = QualitySwitchEngine()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteSourceStateMachine = stateMachine,
            remoteMaterializationRegistry = registry,
        )

        override fun close() {
            coordinator.release()
            stateMachine.release()
            scope.cancel()
        }
    }

    private class QualitySwitchEngine : PlaybackEngine {
        private var observer: (() -> Unit)? = null
        private val items = mutableListOf<MediaItemDescriptor>()
        private var currentIndex = -1
        var playing = false
        var playIntent = false
        var position = 0L
        var duration = 120_000L
        var buffered = 0L
        var enginePhase: PlaybackPhase = PlaybackPhase.Ready
        var nextReplacementDuration: Long? = null
        var replaceCount = 0
        var failNextReplace = false
        var lastSeekPosition = -1L
        var lastSeekPlayWhenReady = false

        override val currentMediaItemIndex: Int get() = currentIndex
        override val currentMediaId: String? get() = items.getOrNull(currentIndex)?.occurrenceId?.value
        override val isPlaying: Boolean get() = playing
        override val playWhenReady: Boolean get() = playIntent
        override val positionMs: Long get() = position
        override val durationMs: Long get() = duration
        override val bufferedPositionMs: Long get() = buffered
        override val phase: PlaybackPhase get() = enginePhase
        override val error: PlaybackError.EngineFailure? = null

        override fun setObserver(observer: (() -> Unit)?) {
            this.observer = observer
        }

        override fun preflightItems(items: List<MediaItemDescriptor>) = Unit

        override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) {
            this.items.clear()
            this.items += items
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
            currentIndex = when {
                items.isEmpty() -> -1
                index < currentIndex -> currentIndex - 1
                currentIndex > items.lastIndex -> items.lastIndex
                else -> currentIndex
            }
            observer?.invoke()
        }

        override fun replaceItem(index: Int, item: MediaItemDescriptor) {
            if (failNextReplace) {
                failNextReplace = false
                throw IllegalStateException("Synthetic replacement failure")
            }
            items[index] = item
            replaceCount += 1
            nextReplacementDuration?.let { replacementDuration ->
                duration = replacementDuration
                nextReplacementDuration = null
            }
            observer?.invoke()
        }

        override fun clearItems() {
            items.clear()
            currentIndex = -1
            playIntent = false
            playing = false
            observer?.invoke()
        }

        override fun applyTimelinePolicy(policy: Media3TimelinePolicy) = Unit

        override fun prepare(playWhenReady: Boolean) {
            playIntent = playWhenReady
            observer?.invoke()
        }

        override fun seekToItem(index: Int, playWhenReady: Boolean) {
            currentIndex = index
            playIntent = playWhenReady
            position = 0L
            observer?.invoke()
        }

        override fun seekToItem(index: Int, positionMs: Long, playWhenReady: Boolean) {
            currentIndex = index
            playIntent = playWhenReady
            position = positionMs
            lastSeekPosition = positionMs
            lastSeekPlayWhenReady = playWhenReady
            observer?.invoke()
        }

        fun notifyChanged() {
            observer?.invoke()
        }
    }

    private class Harness(
        val repository: ControlledRepository = ControlledRepository(),
        globalQuality: AudioQuality = AudioQuality.Standard,
    ) : AutoCloseable {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var globalQuality: AudioQuality = globalQuality
        val owner = RemotePlaybackSourceStateMachine(scope, repository) { this.globalQuality }

        override fun close() {
            owner.release()
            scope.cancel()
        }
    }

    private class ControlledRepository(
        private val ignoreCancellation: Boolean = false,
    ) : RemotePlaybackSourceRepository {
        data class Call(
            val request: RemotePlaybackSourceRequest,
            val result: CompletableDeferred<RemotePlaybackSourceResult> = CompletableDeferred(),
        )

        val calls = mutableListOf<Call>()

        override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult {
            val call = Call(request)
            calls += call
            return try {
                call.result.await()
            } catch (cancelled: CancellationException) {
                if (!ignoreCancellation) throw cancelled
                withContext(NonCancellable) { call.result.await() }
            }
        }
    }

    private fun remoteEntry(occurrence: String, song: Song) = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(occurrence),
        song = song,
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
    )

    private fun remoteSong(nativeId: String): Song = Song(
        id = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Song,
            nativeId = nativeId,
        ).canonicalId(),
        hash = "HASH-$nativeId",
        title = nativeId,
        artist = "Samoyed",
        album = null,
        artworkUrl = null,
        durationMs = 60_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
    )

    private fun localSong(id: String): Song = Song(
        id = id,
        hash = null,
        title = id,
        artist = "Samoyed",
        album = null,
        artworkUrl = null,
        durationMs = 60_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )

    private fun success(
        suffix: String,
        quality: AudioQuality?,
        writeTag: String? = null,
    ) = RemotePlaybackSourceResult.Success(
        RemotePlayableSource(
            uri = "https://example.test/$suffix.mp3",
            resolvedQuality = quality,
            favoriteWriteMetadata = writeTag?.let {
                RemoteFavoriteWriteMetadata(
                    providerHash = "hash-$it",
                    timelenMs = 60_000L,
                    sizeBytes = 1_000_000L,
                    providerBitrate = 128_000,
                )
            },
        ),
    )
}
