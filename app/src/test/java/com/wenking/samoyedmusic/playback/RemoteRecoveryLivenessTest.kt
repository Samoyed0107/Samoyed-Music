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

class RemoteRecoveryLivenessTest {
    @Test
    fun firstAutomaticFailureLeavesOneLaterLegalOpportunity() = runBlocking {
        scenario { h, c, e, registry, post ->
            e.reportPosition(24_000)
            e.reportMidstreamError()
            post.removeFirst().invoke()
            h.repository.calls[1].result.complete(guardedSuccess("first-recovery")); yield()
            e.reportMidstreamError()
            h.advance(1_600)
            repeat(8) { c.onValidatedNetworkAvailable() }
            assertEquals("later opportunity must survive first failed recovery", 3, h.repository.calls.size)
            assertEquals(2L, registry.generationFor(checkNotNull(c.snapshot.currentOccurrence).occurrenceId))
        }
    }

    @Test
    fun resolverTransportFailedAfterRecoveryCanReconnectWithoutUserPlay() = runBlocking {
        scenario { h, c, e, _, post ->
            e.reportPosition(24_000); e.reportMidstreamError(); post.removeFirst().invoke()
            h.repository.calls[1].result.complete(RemotePlaybackSourceResult.Failure(
                com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure.Transport(
                    com.wenking.samoyedmusic.core.remote.RemoteDataError.Network, automaticRecoveryAllowed = true)))
            yield()
            assertTrue(h.owner.stateFor(checkNotNull(c.snapshot.currentOccurrence).occurrenceId) is RemotePlaybackSourceState.Failed)
            h.advance(1_600)
            c.onValidatedNetworkAvailable()
            assertEquals("typed transient Failed needs a bounded legal entry", 3, h.repository.calls.size)
            assertEquals(24_000L, e.positionMs)
            assertTrue(e.playWhenReady)
        }
    }

    @Test
    fun healthyRepeatAfterNearEndRecoveryReopensBudget() = runBlocking {
        scenario { h, c, e, registry, post ->
            e.reportPosition(59_500); e.reportMidstreamError(); post.removeFirst().invoke()
            h.repository.calls[1].result.complete(guardedSuccess("recovered")); yield()
            val id = checkNotNull(c.snapshot.currentOccurrence).occurrenceId
            registry.register(object : DeferredRemoteMediaSourceHandle {
                override val occurrenceId = id
                override val generation = checkNotNull(registry.generationFor(id))
                override val isAttached = true
                override fun invalidate() = Unit
                override fun materialize(source: RemotePlayableSource) = true
            })
            e.reportPosition(59_700)
            e.repeatBoundary(); c.sampleAndExpireRemoteSources()
            e.reportPosition(1_200); c.sampleAndExpireRemoteSources()
            e.reportMidstreamError(); c.onValidatedNetworkAvailable()
            assertEquals("a healthy repeated period must clear the previous incident", 3, h.repository.calls.size)
        }
    }

    @Test
    fun noNewNetworkIdentityOrCallbackStillGetsBoundedRetry() = runBlocking {
        scenario(validated = false) { h, c, e, _, post ->
            e.reportPosition(24_000); e.reportMidstreamError(); post.removeFirst().invoke()
            h.advance(1_600)
            c.sampleAndExpireRemoteSources()
            assertEquals("timer opportunity must not depend on a new Network identity", 2, h.repository.calls.size)
        }
    }

    @Test
    fun freshExhaustionRetiresInternallyButDoesNotEraseUsersPlayIntent() = runBlocking {
        scenario { h, c, e, registry, _ ->
            val id = checkNotNull(c.snapshot.currentOccurrence).occurrenceId
            fun failCurrent() = registry.reportSourceOpenFailure(RemoteSourceOpenFailureEvent(
                RemoteSourceOpenAttemptContext(id, checkNotNull(h.owner.attemptIdFor(id)),
                    checkNotNull(registry.generationFor(id))), RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF))
            e.reportPosition(24_000); failCurrent()
            h.repository.calls[1].result.complete(guardedSuccess("fresh")); yield()
            failCurrent()
            assertTrue(h.owner.stateFor(id) is RemotePlaybackSourceState.Failed)
            assertFalse("retirement actually calls prepare(false)", e.playWhenReady)
            h.advance(1_600)
            c.onValidatedNetworkAvailable()
            assertEquals("internal stop must retain eligible recovery intent", 3, h.repository.calls.size)
            assertTrue(e.playWhenReady)
            assertEquals("ordinary may not reset Fresh budget", 1, h.owner.automaticFreshSourceRetryCountFor(id))
        }
    }

