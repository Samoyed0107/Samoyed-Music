package com.wenking.samoyedmusic.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.ForwardingMediaSourceFactory
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.exoplayer.source.TimelineWithUpdatedMediaItem
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultAllocator
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttemptRegistry
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.playback.oem.ColorOsSessionMetadataPlayer
import java.io.IOException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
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
class DeferredRemoteMediaSourceTest {
    @Test
    fun `guarded deferred attachment activates authority and release retires it`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val delegate = RecordingFactory()
        val entry = remoteEntry("guard-lifecycle")
        val source = deferredSource(entry.occurrenceId.value, delegate, registry)
        val caller = RecordingCaller()
        val lines = mutableListOf<String>()
        var active = true
        var activations = 0
        var retirements = 0
        var released = false
        val uri = "https://fsandroid.kugou.com/guarded.mp3"
        val guard = object : RemotePlaybackSourceGuard {
            override val exactUri: String = uri
            override fun isCurrent(): Boolean = active
            override fun activateForPlayback(): Boolean {
                activations += 1
                return active
            }
            override fun retire() {
                retirements += 1
                active = false
            }
        }
        val playable = RemotePlayableSource(uri, AudioQuality.Standard, guard = guard)
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        PlaybackDiagnosticAttemptRegistry.register(
            entry.occurrenceId.value,
            PlaybackDiagnosticAttemptRegistry.newAttempt(),
        )
        try {
            registry.reconcile(listOf(entry))
            source.prepareSource(caller, null, PlayerId.UNSET)

            assertTrue(registry.materialize(entry.occurrenceId, playable))
            idleActiveLoopers()
            assertEquals(1, activations)
            assertTrue(guard.isCurrent())
            assertTrue(lines.any { it.contains("stage=GUARD_CREATED") })
            assertTrue(lines.any { it.contains("stage=GUARD_ACTIVATE_START") })
            assertTrue(lines.any { it.contains("stage=GUARD_ACTIVATE_SUCCESS") })

            source.releaseSource(caller)
            released = true
            assertEquals(1, retirements)
            assertFalse(guard.isCurrent())
            assertTrue(
                lines.any {
                    it.contains("stage=GUARD_RETIRED") &&
                        it.contains("category=MEDIA_SOURCE_RELEASE")
                },
            )
        } finally {
            if (!released) runCatching { source.releaseSource(caller) }
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
            PlaybackDiagnosticAttemptRegistry.clear()
        }
    }

    @Test
    fun `prepare before occurrence activation promotes pending source and materializes after reconcile`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val delegate = RecordingFactory()
        val entry = remoteEntry("prepare-before-reconcile")
        val source = deferredSource(entry.occurrenceId.value, delegate, registry)
        val caller = RecordingCaller()
        try {
            source.prepareSource(caller, null, PlayerId.UNSET)

            assertFalse(source.isAttached)
            assertEquals(0, registry.activeHandleCount())
            assertFalse(registry.materialize(entry.occurrenceId, playable("too-early")))

            registry.reconcile(listOf(entry))
            assertTrue(registry.materialize(entry.occurrenceId, playable("promoted")))
            idleActiveLoopers()

            assertTrue(source.isAttached)
            assertTrue(registry.isAttached(entry.occurrenceId))
            assertEquals(1, delegate.items.size)
            assertEquals(
                "https://example.test/promoted.mp3",
                delegate.items.single().localConfiguration?.uri.toString(),
            )
        } finally {
            source.releaseSource(caller)
        }
    }

    @Test
    fun `real deferred source attachment drives registry and media3 attached diagnostic`() = runBlocking {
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
        val delegate = RecordingFactory()
        var preparedSource: DeferredRemoteMediaSource? = null
        var caller: RecordingCaller? = null
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        try {
            assertTrue(coordinator.replaceQueue(listOf(validRemoteEntry("real-attached")), 0, true))
            val occurrenceId = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            val source = deferredSource(occurrenceId.value, delegate, registry)
            val sourceCaller = RecordingCaller()
            preparedSource = source
            caller = sourceCaller
            source.prepareSource(sourceCaller, null, PlayerId.UNSET)

            assertFalse(source.isAttached)
            assertFalse(registry.isAttached(occurrenceId))
            repository.calls.single().complete(RemotePlaybackSourceResult.Success(playable("real-attached")))
            yield()
            idleActiveLoopers()

            assertTrue(source.isAttached)
            assertTrue(registry.isAttached(occurrenceId))
            assertEquals(
                "https://example.test/real-attached.mp3",
                delegate.items.single().localConfiguration?.uri.toString(),
            )
            assertTrue(
                lines.any {
                    it.contains("event=MEDIA3_ATTACH") &&
                        it.contains("attempted=true") &&
                        it.contains("attached=true")
                },
            )
        } finally {
            val source = preparedSource
            val sourceCaller = caller
            if (source != null && sourceCaller != null) source.releaseSource(sourceCaller)
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
            PlaybackDiagnosticAttemptRegistry.clear()
            coordinator.release()
            stateMachine.release()
            scope.cancel()
        }
    }

    @Test
    fun `ordinary URI item delegates and URI-less non-remote item fails truthfully`() {
        val delegate = RecordingFactory()
        val registry = DeferredRemoteMediaSourceRegistry()
        val factory = DeferredRemoteMediaSourceFactory(delegate, registry)
        val local = MediaItem.Builder().setMediaId("local").setUri("asset:///stage2/test.wav").build()

        val source = factory.createMediaSource(local)

        assertTrue(source is TrackingSilenceMediaSource)
        assertEquals(listOf(local), delegate.items)
        val failure = runCatching {
            factory.createMediaSource(MediaItem.Builder().setMediaId("unsupported").build())
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals(1, delegate.items.size)
        assertEquals(0, registry.activeHandleCount())
    }

    @Test
    fun `deferred item exposes one unknown placeholder with occurrence mediaId`() {
        val descriptor = remoteDescriptor("occurrence")
        val item = descriptor.toMediaItem()
        val factory = DeferredRemoteMediaSourceFactory(RecordingFactory(), DeferredRemoteMediaSourceRegistry())

        val source = factory.createMediaSource(item)
        val timeline = checkNotNull(source.initialTimeline)
        val window = timeline.getWindow(0, Timeline.Window())
        val period = timeline.getPeriod(0, Timeline.Period(), true)

        assertTrue(source is DeferredRemoteMediaSource)
        assertTrue(item.isDeferredRemote())
        assertEquals(null, item.localConfiguration)
        assertEquals(1, timeline.windowCount)
        assertEquals(1, timeline.periodCount)
        assertEquals(C.TIME_UNSET, window.durationUs)
        assertEquals(C.TIME_UNSET, period.durationUs)
        assertEquals("occurrence", window.mediaItem.mediaId)
        assertEquals("occurrence", source.mediaItem.mediaId)
    }

    @Test
    fun `pending period materializes and parent period identity stays stable`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val delegate = RecordingFactory()
        val source = deferredSource("occurrence", delegate, registry)
        val caller = RecordingCaller()
        val initialTimeline = checkNotNull(source.initialTimeline)
        val initialUid = initialTimeline.getUidOfPeriod(0)
        val initialWindowUid = initialTimeline.getWindow(0, Timeline.Window()).uid
        registry.reconcile(listOf(remoteEntry("occurrence")))
        source.prepareSource(caller, null, PlayerId.UNSET)
        val period = source.createPeriod(
            MediaSource.MediaPeriodId(initialUid),
            DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
            0L,
        )
        val callback = RecordingPeriodCallback()
        period.prepare(callback, 0L)

        assertEquals(null, delegate.lastCreated)
        assertTrue(registry.materialize(source.occurrenceId, playable("resolved")))

        val materializedTimeline = caller.timelines.last()
        assertSame(initialUid, materializedTimeline.getUidOfPeriod(0))
        assertSame(initialWindowUid, materializedTimeline.getWindow(0, Timeline.Window()).uid)
        assertEquals("occurrence", materializedTimeline.getWindow(0, Timeline.Window()).mediaItem.mediaId)
        assertEquals("occurrence", source.mediaItem.mediaId)
        assertEquals(1, delegate.lastCreated?.createPeriodCount)
        assertTrue(callback.prepared)

        source.releasePeriod(period)
        source.releaseSource(caller)
        assertEquals(0, registry.activeHandleCount())
    }

    @Test
    fun `materialization requested before preparation is replayed and release rejects late attach`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val delegate = RecordingFactory()
        val entry = remoteEntry("occurrence")
        val source = deferredSource("occurrence", delegate, registry)
        registry.reconcile(listOf(entry))

        assertTrue(registry.materialize(entry.occurrenceId, playable("early")))
        assertEquals(1, registry.acceptedDeliveryCount())
        val caller = RecordingCaller()
        source.prepareSource(caller, null, PlayerId.UNSET)

        assertEquals(1, delegate.items.size)
        assertEquals("https://example.test/early.mp3", delegate.items.single().localConfiguration?.uri.toString())
        assertEquals(1, registry.acceptedDeliveryCount())
        source.releaseSource(caller)
        assertFalse(source.materialize(playable("late")))
        assertEquals(1, delegate.items.size)
    }

    @Test
    fun `single unknown placeholder enforces one pending period and releases it safely`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val source = deferredSource("occurrence", RecordingFactory(), registry)
        val caller = RecordingCaller()
        source.prepareSource(caller, null, PlayerId.UNSET)
        val uid = checkNotNull(source.initialTimeline).getUidOfPeriod(0)
        val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
        val first = source.createPeriod(MediaSource.MediaPeriodId(uid), allocator, 0L)

        val secondFailure = runCatching {
            source.createPeriod(MediaSource.MediaPeriodId(uid), allocator, 0L)
        }.exceptionOrNull()

        assertTrue(secondFailure is IllegalStateException)
        source.releasePeriod(first)
        val replacement = source.createPeriod(MediaSource.MediaPeriodId(uid), allocator, 0L)
        assertNotNull(replacement)
        source.releasePeriod(replacement)
        source.releaseSource(caller)
    }

    @Test
    fun `released pending period is not backed after later materialization`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val delegate = RecordingFactory()
        val entry = remoteEntry("occurrence")
        val source = deferredSource("occurrence", delegate, registry)
        val caller = RecordingCaller()
        registry.reconcile(listOf(entry))
        source.prepareSource(caller, null, PlayerId.UNSET)
        val uid = checkNotNull(source.initialTimeline).getUidOfPeriod(0)
        val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
        val released = source.createPeriod(MediaSource.MediaPeriodId(uid), allocator, 0L)
        val releasedCallback = RecordingPeriodCallback()
        released.prepare(releasedCallback, 0L)
        source.releasePeriod(released)

        assertTrue(registry.materialize(entry.occurrenceId, playable("resolved")))
        assertEquals(0, delegate.lastCreated?.createPeriodCount)
        assertFalse(releasedCallback.prepared)

        val materializedUid = caller.timelines.last().getUidOfPeriod(0)
        val future = source.createPeriod(MediaSource.MediaPeriodId(materializedUid), allocator, 0L)
        val futureCallback = RecordingPeriodCallback()
        future.prepare(futureCallback, 0L)
        assertEquals(1, delegate.lastCreated?.createPeriodCount)
        assertTrue(futureCallback.prepared)
        source.releasePeriod(future)
        source.releaseSource(caller)
    }

    @Test
    fun `queued attach does not resurrect source after invalidation`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val delegate = RecordingFactory()
        val entry = remoteEntry("occurrence")
        val source = deferredSource("occurrence", delegate, registry)
        val caller = RecordingCaller()
        registry.reconcile(listOf(entry))
        source.prepareSource(caller, null, PlayerId.UNSET)
        val delivery = FutureTask { registry.materialize(entry.occurrenceId, playable("queued")) }
        Thread(delivery, "a4-b-queued-attach").start()

        assertTrue(delivery.get(5, TimeUnit.SECONDS))
        registry.reconcile(emptyList())
        ShadowLooper.idleMainLooper()

        assertTrue(delegate.items.isEmpty())
        assertEquals(0, registry.activeHandleCount())
        assertEquals(0, registry.acceptedDeliveryCount())
        assertTrue(caller.timelines.isEmpty())
        val visibleTimeline = checkNotNull(source.initialTimeline)
        assertEquals(1, visibleTimeline.windowCount)
        assertEquals(1, visibleTimeline.periodCount)
        source.releaseSource(caller)
    }

    @Test
    fun `multi-window child timeline fails closed and preserves placeholder`() {
        assertInvalidChildTimeline(windowCount = 2, periodCount = 2)
    }

    @Test
    fun `multi-period child timeline fails closed and preserves placeholder`() {
        assertInvalidChildTimeline(windowCount = 1, periodCount = 2)
    }

    @Test
    fun `empty child timeline fails closed and preserves placeholder`() {
        assertInvalidChildTimeline(windowCount = 0, periodCount = 0)
    }

    @Test
    fun `session lyric presentation must not advance an unresolved nonzero deferred selection`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entries = listOf(
            remoteEntry("p5-first"),
            remoteEntry("p5-selected"),
            remoteEntry("p5-third"),
        )
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication())
            .setMediaSourceFactory(DeferredRemoteMediaSourceFactory(RecordingFactory(), registry))
            .build()
        val presentation = ColorOsSessionMetadataPlayer(player)
        try {
            registry.reconcile(entries)
            player.setMediaItems(entries.map { remoteDescriptor(it.occurrenceId.value).toMediaItem() }, 1, 0L)
            player.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(
                intArrayOf(1, 0, 2), 0L,
            ))
            player.shuffleModeEnabled = true
            player.prepare()
            player.playWhenReady = true
            awaitCondition { registry.activeHandleCount() > 0 }
            idleActiveLoopers()
            assertEquals(1, player.currentMediaItemIndex)
            assertEquals("p5-selected", player.currentMediaItem?.mediaId)
            assertFalse(player.playbackState == Player.STATE_ENDED)

            presentation.updateLyricDocument("p5-selected", "original-timed-lyric-fixture")
            idleActiveLoopers()

            assertEquals(1, player.currentMediaItemIndex)
            assertEquals("p5-selected", player.currentMediaItem?.mediaId)
            assertFalse(player.playbackState == Player.STATE_ENDED)
            assertTrue(player.playWhenReady)
            assertEquals("original-timed-lyric-fixture", presentation.mediaMetadata.extras?.getString("lyricInfo"))
            assertEquals(null, player.currentMediaItem?.mediaMetadata?.extras?.getString("lyricInfo"))
        } finally {
            registry.release()
            player.release()
        }
    }

    @Test
    fun `current materialization preserves playlist identity and play intent`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val delegate = RecordingFactory()
        val firstEntry = remoteEntry("first")
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication())
            .setMediaSourceFactory(DeferredRemoteMediaSourceFactory(delegate, registry))
            .build()
        var transitions = 0
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                transitions += 1
            }
        })

        try {
            registry.reconcile(listOf(firstEntry))
            player.setMediaItem(remoteDescriptor("first").toMediaItem())
            player.shuffleModeEnabled = true
            player.prepare()
            player.playWhenReady = true
            awaitCondition { registry.activeHandleCount() == 1 }
            ShadowLooper.idleMainLooper()
            val transitionBaseline = transitions

            assertTrue(registry.materialize(firstEntry.occurrenceId, playable("first")))
            awaitCondition { player.playbackState == Player.STATE_READY || player.isPlaying }
            ShadowLooper.idleMainLooper()

            assertEquals(1, player.mediaItemCount)
            assertEquals(0, player.currentMediaItemIndex)
            assertEquals("first", player.currentMediaItem?.mediaId)
            assertTrue(player.playWhenReady)
            assertEquals(transitionBaseline, transitions)
            assertTrue(player.shuffleModeEnabled)
        } finally {
            registry.release()
            player.release()
        }
    }

    @Test
    fun `non-current materialization does not disturb current index position or transition`() {
        val registry = DeferredRemoteMediaSourceRegistry()
        val delegate = RecordingFactory()
        val remote = remoteEntry("remote")
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication())
            .setMediaSourceFactory(DeferredRemoteMediaSourceFactory(delegate, registry))
            .build()
        var transitions = 0
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                transitions += 1
            }
        })

        try {
            registry.reconcile(listOf(remote))
            player.setMediaItems(
                listOf(
                    MediaItem.Builder().setMediaId("local").setUri("asset:///stage2/local.wav").build(),
                    remoteDescriptor("remote").toMediaItem(),
                ),
            )
            player.prepare()
            awaitCondition { player.playbackState == Player.STATE_READY }
            awaitCondition { registry.activeHandleCount() == 1 }
            player.pause()
            player.seekTo(123L)
            idleActiveLoopers()
            val positionBaseline = player.currentPosition
            val transitionBaseline = transitions

            assertTrue(registry.materialize(remote.occurrenceId, playable("remote")))
            awaitCondition { delegate.items.any { it.mediaId == "remote" } }
            idleActiveLoopers()

            assertEquals(2, player.mediaItemCount)
            assertEquals(0, player.currentMediaItemIndex)
            assertEquals("local", player.currentMediaItem?.mediaId)
            assertEquals(positionBaseline, player.currentPosition)
            assertEquals(transitionBaseline, transitions)
        } finally {
            registry.release()
            player.release()
        }
    }

    private fun deferredSource(
        occurrenceId: String,
        delegate: RecordingFactory,
        registry: DeferredRemoteMediaSourceRegistry,
    ): DeferredRemoteMediaSource = DeferredRemoteMediaSourceFactory(delegate, registry)
        .createMediaSource(remoteDescriptor(occurrenceId).toMediaItem()) as DeferredRemoteMediaSource

    private fun assertInvalidChildTimeline(windowCount: Int, periodCount: Int) {
        val registry = DeferredRemoteMediaSourceRegistry()
        val entry = remoteEntry("invalid-$windowCount-$periodCount")
        val source = DeferredRemoteMediaSourceFactory(
            ShapedTimelineFactory(windowCount, periodCount),
            registry,
        ).createMediaSource(remoteDescriptor(entry.occurrenceId.value).toMediaItem()) as DeferredRemoteMediaSource
        val caller = RecordingCaller()
        registry.reconcile(listOf(entry))
        source.prepareSource(caller, null, PlayerId.UNSET)

        assertTrue(registry.materialize(entry.occurrenceId, playable("invalid")))
        ShadowLooper.idleMainLooper()

        val failure = runCatching { source.maybeThrowSourceInfoRefreshError() }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(1, registry.acceptedDeliveryCount())
        assertTrue(caller.timelines.isEmpty())
        val visibleTimeline = checkNotNull(source.initialTimeline)
        assertEquals(1, visibleTimeline.windowCount)
        assertEquals(1, visibleTimeline.periodCount)
        assertEquals(entry.occurrenceId.value, visibleTimeline.getWindow(0, Timeline.Window()).mediaItem.mediaId)
        source.releaseSource(caller)
    }

    private fun remoteDescriptor(occurrenceId: String) = MediaItemDescriptor(
        occurrenceId = PlaybackQueueEntryId(occurrenceId),
        source = MediaItemDescriptorSource.DeferredRemote,
        title = "Remote",
        artist = "Samoyed",
        album = null,
        durationMs = null,
    )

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
        val ref = com.wenking.samoyedmusic.core.model.RemoteCatalogRef(
            provider = com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou,
            entityKind = com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Song,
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

    private fun awaitCondition(condition: () -> Boolean) {
        val deadlineNanos = System.nanoTime() + 3_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < deadlineNanos) { "Timed out waiting for Media3 state" }
            idleActiveLoopers()
            Thread.sleep(5L)
        }
    }

    private fun idleActiveLoopers() {
        ShadowLooper.getAllLoopers().forEach { looper ->
            runCatching { Shadows.shadowOf(looper).idle() }
        }
    }

    private class RecordingFactory : ForwardingMediaSourceFactory(SilenceFactoryDelegate) {
        val items = mutableListOf<MediaItem>()
        var lastCreated: TrackingSilenceMediaSource? = null

        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            items += mediaItem
            return TrackingSilenceMediaSource(mediaItem).also { lastCreated = it }
        }
    }

    private class ShapedTimelineFactory(
        private val windowCount: Int,
        private val periodCount: Int,
    ) : ForwardingMediaSourceFactory(SilenceFactoryDelegate) {
        override fun createMediaSource(mediaItem: MediaItem): MediaSource =
            ShapedTimelineMediaSource(mediaItem, windowCount, periodCount)
    }

    private class ShapedTimelineMediaSource(
        private val externalMediaItem: MediaItem,
        private val windowCount: Int,
        private val periodCount: Int,
    ) : WrappingMediaSource(SilenceMediaSource(1_000_000L)) {
        override fun getMediaItem(): MediaItem = externalMediaItem

        override fun onChildSourceInfoRefreshed(timeline: Timeline) {
            val shapedTimeline = ShapedTimeline(timeline, windowCount, periodCount)
            refreshSourceInfo(TimelineWithUpdatedMediaItem.create(shapedTimeline, externalMediaItem))
        }
    }

    private class ShapedTimeline(
        private val delegate: Timeline,
        private val shapedWindowCount: Int,
        private val shapedPeriodCount: Int,
    ) : Timeline() {
        override fun getWindowCount(): Int = shapedWindowCount

        override fun getWindow(
            windowIndex: Int,
            window: Timeline.Window,
            defaultPositionProjectionUs: Long,
        ): Timeline.Window = delegate.getWindow(
            windowIndex.coerceAtMost(delegate.windowCount - 1),
            window,
            defaultPositionProjectionUs,
        )

        override fun getPeriodCount(): Int = shapedPeriodCount

        override fun getPeriod(
            periodIndex: Int,
            period: Timeline.Period,
            setIds: Boolean,
        ): Timeline.Period = delegate.getPeriod(
            periodIndex.coerceAtMost(delegate.periodCount - 1),
            period,
            setIds,
        )

        override fun getIndexOfPeriod(uid: Any): Int =
            if (shapedPeriodCount == 0) C.INDEX_UNSET else delegate.getIndexOfPeriod(uid)

        override fun getUidOfPeriod(periodIndex: Int): Any =
            delegate.getUidOfPeriod(periodIndex.coerceAtMost(delegate.periodCount - 1))
    }

    private object SilenceFactoryDelegate : MediaSource.Factory {
        override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun createMediaSource(mediaItem: MediaItem): MediaSource = SilenceMediaSource(1_000_000L)
        override fun setDrmSessionManagerProvider(
            drmSessionManagerProvider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider,
        ): MediaSource.Factory = this
        override fun setLoadErrorHandlingPolicy(
            loadErrorHandlingPolicy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy,
        ): MediaSource.Factory = this
    }

    private class TrackingSilenceMediaSource(
        private val externalMediaItem: MediaItem,
    ) : WrappingMediaSource(SilenceMediaSource(1_000_000L)) {
        var createPeriodCount = 0

        override fun getMediaItem(): MediaItem = externalMediaItem

        override fun onChildSourceInfoRefreshed(timeline: Timeline) {
            refreshSourceInfo(TimelineWithUpdatedMediaItem.create(timeline, externalMediaItem))
        }

        override fun createPeriod(
            id: MediaSource.MediaPeriodId,
            allocator: Allocator,
            startPositionUs: Long,
        ): MediaPeriod {
            createPeriodCount += 1
            return super.createPeriod(id, allocator, startPositionUs)
        }
    }

    private class RecordingCaller : MediaSource.MediaSourceCaller {
        val timelines = mutableListOf<Timeline>()
        override fun onSourceInfoRefreshed(source: MediaSource, timeline: Timeline) {
            timelines += timeline
        }
    }

    private class RecordingPeriodCallback : MediaPeriod.Callback {
        var prepared = false
        override fun onPrepared(mediaPeriod: MediaPeriod) {
            prepared = true
        }
        override fun onContinueLoadingRequested(source: MediaPeriod) = Unit
    }

    private class ControlledRepository : RemotePlaybackSourceRepository {
        val calls = mutableListOf<CompletableDeferred<RemotePlaybackSourceResult>>()

        override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult =
            CompletableDeferred<RemotePlaybackSourceResult>().also(calls::add).await()
    }
}
