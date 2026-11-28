package com.wenking.samoyedmusic.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ForwardingMediaSourceFactory
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.exoplayer.source.TimelineWithUpdatedMediaItem
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.Allocator
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.playback.oem.ColorOsSessionMetadataPlayer
import java.time.Duration
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudPlaybackSourceBasedRepairR2Test {

    // ======================== G1: STANDALONE CLOUD ========================

    @Test
    fun g1_standaloneCloud_allIndices_allModes_standardAndLite() {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            for (mode in listOf(PlaybackMode.Sequential, PlaybackMode.SingleRepeat, PlaybackMode.Shuffle)) {
                for (startIndex in 0..3) {
                    Harness(namespace = namespace, standaloneCloud = true, count = 4, initialMode = mode).use { h ->
                        h.startSingleClick(startIndex)
                        h.pump()
                        h.resolveNextCloud("/c$startIndex")
                        h.assertPlayingAndAdvancing(startIndex, "/c$startIndex")
                    }
                }
            }
        }
    }

    @Test
    fun g1_standaloneCloud_switchWhilePlaying_andPrevNext_standardAndLite() {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            for (mode in listOf(PlaybackMode.Sequential, PlaybackMode.SingleRepeat)) {
                Harness(namespace = namespace, standaloneCloud = true, count = 4, initialMode = mode).use { h ->
                    h.startSingleClick(1)
                    h.pump()
                    h.resolveNextCloud("/c1")
                    h.assertPlayingAndAdvancing(1, "/c1")

                    // Switch via playOccurrence while playing
                    assertTrue(h.coordinator.playOccurrence(h.expectedId(3)))
                    h.pump()
                    h.resolveNextCloud("/c3")
                    h.assertPlayingAndAdvancing(3, "/c3")

                    // Previous / Next
                    h.sessionPlayer.seekToPreviousMediaItem()
                    h.pump()
                    h.resolveNextCloud("/c2")
                    h.assertPlayingAndAdvancing(2, "/c2")

                    h.sessionPlayer.seekToNextMediaItem()
                    h.pump()
                    h.resolveNextCloud("/c3-next")
                    h.assertPlayingAndAdvancing(3, "/c3-next")
                }
            }
        }
    }

    @Test
    fun g1_standaloneCloud_autoAdvance_andSingleRepeatCompletion_standardAndLite() {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            // Auto-advance in Sequential from index 1 -> 2
            Harness(
                namespace = namespace,
                standaloneCloud = true,
                count = 4,
                initialMode = PlaybackMode.Sequential,
                durationUs = 2_800_000L,
            ).use { h ->
                h.startSingleClick(1)
                h.pump()
                h.resolveNextCloud("/c1")
                h.assertPlayingAndAdvancing(1, "/c1")

                h.await("auto-advance to index 2", timeoutMs = 15_000L) {
                    h.coordinator.snapshot.currentQueueIndex == 2 && h.calls.size >= 2
                }
                h.resolveNextCloud("/c2")
                h.assertPlayingAndAdvancing(2, "/c2")
            }

            // SingleRepeat natural completion repeats same non-zero index 2
            Harness(
                namespace = namespace,
                standaloneCloud = true,
                count = 4,
                initialMode = PlaybackMode.SingleRepeat,
                durationUs = 2_800_000L,
            ).use { h ->
                h.startSingleClick(2)
                h.pump()
                h.resolveNextCloud("/c2")
                h.assertPlayingAndAdvancing(2, "/c2")
                var completions = 0
                h.player.addListener(object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) completions++
                    }
                })
                h.await("SingleRepeat repeats index 2 naturally", timeoutMs = 15_000L) { completions >= 1 }
                assertEquals(2, h.player.currentMediaItemIndex)
                assertEquals(h.expectedId(2).value, h.player.currentMediaItem?.mediaId)
                assertTrue(h.player.isPlaying)
                assertEquals(1, h.calls.size)
            }
        }
    }

    @Test
    fun g1_standaloneCloud_seeksAndPauseWhileResolving_standardAndLite() {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            Harness(namespace = namespace, standaloneCloud = true, count = 3, initialMode = PlaybackMode.Sequential).use { h ->
                h.startSingleClick(1)
                h.pump()
                // Pause while resolving
                h.sessionPlayer.pause()
                h.pump()
                h.resolveNextCloud("/c1")
                h.await("paused attach after resolving") {
                    h.player.playbackState == Player.STATE_READY && h.registry.isAttached(h.expectedId(1))
                }
                assertFalse(h.player.playWhenReady)
                assertFalse(h.player.isPlaying)

                // Drag seek bar while paused preserves paused state
                h.sessionPlayer.seekTo(45_000L)
                h.pump()
                h.await("paused seek settled") {
                    h.player.playbackState == Player.STATE_READY && h.player.currentPosition >= 45_000L
                }
                assertFalse(h.player.playWhenReady)
                assertFalse(h.player.isPlaying)
                assertEquals(1, h.calls.size)

                // Lyric seek+play (seekTo + play) starts playing from new target without re-resolve
                h.sessionPlayer.seekTo(92_000L)
                h.explicitPlayTapFromSession()
                h.await("lyric seek plays from 92_000") {
                    h.player.isPlaying && h.player.currentPosition >= 92_000L
                }
                val p = h.player.currentPosition
                h.await("progress grows after lyric seek") { h.player.currentPosition >= p + 100L }
                assertEquals(1, h.calls.size)
            }
        }
    }

    // ======================== G2: PAID SONG CLOUD FALLBACK ========================

    @Test
    fun g2_fallback_singleClickInitialPlay_allIndices_allModes_standardAndLite() {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            for (mode in listOf(PlaybackMode.Sequential, PlaybackMode.SingleRepeat, PlaybackMode.Shuffle)) {
                // Single-song queue (0) and multi-song queue (0, 1, 2)
                Harness(namespace = namespace, standaloneCloud = false, count = 1, initialMode = mode).use { h ->
                    h.startSingleClick(0)
                    h.pump()
                    h.resolveNextCloud("/fb-single")
                    h.assertPlayingAndAdvancing(0, "/fb-single")
                }
                for (startIndex in 0..2) {
                    Harness(namespace = namespace, standaloneCloud = false, count = 3, initialMode = mode).use { h ->
                        h.startSingleClick(startIndex)
                        h.pump()
                        h.resolveNextCloud("/fb$startIndex")
                        h.assertPlayingAndAdvancing(startIndex, "/fb$startIndex")
                    }
                }
            }
        }
    }

    @Test
    fun g2_fallback_normalLyricSeek_andSeekFailureRecovery_allModes_standardAndLite() {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            for (mode in listOf(PlaybackMode.Sequential, PlaybackMode.SingleRepeat, PlaybackMode.Shuffle)) {
                val startIndex = if (mode == PlaybackMode.Sequential) 0 else 1
                Harness(namespace = namespace, standaloneCloud = false, count = 3, initialMode = mode).use { h ->
                    h.startSingleClick(startIndex)
                    h.pump()
                    h.resolveNextCloud("/fb-init")
                    h.assertPlayingAndAdvancing(startIndex, "/fb-init")

                    // Normal lyric seek does NOT refresh cloud source
                    h.sessionPlayer.seekTo(25_000L)
                    h.pump()
                    h.await("normal seek ready") {
                        h.player.playbackState == Player.STATE_READY && h.player.currentPosition >= 25_000L
                    }
                    assertEquals(1, h.calls.size)
                    assertEquals(1, h.catalogCalls)

                    // Inject seek failure at 81_000ms
                    h.coordinator.sampleAndExpireRemoteSources()
                    h.factory.failSeek = true
                    h.sessionPlayer.seekTo(81_000L)
                    h.await("seek failure delivered") {
                        h.player.playerError != null &&
                            (h.cloud.stateFor(h.expectedId(startIndex)) as? CloudPlaybackSourceState.Failed)?.failure ==
                            CloudPlaybackSourceFailure.MediaSourceFailed
                    }

                    // Manual Play triggers recovery; consecutive seek to 118_000ms wins
                    h.explicitPlayTapFromSession()
                    h.sessionPlayer.seekTo(118_000L)
                    h.pump()
                    h.resolveNextCloud("/fb-recovered")

                    h.await("recovered at 118_000 playing") {
                        h.player.playerError == null &&
                            h.player.playbackState == Player.STATE_READY &&
                            h.registry.isAttached(h.expectedId(startIndex)) &&
                            h.player.currentPosition >= 118_000L &&
                            h.player.playWhenReady &&
                            h.player.isPlaying
                    }
                    assertEquals(startIndex, h.player.currentMediaItemIndex)
                    assertEquals(h.expectedId(startIndex).value, h.player.currentMediaItem?.mediaId)
                    assertEquals(1, h.catalogCalls)
                    val p = h.player.currentPosition
                    h.await("recovered playback advances") { h.player.currentPosition >= p + 100L }
                }
            }
        }
    }

    @Test
    fun g2_fallback_pauseAndSwitchDuringRecovery_standardAndLite() {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            // Pause during recovery preserves target position without auto-playing
            Harness(namespace = namespace, standaloneCloud = false, count = 3, initialMode = PlaybackMode.SingleRepeat).use { h ->
                h.startSingleClick(1)
                h.pump()
                h.resolveNextCloud("/fb-a")
                h.assertPlayingAndAdvancing(1, "/fb-a")

                h.factory.failSeek = true
                h.sessionPlayer.seekTo(73_000L)
                h.await("seek failure") {
                    h.player.playerError != null &&
                        (h.cloud.stateFor(h.expectedId(1)) as? CloudPlaybackSourceState.Failed)?.failure ==
                        CloudPlaybackSourceFailure.MediaSourceFailed
                }
                h.explicitPlayTapFromSession()
                h.sessionPlayer.pause()
                h.pump()
                h.resolveNextCloud("/fb-paused")
                h.await("attached paused at 73_000") {
                    h.player.playerError == null &&
                        h.player.playbackState == Player.STATE_READY &&
                        h.registry.isAttached(h.expectedId(1)) &&
                        h.player.currentPosition >= 73_000L
                }
                assertFalse(h.player.playWhenReady)
                assertFalse(h.player.isPlaying)
            }

            // Switch song during recovery drops stale result & starts newly selected song
            Harness(namespace = namespace, standaloneCloud = false, count = 3, initialMode = PlaybackMode.Sequential).use { h ->
                h.startSingleClick(0)
                h.pump()
                h.resolveNextCloud("/fb0")
                h.assertPlayingAndAdvancing(0, "/fb0")

                h.factory.failSeek = true
                h.sessionPlayer.seekTo(81_000L)
                h.await("seek failure") {
                    h.player.playerError != null &&
                        (h.cloud.stateFor(h.expectedId(0)) as? CloudPlaybackSourceState.Failed)?.failure ==
                        CloudPlaybackSourceFailure.MediaSourceFailed
                }
                h.explicitPlayTapFromSession()
                val staleCall = h.calls.last()
                assertTrue(h.coordinator.playOccurrence(h.expectedId(2)))
                h.pump()
                staleCall.complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://probe.invalid/stale-0", null)))
                h.pump()
                h.resolveNextCloud("/fb2")
                h.assertPlayingAndAdvancing(2, "/fb2")
                assertFalse(h.factory.items.any { it.localConfiguration?.uri?.path == "/stale-0" })
            }
        }
    }

    @Test
    fun g2_fallback_autoAdvanceIntoFallback_andAuthorityIsolation_standardAndLite() {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            // Auto-advance from item 0 -> item 1 (both Cloud Fallback)
            Harness(
                namespace = namespace,
                standaloneCloud = false,
                count = 3,
                initialMode = PlaybackMode.Sequential,
                durationUs = 2_800_000L,
            ).use { h ->
                h.startSingleClick(0)
                h.pump()
                h.resolveNextCloud("/fb0")
                h.assertPlayingAndAdvancing(0, "/fb0")

                h.await("auto-advance to index 1", timeoutMs = 15_000L) {
                    h.coordinator.snapshot.currentQueueIndex == 1 && h.calls.size >= 2
                }
                h.resolveNextCloud("/fb1")
                h.assertPlayingAndAdvancing(1, "/fb1")
            }

            // Unrelated cross-backend auth emission during lookup AND while bound does NOT disturb fallback
            Harness(namespace = namespace, standaloneCloud = false, count = 2, initialMode = PlaybackMode.Sequential).use { h ->
                h.startSingleClick(0)
                h.pump()
                h.await("looking up cloud source") { h.calls.size == 1 }
                h.fallback.onAuthorityChanged()
                h.cloud.onAuthChanged()
                h.pump()
                assertTrue(h.cloud.hasEphemeralAlternate(h.expectedId(0)))

                h.resolveNextCloud("/fb0")
                h.assertPlayingAndAdvancing(0, "/fb0")

                h.fallback.onAuthorityChanged()
                h.cloud.onAuthChanged()
                h.pump()
                assertTrue(h.player.playWhenReady)
                assertTrue(h.player.isPlaying)
                assertTrue(h.cloud.hasEphemeralAlternate(h.expectedId(0)))

                // Real account/session change DOES drop fallback and prevents contamination
                h.activeContext = h.activeContext.copy(
                    accountIdentity = AccountIdentity(AccountProvider.KUGOU, "other-account"),
                )
                h.fallback.onAuthorityChanged()
                h.cloud.onAuthChanged()
                h.pump()
                assertFalse(h.cloud.hasEphemeralAlternate(h.expectedId(0)))
                assertFalse(h.registry.isAttached(h.expectedId(0)))
            }
        }
    }

    private class Harness(
        namespace: KugouSessionNamespace,
        standaloneCloud: Boolean,
        count: Int,
        initialMode: PlaybackMode,
        durationUs: Long = 180_000_000L,
    ) : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var activeContext = cloudTestContext().copy(
            sessionNamespace = namespace,
            sessionGeneration = SessionGeneration(1, namespace),
        )
        val entries: List<PlaybackQueueEntry> = (0 until count).map { idx ->
            if (standaloneCloud) distinctCloudEntry(namespace, idx) else distinctRemoteEntry(namespace, idx)
        }
        val cloudSourcesByAlbumAudioId: Map<String, PlaybackSourceContext.PrivateMusicCloudResolution> =
            (0 until count).associate { idx ->
                val e = distinctCloudEntry(namespace, idx)
                "60$idx" to (e.sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution)
            }
        var queueEntries: List<PlaybackQueueEntry> = emptyList()
        val calls = mutableListOf<CompletableDeferred<CloudPlaybackSourceResult>>()
        var catalogCalls = 0
        val registry = DeferredRemoteMediaSourceRegistry()
        val factory = ProbeFactory(durationUs)
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication())
            .setMediaSourceFactory(DeferredRemoteMediaSourceFactory(factory, registry))
            .build()
        val cloud = CloudPlaybackSourceStateMachine(
            scope = scope,
            repository = CloudPlaybackSourceRepository { _, _ ->
                CompletableDeferred<CloudPlaybackSourceResult>().also(calls::add).await()
            },
            contextProvider = { activeContext },
            sourceContextProvider = { activeContext },
        )
        val remote = RemotePlaybackSourceStateMachine(
            scope = scope,
            repository = RemotePlaybackSourceRepository {
                catalogCalls++
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.CatalogRestricted)
            },
        )
        val fallback = RemoteCloudFallbackOrchestrator(
            scope = scope,
            candidateRepository = CloudFallbackCandidateRepository { _, entry ->
                val id = entry.song?.providerAlbumAudioId ?: "600"
                CloudFallbackCandidateResult.Matched(cloudSourcesByAlbumAudioId.getValue(id))
            },
            contextProvider = { activeContext },
            cloudSourceStateMachine = cloud,
        )
        val coordinator = ServicePlaybackCoordinator(
            engine = Media3PlaybackEngine(player),
            remoteSourceStateMachine = remote,
            remoteMaterializationRegistry = registry,
            cloudSourceStateMachine = cloud,
            remoteCloudFallbackOrchestrator = fallback,
        )
        val callback = PlaybackMediaSessionCallback(
            ownPackageName = "r2-test",
            ownUid = 1,
            dispatcher = PlaybackDomainCommandDispatcher(coordinator),
            snapshotProvider = { coordinator.snapshot },
            playRequestHandler = coordinator::onPlayRequested,
        )
        val sessionPlayer = ColorOsSessionMetadataPlayer(
            player = player,
            deferPrepare = coordinator::shouldDeferNativePrepare,
            onPauseRequested = coordinator::onPauseRequested,
            pauseBeforeStop = coordinator::isOrdinaryRemotePlayback,
            onStopRequested = coordinator::onStopRequested,
        )

        init {
            if (initialMode != PlaybackMode.Sequential) {
                assertTrue(coordinator.setPlaybackMode(initialMode))
            }
        }

        fun expectedId(index: Int): PlaybackQueueEntryId = queueEntries[index].occurrenceId

        fun startSingleClick(startIndex: Int) {
            assertTrue(coordinator.replaceQueue(entries, startIndex, true))
            queueEntries = coordinator.snapshot.queueEntries
        }

        fun resolveNextCloud(path: String) {
            await("pending cloud resolution call") { calls.any { !it.isCompleted } }
            val next = calls.first { !it.isCompleted }
            next.complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://probe.invalid$path", null)))
        }

        fun explicitPlayTapFromSession() {
            if (player.playbackState == Player.STATE_IDLE && !coordinator.shouldDeferNativePrepare()) {
                sessionPlayer.prepare()
            }
            sessionPlayer.play()
            callback.onPlayerInteractionFinished(setOf(Player.COMMAND_PLAY_PAUSE), player.playWhenReady)
        }

        fun assertPlayingAndAdvancing(expectedIndex: Int, expectedPath: String) {
            val expected = expectedId(expectedIndex)
            await("ready & playing index=$expectedIndex path=$expectedPath") {
                player.playerError == null &&
                    player.playbackState == Player.STATE_READY &&
                    registry.isAttached(expected) &&
                    player.playWhenReady &&
                    player.isPlaying
            }
            assertEquals(expected, coordinator.snapshot.currentOccurrence?.occurrenceId)
            assertEquals(expectedIndex, coordinator.snapshot.currentQueueIndex)
            assertEquals(expected.value, player.currentMediaItem?.mediaId)
            assertEquals(expectedIndex, player.currentMediaItemIndex)
            assertTrue(
                "Expected $expectedPath to be materialized; saw ${factory.items.map { it.localConfiguration?.uri }}",
                factory.items.any { it.localConfiguration?.uri?.path == expectedPath },
            )
            val startPos = player.currentPosition
            await("progress advances for $expectedPath") {
                player.isPlaying && player.currentPosition >= startPos + 100L
            }
        }

        fun pump() {
            ShadowLooper.getAllLoopers().forEach {
                runCatching { Shadows.shadowOf(it).idleFor(Duration.ofMillis(10)) }
            }
        }

        fun await(label: String, timeoutMs: Long = 5_000L, condition: () -> Boolean) {
            val deadline = System.nanoTime() + timeoutMs * 1_000_000L
            while (!condition()) {
                assertTrue(
                    "Timed out [$label] state=${player.playbackState} playWhenReady=${player.playWhenReady} " +
                        "isPlaying=${player.isPlaying} pos=${player.currentPosition} error=${player.playerError} " +
                        "exoIdx=${player.currentMediaItemIndex} exoId=${player.currentMediaItem?.mediaId} " +
                        "coordIdx=${coordinator.snapshot.currentQueueIndex} coordId=${coordinator.snapshot.currentOccurrence?.occurrenceId} " +
                        "calls=${calls.size} children=${factory.items.map { it.mediaId to it.localConfiguration?.uri }}",
                    System.nanoTime() < deadline,
                )
                pump()
                Thread.sleep(5)
            }
            pump()
        }

        override fun close() {
            callback.release()
            coordinator.release()
            cloud.release()
            remote.release()
            scope.cancel()
            player.release()
        }
    }

    private class ProbeFactory(private val durationUs: Long) : ForwardingMediaSourceFactory(Delegate(durationUs)) {
        @Volatile var failSeek = false
        val items = CopyOnWriteArrayList<MediaItem>()

        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            items += mediaItem
            return object : WrappingMediaSource(SilenceMediaSource(durationUs)) {
                val periods = IdentityHashMap<MediaPeriod, MediaPeriod>()
                override fun getMediaItem() = mediaItem
                override fun onChildSourceInfoRefreshed(timeline: androidx.media3.common.Timeline) {
                    refreshSourceInfo(TimelineWithUpdatedMediaItem.create(timeline, mediaItem))
                }
                override fun createPeriod(
                    id: MediaSource.MediaPeriodId,
                    allocator: Allocator,
                    startPositionUs: Long,
                ): MediaPeriod {
                    val child = super.createPeriod(id, allocator, startPositionUs)
                    val wrapped = object : MediaPeriod by child {
                        override fun seekToUs(positionUs: Long): Long {
                            if (failSeek) {
                                failSeek = false
                                throw IllegalStateException("Injected Cloud media seek failure")
                            }
                            return child.seekToUs(positionUs)
                        }
                    }
                    periods[wrapped] = child
                    return wrapped
                }
                override fun releasePeriod(mediaPeriod: MediaPeriod) {
                    super.releasePeriod(periods.remove(mediaPeriod)!!)
                }
            }
        }
    }

    private class Delegate(private val durationUs: Long) : MediaSource.Factory {
        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun createMediaSource(mediaItem: MediaItem): MediaSource = SilenceMediaSource(durationUs)
        override fun setDrmSessionManagerProvider(provider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider) = this
        override fun setLoadErrorHandlingPolicy(policy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy) = this
    }

    companion object {
        private fun distinctCloudEntry(namespace: KugouSessionNamespace, idx: Int): PlaybackQueueEntry {
            val hash = ("%02x".format(idx + 1)).repeat(16)
            val item = CloudProviderItem(
                membershipId = CloudMembershipId(
                    accountIdentity = AccountIdentity(AccountProvider.KUGOU, "17"),
                    providerKvId = "kv-$idx",
                    sessionNamespace = namespace,
                ),
                canonicalSong = null,
                providerHash = hash,
                providerStandardHash = null,
                audioId = "50$idx",
                albumAudioId = "60$idx",
                rawFlag = null,
                sizeBytes = null,
                fileName = "cloud-$idx.mp3",
                providerTitle = "Cloud Song $idx",
                providerArtist = "Artist $idx",
                providerDurationMs = 180_000L,
            )
            return requireNotNull(item.toCloudPlaybackQueueEntryOrNull())
        }

        private fun distinctRemoteEntry(namespace: KugouSessionNamespace, idx: Int): PlaybackQueueEntry {
            val id = "60$idx"
            val song = Song(
                id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id).canonicalId(),
                hash = ("%02x".format(idx + 1)).repeat(16),
                title = "Paid Song $idx",
                artist = "Artist $idx",
                album = "Album $idx",
                artworkUrl = null,
                durationMs = 180_000L,
                quality = AudioQuality.Unknown,
                playbackAccess = PlaybackAccess.Unresolved,
                providerAlbumAudioId = id,
                providerAudioId = "50$idx",
            )
            return PlaybackQueueEntry(
                song = song,
                source = PlaybackQueueSource.RemoteCatalog,
                sourceContext = PlaybackSourceContext.RemoteResolution,
                remoteBinding = KugouRemoteBinding(
                    provenance = KugouBackendProvenance.Known(namespace.backend),
                    nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, id),
                ),
            )
        }
    }
}