    @Test
    fun callbacksWhileResolvingCannotStartParallelRequests() = runBlocking {
        scenario { h, c, e, _, post ->
            e.reportMidstreamError(); post.removeFirst().invoke()
            repeat(50) { c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources() }
            assertEquals(2, h.repository.calls.size)
        }
    }

    @Test
    fun explicitPauseCancelsDelayedAutomaticIntent() = runBlocking {
        scenario { h, c, e, _, post ->
            e.reportMidstreamError(); c.onPauseRequested(); e.setPlayIntent(false)
            post.forEach { it() }; c.onValidatedNetworkAvailable()
            h.advance(1_600); c.sampleAndExpireRemoteSources()
            assertEquals(1, h.repository.calls.size)
            assertFalse(e.playWhenReady)
        }
    }

    @Test
    fun selectionClearAndReleaseCancelOldWork() = runBlocking {
        for (action in 0..2) scenario { h, c, e, _, post ->
            e.reportMidstreamError()
            when (action) {
                0 -> assertTrue(c.playOccurrence(c.snapshot.queueEntries[1].occurrenceId))
                1 -> assertTrue(c.clearQueue())
                else -> c.release()
            }
            val count = h.repository.calls.size
            post.forEach { it() }; c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources()
            assertEquals(count, h.repository.calls.size)
        }
    }

    @Test
    fun permanentProviderRejectionDoesNotRetry() = runBlocking {
        scenario { h, c, e, _, post ->
            e.reportMidstreamError(); post.removeFirst().invoke()
            h.repository.calls[1].result.complete(RemotePlaybackSourceResult.Failure(
                com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure.AccessDenied)); yield()
            h.advance(1_600)
            repeat(10) { c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources() }
            assertEquals(2, h.repository.calls.size)
        }
    }

    @Test
    fun exhaustionIsFiniteAndCallbacksCannotRefillIt() = runBlocking {
        scenario { h, c, e, _, post ->
            e.reportMidstreamError(); post.removeFirst().invoke()
            h.repository.calls[1].result.complete(guardedSuccess("first")); yield()
            e.reportMidstreamError(); h.advance(1_600); c.onValidatedNetworkAvailable()
            h.repository.calls[2].result.complete(guardedSuccess("second")); yield()
            e.reportMidstreamError()
            repeat(50) { h.advance(10_000); c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources() }
            assertEquals("two automatic admissions total", 3, h.repository.calls.size)
            c.onPlayRequested()
            assertEquals("explicit Play opens a new manual episode", 4, h.repository.calls.size)
        }
    }

    @Test
    fun opaqueTransportAndTlsAreNotAutomaticRecoveryProof() = runBlocking {
        scenario { h, c, e, _, post ->
            e.reportMidstreamError(); post.removeFirst().invoke()
            h.repository.calls[1].result.complete(RemotePlaybackSourceResult.Failure(
                com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure.Transport(
                    com.wenking.samoyedmusic.core.remote.RemoteDataError.Network)))
            yield(); h.advance(20_000); c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources()
            assertEquals(2, h.repository.calls.size)
        }
    }

    @Test
    fun mixedOrdinaryAndFreshHaveThreeTotalAutomaticAdmissionsWithoutProgress() = runBlocking {
        scenario { h, c, e, registry, post ->
            val id = checkNotNull(c.snapshot.currentOccurrence).occurrenceId
            e.reportMidstreamError(); post.removeFirst().invoke()
            h.repository.calls[1].result.complete(guardedSuccess("ordinary1")); yield()
            e.reportMidstreamError(); h.advance(1_600); c.onValidatedNetworkAvailable()
            h.repository.calls[2].result.complete(guardedSuccess("ordinary2")); yield()
            fun headerFailure() = registry.reportSourceOpenFailure(RemoteSourceOpenFailureEvent(
                RemoteSourceOpenAttemptContext(id, checkNotNull(h.owner.attemptIdFor(id)),
                    checkNotNull(registry.generationFor(id))), RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF))
            headerFailure()
            assertEquals(4, h.repository.calls.size)
            h.repository.calls[3].result.complete(guardedSuccess("fresh")); yield()
            headerFailure()
            repeat(50) { h.advance(10_000); c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources() }
            assertEquals("initial plus 2 ordinary plus 1 Fresh", 4, h.repository.calls.size)
            assertEquals(1, h.owner.automaticFreshSourceRetryCountFor(id))
        }
    }

