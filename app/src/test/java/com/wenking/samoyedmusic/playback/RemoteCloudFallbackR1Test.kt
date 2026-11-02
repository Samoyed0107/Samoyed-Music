package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.KugouCloudFallbackCandidateRepository
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.cloud.provider.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RemoteCloudFallbackTriggerR1Test {
    @Test fun onlyProviderConfirmedTerminalSourceUnavailabilityIsEligible() {
        assertTrue(RemotePlaybackSourceFailure.SourceMissing.isAutomaticCloudFallbackEligibleR1())
        assertTrue(RemotePlaybackSourceFailure.CatalogRestricted.isAutomaticCloudFallbackEligibleR1())
        listOf(
            RemotePlaybackSourceFailure.Transport(RemoteDataError.Network),
            RemotePlaybackSourceFailure.Transport(RemoteDataError.Timeout),
            RemotePlaybackSourceFailure.VipRequired,
            RemotePlaybackSourceFailure.AccessDenied,
            RemotePlaybackSourceFailure.AuthRequired,
            RemotePlaybackSourceFailure.DeviceValidationRequired,
            RemotePlaybackSourceFailure.Unavailable(),
            RemotePlaybackSourceFailure.InvalidResponse,
            RemotePlaybackSourceFailure.ProtocolFailure(),
            RemotePlaybackSourceFailure.Unknown(),
            RemotePlaybackSourceFailure.ResourceRedirect,
            RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
        ).forEach { assertFalse(it.toString(), it.isAutomaticCloudFallbackEligibleR1()) }
    }
}

class RemoteCloudFallbackServiceContextR1Test {
    @Test fun productionContextFollowsRemoteBackendWithoutEntitlementPrecheck() {
        val standard = fallbackContext(namespace = KugouSessionNamespace.STANDARD)
        val lite = fallbackContext(namespace = KugouSessionNamespace.LITE)
        assertSame(
            standard,
            playbackServiceCloudFallbackContext(
                fallbackRemoteEntry(backend = KugouBackend.STANDARD),
                standard,
                lite,
            ),
        )
        assertSame(
            lite,
            playbackServiceCloudFallbackContext(
                fallbackRemoteEntry(backend = KugouBackend.LITE),
                standard,
                lite,
            ),
        )
    }

    @Test fun unknownBackendOrContradictoryGenerationHasNoFallbackAuthority() {
        val standard = fallbackContext(namespace = KugouSessionNamespace.STANDARD)
        val lite = fallbackContext(namespace = KugouSessionNamespace.LITE)
        val unknownBackend = fallbackRemoteEntry().copy(
            remoteBinding = KugouRemoteBinding(
                KugouBackendProvenance.UnknownLegacy,
                KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "601"),
            ),
        )
        assertNull(playbackServiceCloudFallbackContext(unknownBackend, standard, lite))
        val contradictoryLite = lite.copy(
            sessionGeneration = SessionGeneration(2, KugouSessionNamespace.STANDARD),
        )
        assertNull(
            playbackServiceCloudFallbackContext(
                fallbackRemoteEntry(backend = KugouBackend.LITE),
                standard,
                contradictoryLite,
            ),
        )
    }
}

class KugouCloudFallbackCandidateRepositoryR1Test {
    @Test fun unknownEntitlementAndMetadataDoNotPreblockExactIdentity() = runBlocking {
        val c = fallbackContext()
        val remote = fallbackRemoteEntry(playbackAccess = PlaybackAccess.Unresolved, quality = AudioQuality.Unknown)
        val item = fallbackCloudItem(c, albumAudioId = "601")
        val matched = fallbackRepository(fallbackSnapshot(c, listOf(item))).find(c, remote)
            as? CloudFallbackCandidateResult.Matched
        assertNotNull(matched)
        assertEquals(item.membershipId, matched!!.source.membershipId)
        assertEquals("601", matched.source.sourceRef.albumAudioId)
    }

