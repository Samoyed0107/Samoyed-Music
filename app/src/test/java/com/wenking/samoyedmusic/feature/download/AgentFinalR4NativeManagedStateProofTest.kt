package com.wenking.samoyedmusic.feature.download

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import com.wenking.samoyedmusic.resolvePlayerMoreRequest
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry
import com.wenking.samoyedmusic.feature.listeningrank.providerListeningRankQueue
import com.wenking.samoyedmusic.feature.songaction.*
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import sun.misc.Unsafe

/** Calls the real native managed-state projection, substituting only its immutable root snapshot.
 * Constructor is deliberately bypassed: no auth graph, filesystem recovery, or network is needed.
 * Callback bodies are never invoked. This proof covers projection identity, not transfer runtime. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AgentFinalR4NativeManagedStateProofTest {
    private val baseA = "1".repeat(32)
    private val baseB = "2".repeat(32)
    private val high = "3".repeat(32)
    private val native = ProviderNativeAlbumDownloadIdentity(444, 222, 333)
    private val metadata = ManagedDownloadPresentationMetadata("Track", "Artist", "Album", null, 120000)

    private fun entry(base: String) = providerListeningRankQueue(listOf(ListeningRankEntry(
        1, "Track", "Artist", "Album", 120000, base, AudioQuality.Unknown, null,
        "222", "333", "444", null, KugouBackend.LITE,
    ))).single()

    private fun attempt(request: DownloadRequestIdentity) = ManagedDownloadAttempt(
        request.stableId, request, metadata, "never-opened.part", ManagedDownloadAttemptPhase.Paused,
        updatedAtEpochMillis = 1,
    )

    private fun owner(requests: List<DownloadRequestIdentity>): ProductionDownloadRootViewModel {
        val state = ProductionDownloadRootState(initialized = true,
            durableState = ManagedDownloadPersistentState(activeAttemptsById = requests.associate { it.stableId to attempt(it) }),
            qualifiedStates = requests.associate { it.stableId to ProductionDownloadState.Paused(0.25) })
        return ownerWithState(state)
    }

    private fun ownerWithState(state: ProductionDownloadRootState): ProductionDownloadRootViewModel {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
        val vm = unsafe.allocateInstance(ProductionDownloadRootViewModel::class.java) as ProductionDownloadRootViewModel
        ProductionDownloadRootViewModel::class.java.getDeclaredField("rootState\$delegate")
            .apply { isAccessible = true }.set(vm, mutableStateOf(state))
        return vm
    }

    private fun request(base: String, quality: AudioQuality = AudioQuality.HighQuality, rendition: String = high) =
        DownloadRequestIdentity(null, quality, rendition, native, canonicalBaseContentKey = base)

    @Test fun nativeSameBaseSingleOperationProjectsManagedPausedState() {
        val candidate = requireNotNull(providerNativeDownloadCandidate(entry(baseA)))
        val state = owner(listOf(request(baseA))).resolveProviderNativeDownloadState(candidate)
        assertTrue(state is SongDownloadState.Paused)
    }

    @Test fun nativeConflictingKnownBaseAnchorsMustNotProjectAnotherOperation() {
        val candidate = requireNotNull(providerNativeDownloadCandidate(entry(baseB)))
        val persisted = request(baseA)
        assertNotEquals(candidate.candidateHash, persisted.canonicalBaseContentKey)
        // Exact production call made by native Album/Public Rank/Listening Rank and Player More.
        val state = owner(listOf(persisted)).resolveProviderNativeDownloadState(candidate)
        assertFalse("Current known base B cannot control persisted known base A through source-key-only lookup; actual=$state",
            state is SongDownloadState.Paused)
    }

    @Test fun nativeMultipleUnselectedRenditionsFailClosed() {
        val candidate = requireNotNull(providerNativeDownloadCandidate(entry(baseA)))
        val state = owner(listOf(request(baseA), request(baseA, AudioQuality.HiRes, "4".repeat(32))))
            .resolveProviderNativeDownloadState(candidate)
        assertSame(SongDownloadState.Available, state)
    }

    @Test fun sparseLiteTargetMayRecognizeOneCompatibleFullyIdentifiedOperation() {
        val original = entry(baseA)
        val sparse = original.copy(sourceContext =
            (original.sourceContext as PlaybackSourceContext.KugouProviderNativeResolution)
                .copy(providerAlbumId = null, providerAudioId = null))
        val candidate = requireNotNull(providerNativeDownloadCandidate(sparse))
        assertNull(candidate.identity.albumId)
        assertNull(candidate.identity.audioId)
        assertTrue(owner(listOf(request(baseA))).resolveProviderNativeDownloadState(candidate) is SongDownloadState.Paused)
    }

    @Test fun standardNativeOccurrenceCannotPauseOrResumeLiteAttempt() {
        val liteEntry = entry(baseA)
        val standard = liteEntry.copy(remoteBinding = requireNotNull(liteEntry.remoteBinding).copy(
            provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD)))
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(standard), 0)
        val menu = requireNotNull(resolvePlayerMoreRequest(player.state, owner(listOf(request(baseA))),
            emptyList(), SongOverflowAnchor(0, 0, 1, 1), currentPlayerState = { player.state }))
        assertEquals(SongDownloadState.Unsupported, menu.capabilities.downloadState)
        assertFalse(playerMoreActionsFor(menu).any {
            it.id == SongActionId.PauseDownload || it.id == SongActionId.ResumeDownload
        })
    }

    @Test fun standardNativeOccurrenceCannotRetryLiteFailedAttempt() {
        val liteRequest = request(baseA)
        val failed = ManagedDownloadAttempt(liteRequest.stableId, liteRequest, metadata,
            "never-opened.part", ManagedDownloadAttemptPhase.FailedTransfer, updatedAtEpochMillis = 1)
        val vm = ownerWithState(ProductionDownloadRootState(initialized = true,
            durableState = ManagedDownloadPersistentState(activeAttemptsById = mapOf(failed.managedDownloadId to failed)),
            qualifiedStates = mapOf(failed.managedDownloadId to ProductionDownloadState.FailedTransfer("offline"))))
        val liteEntry = entry(baseA)
        val standard = liteEntry.copy(remoteBinding = requireNotNull(liteEntry.remoteBinding).copy(
            provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD)))
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(standard), 0)
        val menu = requireNotNull(resolvePlayerMoreRequest(player.state, vm, emptyList(),
            SongOverflowAnchor(0, 0, 1, 1), currentPlayerState = { player.state }))
        assertEquals(SongDownloadState.Unsupported, menu.capabilities.downloadState)
        assertFalse(playerMoreActionsFor(menu).any { it.id == SongActionId.RetryDownload })
    }

    @Test fun standardNativePlayerMoreMustNotOfferDeleteOfLiteCompletion() {
        val liteRequest = request(baseA)
        val completed = CompletedDownload(liteRequest.stableId, liteRequest, null,
            AudioQuality.HighQuality, AudioQuality.HighQuality, high, DownloadContainerFamily.Mp3,
            "mp3", "audio/mpeg", MediaStoreAssetKey("external_primary", 91), 1024, 1, metadata,
            ManagedDownloadAvailability.Available)
        val vm = ownerWithState(ProductionDownloadRootState(initialized = true,
            durableState = ManagedDownloadPersistentState(completedById = mapOf(completed.managedDownloadId to completed)),
            qualifiedStates = mapOf(completed.managedDownloadId to ProductionDownloadState.Completed(completed))))
        val liteEntry = entry(baseA)
        val standardEntry = liteEntry.copy(remoteBinding = requireNotNull(liteEntry.remoteBinding).copy(
            provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD)))
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(standardEntry), 0)
        val menu = requireNotNull(resolvePlayerMoreRequest(player.state, vm, emptyList(),
            SongOverflowAnchor(0, 0, 1, 1), currentPlayerState = { player.state }))
        assertEquals(KugouBackendProvenance.Known(KugouBackend.STANDARD), menu.playbackEntry!!.remoteBinding!!.provenance)
        assertTrue(requireNotNull(menu.playerMoreOccurrence).authorize())
        val delete = playerMoreActionsFor(menu).singleOrNull { it.id == SongActionId.DeleteDownload }
        var confirmationOffered = false
        if (delete != null) dispatchSongAction(delete, menu, SongActionHandlers(onPlayNext = {},
            onToggleFavorite = {}, onAddToPlaylist = {}, onDownload = {}, onShare = {}, onShowInformation = {},
            onConfirmationRequired = { _, _ -> confirmationOffered = true }))
        // Do not invoke confirmation: no delete, MediaStore, repository, or controller action occurs.
        assertFalse("Known(STANDARD) occurrence passed authorization yet was granted Delete confirmation for a Lite completion; state=" +
            menu.capabilities.downloadState + ", confirmationOffered=" + confirmationOffered,
            delete != null && confirmationOffered)
    }
}
