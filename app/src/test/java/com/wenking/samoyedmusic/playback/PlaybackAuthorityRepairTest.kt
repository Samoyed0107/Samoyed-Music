package com.wenking.samoyedmusic.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeDataSource
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouRemotePlaybackSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.KugouSourceDataSource
import com.wenking.samoyedmusic.data.remote.kugou.KugouSourceEvidence
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttemptRegistry
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.diagnostics.RankPlaybackDiagnosticRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackAuthorityRepairTest {
    @Test
    fun `safe controller commands preserve transport and block direct queue and mode mutation`() {
        val commands = PlaybackSessionCommandPolicy.safePlayerCommandIds

        assertTrue(commands.contains(Player.COMMAND_PLAY_PAUSE))
        assertTrue(commands.contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertTrue(commands.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        assertTrue(commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        assertFalse(commands.contains(Player.COMMAND_SET_MEDIA_ITEM))
        assertFalse(commands.contains(Player.COMMAND_CHANGE_MEDIA_ITEMS))
        assertFalse(commands.contains(Player.COMMAND_SET_REPEAT_MODE))
        assertFalse(commands.contains(Player.COMMAND_SET_SHUFFLE_MODE))
        assertFalse(commands.contains(Player.COMMAND_SEEK_TO_MEDIA_ITEM))
    }

    @Test
    fun `own app authorization requires package verification and matching UID`() {
        val ownPackage = "com.wenking.samoyedmusic"
        val ownUid = 10123

        assertTrue(
            PlaybackSessionCommandPolicy.isOwnAppController(
                ownPackage,
                ownUid,
                packageNameVerified = true,
                ownPackage,
                ownUid,
            ),
        )
        assertFalse(
            PlaybackSessionCommandPolicy.isOwnAppController(
                ownPackage,
                ownUid,
                packageNameVerified = false,
                ownPackage,
                ownUid,
            ),
        )
        assertFalse(
            PlaybackSessionCommandPolicy.isOwnAppController(
                ownPackage,
                ownUid + 1,
                packageNameVerified = true,
                ownPackage,
                ownUid,
            ),
        )
        assertFalse(
            PlaybackSessionCommandPolicy.isOwnAppController(
                "com.android.systemui",
                ownUid,
                packageNameVerified = true,
                ownPackage,
                ownUid,
            ),
        )

        val ownActions = PlaybackSessionCommandPolicy.domainActionsFor(
            ownPackage,
            ownUid,
            packageNameVerified = true,
            ownPackage,
            ownUid,
        )
        val unverifiedActions = PlaybackSessionCommandPolicy.domainActionsFor(
            ownPackage,
            ownUid,
            packageNameVerified = false,
            ownPackage,
            ownUid,
        )
        val wrongUidActions = PlaybackSessionCommandPolicy.domainActionsFor(
            ownPackage,
            ownUid + 1,
            packageNameVerified = true,
            ownPackage,
            ownUid,
        )
        val externalActions = PlaybackSessionCommandPolicy.domainActionsFor(
            "com.android.systemui",
            ownUid,
            packageNameVerified = true,
            ownPackage,
            ownUid,
        )

        assertEquals(PlaybackSessionContract.domainActions, ownActions)
        assertTrue(unverifiedActions.isEmpty())
        assertTrue(wrongUidActions.isEmpty())
        assertTrue(externalActions.isEmpty())
    }

    @Test
    fun `play queue creates one matching occurrence based engine timeline including duplicates`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(engine)
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)
        val duplicate = seed("same-song", "same.mp3")

        assertTrue(
            dispatcher.dispatch(
                PlaybackSessionContract.PLAY_QUEUE,
                PlaybackDomainCommandPayload.PlayQueue(listOf(duplicate, duplicate), 0),
            ),
        )

        val domainIds = coordinator.snapshot.queueEntries.map { it.occurrenceId.value }
        assertEquals(domainIds, engine.items.map { it.occurrenceId.value })
        assertEquals(2, domainIds.toSet().size)
        assertNotEquals(domainIds[0], domainIds[1])
        assertEquals(listOf("same-song", "same-song"), coordinator.snapshot.queueEntries.map { it.song!!.id })
    }

    @Test
    fun `failed play queue preparation preserves previous authoritative generation atomically`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(
            engine,
            ShuffleOrderGenerator { ids -> listOf(ids[0], ids[2], ids[1]) },
        )
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)
        playQueue(dispatcher, listOf(seed("a", "a.mp3"), seed("b", "b.mp3"), seed("c", "c.mp3")))
        setMode(dispatcher, PlaybackMode.Shuffle)
        coordinator.playOccurrence(coordinator.snapshot.queueEntries[2].occurrenceId)

        val beforeEntries = coordinator.snapshot.queueEntries
        val beforeIds = beforeEntries.map { it.occurrenceId }
        val beforeCurrent = coordinator.snapshot.currentOccurrence?.occurrenceId
        val beforeIndex = coordinator.snapshot.currentQueueIndex
        val beforeTimeline = engine.items.toList()
        val beforePolicy = engine.policy

        val rejected = PlaybackQueueSeed(
            song = seed("bad", "unused.mp3").song,
            source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("Music/rejected-placeholder.mp3"),
        )
        assertFalse(
            dispatcher.dispatch(
                PlaybackSessionContract.PLAY_QUEUE,
                PlaybackDomainCommandPayload.PlayQueue(listOf(seed("new", "new.mp3"), rejected), 0),
            ),
        )

        assertEquals(beforeEntries, coordinator.snapshot.queueEntries)
        assertEquals(beforeIds, coordinator.snapshot.queueEntries.map { it.occurrenceId })
        assertEquals(beforeCurrent, coordinator.snapshot.currentOccurrence?.occurrenceId)
        assertEquals(beforeIndex, coordinator.snapshot.currentQueueIndex)
        assertEquals(beforeTimeline, engine.items)
        assertEquals(beforePolicy, engine.policy)
        assertTrue(coordinator.snapshot.error is PlaybackError.UnsupportedSource)
    }

    @Test
    fun `rank replacement traversal preparation failure leaves no occurrence provenance`() {
        val engine = FakePlaybackEngine()
        var preparedOccurrence: PlaybackQueueEntryId? = null
        val adapter = Media3PlaybackSourceAdapter(
            PlaybackSourceResolver { entry ->
                preparedOccurrence = entry.occurrenceId
                PlaybackSourceResolution.Resolved(ResolvedPlaybackSource.DeterministicDemo("prepared.mp3"))
            },
        )
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            sourceAdapter = adapter,
            shuffleOrderGenerator = ShuffleOrderGenerator { error("synthetic traversal preparation failure") },
        )
        val entry = seed("rank-preparation-failure", "rank.mp3").newOccurrence()

        assertFalse(
            coordinator.replaceQueue(
                listOf(entry),
                startIndex = 0,
                playWhenReady = true,
                diagnosticSource = PlaybackQueueDiagnosticSource.RANK,
            ),
        )

        val occurrenceId = requireNotNull(preparedOccurrence)
        assertFalse(RankPlaybackDiagnosticRegistry.containsOccurrence(occurrenceId.value))
    }

    @Test
    fun `rejected rank replacement leaves no provenance for later search of same queue`() {
        val coordinator = coordinator(FakePlaybackEngine())
        val rankEntry = seed("rank-pending-once", "rank.mp3").newOccurrence()

        try {
            assertFalse(
                coordinator.replaceQueue(
                    listOf(rankEntry),
                    startIndex = 9,
                    playWhenReady = true,
                    diagnosticSource = PlaybackQueueDiagnosticSource.RANK,
                ),
            )
            assertTrue(coordinator.replaceQueue(listOf(rankEntry), startIndex = 0, playWhenReady = true))
            val searchOccurrence = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            assertFalse(RankPlaybackDiagnosticRegistry.containsOccurrence(searchOccurrence.value))
        } finally {
            coordinator.release()
        }
    }

    @Test
    fun `rank handoff creates occurrence scoped provenance and final source stays separate from media3`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                RemoteDataResult.Success(KugouPrivilegeEvidence(PlaybackAccess.Free, emptyMap()))
            },
            sourceDataSource = KugouSourceDataSource { hash, _ ->
                RemoteDataResult.Success(
                    KugouSourceEvidence(
                        status = 1,
                        errcode = 0,
                        errorCode = 0,
                        error = null,
                        urls = listOf("https://cdn.example/$hash.mp3"),
                        backupUrls = emptyList(),
                        extName = "mp3",
                        timeLength = 60,
                        bitRate = 128_000,
                        fileSize = 1_000_000,
                        hash = hash,
                        privilegeStatus = null,
                        qualityMarker = null,
                        failProcess = emptyList(),
                    ),
                )
            },
        )
        val stateMachine = RemotePlaybackSourceStateMachine(scope, repository)
        val coordinator = ServicePlaybackCoordinator(
            engine = FakePlaybackEngine(),
            remoteSourceStateMachine = stateMachine,
        )
        val rankSong = remoteSong("12345")
        val otherSong = remoteSong("67890")
        val lines = mutableListOf<String>()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }

        try {
            assertTrue(
                coordinator.replaceQueue(
                    listOf(remoteEntry(rankSong)),
                    0,
                    playWhenReady = true,
                    diagnosticSource = PlaybackQueueDiagnosticSource.RANK,
                ),
            )
            yield()

            val rankOccurrence = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            assertTrue(RankPlaybackDiagnosticRegistry.containsOccurrence(rankOccurrence.value))
            assertTrue(lines.any { it.contains("event=FINAL_SOURCE") && it.contains("source_kind=RANK") })
            assertTrue(lines.any { it.contains("event=MEDIA3_ATTACH") && it.contains("source_kind=RANK") })

            lines.clear()
            assertTrue(coordinator.replaceQueue(listOf(remoteEntry(rankSong)), 0, playWhenReady = true))
            yield()
            val searchOccurrence = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            assertFalse(RankPlaybackDiagnosticRegistry.containsOccurrence(rankOccurrence.value))
            assertFalse(RankPlaybackDiagnosticRegistry.containsOccurrence(searchOccurrence.value))
            assertTrue(lines.any { it.contains("event=FINAL_SOURCE") && it.contains("source_kind=SEARCH_FREE") })
            assertTrue(lines.any { it.contains("event=MEDIA3_ATTACH") && it.contains("source_kind=SEARCH_FREE") })

            lines.clear()
            assertTrue(
                coordinator.replaceQueue(
                    listOf(remoteEntry(otherSong)),
                    0,
                    playWhenReady = true,
                    diagnosticSource = PlaybackQueueDiagnosticSource.RANK,
                ),
            )
            yield()
            assertTrue(coordinator.replaceQueue(listOf(remoteEntry(rankSong)), 0, playWhenReady = true))
            yield()
            val laterMatchingFinal = lines.last { it.contains("event=FINAL_SOURCE") }
            assertTrue(laterMatchingFinal.contains("source_kind=SEARCH_FREE"))
            assertFalse(laterMatchingFinal.contains("source_kind=RANK"))
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
            coordinator.release()
            stateMachine.release()
            PlaybackDiagnosticAttemptRegistry.clear()
            scope.cancel()
        }
    }

    @Test
    fun `engine failure during replacement restores the previous coherent generation`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(engine)
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)
        playQueue(dispatcher, listOf(seed("a", "a.mp3"), seed("b", "b.mp3")))
        val beforeEntries = coordinator.snapshot.queueEntries
        val beforeTimeline = engine.items.toList()
        val beforeCurrent = coordinator.snapshot.currentOccurrence?.occurrenceId

        engine.failNextSetQueueAfterMutation = true
        assertFalse(
            dispatcher.dispatch(
                PlaybackSessionContract.PLAY_QUEUE,
                PlaybackDomainCommandPayload.PlayQueue(listOf(seed("x", "x.mp3"), seed("y", "y.mp3")), 1),
            ),
        )

        assertEquals(beforeEntries, coordinator.snapshot.queueEntries)
        assertEquals(beforeTimeline, engine.items)
        assertEquals(beforeCurrent, coordinator.snapshot.currentOccurrence?.occurrenceId)
        assertTrue(coordinator.snapshot.error is PlaybackError.EngineFailure)
    }

    @Test
    fun `generic rollback preserves active remote catalog deferred generation`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stateMachine = RemotePlaybackSourceStateMachine(
            scope,
            RemotePlaybackSourceRepository { request ->
                RemotePlaybackSourceResult.Success(
                    RemotePlayableSource(
                        uri = "https://media.test/catalog-${request.requestedQuality?.name?.lowercase() ?: "default"}",
                        resolvedQuality = request.requestedQuality,
                    ),
                )
            },
        )
        val registry = DeferredRemoteMediaSourceRegistry()
        val engine = FakePlaybackEngine()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteSourceStateMachine = stateMachine,
            remoteMaterializationRegistry = registry,
        )

        try {
            assertTrue(coordinator.replaceQueue(listOf(remoteEntry(remoteSong("rollback-catalog"))), 0, true))
            yield()
            val occurrence = requireNotNull(coordinator.snapshot.currentOccurrence)
            val id = occurrence.occurrenceId
            assertTrue(coordinator.snapshot.qualitySwitchAvailable)
            assertTrue(coordinator.requestPlaybackQuality(id, AudioQuality.HighQuality))
            yield()

            val generation = requireNotNull(registry.generationFor(id))
            assertTrue(generation > 0L)
            assertEquals(generation, engine.items.single().deferredGeneration)

            engine.failNextSetQueueAfterMutation = true
            assertFalse(coordinator.replaceQueue(listOf(remoteEntry(remoteSong("replacement-catalog"))), 0, true))

            assertEquals(occurrence, coordinator.snapshot.currentOccurrence)
            assertEquals(generation, registry.generationFor(id))
            assertEquals(generation, engine.items.single().deferredGeneration)
        } finally {
            coordinator.release()
            stateMachine.release()
            scope.cancel()
        }
    }

    @Test
    fun `successful replacement publishes only coherent queue timeline generations`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(engine)
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)
        val mismatches = mutableListOf<Pair<List<String>, List<String>>>()
        coordinator.setSnapshotObserver { snapshot ->
            val domainIds = snapshot.queueEntries.map { it.occurrenceId.value }
            val engineIds = engine.items.map { it.occurrenceId.value }
            if (domainIds != engineIds) mismatches += domainIds to engineIds
        }

        playQueue(dispatcher, listOf(seed("a", "a.mp3"), seed("b", "b.mp3")))
        playQueue(dispatcher, listOf(seed("x", "x.mp3"), seed("y", "y.mp3"), seed("z", "z.mp3")))

        assertTrue(mismatches.isEmpty())
        assertTimelineMatches(coordinator, engine)
    }

    @Test
    fun `domain queue mutations update the authoritative queue and engine timeline together`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(engine)
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)
        playQueue(dispatcher, listOf(seed("a", "a.mp3"), seed("b", "b.mp3")))
        val bId = coordinator.snapshot.queueEntries[1].occurrenceId

        assertTrue(
            dispatcher.dispatch(
                PlaybackSessionContract.ENQUEUE_NEXT,
                PlaybackDomainCommandPayload.EnqueueNext(listOf(seed("next", "next.mp3"))),
            ),
        )
        assertTimelineMatches(coordinator, engine)
        assertEquals(listOf("a", "next", "b"), coordinator.snapshot.queueEntries.map { it.song!!.id })

        assertTrue(
            dispatcher.dispatch(
                PlaybackSessionContract.PLAY_OCCURRENCE,
                PlaybackDomainCommandPayload.Occurrence(bId),
            ),
        )
        assertEquals(bId, coordinator.snapshot.currentOccurrence?.occurrenceId)

        val nextId = coordinator.snapshot.queueEntries[1].occurrenceId
        assertTrue(
            dispatcher.dispatch(
                PlaybackSessionContract.REMOVE_OCCURRENCE,
                PlaybackDomainCommandPayload.Occurrence(nextId),
            ),
        )
        assertTimelineMatches(coordinator, engine)
        assertEquals(listOf("a", "b"), coordinator.snapshot.queueEntries.map { it.song!!.id })

        assertTrue(dispatcher.dispatch(PlaybackSessionContract.CLEAR_QUEUE, PlaybackDomainCommandPayload.None))
        assertTrue(coordinator.snapshot.queueEntries.isEmpty())
        assertTrue(engine.items.isEmpty())
    }

    @Test
    fun `standard native next and previous synchronize the coordinator without a second transition`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(engine)
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)
        playQueue(dispatcher, listOf(seed("a", "a.mp3"), seed("b", "b.mp3"), seed("c", "c.mp3")))

        engine.simulateStandardNext()
        assertEquals("b", coordinator.snapshot.currentOccurrence?.song?.id)
        assertEquals(1, engine.transitionCount)

        engine.simulateStandardPrevious()
        assertEquals("a", coordinator.snapshot.currentOccurrence?.song?.id)
        assertEquals(2, engine.transitionCount)
    }

    @Test
    fun `native transition identity follows occurrence mediaId instead of a misleading engine index`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(engine)
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)
        playQueue(dispatcher, listOf(seed("a", "a.mp3"), seed("b", "b.mp3"), seed("c", "c.mp3")))
        val cOccurrence = coordinator.snapshot.queueEntries[2].occurrenceId

        engine.simulateReportedTransition(mediaId = cOccurrence.value, reportedIndex = 0)

        assertEquals(cOccurrence, coordinator.snapshot.currentOccurrence?.occurrenceId)
        assertEquals(2, coordinator.snapshot.currentQueueIndex)
        assertEquals("c", coordinator.snapshot.currentOccurrence?.song?.id)
    }

    @Test
    fun `unknown engine mediaId raises invariant error without index fallback or queue identity rewrite`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(engine)
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)
        playQueue(dispatcher, listOf(seed("a", "a.mp3"), seed("b", "b.mp3"), seed("c", "c.mp3")))
        val beforeCurrent = coordinator.snapshot.currentOccurrence?.occurrenceId
        val beforeIds = coordinator.snapshot.queueEntries.map { it.occurrenceId }

        engine.simulateReportedTransition(mediaId = "unknown-occurrence", reportedIndex = 2)

        assertEquals(beforeCurrent, coordinator.snapshot.currentOccurrence?.occurrenceId)
        assertEquals(0, coordinator.snapshot.currentQueueIndex)
        assertEquals(beforeIds, coordinator.snapshot.queueEntries.map { it.occurrenceId })
        assertTrue(coordinator.snapshot.error is PlaybackError.EngineFailure)
    }

    @Test
    fun `shuffle transition resync continues from the reported occurrence without reroll`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(
            engine,
            ShuffleOrderGenerator { ids -> listOf(ids[0], ids[2], ids[1]) },
        )
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)
        playQueue(dispatcher, listOf(seed("a", "a.mp3"), seed("b", "b.mp3"), seed("c", "c.mp3")))
        setMode(dispatcher, PlaybackMode.Shuffle)
        val stableOrder = engine.policy.shuffleIndices
        val cOccurrence = coordinator.snapshot.queueEntries[2].occurrenceId

        engine.simulateReportedTransition(mediaId = cOccurrence.value, reportedIndex = 2)
        assertEquals(cOccurrence, coordinator.snapshot.currentOccurrence?.occurrenceId)
        assertTrue(coordinator.snapshot.hasPrevious)
        assertTrue(coordinator.snapshot.hasNext)

        engine.simulateStandardNext()
        assertEquals("b", coordinator.snapshot.currentOccurrence?.song?.id)
        assertEquals(stableOrder, engine.policy.shuffleIndices)
    }

    @Test
    fun `all exact modes stay synchronized and single repeat manual transport escapes`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(
            engine,
            ShuffleOrderGenerator { ids -> listOf(ids[0], ids[2], ids[1]) },
        )
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)
        playQueue(dispatcher, listOf(seed("a", "a.mp3"), seed("b", "b.mp3"), seed("c", "c.mp3")))

        setMode(dispatcher, PlaybackMode.Sequential)
        assertEquals(PlaybackMode.Sequential, coordinator.snapshot.playbackMode)
        assertFalse(engine.policy.shuffleEnabled)
        assertEquals(Player.REPEAT_MODE_OFF, engine.policy.repeatMode)

        setMode(dispatcher, PlaybackMode.Shuffle)
        assertTrue(engine.policy.shuffleEnabled)
        assertEquals(listOf(0, 2, 1), engine.policy.shuffleIndices)
        engine.simulateStandardNext()
        assertEquals("c", coordinator.snapshot.currentOccurrence?.song?.id)

        coordinator.playOccurrence(coordinator.snapshot.queueEntries.first().occurrenceId)
        setMode(dispatcher, PlaybackMode.SingleRepeat)
        assertFalse(engine.policy.shuffleEnabled)
        assertEquals(Player.REPEAT_MODE_ONE, engine.policy.repeatMode)
        val beforeAutomatic = engine.transitionCount
        engine.simulateAutomaticCompletion()
        assertEquals("a", coordinator.snapshot.currentOccurrence?.song?.id)
        assertEquals(beforeAutomatic + 1, engine.transitionCount)
        engine.simulateStandardNext()
        assertEquals("b", coordinator.snapshot.currentOccurrence?.song?.id)
        engine.simulateStandardPrevious()
        assertEquals("a", coordinator.snapshot.currentOccurrence?.song?.id)
    }

    @Test
    fun `malformed domain payload is rejected without queue or engine mutation`() {
        val engine = FakePlaybackEngine()
        val coordinator = coordinator(engine)
        val dispatcher = PlaybackDomainCommandDispatcher(coordinator)

        assertFalse(dispatcher.dispatch(PlaybackSessionContract.PLAY_QUEUE, null))
        assertFalse(
            dispatcher.dispatch(
                PlaybackSessionContract.PLAY_QUEUE,
                PlaybackDomainCommandPayload.PlayQueue(emptyList(), -1),
            ),
        )
        assertTrue(coordinator.snapshot.queueEntries.isEmpty())
        assertTrue(engine.items.isEmpty())
    }

    private fun coordinator(
        engine: FakePlaybackEngine,
        generator: ShuffleOrderGenerator = ShuffleOrderGenerator { ids -> ids },
    ) = ServicePlaybackCoordinator(engine, shuffleOrderGenerator = generator)

    private fun playQueue(dispatcher: PlaybackDomainCommandDispatcher, entries: List<PlaybackQueueSeed>) {
        assertTrue(
            dispatcher.dispatch(
                PlaybackSessionContract.PLAY_QUEUE,
                PlaybackDomainCommandPayload.PlayQueue(entries, 0),
            ),
        )
    }

    private fun setMode(dispatcher: PlaybackDomainCommandDispatcher, mode: PlaybackMode) {
        assertTrue(
            dispatcher.dispatch(
                PlaybackSessionContract.SET_PLAYBACK_MODE,
                PlaybackDomainCommandPayload.Mode(mode),
            ),
        )
    }

    private fun assertTimelineMatches(coordinator: ServicePlaybackCoordinator, engine: FakePlaybackEngine) {
        assertEquals(
            coordinator.snapshot.queueEntries.map { it.occurrenceId.value },
            engine.items.map { it.occurrenceId.value },
        )
    }

    private fun seed(songId: String, assetKey: String) = PlaybackQueueSeed(
        song = Song(
            id = songId,
            hash = null,
            title = songId,
            artist = "Samoyed",
            album = null,
            artworkUrl = null,
            durationMs = 1_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Free,
        ),
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.DeterministicDemo(assetKey),
    )

    private fun remoteSong(nativeId: String): Song {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
        return Song(
            id = ref.canonicalId(),
            hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            title = nativeId,
            artist = "Samoyed",
            album = "Diagnostics",
            artworkUrl = null,
            durationMs = 60_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
            providerAlbumId = "24680",
        )
    }

    private fun remoteEntry(song: Song) = PlaybackQueueEntry(
        song = song,
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
    )
}