    @Test fun standardHashCanProveIdentityWhenOptionalAlbumAudioIdIsMissing() = runBlocking {
        val c = fallbackContext()
        val remote = fallbackRemoteEntry(albumAudioId = null, audioId = null, hash = HASH_A)
        val item = fallbackCloudItem(c, albumAudioId = null, audioId = null, providerHash = HASH_B, providerStandardHash = HASH_A)
        assertTrue(fallbackRepository(fallbackSnapshot(c, listOf(item))).find(c, remote) is CloudFallbackCandidateResult.Matched)
    }

    @Test fun wordsAndGenericProviderHashAreNeverStandaloneAuthority() = runBlocking {
        val c = fallbackContext()
        val remote = fallbackRemoteEntry(albumAudioId = null, audioId = null, hash = HASH_A)
        val wordsOnly = fallbackCloudItem(
            c, albumAudioId = null, audioId = null, providerHash = HASH_B, providerStandardHash = null,
            title = remote.song!!.title, artist = remote.song.artist,
        )
        assertEquals(CloudFallbackCandidateResult.NoMatch, fallbackRepository(fallbackSnapshot(c, listOf(wordsOnly))).find(c, remote))
        assertEquals(
            CloudFallbackCandidateResult.NoMatch,
            fallbackRepository(fallbackSnapshot(c, listOf(wordsOnly.copy(providerHash = HASH_A)))).find(c, remote),
        )
    }

    @Test fun uniqueTitleArtistDurationCanMatchPersonalCloudAcrossDifferentRenditionHashes() = runBlocking {
        val c = fallbackContext()
        val remote = fallbackRemoteEntry(albumAudioId = null, audioId = null, hash = HASH_A)
        val item = fallbackCloudItem(
            c,
            albumAudioId = "274190350",
            audioId = "82050440",
            providerHash = HASH_B,
            providerStandardHash = HASH_B,
            title = "Same artist - Same title.mp3",
            artist = "Same artist",
            fileName = "Same artist - Same title.mp3",
            durationMs = 123_376,
        )

        assertTrue(
            fallbackRepository(fallbackSnapshot(c, listOf(item))).find(c, remote) is CloudFallbackCandidateResult.Matched,
        )
    }

    @Test fun duplicateTitleArtistDurationEvidenceIsAmbiguous() = runBlocking {
        val c = fallbackContext()
        val remote = fallbackRemoteEntry(albumAudioId = null, audioId = null, hash = HASH_A)
        val first = fallbackCloudItem(
            c,
            kv = "kv-1",
            albumAudioId = null,
            audioId = null,
            providerStandardHash = HASH_B,
            title = "Same artist - Same title.mp3",
            artist = "Same artist",
            fileName = "Same artist - Same title.mp3",
            durationMs = 123_250,
        )
        val second = first.copy(membershipId = first.membershipId.copy(providerKvId = "kv-2"))
        assertEquals(
            CloudFallbackCandidateResult.Ambiguous,
            fallbackRepository(fallbackSnapshot(c, listOf(first, second))).find(c, remote),
        )
    }

    @Test fun explicitKnownProviderIdConflictStillRejectsMetadataMatch() = runBlocking {
        val c = fallbackContext()
        val remote = fallbackRemoteEntry(albumAudioId = "601", audioId = "501", hash = HASH_A)
        val conflicting = fallbackCloudItem(
            c,
            albumAudioId = "999",
            audioId = "888",
            providerStandardHash = HASH_B,
            title = "Same artist - Same title.mp3",
            artist = "Same artist",
            fileName = "Same artist - Same title.mp3",
            durationMs = 123_100,
        )
        assertEquals(
            CloudFallbackCandidateResult.NoMatch,
            fallbackRepository(fallbackSnapshot(c, listOf(conflicting))).find(c, remote),
        )
    }

