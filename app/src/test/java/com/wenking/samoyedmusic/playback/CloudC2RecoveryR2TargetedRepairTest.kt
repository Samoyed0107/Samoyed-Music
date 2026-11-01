package com.wenking.samoyedmusic.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.*
import androidx.media3.exoplayer.upstream.Allocator
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Productionized R2 recovery regression from the independent real-Media3 probe. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudC2RecoveryR2TargetedRepairTest {
    @Test fun standardRealMedia3ErrorExplicitControllerRetryActivatesB() =
        verifyRealRecovery(KugouSessionNamespace.STANDARD)

    @Test fun liteRealMedia3ErrorExplicitControllerRetryActivatesB() =
        verifyRealRecovery(KugouSessionNamespace.LITE)

    @Test fun liteRealMedia3ErrorRowRetryActivatesB() =
        verifyRealRecovery(KugouSessionNamespace.LITE, controllerRetry = false)

    private fun verifyRealRecovery(namespace: KugouSessionNamespace, controllerRetry: Boolean = true) {
        Harness(namespace, setOf("/a")).use { h ->
            h.start()
            h.resolve(0, "a")
            h.await("A engine error projected to Cloud owner") { h.failed() }
            val id = h.id()
            val oldGeneration = checkNotNull(h.registry.generationFor(id))
            val oldAttempt = checkNotNull(h.cloud.attemptIdFor(id))
            assertEquals(1, h.calls.size)
            if (controllerRetry) h.explicitControllerRetry() else assertTrue(h.coordinator.playOccurrence(id))
            assertEquals(2, h.calls.size)
            val newGeneration = checkNotNull(h.registry.generationFor(id))
            assertNotEquals(oldGeneration, newGeneration)
            assertFalse(h.registry.materialize(id, oldGeneration, oldAttempt, playable("stale-a")))
            assertFalse(h.cloud.onMediaSourceFailure(id, oldAttempt))
            h.resolve(1, "b")
            h.await("fresh B attached and real ExoPlayer ready") {
                h.player.playbackState == Player.STATE_READY && h.player.playerError == null &&
                    h.factory.items.any { it.localConfiguration?.uri?.path == "/b" }
            }
            assertTrue(h.registry.isAttached(id))
            assertEquals(id.value, h.player.currentMediaItem?.mediaId)
            assertEquals(2, h.player.mediaItemCount)
            assertEquals(0, h.player.currentMediaItemIndex)
            assertTrue(h.player.playWhenReady)
            assertEquals(h.cloud.attemptIdFor(id), h.registry.acceptedSourceAttemptIdFor(id))
            assertEquals("https://probe.invalid/b", (h.cloud.stateFor(id) as CloudPlaybackSourceState.Resolved).source.uri)
            h.player.pause()
            h.pump()
            h.player.play()
            h.notifyPlay()
            h.pump()
            assertEquals(2, h.calls.size)
            assertEquals(newGeneration, h.registry.generationFor(id))
            println("REAL_MEDIA3_RECOVERY namespace=$namespace controllerRetry=$controllerRetry oldGeneration=$oldGeneration newGeneration=$newGeneration calls=${h.calls.size} attached=${h.registry.isAttached(id)} state=${h.player.playbackState} queue=${h.player.mediaItemCount}")
        }
    }

    @Test fun consecutiveRealEngineErrorsWaitForEachExplicitRetry() {
        Harness(KugouSessionNamespace.LITE, setOf("/a", "/b")).use { h ->
            h.start()
            h.resolve(0, "a")
            h.await("A failed") { h.failed() }
            h.pump()
            assertEquals(1, h.calls.size)
            h.explicitControllerRetry()
            h.resolve(1, "b")
            h.await("B failed") { h.failed() }
            h.pump()
            assertEquals(2, h.calls.size)
            h.explicitControllerRetry()
            assertEquals(3, h.calls.size)
            h.resolve(2, "c")
            h.await("C active") { h.player.playbackState == Player.STATE_READY && h.registry.isAttached(h.id()) }
            assertEquals(3, h.calls.size)
            println("CONSECUTIVE_ERRORS calls=${h.calls.size} final=${(h.cloud.stateFor(h.id()) as CloudPlaybackSourceState.Resolved).source.uri}")
        }
    }

    @Test fun rowRetryAfterRefreshNetworkFailureStillPreparesFreshDelivery() {
        Harness(KugouSessionNamespace.LITE, setOf("/a")).use { h ->
            h.start()
            h.resolve(0, "a")
            h.await("A failed") { h.failed() }
            val id = h.id()
            assertTrue(h.coordinator.playOccurrence(id))
            assertEquals(2, h.calls.size)
            h.calls[1].complete(CloudPlaybackSourceResult.Failure(CloudPlaybackSourceFailure.Network))
            assertEquals(CloudPlaybackSourceFailure.Network, (h.cloud.stateFor(id) as CloudPlaybackSourceState.Failed).failure)
            assertTrue(h.coordinator.playOccurrence(id))
            assertEquals(3, h.calls.size)
            h.resolve(2, "c")
            assertEquals("https://probe.invalid/c", (h.cloud.stateFor(id) as CloudPlaybackSourceState.Resolved).source.uri)
            h.printState("NETWORK_REFRESH_C_ACCEPTED")
            h.pump()
            assertEquals(
                "Old A engine error must not invalidate accepted C before C is attached/prepared",
                "https://probe.invalid/c",
                (h.cloud.stateFor(id) as CloudPlaybackSourceState.Resolved).source.uri,
            )
            h.await("C after failed refresh must be attached and ready") {
                h.player.playbackState == Player.STATE_READY && h.registry.isAttached(id)
            }
            assertEquals(id.value, h.player.currentMediaItem?.mediaId)
        }
    }

    @Test fun rowRetrySurvivesSessionRolloverAndPreparesCurrentDelivery() {
        Harness(KugouSessionNamespace.STANDARD, setOf("/a")).use { h ->
            h.start()
            h.resolve(0, "a")
            h.await("A failed") { h.failed() }
            val id = h.id()
            assertTrue(h.coordinator.playOccurrence(id))
            assertEquals(2, h.calls.size)
            h.activeContext = h.activeContext.copy(sessionGeneration = SessionGeneration(2, KugouSessionNamespace.STANDARD))
            h.cloud.onAuthChanged()
            assertEquals(3, h.calls.size)
            h.resolve(1, "stale-b")
            h.resolve(2, "c")
            assertEquals("https://probe.invalid/c", (h.cloud.stateFor(id) as CloudPlaybackSourceState.Resolved).source.uri)
            h.printState("SESSION_ROLLOVER_C_ACCEPTED")
            h.pump()
            assertEquals(
                "Old A engine error must remain owned by A across SessionGeneration rollover",
                "https://probe.invalid/c",
                (h.cloud.stateFor(id) as CloudPlaybackSourceState.Resolved).source.uri,
            )
            h.await("current C after authority rollover must be attached and ready") {
                h.player.playbackState == Player.STATE_READY && h.registry.isAttached(id)
            }
            assertEquals("https://probe.invalid/c", (h.cloud.stateFor(id) as CloudPlaybackSourceState.Resolved).source.uri)
        }
    }

    @Test fun ordinaryProvider599CannotMasqueradeAsSyntheticTransportFailure() = runBlocking {
        val gateway = KugouLiteAuthProviderGateway(transport = object : KugouAuthTransport {
            override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> =
                AuthGatewayResult.Success(KugouAuthHttpResponse(599, "Timeout"))
        })
        val response = gateway.authenticatedExecutor(credential(), device()).execute(liteCloudPlaybackRequest(source(KugouSessionNamespace.LITE).sourceRef))
        assertNull(response.transportFailure)
        assertNull(response.failureCategory)
        val failure = classify(response)
        println("REAL_HTTP_599 typed=${response.transportFailure} category=${response.failureCategory} actual=$failure")
        assertEquals("A real HTTP status must retain ProviderFailure semantics", CloudPlaybackSourceFailure.ProviderFailure(599), failure)
    }

    @Test fun standardCloudConsumerAlsoKeepsUnmarkedHttp599AsProviderFailure() = runBlocking {
        val response = AuthenticatedResponse(599, "InvalidResponse")
        val repository = KugouCloudPlaybackSourceRepository(
            expectedNamespace = KugouSessionNamespace.STANDARD,
            requestFactory = ::cloudPlaybackRequest,
            isCurrent = { true },
        )
        val result = repository.resolve(
            context(KugouSessionNamespace.STANDARD).copy(
                executor = AuthenticatedRequestExecutor { response },
            ),
            source(KugouSessionNamespace.STANDARD),
        )
        assertEquals(
            CloudPlaybackSourceFailure.ProviderFailure(599),
            (result as CloudPlaybackSourceResult.Failure).failure,
        )
    }

    @Test fun concurrentGatewayResponsesKeepTypedFailuresRequestLocal() = runBlocking {
        val pending = mutableListOf<CompletableDeferred<AuthGatewayResult<KugouAuthHttpResponse>>>()
        val gateway = KugouLiteAuthProviderGateway(transport = object : KugouAuthTransport {
            override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> =
                CompletableDeferred<AuthGatewayResult<KugouAuthHttpResponse>>().also(pending::add).await()
        })
        val executor = gateway.authenticatedExecutor(credential(), device())
        val context = context(KugouSessionNamespace.LITE).copy(executor = executor)
        val repository = liteRepository()
        val network = async(start = CoroutineStart.UNDISPATCHED) { repository.resolve(context, source(KugouSessionNamespace.LITE)) }
        val invalid = async(start = CoroutineStart.UNDISPATCHED) { repository.resolve(context, source(KugouSessionNamespace.LITE)) }
        assertEquals(2, pending.size)
        pending[1].complete(AuthGatewayResult.Failure(AuthFailure.InvalidResponse))
        pending[0].complete(AuthGatewayResult.Failure(AuthFailure.Network))
        assertEquals(CloudPlaybackSourceFailure.InvalidResponse, (invalid.await() as CloudPlaybackSourceResult.Failure).failure)
        assertEquals(CloudPlaybackSourceFailure.Network, (network.await() as CloudPlaybackSourceResult.Failure).failure)
    }

    private suspend fun classify(response: AuthenticatedResponse): CloudPlaybackSourceFailure =
        (liteRepository().resolve(context(KugouSessionNamespace.LITE).copy(executor = AuthenticatedRequestExecutor { response }), source(KugouSessionNamespace.LITE)) as CloudPlaybackSourceResult.Failure).failure

    private fun liteRepository() = KugouCloudPlaybackSourceRepository(
        expectedNamespace = KugouSessionNamespace.LITE,
        requestFactory = ::liteCloudPlaybackRequest,
        isCurrent = { true },
    )

    private class Harness(namespace: KugouSessionNamespace, failingPaths: Set<String>) : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val calls = mutableListOf<CompletableDeferred<CloudPlaybackSourceResult>>()
        val registry = DeferredRemoteMediaSourceRegistry()
        val factory = ControlledFactory(failingPaths)
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication())
            .setMediaSourceFactory(DeferredRemoteMediaSourceFactory(factory, registry)).build()
        var activeContext = context(namespace)
        val cloud = CloudPlaybackSourceStateMachine(scope, CloudPlaybackSourceRepository { _, _ ->
            CompletableDeferred<CloudPlaybackSourceResult>().also(calls::add).await()
        }, { activeContext }, { activeContext })
        val coordinator = ServicePlaybackCoordinator(Media3PlaybackEngine(player), remoteMaterializationRegistry = registry, cloudSourceStateMachine = cloud)
        val callback = PlaybackMediaSessionCallback("probe", 1, PlaybackDomainCommandDispatcher(coordinator), { coordinator.snapshot }, coordinator::onPlayRequested)
        val entries = listOf(entry(namespace), entry(namespace))
        fun start() { assertTrue(coordinator.replaceQueue(entries, 0, true)); assertEquals(1, calls.size) }
        fun id() = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
        fun failed() = player.playerError != null && (cloud.stateFor(id()) as? CloudPlaybackSourceState.Failed)?.failure == CloudPlaybackSourceFailure.MediaSourceFailed
        fun resolve(index: Int, suffix: String) { calls[index].complete(CloudPlaybackSourceResult.Success(playable(suffix))) }
        fun notifyPlay() { callback.onPlayerInteractionFinished(setOf(Player.COMMAND_PLAY_PAUSE), player.playWhenReady) }
        fun explicitControllerRetry() {
            // Exact production Controller ordering: prepare -> play -> MediaSession finished callback.
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
            notifyPlay()
        }
        fun pump() { ShadowLooper.getAllLoopers().forEach { runCatching { Shadows.shadowOf(it).idleFor(java.time.Duration.ofMillis(10)) } } }
        fun printState(label: String) { println("$label playerState=${player.playbackState} playerError=${player.playerError} cloud=${cloud.stateFor(id())} generation=${registry.generationFor(id())} acceptedAttempt=${registry.acceptedSourceAttemptIdFor(id())} attached=${registry.isAttached(id())} children=${factory.items.map { it.localConfiguration?.uri }}") }
        fun await(label: String, condition: () -> Boolean) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (!condition()) {
                assertTrue("Timed out: $label state=${player.playbackState} error=${player.playerError} cloud=${cloud.stateFor(id())} calls=${calls.size} acceptedAttempt=${registry.acceptedSourceAttemptIdFor(id())} attached=${registry.isAttached(id())} children=${factory.items.map { it.localConfiguration?.uri }}", System.nanoTime() < deadline)
                pump()
                Thread.sleep(5)
            }
            pump()
        }
        override fun close() { callback.release(); coordinator.release(); cloud.release(); scope.cancel(); player.release() }
    }

    private class ControlledFactory(private val failingPaths: Set<String>) : ForwardingMediaSourceFactory(SilenceDelegate) {
        val items = CopyOnWriteArrayList<MediaItem>()
        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            items += mediaItem
            return if (mediaItem.localConfiguration?.uri?.path in failingPaths) BrokenSource(mediaItem)
            else object : WrappingMediaSource(SilenceMediaSource(60_000_000L)) {
                override fun getMediaItem() = mediaItem
                override fun onChildSourceInfoRefreshed(timeline: androidx.media3.common.Timeline) {
                    refreshSourceInfo(TimelineWithUpdatedMediaItem.create(timeline, mediaItem))
                }
            }
        }
    }

    private class BrokenSource(private val item: MediaItem) : BaseMediaSource() {
        override fun getMediaItem() = item
        override fun prepareSourceInternal(mediaTransferListener: TransferListener?) = Unit
        override fun maybeThrowSourceInfoRefreshError() { throw IOException("Independent probe: URL A media open rejected") }
        override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod = error("broken source has no period")
        override fun releasePeriod(mediaPeriod: MediaPeriod) = Unit
        override fun releaseSourceInternal() = Unit
    }

    private object SilenceDelegate : MediaSource.Factory {
        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun createMediaSource(mediaItem: MediaItem): MediaSource = SilenceMediaSource(60_000_000L)
        override fun setDrmSessionManagerProvider(provider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider): MediaSource.Factory = this
        override fun setLoadErrorHandlingPolicy(policy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy): MediaSource.Factory = this
    }

    companion object {
        private fun playable(suffix: String) = RemotePlayableSource("https://probe.invalid/$suffix", null)
        private fun entry(namespace: KugouSessionNamespace): PlaybackQueueEntry {
            val base = cloudTestEntry()
            return base.copy(sourceContext = source(namespace))
        }
        private fun source(namespace: KugouSessionNamespace): PlaybackSourceContext.PrivateMusicCloudResolution {
            val base = cloudTestEntry().sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
            return base.copy(membershipId = base.membershipId.copy(sessionNamespace = namespace))
        }
        private fun context(namespace: KugouSessionNamespace) = cloudTestContext().copy(sessionNamespace = namespace, sessionGeneration = SessionGeneration(1, namespace))
        private fun device() = InstallDeviceIdentity("probe-install", "probe-seed", "281949768489412648962353822266799178366", "probe-uuid", "android", "probe-dfid")
        private fun credential() = AccountCredentialEnvelope(context(KugouSessionNamespace.LITE).accountIdentity, "synthetic-probe-token", protocolProfile = LITE_CREDENTIAL_PROFILE, credentialVersion = 1)
    }
}