private class FakePlaybackEngine : PlaybackEngine {
    var items: MutableList<MediaItemDescriptor> = mutableListOf()
        private set
    var policy: Media3TimelinePolicy = Media3TimelinePolicy(Player.REPEAT_MODE_OFF, false, emptyList())
        private set
    var transitionCount: Int = 0
        private set
    var failNextSetQueueAfterMutation: Boolean = false
    private var observer: (() -> Unit)? = null
    private var currentIndex = -1
    private var playing = false
    private var reportedMediaIdOverrideEnabled = false
    private var reportedMediaIdOverride: String? = null

    override val currentMediaItemIndex: Int get() = currentIndex
    override val currentMediaId: String?
        get() = if (reportedMediaIdOverrideEnabled) reportedMediaIdOverride
        else items.getOrNull(currentIndex)?.occurrenceId?.value
    override val isPlaying: Boolean get() = playing
    override val positionMs: Long = 0L
    override val durationMs: Long get() = if (items.isEmpty()) C.TIME_UNSET else 1_000L
    override val bufferedPositionMs: Long = 0L
    override val phase: PlaybackPhase get() = if (items.isEmpty()) PlaybackPhase.Idle else PlaybackPhase.Ready
    override val error: PlaybackError.EngineFailure? = null

    override fun setObserver(observer: (() -> Unit)?) {
        this.observer = observer
    }