    @Test fun knownStrongConflictAndAmbiguityFailClosed() = runBlocking {
        val c = fallbackContext()
        val conflicting = fallbackCloudItem(c, albumAudioId = "601", audioId = "999", providerStandardHash = HASH_A)
        assertEquals(
            CloudFallbackCandidateResult.NoMatch,
            fallbackRepository(fallbackSnapshot(c, listOf(conflicting))).find(c, fallbackRemoteEntry()),
        )
        val first = fallbackCloudItem(c, kv = "kv-1", albumAudioId = "601")
        val second = fallbackCloudItem(c, kv = "kv-2", albumAudioId = "601")
        assertEquals(
            CloudFallbackCandidateResult.Ambiguous,
            fallbackRepository(fallbackSnapshot(c, listOf(first, second))).find(c, fallbackRemoteEntry()),
        )
    }

    @Test fun accountNamespaceAndFullGenerationStayFailClosed() = runBlocking {
        val c = fallbackContext()
        val wrongAccount = fallbackCloudItem(c, account = AccountIdentity(AccountProvider.KUGOU, "other"))
        assertEquals(
            CloudFallbackCandidateResult.NoMatch,
            fallbackRepository(fallbackSnapshot(c, listOf(wrongAccount))).find(c, fallbackRemoteEntry()),
        )
        val wrongNamespace = fallbackCloudItem(c, namespace = KugouSessionNamespace.LITE)
        assertEquals(
            CloudFallbackCandidateResult.NoMatch,
            fallbackRepository(fallbackSnapshot(c, listOf(wrongNamespace))).find(c, fallbackRemoteEntry()),
        )
        val stale = fallbackSnapshot(c.copy(sessionGeneration = SessionGeneration(2)), listOf(fallbackCloudItem(c)))
        assertEquals(CloudFallbackCandidateResult.Stale, fallbackRepository(stale).find(c, fallbackRemoteEntry()))
    }

    @Test fun cloudReadFailureDoesNotBecomeEntitlementDenial() = runBlocking {
        val c = fallbackContext()
        val result = KugouCloudFallbackCandidateRepository(
            CloudReadRepository { CloudReadResult.Failure(CloudReadFailure.Network) },
        ).find(c, fallbackRemoteEntry())
        assertEquals(CloudFallbackCandidateResult.Unavailable(CloudReadFailure.Network), result)
    }
}

