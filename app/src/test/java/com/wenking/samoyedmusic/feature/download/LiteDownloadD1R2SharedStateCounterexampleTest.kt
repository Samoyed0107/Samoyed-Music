package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.resolvePlayerMoreDownload
import com.wenking.samoyedmusic.resolvePlayerMoreRequest
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.download.data.persistence.*
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.playlist.*
import com.wenking.samoyedmusic.feature.recent.ProductionRecentSongEntry
import com.wenking.samoyedmusic.feature.recent.toPlaybackQueueEntryOrNull
import com.wenking.samoyedmusic.feature.songaction.*
import com.wenking.samoyedmusic.playback.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Normative R2 acceptance assertions. Intentional REDs document unmodified production defects. */
class LiteDownloadD1R2SharedStateCounterexampleTest {
    private val baseHash = "1".repeat(32)
    private val exactHash = "2".repeat(32)
    private val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123")
    private val song = Song(ref.canonicalId(), baseHash, "R2 Track", "Artist", "Album", null,
        120000, AudioQuality.HiRes, PlaybackAccess.VipRequired)
    private val metadata = ManagedDownloadPresentationMetadata("R2 Track", "Artist", "Album", null, 120000)

    private fun action(backend: KugouBackend = KugouBackend.LITE): SongActionRequest =
        remoteSongActionRequest(song, SongActionContext.Search).copy(
            playbackEntry = PlaybackQueueEntry(song = song, source = PlaybackQueueSource.RemoteCatalog,
                sourceContext = PlaybackSourceContext.RemoteResolution,
                remoteBinding = KugouRemoteBinding(KugouBackendProvenance.Known(backend),
                    KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, ref.nativeId))))

    private fun assertPlayerAction(state: SongDownloadState, expected: SongActionId,
        backend: KugouBackend = KugouBackend.LITE) {
        var calls = 0
        val downloads = object : DownloadLibraryProjection {
            override val downloadedTracks = emptyList<DownloadedKugouTrack>()
            override fun resolve(request: SongActionRequest): SongActionRequest {
                calls++
                return request.copy(capabilities = request.capabilities.copy(downloadState = state))
            }
        }
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(requireNotNull(action(backend).playbackEntry)), 0)
        val opened = requireNotNull(resolvePlayerMoreRequest(player.state, downloads, emptyList(),
            SongOverflowAnchor(0, 0, 1, 1)))
        val resolved = resolvePlayerMoreDownload(opened, downloads::resolve)
        val ids = playerMoreActionsFor(resolved).map(SongAction::id)
        assertTrue("Player More must expose $expected from shared state; resolverCalls=$calls, actual=$ids",
            expected in ids)
    }

    @Test fun UI07_litePlayerMoreMustExposeAvailableDownload() =
        assertPlayerAction(SongDownloadState.Available, SongActionId.Download)

    @Test fun UI08_litePlayerMoreMustExposePause() =
        assertPlayerAction(SongDownloadState.Transferring(0.25) {}, SongActionId.PauseDownload)

    @Test fun UI09_litePlayerMoreMustExposeResume() =
        assertPlayerAction(SongDownloadState.Paused(0.25) {}, SongActionId.ResumeDownload)

    @Test fun UI10_litePlayerMoreMustExposeRetry() =
        assertPlayerAction(SongDownloadState.FailedTransfer("offline") {}, SongActionId.RetryDownload)

    @Test fun UI11_litePlayerMoreMustExposeDelete() =
        assertPlayerAction(SongDownloadState.CompletedManaged {}, SongActionId.DeleteDownload)

    @Test fun standardPlayerMoreControlStillConsultsSharedState() =
        assertPlayerAction(SongDownloadState.Paused(0.25) {}, SongActionId.ResumeDownload, KugouBackend.STANDARD)

    private fun exactRequest(quality: AudioQuality = AudioQuality.HighQuality) =
        DownloadRequestIdentity(ref, quality, exactHash,
            backendProvenance = KugouBackendProvenance.Known(KugouBackend.LITE))

    private fun attempt(request: DownloadRequestIdentity, phase: ManagedDownloadAttemptPhase) =
        ManagedDownloadAttempt(request.stableId, request, metadata, "R2-never-opened.part", phase,
            updatedAtEpochMillis = 1)

    private fun activeRoot(request: DownloadRequestIdentity, state: ProductionDownloadState,
        phase: ManagedDownloadAttemptPhase) = ProductionDownloadRootState(
        durableState = ManagedDownloadPersistentState(activeAttemptsById =
            mapOf(request.stableId to attempt(request, phase))),
        songStates = mapOf(song.id to state), initialized = true,
        qualifiedStates = mapOf(request.stableId to state))

    private fun resolveMenu(root: ProductionDownloadRootState, request: SongActionRequest = action()) =
        resolveSongDownloadState(request.song, root, requestedDownloadQualityFor(request),
            requestedDownloadBackendFor(request)) { projected, _ -> map(projected) }

    private fun map(state: ProductionDownloadState): SongDownloadState = when (state) {
        is ProductionDownloadState.Transferring -> SongDownloadState.Transferring(state.progressFraction) {}
        is ProductionDownloadState.Paused -> SongDownloadState.Paused(state.progressFraction) {}
        is ProductionDownloadState.FailedTransfer -> SongDownloadState.FailedTransfer(state.detail) {}
        is ProductionDownloadState.Completed -> SongDownloadState.CompletedManaged {}
        else -> error("Unexpected fixture state: $state")
    }

    private fun assertListAction(projected: ProductionDownloadState, phase: ManagedDownloadAttemptPhase,
        expected: SongActionId) {
        val request = exactRequest()
        val root = activeRoot(request, projected, phase)
        // The same persisted truth is visible in the Download Manager.
        assertEquals(AudioQuality.HighQuality, activeManagedDownloads(root).single().requestedQuality)
        val resolved = resolveMenu(root)
        val ids = songActionsFor(action().copy(capabilities = action().capabilities.copy(downloadState = resolved)),
            isFavorite = false).map(SongAction::id)
        assertTrue("Same Lite HQ managed truth must expose $expected, actual=$ids state=$resolved", expected in ids)
    }

    @Test fun UI08_liteListMustRecognizeExactHqTransfer() = assertListAction(
        ProductionDownloadState.Transferring(0.25), ManagedDownloadAttemptPhase.TransferInProgress,
        SongActionId.PauseDownload)

    @Test fun UI09_liteListMustRecognizeExactHqPaused() = assertListAction(
        ProductionDownloadState.Paused(0.25), ManagedDownloadAttemptPhase.Paused, SongActionId.ResumeDownload)

    @Test fun UI10_liteListMustRecognizeExactHqFailure() = assertListAction(
        ProductionDownloadState.FailedTransfer("offline"), ManagedDownloadAttemptPhase.FailedTransfer,
        SongActionId.RetryDownload)

    @Test fun UI11_liteListMustRecognizeExactHqCompletion() {
        val request = exactRequest()
        val completed = CompletedDownload(request.stableId, request, ref, AudioQuality.HighQuality,
            AudioQuality.HighQuality, exactHash, DownloadContainerFamily.Mp3, "mp3", "audio/mpeg",
            MediaStoreAssetKey("external_primary", 81), 1024, 1, metadata, ManagedDownloadAvailability.Available)
        val root = ProductionDownloadRootState(
            durableState = ManagedDownloadPersistentState(completedById = mapOf(request.stableId to completed)),
            songStates = mapOf(song.id to ProductionDownloadState.Completed(completed)), initialized = true,
            qualifiedStates = mapOf(request.stableId to ProductionDownloadState.Completed(completed)))
        assertEquals(AudioQuality.HighQuality, completedDownloadLocalTrack(completed) {
            "content://media/external_primary/audio/media/81"
        }!!.song.quality)
        val resolved = resolveMenu(root)
        val ids = songActionsFor(action().copy(capabilities = action().capabilities.copy(downloadState = resolved)),
            isFavorite = false).map(SongAction::id)
        assertTrue("Same completed Lite HQ must expose DeleteDownload; actual=$ids", SongActionId.DeleteDownload in ids)
    }

    @Test fun UI12_processDeathHiResKeepsExactIdentityInManagerAndSongMenu() {
        val request = exactRequest(AudioQuality.HiRes)
        var storedPayload: String? = null
        val file = object : ManagedDownloadStateFile {
            override fun read() = storedPayload
            override fun write(payload: String) { storedPayload = payload }
        }
        AtomicFileManagedDownloadRepository(file).putAttempt(attempt(request, ManagedDownloadAttemptPhase.Paused))
        val restored = AtomicFileManagedDownloadRepository(file).getAttempt(request.stableId)!!
        assertEquals(request, restored.requestIdentity)
        val root = activeRoot(restored.requestIdentity, ProductionDownloadState.Paused(0.25),
            ManagedDownloadAttemptPhase.Paused)
        val manager = activeManagedDownloads(root).single()
        assertEquals(AudioQuality.HiRes, manager.requestedQuality)
        assertEquals(request.stableId, manager.managedDownloadId)
        val resolved = resolveMenu(root)
        assertTrue("Restored HiRes is Paused in manager but menu resolved to $resolved", resolved is SongDownloadState.Paused)
    }

    @Test fun exactQualifiedStateControlWorksWhenExactIdentityIsSupplied() {
        val request = exactRequest()
        val root = activeRoot(request, ProductionDownloadState.Paused(0.25), ManagedDownloadAttemptPhase.Paused)
        val selectedSong = song.copy(hash = exactHash, quality = AudioQuality.HighQuality)
        val resolved = resolveSongDownloadState(selectedSong, root, AudioQuality.HighQuality,
            request.backendProvenance) { state, _ -> map(state) }
        assertTrue(resolved is SongDownloadState.Paused)
    }

    @Test fun UI06_playlistMultiSelectOffersFourProviderTiersIncludingVipAndConfirmsHiRes() = runBlocking {
        val second = song.copy(id = RemoteCatalogRef(RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song, "456").canonicalId())
        val tracks = listOf(song, second)
        val owner = PlaylistDownloadQualityStateOwner(DownloadQualityCapabilityRepository {
            DownloadCapabilityResult.Success(AudioQuality.providerRequestable.map { quality ->
                DownloadQualityCapability(quality, exactHash,
                    if (quality == AudioQuality.Standard) DownloadAccess.Free else DownloadAccess.VipRequired)
            })
        }, PlaylistDownloadQualityPolicy.ProviderCapabilities)
        val request = PlaylistDownloadRequest(PlaylistDownloadScope.Selection, tracks.map(Song::id))
        owner.load(request, tracks)
        val content = owner.state as PlaylistDownloadQualityState.Content
        assertEquals(AudioQuality.providerRequestable, content.options.map { it.quality })
        assertTrue(content.options.all { it.enabled })
        assertEquals(tracks to AudioQuality.HiRes,
            playlistDownloadConfirmation(request, content, AudioQuality.HiRes, tracks))
    }

    @Test fun recentRemoteOverflowCompositionMustPreserveRecordedLiteAuthority() {
        val recent = ProductionRecentSongEntry("lite-history", song, null, 1,
            canonicalSongId = song.id, remoteBinding = action().playbackEntry!!.remoteBinding)
        val replay = requireNotNull(recent.toPlaybackQueueEntryOrNull { error("Remote row has no local asset") })
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), replay.remoteBinding!!.provenance)
        // Exact remote branch composition in KcpNavHost.recentSongOverflow (lines 549-556).
        // This is a compiled value-flow witness, not a claim to mount the full navigation host.
        val overflow = remoteSongActionRequest(recent.song, SongActionContext.Recent)
            .copy(playbackEntry = replay)
        assertEquals("Overflow must retain the same recorded backend used by Recent playback",
            replay.remoteBinding.provenance, requestedDownloadBackendFor(overflow))
    }

    @Test fun unknownLegacyRemoteAuthorityMustFailClosedInsteadOfGuessingStandard() {
        val unknownEntry = requireNotNull(action().playbackEntry).copy(
            remoteBinding = requireNotNull(action().playbackEntry?.remoteBinding).copy(
                provenance = KugouBackendProvenance.UnknownLegacy,
            ),
        )
        val request = remoteSongActionRequest(song, SongActionContext.Recent).copy(
            playbackEntry = unknownEntry,
        )
        assertEquals(KugouBackendProvenance.UnknownLegacy, requestedDownloadBackendFor(request))
        val state = resolveSongDownloadState(
            request.song,
            ProductionDownloadRootState(initialized = true),
            requestedDownloadQualityFor(request),
            requestedDownloadBackendFor(request),
        ) { _, _ -> error("Unknown legacy authority must never resolve a managed Standard download") }
        assertTrue(state is SongDownloadState.Unsupported)
    }

    @Test fun capturedLiteAuthorityRemainsLiteWithoutConsultingCurrentBackendPreference() {
        val request = action(KugouBackend.LITE)
        assertTrue(request.isLiteDownloadRequest())
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), requestedDownloadBackendFor(request))
        assertEquals(AudioQuality.Standard, requestedDownloadQualityFor(request))
    }
}