    @Test
    fun explicitPauseAfterInternalRetirementStillRevokesIntent() = runBlocking {
        scenario { h, c, e, registry, _ ->
            val id = checkNotNull(c.snapshot.currentOccurrence).occurrenceId
            fun headerFailure() = registry.reportSourceOpenFailure(RemoteSourceOpenFailureEvent(
                RemoteSourceOpenAttemptContext(id, checkNotNull(h.owner.attemptIdFor(id)),
                    checkNotNull(registry.generationFor(id))), RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF))
            headerFailure(); h.repository.calls[1].result.complete(guardedSuccess("fresh")); yield()
            headerFailure(); assertFalse(e.playWhenReady)
            c.onPauseRequested(); h.advance(10_000); c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources()
            assertEquals(2, h.repository.calls.size)
            assertFalse(e.playWhenReady)
        }
    }

    @Test
    fun qualityRequestRevokesOldWaitingRecovery() = runBlocking {
        scenario { h, c, e, _, post ->
            val id = checkNotNull(c.snapshot.currentOccurrence).occurrenceId
            e.reportMidstreamError()
            assertTrue(c.requestPlaybackQuality(id, AudioQuality.HighQuality))
            assertEquals(2, h.repository.calls.size)
            post.forEach { it() }; h.advance(10_000); c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources()
            assertEquals("only the explicit quality request", 2, h.repository.calls.size)
        }
    }

    @Test
    fun seekJumpCannotReopenTheOrdinaryBudget() = runBlocking {
        scenario { h, c, e, registry, post ->
            e.reportPosition(24_000); e.reportMidstreamError(); post.removeFirst().invoke()
            h.repository.calls[1].result.complete(guardedSuccess("first")); yield()
            e.reportMidstreamError(); h.advance(1_600); c.onValidatedNetworkAvailable()
            h.repository.calls[2].result.complete(guardedSuccess("second")); yield()
            val id = checkNotNull(c.snapshot.currentOccurrence).occurrenceId
            registry.register(object : DeferredRemoteMediaSourceHandle {
                override val occurrenceId = id
                override val generation = checkNotNull(registry.generationFor(id))
                override val isAttached = true
                override fun invalidate() = Unit
                override fun materialize(source: RemotePlayableSource) = true
            })
            e.reportPosition(24_100); c.sampleAndExpireRemoteSources()
            e.seekForTest(45_000); c.sampleAndExpireRemoteSources()
            e.reportMidstreamError(); h.advance(10_000); c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources()
            assertEquals(3, h.repository.calls.size)
        }
    }

    @Test
    fun freshResolverTransportFailureCanUseTheRemainingOrdinaryOpportunities() = runBlocking {
        scenario { h, c, _, registry, _ ->
            val id = checkNotNull(c.snapshot.currentOccurrence).occurrenceId
            registry.reportSourceOpenFailure(RemoteSourceOpenFailureEvent(
                RemoteSourceOpenAttemptContext(id, 1L, 0L), RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF))
            assertEquals(2, h.repository.calls.size)
            h.repository.calls[1].result.complete(RemotePlaybackSourceResult.Failure(
                com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure.Transport(
                    com.wenking.samoyedmusic.core.remote.RemoteDataError.Network, automaticRecoveryAllowed = true)))
            yield(); h.advance(2_000); c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources()
            assertEquals("finished Fresh delivery may not block remaining ordinary budget", 3, h.repository.calls.size)
            assertEquals(1, h.owner.automaticFreshSourceRetryCountFor(id))
        }
    }