class RemoteCloudFallbackOrchestratorR1Test {
    @Test fun successAndNonSourceMissingNeverLookupCloud() = runBlocking {
        val h = FallbackHarness()
        try {
            h.reconcile(RemotePlaybackSourceState.Resolved(RemotePlayableSource("https://remote/success", AudioQuality.Standard)), 1)
            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.Transport(RemoteDataError.Network)), 2)
            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.VipRequired), 3)
            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.InvalidResponse), 4)
            yield()
            assertEquals(0, h.lookupCalls)
            assertFalse(h.cloud.hasEphemeralAlternate(h.remote.occurrenceId))
        } finally { h.close() }
    }

    @Test fun sourceMissingGetsOneLookupAndCloudAttemptPerRemoteAttempt() = runBlocking {
        val h = FallbackHarness()
        try {
            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.SourceMissing), 7)
            yield()
            assertEquals(1, h.lookupCalls)
            assertEquals(1, h.cloudResolveCalls)
            assertTrue(h.cloud.hasEphemeralAlternate(h.remote.occurrenceId))
            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.SourceMissing), 7)
            h.cloudFailure!!.complete(CloudPlaybackSourceResult.Failure(CloudPlaybackSourceFailure.SourceMissing))
            yield()
            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.SourceMissing), 7)
            yield()
            assertEquals(1, h.lookupCalls)
            assertEquals(1, h.cloudResolveCalls)
        } finally { h.close() }
    }

    @Test fun occurrenceChangeDropsLateCandidate() = runBlocking {
        val h = FallbackHarness(deferLookup = true)
        try {
            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.SourceMissing), 9)
            val replacement = fallbackRemoteEntry().asNewOccurrence()
            h.cloud.reconcile(listOf(replacement), replacement.occurrenceId)
            h.orchestrator.reconcile(listOf(replacement), replacement.occurrenceId, RemotePlaybackSourceState.Unresolved, 0)
            h.lookupResult!!.complete(h.matched)
            yield()
            assertFalse(h.cloud.hasEphemeralAlternate(h.remote.occurrenceId))
            assertEquals(0, h.cloudResolveCalls)
        } finally { h.close() }
    }

    @Test fun authorityGenerationChangeDropsLateCandidate() = runBlocking {
        val h = FallbackHarness(deferLookup = true)
        try {
            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.SourceMissing), 11)
            h.context = fallbackContext(generation = 2)
            h.orchestrator.onAuthorityChanged()
            h.cloud.onAuthChanged()
            h.lookupResult!!.complete(h.matched)
            yield()
            assertFalse(h.cloud.hasEphemeralAlternate(h.remote.occurrenceId))
            assertEquals(0, h.cloudResolveCalls)
        } finally { h.close() }
    }

    @Test fun retiredAuthorityRequiresNewRemoteAttemptBeforeFallbackCanBindAgain() = runBlocking {
        val h = FallbackHarness()
        try {
            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.SourceMissing), 21)
            yield()
            h.cloudFailure!!.complete(
                CloudPlaybackSourceResult.Success(RemotePlayableSource("https://cloud/old-generation.mp3", null)),
            )
            yield()
            assertTrue(h.cloud.hasEphemeralAlternate(h.remote.occurrenceId))
            assertEquals(1, h.lookupCalls)

            h.context = fallbackContext(generation = 2)
            h.orchestrator.onAuthorityChanged()
            h.cloud.onAuthChanged()
            yield()
            assertFalse(h.cloud.hasEphemeralAlternate(h.remote.occurrenceId))

            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.SourceMissing), 21)
            yield()
            assertEquals(1, h.lookupCalls)

            h.cloudFailure = null
            h.reconcile(RemotePlaybackSourceState.Failed(RemotePlaybackSourceFailure.SourceMissing), 22)
            yield()
            assertEquals(2, h.lookupCalls)
            assertEquals(2, h.cloudResolveCalls)
            h.cloudFailure!!.complete(
                CloudPlaybackSourceResult.Success(RemotePlayableSource("https://cloud/new-generation.mp3", null)),
            )
            yield()
            assertTrue(h.cloud.hasEphemeralAlternate(h.remote.occurrenceId))
        } finally { h.close() }
    }
}

