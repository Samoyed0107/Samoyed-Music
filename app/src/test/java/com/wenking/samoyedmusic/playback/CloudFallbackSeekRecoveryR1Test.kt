package com.wenking.samoyedmusic.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.*
import androidx.media3.exoplayer.upstream.Allocator
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.account.auth.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Real ExoPlayer + production coordinator, deferred registry and both source owners. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudFallbackSeekRecoveryR1Test {
    @Test fun standardFallbackRestoresLyricTargetAfterSeekFailure() = recover(KugouSessionNamespace.STANDARD)
    @Test fun liteFallbackRestoresLyricTargetAfterSeekFailure() = recover(KugouSessionNamespace.LITE)

    private fun recover(namespace: KugouSessionNamespace) {
        Harness(namespace).use { h ->
            h.start()
            h.seek(11_000)
            h.coordinator.sampleAndExpireRemoteSources()
            h.factory.failSeek = true
            h.seek(81_000)
            h.await("source failure") { h.failed() }
            val oldAttempt = h.cloud.attemptIdFor(h.id)
            val oldGeneration = h.registry.generationFor(h.id)!!
            h.play()
            assertEquals("Cloud retry must bypass restricted catalog", 1, h.catalogCalls)
            assertEquals(2, h.calls.size)
            assertNotEquals(oldAttempt, h.cloud.attemptIdFor(h.id))
            assertFalse(h.registry.materialize(h.id, oldGeneration, oldAttempt!!, playable("stale")))
            h.resolve(1)
            h.assertRestored(81_000, true)
            assertEquals(PlaybackQueueSource.RemoteCatalog, h.coordinator.snapshot.currentOccurrence!!.source)
            assertEquals(PlaybackSourceContext.RemoteResolution, h.coordinator.snapshot.currentOccurrence!!.sourceContext)
            assertEquals(1, h.lookupCalls)
        }
    }

    @Test fun successfulSeekDoesNotRefreshCloudSource() {
        Harness().use { h ->
            h.start(); h.seek(81_000)
            h.await("successful seek") { h.player.playbackState == Player.STATE_READY && h.player.currentPosition >= 81_000 }
            h.play(); h.pump()
            assertEquals(1, h.calls.size)
            assertEquals(1, h.catalogCalls)
        }
    }

    @Test fun latestSeekDuringFreshResolutionWins() {
        Harness().use { h ->
            h.start(); h.failAt(81_000); h.play()
            h.seek(125_000)
            h.resolve(1)
            h.assertRestored(125_000, true)
        }
    }

    @Test fun pauseWhileResolvingStillAttachesAndRestoresWithoutPlaying() {
        Harness().use { h ->
            h.start(); h.failAt(81_000); h.play()
            h.player.pause(); h.coordinator.onPauseRequested(); h.pump()
            h.resolve(1)
            h.assertRestored(81_000, false)
            h.play(); h.pump()
            assertEquals(2, h.calls.size)
            assertTrue(h.player.playWhenReady)
        }
    }

    @Test fun lyricPlayFromPausedFailureRestoresAndPlays() {
        Harness().use { h ->
            h.start(); h.player.pause(); h.coordinator.onPauseRequested()
            h.failAt(81_000)
            h.play(); h.resolve(1)
            h.assertRestored(81_000, true)
        }
    }

    @Test fun sampleWithoutExplicitSeekSurvivesErrorResetToZero() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val engine = CheckpointEngine()
        val registry = DeferredRemoteMediaSourceRegistry()
        var calls = 0
        val cloud = CloudPlaybackSourceStateMachine(scope, CloudPlaybackSourceRepository { _, _ ->
            calls++
            CloudPlaybackSourceResult.Success(playable("sample-$calls"))
        }, { cloudTestContext() })
        val remote = RemotePlaybackSourceStateMachine(scope, RemotePlaybackSourceRepository {
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.CatalogRestricted)
        })
        val fallback = RemoteCloudFallbackOrchestrator(scope, CloudFallbackCandidateRepository { _, _ ->
            CloudFallbackCandidateResult.Matched(cloudTestEntry().sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution)
        }, { cloudTestContext() }, cloud)
        val coordinator = ServicePlaybackCoordinator(engine, remoteSourceStateMachine = remote, remoteMaterializationRegistry = registry,
            cloudSourceStateMachine = cloud, remoteCloudFallbackOrchestrator = fallback)
        try {
            assertTrue(coordinator.replaceQueue(listOf(remoteEntry(KugouSessionNamespace.STANDARD)), 0, true))
            val id = coordinator.snapshot.currentOccurrence!!.occurrenceId
            val oldAttempt = cloud.attemptIdFor(id)
            engine.positionMs = 11_000
            coordinator.sampleAndExpireRemoteSources()
            engine.positionMs = 0
            engine.phase = PlaybackPhase.Idle
            engine.error = PlaybackError.EngineFailure("Injected source failure with zero position")
            engine.changed()
            assertEquals(CloudPlaybackSourceFailure.MediaSourceFailed, (cloud.stateFor(id) as CloudPlaybackSourceState.Failed).failure)
            coordinator.onPlayRequested()
            assertEquals(2, calls)
            assertEquals(1, registry.acceptedDeliveryCount())
            assertNotEquals(oldAttempt, cloud.attemptIdFor(id))
            assertEquals(cloud.attemptIdFor(id), registry.acceptedSourceAttemptIdFor(id))
            assertEquals(11_000L, engine.positionMs)
            assertEquals(id, coordinator.snapshot.currentOccurrence!!.occurrenceId)
            assertTrue(engine.playWhenReady)
            assertEquals(PlaybackPhase.Ready, engine.phase)
        } finally {
            coordinator.release(); cloud.release(); remote.release(); scope.cancel()
        }
    }

    @Test fun currentRowRetryRestoresCloudTarget() {
        Harness().use { h ->
            h.start(); h.failAt(81_000)
            assertTrue(h.coordinator.playOccurrence(h.id))
            h.resolve(1); h.assertRestored(81_000, true)
            assertEquals(1, h.catalogCalls)
        }
    }

    @Test fun pauseThenPlayDuringResolutionUsesLatestIntent() {
        Harness().use { h ->
            h.start(); h.failAt(81_000); h.play()
            h.player.pause(); h.coordinator.onPauseRequested(); h.pump()
            h.play(); h.resolve(1); h.assertRestored(81_000, true)
            assertEquals(2, h.calls.size)
        }
    }

    @Test fun switchingSongDropsLateCloudRecoveryResult() {
        Harness().use { h ->
            h.start(); h.failAt(81_000); h.play()
            val nextId = h.coordinator.snapshot.queueEntries[1].occurrenceId
            assertTrue(h.coordinator.playOccurrence(nextId))
            h.resolve(1); h.pump()
            assertEquals(nextId.value, h.player.currentMediaItem!!.mediaId)
            assertFalse(h.factory.items.any { it.localConfiguration?.uri?.path == "/cloud-1" })
        }
    }

    @Test fun accountChangeDropsOldRecoveryResult() = changeAuthority(false)
    @Test fun backendChangeDropsOldRecoveryResult() = changeAuthority(true)
    private fun changeAuthority(backend: Boolean) {
        Harness().use { h ->
            h.start(); h.failAt(81_000); h.play()
            h.context = if (backend) cloudTestContext().copy(
                sessionNamespace = KugouSessionNamespace.LITE,
                sessionGeneration = SessionGeneration(2, KugouSessionNamespace.LITE),
            ) else h.context.copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "other-account"))
            h.fallback.onAuthorityChanged(); h.cloud.onAuthChanged()
            h.resolve(1); h.pump()
            assertFalse(h.factory.items.any { it.localConfiguration?.uri?.path == "/cloud-1" })
            assertFalse(h.registry.isAttached(h.id))
        }
    }

    @Test fun eachSourceFailureWaitsForAnExplicitRetry() {
        Harness().use { h ->
            h.start(); h.failAt(81_000); repeat(5) { h.pump() }
            assertEquals(1, h.calls.size)
            h.play(); h.resolve(1); h.assertRestored(81_000, true)
            h.failAt(125_000); repeat(5) { h.pump() }
            assertEquals(2, h.calls.size)
            h.play(); h.resolve(2); h.assertRestored(125_000, true)
            assertEquals(1, h.catalogCalls)
        }
    }

    @Test fun standaloneCloudStillRestoresFreshSource() {
        Harness(standalone = true).use { h ->
            h.start(); h.failAt(81_000); h.play(); h.resolve(1)
            h.assertRestored(81_000, true)
            assertEquals(0, h.catalogCalls)
        }
    }

    private class Harness(
        namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
        standalone: Boolean = false,
    ) : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var context = cloudTestContext().copy(sessionNamespace = namespace, sessionGeneration = SessionGeneration(1, namespace))
        val cloudEntry = cloudTestEntry().let { entry ->
            val source = entry.sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
            entry.copy(sourceContext = source.copy(membershipId = source.membershipId.copy(sessionNamespace = namespace)))
        }
        val entries = if (standalone) listOf(cloudEntry, remoteEntry(namespace)) else listOf(remoteEntry(namespace), remoteEntry(namespace))
        var id = entries[0].occurrenceId
        val calls = mutableListOf<CompletableDeferred<CloudPlaybackSourceResult>>()
        var catalogCalls = 0
        var lookupCalls = 0
        val registry = DeferredRemoteMediaSourceRegistry()
        val factory = SeekFailureFactory()
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication())
            .setMediaSourceFactory(DeferredRemoteMediaSourceFactory(factory, registry)).build()
        val cloud = CloudPlaybackSourceStateMachine(scope, CloudPlaybackSourceRepository { actualContext, source ->
            assertEquals(namespace, actualContext.sessionNamespace)
            assertEquals(namespace, source.membershipId.sessionNamespace)
            CompletableDeferred<CloudPlaybackSourceResult>().also(calls::add).await()
        }, { context })
        val remote = RemotePlaybackSourceStateMachine(scope, RemotePlaybackSourceRepository {
            catalogCalls++
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.CatalogRestricted)
        })
        val fallback = RemoteCloudFallbackOrchestrator(scope, CloudFallbackCandidateRepository { _, _ ->
            lookupCalls++
            CloudFallbackCandidateResult.Matched(cloudEntry.sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution)
        }, { context }, cloud)
        val coordinator = ServicePlaybackCoordinator(Media3PlaybackEngine(player), remoteSourceStateMachine = remote,
            remoteMaterializationRegistry = registry, cloudSourceStateMachine = cloud, remoteCloudFallbackOrchestrator = fallback)
        val callback = PlaybackMediaSessionCallback("seek-recovery", 1, PlaybackDomainCommandDispatcher(coordinator),
            { coordinator.snapshot }, coordinator::onPlayRequested)

        fun start() {
            assertTrue(coordinator.replaceQueue(entries, 0, true))
            id = coordinator.snapshot.currentOccurrence!!.occurrenceId
            resolve(0)
            await("initial Cloud attached") { player.playbackState == Player.STATE_READY && registry.isAttached(id) }
        }
        fun seek(position: Long) { player.seekTo(position); pump() }
        fun failAt(position: Long) { factory.failSeek = true; seek(position); await("seek media failure") { failed() } }
        fun failed() = player.playerError != null && (cloud.stateFor(id) as? CloudPlaybackSourceState.Failed)?.failure == CloudPlaybackSourceFailure.MediaSourceFailed
        fun resolve(index: Int) { calls[index].complete(CloudPlaybackSourceResult.Success(playable("cloud-$index"))) }
        fun play() {
            if (player.playbackState == Player.STATE_IDLE && !coordinator.shouldDeferNativePrepare()) player.prepare()
            player.play()
            callback.onPlayerInteractionFinished(setOf(Player.COMMAND_PLAY_PAUSE), player.playWhenReady)
        }
        fun assertRestored(target: Long, playing: Boolean) {
            await("fresh source attached at $target playing=$playing") {
                player.playerError == null && player.playbackState == Player.STATE_READY && registry.isAttached(id) &&
                    player.currentPosition >= target && player.currentPosition < target + 3_000 && player.playWhenReady == playing
            }
            assertEquals(id.value, player.currentMediaItem!!.mediaId)
            assertEquals(2, player.mediaItemCount)
            assertTrue(factory.items.any { it.localConfiguration?.uri?.path == "/cloud-${calls.lastIndex}" })
            assertEquals(cloud.attemptIdFor(id), registry.acceptedSourceAttemptIdFor(id))
            if (playing) {
                val restored = player.currentPosition
                await("fresh playback progresses") { player.isPlaying && player.currentPosition >= restored + 100 }
            } else assertFalse(player.isPlaying)
            println("FALLBACK_RECOVERED id=$id position=${player.currentPosition} playing=${player.playWhenReady} attached=${registry.isAttached(id)} attempts=${calls.size}")
        }
        fun pump() { ShadowLooper.getAllLoopers().forEach { runCatching { Shadows.shadowOf(it).idleFor(java.time.Duration.ofMillis(10)) } } }
        fun await(label: String, condition: () -> Boolean) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (!condition()) {
                assertTrue("$label state=${player.playbackState} position=${player.currentPosition} error=${player.playerError} cloud=${cloud.stateFor(id)} attempts=${calls.size} expected=$id actual=${player.currentMediaItem?.mediaId} coordinator=${coordinator.snapshot.currentOccurrence?.occurrenceId} catalog=$catalogCalls lookup=$lookupCalls children=${factory.items.map { it.mediaId to it.localConfiguration?.uri }}", System.nanoTime() < deadline)
                pump(); Thread.sleep(5)
            }
            pump()
        }
        override fun close() { callback.release(); coordinator.release(); cloud.release(); remote.release(); scope.cancel(); player.release() }
    }

    /** Fail the actual MediaPeriod seek once. This does not claim a CDN/HTTP root cause. */
    private class SeekFailureFactory : ForwardingMediaSourceFactory(Delegate) {
        @Volatile var failSeek = false
        val items = CopyOnWriteArrayList<MediaItem>()
        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            items += mediaItem
            return object : WrappingMediaSource(SilenceMediaSource(180_000_000L)) {
                val periods = IdentityHashMap<MediaPeriod, MediaPeriod>()
                override fun getMediaItem() = mediaItem
                override fun onChildSourceInfoRefreshed(timeline: androidx.media3.common.Timeline) {
                    refreshSourceInfo(TimelineWithUpdatedMediaItem.create(timeline, mediaItem))
                }
                override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod {
                    val child = super.createPeriod(id, allocator, startPositionUs)
                    val wrapped = object : MediaPeriod by child {
                        override fun seekToUs(positionUs: Long): Long {
                            if (failSeek) { failSeek = false; throw IllegalStateException("Injected Cloud media seek failure") }
                            return child.seekToUs(positionUs)
                        }
                    }
                    periods[wrapped] = child
                    return wrapped
                }
                override fun releasePeriod(mediaPeriod: MediaPeriod) { super.releasePeriod(periods.remove(mediaPeriod)!!) }
            }
        }
    }
    /** Makes the error's zero position deterministic, without issuing a user Seek. */
    private class CheckpointEngine : PlaybackEngine {
        private val items = mutableListOf<MediaItemDescriptor>()
        private var index = -1
        private var observer: (() -> Unit)? = null
        override val currentMediaItemIndex get() = index
        override val currentMediaId get() = items.getOrNull(index)?.occurrenceId?.value
        override var positionMs = 0L
        override val durationMs = 180_000L
        override val bufferedPositionMs get() = positionMs
        override var phase = PlaybackPhase.Idle
        override var error: PlaybackError.EngineFailure? = null
        override var playWhenReady = false
        override val isPlaying get() = playWhenReady && phase == PlaybackPhase.Ready
        override val errorDeferredGeneration get() = items.getOrNull(index)?.deferredGeneration
        override fun setObserver(observer: (() -> Unit)?) { this.observer = observer }
        fun changed() { observer?.invoke() }
        override fun preflightItems(items: List<MediaItemDescriptor>) = Unit
        override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) { this.items.clear(); this.items.addAll(items); index = startIndex }
        override fun addItems(index: Int, items: List<MediaItemDescriptor>) { this.items.addAll(index, items) }
        override fun removeItem(index: Int) { items.removeAt(index) }
        override fun replaceItem(index: Int, item: MediaItemDescriptor) { items[index] = item }
        override fun clearItems() { items.clear(); index = -1 }
        override fun applyTimelinePolicy(policy: Media3TimelinePolicy) = Unit
        override fun prepare(playWhenReady: Boolean) { error = null; phase = PlaybackPhase.Ready; this.playWhenReady = playWhenReady }
        override fun seekToItem(index: Int, playWhenReady: Boolean) { this.index = index; this.playWhenReady = playWhenReady }
        override fun seekToItem(index: Int, positionMs: Long, playWhenReady: Boolean) { seekToItem(index, playWhenReady); this.positionMs = positionMs }
    }
    private object Delegate : MediaSource.Factory {
        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun createMediaSource(mediaItem: MediaItem): MediaSource = SilenceMediaSource(180_000_000L)
        override fun setDrmSessionManagerProvider(provider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider): MediaSource.Factory = this
        override fun setLoadErrorHandlingPolicy(policy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy): MediaSource.Factory = this
    }
    companion object {
        private fun playable(path: String) = RemotePlayableSource("https://probe.invalid/$path", null)
        private fun remoteEntry(namespace: KugouSessionNamespace): PlaybackQueueEntry {
            val song = Song(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "601").canonicalId(),
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "Paid fixture", "Artist", "Album", null, 180_000, AudioQuality.Unknown, PlaybackAccess.Unresolved,
                providerAlbumAudioId = "601", providerAudioId = "501")
            return PlaybackQueueEntry(song = song, source = PlaybackQueueSource.RemoteCatalog, sourceContext = PlaybackSourceContext.RemoteResolution,
                remoteBinding = KugouRemoteBinding(KugouBackendProvenance.Known(namespace.backend), KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "601")))
        }
    }
}