    @Test
    fun pauseStopAndPermanentFailureStillCancelFreshResolverRecovery() = runBlocking {
        for (reason in 0..2) scenario { h, c, e, registry, _ ->
            val id = checkNotNull(c.snapshot.currentOccurrence).occurrenceId
            registry.reportSourceOpenFailure(RemoteSourceOpenFailureEvent(
                RemoteSourceOpenAttemptContext(id, 1L, 0L), RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF))
            if (reason == 0) { c.onPauseRequested(); e.setPlayIntent(false) }
            if (reason == 1) { c.onStopRequested(); e.reportStopped() }
            val failure = if (reason == 2) com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure.AccessDenied
                else com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure.Transport(
                    com.wenking.samoyedmusic.core.remote.RemoteDataError.Timeout, automaticRecoveryAllowed = true)
            h.repository.calls[1].result.complete(RemotePlaybackSourceResult.Failure(failure)); yield()
            h.advance(20_000); c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources()
            assertEquals("cancelled/permanent reason=$reason", 2, h.repository.calls.size)
        }
    }

    @Test
    fun pauseThenExplicitPlayDuringFreshResolutionRestoresTheExistingEpisodesIntent() = runBlocking {
        for (resume in listOf(false, true)) scenario { h, c, e, registry, post ->
            val id = checkNotNull(c.snapshot.currentOccurrence).occurrenceId
            e.reportMidstreamError(); post.removeFirst().invoke()
            h.repository.calls[1].result.complete(guardedSuccess("ordinary")); yield()
            registry.reportSourceOpenFailure(RemoteSourceOpenFailureEvent(
                RemoteSourceOpenAttemptContext(id, 2L, 1L), RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF))
            assertEquals(3, h.repository.calls.size)
            c.onPauseRequested(); e.setPlayIntent(false)
            if (resume) c.onPlayRequested()
            h.repository.calls[2].result.complete(RemotePlaybackSourceResult.Failure(
                com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure.Transport(
                    com.wenking.samoyedmusic.core.remote.RemoteDataError.Network, automaticRecoveryAllowed = true)))
            yield(); h.advance(3_000); c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources()
            assertEquals("only explicit Play may restore paused intent, resume=$resume",
                if (resume) 4 else 3, h.repository.calls.size)
            assertEquals(resume, e.playWhenReady)
        }
    }

    @Test
    fun pauseThenExplicitPlayDuringOrdinaryResolutionRestoresIntentWithoutDuplicatingRequest() = runBlocking {
        for (resume in listOf(false, true)) scenario { h, c, e, _, post ->
            e.reportMidstreamError(); post.removeFirst().invoke()
            assertEquals(2, h.repository.calls.size)
            c.onPauseRequested(); e.setPlayIntent(false)
            if (resume) { c.onPlayRequested(); e.setPlayIntent(true) }
            assertEquals("Play joins the resolving source", 2, h.repository.calls.size)
            h.repository.calls[1].result.complete(RemotePlaybackSourceResult.Failure(
                com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure.Transport(
                    com.wenking.samoyedmusic.core.remote.RemoteDataError.Timeout, automaticRecoveryAllowed = true)))
            yield(); h.advance(3_000); c.onValidatedNetworkAvailable(); c.sampleAndExpireRemoteSources()
            assertEquals("only explicit Play restores ordinary intent, resume=$resume",
                if (resume) 3 else 2, h.repository.calls.size)
            assertEquals(resume, e.playWhenReady)
        }
    }

    private suspend fun scenario(validated: Boolean = true,
        block: suspend (Harness, ServicePlaybackCoordinator, RecoveryEngine,
            DeferredRemoteMediaSourceRegistry, MutableList<() -> Unit>) -> Unit) {
        Harness().use { h ->
            val e = RecoveryEngine()
            val registry = DeferredRemoteMediaSourceRegistry()
            val post = mutableListOf<() -> Unit>()
            val c = ServicePlaybackCoordinator(e, remoteSourceStateMachine = h.owner,
                remoteMaterializationRegistry = registry, postRemoteRecovery = { post += it },
                hasValidatedNetwork = { validated }, recoveryNowMs = { h.now })
            try {
                assertTrue(c.replaceQueue(listOf(liteEntry("current"), liteEntry("next")), 0, true))
                h.repository.calls[0].result.complete(guardedSuccess("initial")); yield()
                block(h, c, e, registry, post)
            } finally { c.release() }
        }
    }
    private class Harness : AutoCloseable {
        var now = 0L
        fun advance(ms: Long) { now += ms }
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
        override var diagnosticDiscontinuityGeneration = 0L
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

        fun seekForTest(position: Long) {
            diagnosticDiscontinuityGeneration++
            reportPosition(position)
        }

        fun repeatBoundary() { diagnosticDiscontinuityGeneration++; reportPosition(0L) }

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