class RemoteCloudFallbackCoordinatorR1Test {
    @Test fun cloudFallbackKeepsRemoteQueueIdentityAndSuppressesRemoteTerminalOnlyWhileCloudOwnsPhysicalSource() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val context = fallbackContext()
        val remote = fallbackRemoteEntry(quality = AudioQuality.HiRes)
        val matched = CloudFallbackCandidateResult.Matched(
            fallbackCloudItem(context).toCloudPlaybackQueueEntryOrNull()!!.sourceContext
                as PlaybackSourceContext.PrivateMusicCloudResolution,
        )
        val remoteOwner = RemotePlaybackSourceStateMachine(
            scope,
            com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
        )
        val cloudOwner = CloudPlaybackSourceStateMachine(
            scope,
            CloudPlaybackSourceRepository { _, _ ->
                CloudPlaybackSourceResult.Success(RemotePlayableSource("https://cloud/fallback.mp3", AudioQuality.HiRes))
            },
            { context },
        )
        val orchestrator = RemoteCloudFallbackOrchestrator(
            scope,
            CloudFallbackCandidateRepository { _, _ -> matched },
            { context },
            cloudOwner,
        )
        val engine = FallbackRecordingEngine()
        val registry = DeferredRemoteMediaSourceRegistry()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteSourceStateMachine = remoteOwner,
            remoteMaterializationRegistry = registry,
            cloudSourceStateMachine = cloudOwner,
            remoteCloudFallbackOrchestrator = orchestrator,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(remote), 0, true))
            yield()
            yield()
            val snapshot = coordinator.snapshot
            assertEquals(PlaybackQueueSource.RemoteCatalog, snapshot.currentOccurrence!!.source)
            assertEquals(PlaybackSourceContext.RemoteResolution, snapshot.currentOccurrence!!.sourceContext)
            assertEquals(remote.song!!.id, snapshot.currentOccurrence!!.song!!.id)
            assertNull(snapshot.error)
            assertFalse(snapshot.hasResolvedRemoteSourceAuthority)
            assertNull(snapshot.resolvedPlaybackQuality)
            assertNull(snapshot.favoriteWriteMetadata)
            assertFalse(snapshot.qualitySwitchAvailable)
            assertEquals(1, registry.acceptedDeliveryCount())
        } finally {
            coordinator.release()
            orchestrator.release()
            cloudOwner.release()
            remoteOwner.release()
            scope.cancel()
        }
    }

    @Test fun authorityChangeRetiresMaterializedCloudFallbackAndRejectsOldGenerationHandles() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var context: AuthenticatedRequestContext? = fallbackContext()
        val remote = fallbackRemoteEntry()
        val matched = CloudFallbackCandidateResult.Matched(
            fallbackCloudItem(requireNotNull(context)).toCloudPlaybackQueueEntryOrNull()!!.sourceContext
                as PlaybackSourceContext.PrivateMusicCloudResolution,
        )
        val remoteOwner = RemotePlaybackSourceStateMachine(
            scope,
            com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
        )
        val cloudOwner = CloudPlaybackSourceStateMachine(
            scope,
            CloudPlaybackSourceRepository { _, _ ->
                CloudPlaybackSourceResult.Success(RemotePlayableSource("https://cloud/account-a.mp3", null))
            },
            { context },
        )
        val orchestrator = RemoteCloudFallbackOrchestrator(
            scope,
            CloudFallbackCandidateRepository { _, _ -> matched },
            { context },
            cloudOwner,
        )
        val engine = FallbackRecordingEngine()
        val registry = DeferredRemoteMediaSourceRegistry()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteSourceStateMachine = remoteOwner,
            remoteMaterializationRegistry = registry,
            cloudSourceStateMachine = cloudOwner,
            remoteCloudFallbackOrchestrator = orchestrator,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(remote), 0, true))
            yield()
            yield()
            val occurrenceId = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            val oldGeneration = requireNotNull(registry.generationFor(occurrenceId))
            assertEquals(1, registry.acceptedDeliveryCount())
            assertEquals(oldGeneration, engine.currentDeferredGeneration)
            assertTrue(engine.isPlaying)

            val existingHandle = FallbackDeferredHandle(occurrenceId, oldGeneration)
            registry.register(existingHandle)
            assertEquals(listOf("https://cloud/account-a.mp3"), existingHandle.deliveries)
            assertFalse(existingHandle.invalidated)

            context = null
            orchestrator.onAuthorityChanged()
            cloudOwner.onAuthChanged()
            yield()

            val retiredGeneration = requireNotNull(registry.generationFor(occurrenceId))
            assertTrue(retiredGeneration > oldGeneration)
            assertEquals(0, registry.acceptedDeliveryCount())
            assertTrue(existingHandle.invalidated)
            assertFalse(engine.isPlaying)
            assertEquals(retiredGeneration, engine.currentDeferredGeneration)
            assertFalse(cloudOwner.hasEphemeralAlternate(occurrenceId))
            assertEquals(PlaybackQueueSource.RemoteCatalog, coordinator.snapshot.currentOccurrence!!.source)
            assertEquals(PlaybackSourceContext.RemoteResolution, coordinator.snapshot.currentOccurrence!!.sourceContext)

            val lateOldGenerationHandle = FallbackDeferredHandle(occurrenceId, oldGeneration)
            registry.register(lateOldGenerationHandle)
            assertTrue(lateOldGenerationHandle.invalidated)
            assertTrue(lateOldGenerationHandle.deliveries.isEmpty())
        } finally {
            coordinator.release()
            orchestrator.release()
            cloudOwner.release()
            remoteOwner.release()
            scope.cancel()
        }
    }

    @Test fun accountSessionAndRuntimeAuthorityChangesRetireInstalledFallback() = runBlocking {
        listOf(
            fallbackContext(accountId = "18"),
            fallbackContext(generation = 2),
            fallbackContext(runtimeIncarnation = RuntimeSessionIncarnation(7L)),
        ).forEach { replacement ->
            assertAuthorityReplacementRetiresInstalledFallback(replacement)
        }
    }

    @Test fun failedCloudFallbackRestoresOriginalRemoteTerminalWithoutRecursiveRetry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val context = fallbackContext()
        val remote = fallbackRemoteEntry()
        val matched = CloudFallbackCandidateResult.Matched(
            fallbackCloudItem(context).toCloudPlaybackQueueEntryOrNull()!!.sourceContext
                as PlaybackSourceContext.PrivateMusicCloudResolution,
        )
        var candidateCalls = 0
        var cloudCalls = 0
        val remoteOwner = RemotePlaybackSourceStateMachine(
            scope,
            com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
        )
        val cloudOwner = CloudPlaybackSourceStateMachine(
            scope,
            CloudPlaybackSourceRepository { _, _ ->
                cloudCalls += 1
                CloudPlaybackSourceResult.Failure(CloudPlaybackSourceFailure.SourceMissing)
            },
            { context },
        )
        val orchestrator = RemoteCloudFallbackOrchestrator(
            scope,
            CloudFallbackCandidateRepository { _, _ ->
                candidateCalls += 1
                matched
            },
            { context },
            cloudOwner,
        )
        val coordinator = ServicePlaybackCoordinator(
            engine = FallbackRecordingEngine(),
            remoteSourceStateMachine = remoteOwner,
            remoteMaterializationRegistry = DeferredRemoteMediaSourceRegistry(),
            cloudSourceStateMachine = cloudOwner,
            remoteCloudFallbackOrchestrator = orchestrator,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(remote), 0, true))
            yield()
            yield()
            assertTrue(coordinator.snapshot.error is PlaybackError.SourceUnavailable)
            assertEquals("Remote playback source is unavailable.", coordinator.snapshot.error!!.detail)
            assertEquals(1, candidateCalls)
            assertEquals(1, cloudCalls)
        } finally {
            coordinator.release()
            cloudOwner.release()
            remoteOwner.release()
            scope.cancel()
        }
    }
    private suspend fun assertAuthorityReplacementRetiresInstalledFallback(
        replacement: AuthenticatedRequestContext,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var context: AuthenticatedRequestContext? = fallbackContext()
        val remote = fallbackRemoteEntry()
        val matched = CloudFallbackCandidateResult.Matched(
            fallbackCloudItem(requireNotNull(context)).toCloudPlaybackQueueEntryOrNull()!!.sourceContext
                as PlaybackSourceContext.PrivateMusicCloudResolution,
        )
        val remoteOwner = RemotePlaybackSourceStateMachine(
            scope,
            com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository {
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
        )
        val cloudOwner = CloudPlaybackSourceStateMachine(
            scope,
            CloudPlaybackSourceRepository { _, _ ->
                CloudPlaybackSourceResult.Success(RemotePlayableSource("https://cloud/authority-a.mp3", null))
            },
            { context },
        )
        val orchestrator = RemoteCloudFallbackOrchestrator(
            scope,
            CloudFallbackCandidateRepository { _, _ -> matched },
            { context },
            cloudOwner,
        )
        val engine = FallbackRecordingEngine()
        val registry = DeferredRemoteMediaSourceRegistry()
        val coordinator = ServicePlaybackCoordinator(
            engine = engine,
            remoteSourceStateMachine = remoteOwner,
            remoteMaterializationRegistry = registry,
            cloudSourceStateMachine = cloudOwner,
            remoteCloudFallbackOrchestrator = orchestrator,
        )
        try {
            assertTrue(coordinator.replaceQueue(listOf(remote), 0, true))
            yield()
            yield()
            val id = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            val oldGeneration = requireNotNull(registry.generationFor(id))
            assertEquals(1, registry.acceptedDeliveryCount())

            context = replacement
            orchestrator.onAuthorityChanged()
            cloudOwner.onAuthChanged()
            yield()

            assertEquals(0, registry.acceptedDeliveryCount())
            assertNotEquals(oldGeneration, registry.generationFor(id))
            assertFalse(engine.isPlaying)
            assertFalse(cloudOwner.hasEphemeralAlternate(id))
            assertEquals(PlaybackQueueSource.RemoteCatalog, coordinator.snapshot.currentOccurrence!!.source)
        } finally {
            coordinator.release()
            orchestrator.release()
            cloudOwner.release()
            remoteOwner.release()
            scope.cancel()
        }
    }
}