    override fun preflightItems(items: List<MediaItemDescriptor>) = Unit

    override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) {
        clearReportedMediaIdOverride()
        this.items = items.toMutableList()
        currentIndex = startIndex
        observer?.invoke()
        if (failNextSetQueueAfterMutation) {
            failNextSetQueueAfterMutation = false
            error("synthetic setQueue failure")
        }
    }

    override fun addItems(index: Int, items: List<MediaItemDescriptor>) {
        clearReportedMediaIdOverride()
        this.items.addAll(index, items)
        if (index <= currentIndex) currentIndex += items.size
        observer?.invoke()
    }

    override fun removeItem(index: Int) {
        clearReportedMediaIdOverride()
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
        clearReportedMediaIdOverride()
        items[index] = item
        observer?.invoke()
    }

    override fun clearItems() {
        clearReportedMediaIdOverride()
        items.clear()
        currentIndex = -1
        playing = false
        observer?.invoke()
    }

    override fun applyTimelinePolicy(policy: Media3TimelinePolicy) {
        this.policy = policy
        observer?.invoke()
    }

    override fun prepare(playWhenReady: Boolean) {
        playing = playWhenReady
        observer?.invoke()
    }

    override fun seekToItem(index: Int, playWhenReady: Boolean) {
        clearReportedMediaIdOverride()
        currentIndex = index
        playing = playWhenReady
        transitionCount++
        observer?.invoke()
    }

    fun simulateStandardNext() = simulateManualTransition(next = true)

    fun simulateStandardPrevious() = simulateManualTransition(next = false)

    fun simulateAutomaticCompletion() {
        clearReportedMediaIdOverride()
        transitionCount++
        if (policy.repeatMode != Player.REPEAT_MODE_ONE) moveInEffectiveOrder(next = true)
        observer?.invoke()
    }

    private fun simulateManualTransition(next: Boolean) {
        clearReportedMediaIdOverride()
        transitionCount++
        moveInEffectiveOrder(next)
        observer?.invoke()
    }

    private fun moveInEffectiveOrder(next: Boolean) {
        val order = if (policy.shuffleEnabled) policy.shuffleIndices else items.indices.toList()
        val cursor = order.indexOf(currentIndex)
        currentIndex = if (next) order.getOrNull(cursor + 1) ?: currentIndex
        else order.getOrNull(cursor - 1) ?: currentIndex
    }

    fun simulateReportedTransition(mediaId: String?, reportedIndex: Int) {
        currentIndex = reportedIndex
        reportedMediaIdOverrideEnabled = true
        reportedMediaIdOverride = mediaId
        transitionCount++
        observer?.invoke()
    }

    private fun clearReportedMediaIdOverride() {
        reportedMediaIdOverrideEnabled = false
        reportedMediaIdOverride = null
    }
}