private class FallbackRecordingEngine : PlaybackEngine {
    private val items = mutableListOf<MediaItemDescriptor>()
    private var index = -1
    private var playing = false
    private var observer: (() -> Unit)? = null
    override val currentMediaItemIndex get() = index
    override val currentMediaId get() = items.getOrNull(index)?.occurrenceId?.value
    override val isPlaying get() = playing
    override val positionMs = 0L
    override val durationMs = 123_000L
    override val bufferedPositionMs = 0L
    override val phase get() = if (items.isEmpty()) PlaybackPhase.Idle else PlaybackPhase.Ready
    override val error: PlaybackError.EngineFailure? = null
    val currentDeferredGeneration: Long?
        get() = items.getOrNull(index)?.deferredGeneration
    override fun setObserver(observer: (() -> Unit)?) { this.observer = observer }
    override fun preflightItems(items: List<MediaItemDescriptor>) = Unit
    override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) {
        this.items.clear(); this.items.addAll(items); index = startIndex
    }
    override fun addItems(index: Int, items: List<MediaItemDescriptor>) { this.items.addAll(index, items) }
    override fun removeItem(index: Int) { items.removeAt(index) }
    override fun replaceItem(index: Int, item: MediaItemDescriptor) { items[index] = item }
    override fun clearItems() { items.clear(); index = -1 }
    override fun applyTimelinePolicy(policy: Media3TimelinePolicy) = Unit
    override fun prepare(playWhenReady: Boolean) { playing = playWhenReady }
    override fun seekToItem(index: Int, playWhenReady: Boolean) { this.index = index; playing = playWhenReady }
}

private class FallbackDeferredHandle(
    override val occurrenceId: PlaybackQueueEntryId,
    override val generation: Long,
) : DeferredRemoteMediaSourceHandle {
    val deliveries = mutableListOf<String>()
    var invalidated = false
        private set

    override fun materialize(source: RemotePlayableSource): Boolean {
        if (invalidated) return false
        deliveries += source.uri
        return true
    }

    override fun invalidate() {
        invalidated = true
    }
}

private class FallbackHarness(private val deferLookup: Boolean = false) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    var context: AuthenticatedRequestContext? = fallbackContext()
    val remote = fallbackRemoteEntry()
    val matched = CloudFallbackCandidateResult.Matched(
        fallbackCloudItem(requireNotNull(context)).toCloudPlaybackQueueEntryOrNull()!!.sourceContext
            as PlaybackSourceContext.PrivateMusicCloudResolution,
    )
    var lookupCalls = 0
    var cloudResolveCalls = 0
    var lookupResult: CompletableDeferred<CloudFallbackCandidateResult>? = null
    var cloudFailure: CompletableDeferred<CloudPlaybackSourceResult>? = null
    val cloud = CloudPlaybackSourceStateMachine(
        scope,
        CloudPlaybackSourceRepository { _, _ ->
            cloudResolveCalls += 1
            if (cloudFailure == null) cloudFailure = CompletableDeferred()
            cloudFailure!!.await()
        },
        { context },
    )
    val orchestrator = RemoteCloudFallbackOrchestrator(
        scope = scope,
        candidateRepository = CloudFallbackCandidateRepository { _, _ ->
            lookupCalls += 1
            if (deferLookup) {
                if (lookupResult == null) lookupResult = CompletableDeferred()
                lookupResult!!.await()
            } else matched
        },
        contextProvider = { context },
        cloudSourceStateMachine = cloud,
    )
    init { cloud.reconcile(listOf(remote), remote.occurrenceId) }
    fun reconcile(state: RemotePlaybackSourceState, attempt: Long) {
        cloud.reconcile(listOf(remote), remote.occurrenceId)
        orchestrator.reconcile(listOf(remote), remote.occurrenceId, state, attempt)
    }
    fun close() { orchestrator.release(); cloud.release(); scope.cancel() }
}

private const val HASH_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val HASH_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

private fun fallbackContext(
    generation: Long = 1,
    namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
    accountId: String = "17",
    runtimeIncarnation: RuntimeSessionIncarnation = RuntimeSessionIncarnation.LEGACY,
) =
    AuthenticatedRequestContext(
        AccountIdentity(AccountProvider.KUGOU, accountId),
        SessionGeneration(generation, namespace, runtimeIncarnation),
        AccountProvider.KUGOU,
        AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
        AuthenticatedRequestExecutor { AuthenticatedResponse(200, "") },
        namespace,
    )

private fun fallbackRemoteEntry(
    albumAudioId: String? = "601", audioId: String? = "501", hash: String? = HASH_A,
    playbackAccess: PlaybackAccess = PlaybackAccess.Unresolved, quality: AudioQuality = AudioQuality.Unknown,
    backend: KugouBackend = KugouBackend.STANDARD,
): PlaybackQueueEntry {
    val canonicalId = albumAudioId ?: "601"
    val song = Song(
        com.wenking.samoyedmusic.core.model.RemoteCatalogRef(
            com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou,
            com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Song,
            canonicalId,
        ).canonicalId(),
        hash, "Same title", "Same artist", "Album", null, 123_000, quality, playbackAccess,
        providerAlbumAudioId = albumAudioId, providerAudioId = audioId,
    )
    return PlaybackQueueEntry(
        song = song,
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
        remoteBinding = KugouRemoteBinding(
            KugouBackendProvenance.Known(backend),
            if (albumAudioId != null) KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, albumAudioId)
            else KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, canonicalId),
        ),
    )
}

private fun fallbackCloudItem(
    context: AuthenticatedRequestContext, kv: String = "kv-1",
    account: AccountIdentity = context.accountIdentity, namespace: KugouSessionNamespace = context.sessionNamespace,
    albumAudioId: String? = "601", audioId: String? = "501",
    providerHash: String = HASH_B, providerStandardHash: String? = HASH_A,
    title: String = "Cloud title", artist: String = "Cloud artist",
    fileName: String = "$kv.mp3", album: String? = null, durationMs: Long? = null,
) = CloudProviderItem(
    CloudMembershipId(account, kv, namespace), null, providerHash, providerStandardHash, audioId, albumAudioId,
    null, 1_000, fileName, title, artist, album, durationMs,
)

private fun fallbackSnapshot(context: AuthenticatedRequestContext, items: List<CloudProviderItem>): CloudReadResult =
    CloudReadResult.Success(CloudReadSnapshot(context.accountIdentity, context.sessionGeneration, items.size.toLong(), items))

private fun fallbackRepository(result: CloudReadResult) =
    KugouCloudFallbackCandidateRepository(CloudReadRepository { result })
