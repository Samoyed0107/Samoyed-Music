package com.wenking.samoyedmusic.feature.download

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.feature.download.data.persistence.AtomicFileManagedDownloadRepository
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadStateFile
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.asPlaybackQueueEntry
import com.wenking.samoyedmusic.feature.comments.CommentSongLocator
import com.wenking.samoyedmusic.feature.comments.resolveCommentsTarget
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.PlaybackSelectionGate
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Verification-only counterexamples against the exact R2 production VM/coordinator/repository.
 * Physical MediaStore inspection and the player facade are bounded HOST substitutions.
 * The ordering harness copies SamoyedMusicApp.kt:893-899 and :877 exactly in behavior;
 * it does not claim to mount the full App Compose tree or connect PlaybackService.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h2000dp")
class R3PreferredPlaybackBoundaryProbeTest {
    @get:Rule val compose = createComposeRule()
    private val store = ViewModelStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val stateFile = FailableStateFile()
    private val assets = InspectableAssets()
    private val player = FakePlayerController(emptyList())
    private lateinit var vm: ProductionDownloadRootViewModel
    private lateinit var controller: ProductionDownloadRootController
    private lateinit var repository: AtomicFileManagedDownloadRepository
    private lateinit var completed: CompletedDownload
    private val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "r3-existing")
    private val hash = "0123456789abcdef0123456789abcdef"

    @Before fun setup() {
        val app: Application = RuntimeEnvironment.getApplication()
        vm = ProductionDownloadRootViewModel(app)
        store.put("r3-preferred-playback", vm)
        compose.waitUntil(10_000) { vm.isRootReady }
        controller = field(vm, "controller") as ProductionDownloadRootController
        repository = AtomicFileManagedDownloadRepository(stateFile)
        setField(vm, "repository", repository)
        setField(controller, "repository", repository)
        setField(controller, "scope", scope)
        setField(controller.coordinator, "repository", repository)
        setField(controller.coordinator, "mediaStore", assets)
        val request = DownloadRequestIdentity(ref, AudioQuality.HighQuality, hash)
        completed = CompletedDownload(
            request.stableId, request, ref, AudioQuality.HighQuality, AudioQuality.HighQuality, hash,
            DownloadContainerFamily.Mp3, "mp3", "audio/mpeg", MediaStoreAssetKey("external_primary", 501),
            8, 1, ManagedDownloadPresentationMetadata("Existing HQ", "Artist", null, null, 1000),
            ManagedDownloadAvailability.Available,
        )
        repository.putCompleted(completed)
        runBlocking { controller.reconcileLiveAssets() }
    }

    @After fun cleanup() { scope.cancel(); store.clear() }

    @Test fun failedMissingReconciliationMustPreserveOrdinaryRemotePlaybackSelection() = runBlocking {
        val remote = listOf(remoteEntry(ref.canonicalId()))
        assets.inspection = MediaStoreAssetInspection.Missing
        // AndroidAtomicManagedDownloadStateFile also throws storage IOException on write failure.
        // Reconciliation of this now-missing completion must not stop general remote playback.
        stateFile.writeFailure = IOException("Independent R3 injected persistence failure")
        val lookup = runCatching { vm.preferStandardLocalRenditions(remote) }

        assertNull("Preferred-local reconciliation failure must fall back to original remote entries", lookup.exceptionOrNull())
        assertEquals(remote, lookup.getOrThrow())
    }

    @Test fun olderSuspendedTypedSelectionMustNotReplaceNewerRawPlaybackSelection() = runBlocking {
        val olderEntry = remoteEntry("r3-older-selection")
        val newerSong = song("r3-newer-selection")
        val deletionStarted = CompletableDeferred<Unit>()
        val releaseDeletion = CountDownLatch(1)
        assets.onDelete = {
            deletionStarted.complete(Unit)
            check(releaseDeletion.await(10, TimeUnit.SECONDS)) { "Timed out awaiting controlled HOST deletion release" }
            MediaStoreDeleteResult.Deleted
        }
        // Production deletion runs in downloadScope on Dispatchers.IO (VM:394, controller:450).
        // A slow ContentResolver.delete holds the actual coordinator ownership lane (:406-411).
        val deletion = async(Dispatchers.IO) { controller.coordinator.deleteDownloadIfCurrent(completed) }
        try {
            deletionStarted.await()
            // Keep the exact R3 real deletion/reconciliation interleaving, now with
            // the production app-root selection gate at both callback boundaries.
            val gate = PlaybackSelectionGate()
            val oldTicket = gate.accept()
            val older = scope.launch {
                val preferred = vm.preferStandardLocalRenditions(listOf(olderEntry))
                gate.dispatchIfCurrent(oldTicket) { player.playQueueEntries(preferred, 0) }
            }
            assertFalse("First selection must actually be suspended in production reconciliation", older.isCompleted)
            assertNull(player.state.currentSong)

            // Exact direct root callback at SamoyedMusicApp.kt:877. Existing legacy screens
            // still reach it (Discover recommendation at KcpNavHost.kt:549-551).
            val newestTicket = gate.accept()
            gate.dispatchIfCurrent(newestTicket) { player.playQueue(listOf(newerSong), 0) }
            assertEquals(newerSong.id, player.state.currentSong?.id)
            releaseDeletion.countDown()
            assertEquals(ManagedDownloadDeleteResult.Deleted, deletion.await())
            older.join()

            assertEquals("A resumed older request must not replace the newer user selection",
                newerSong.id, player.state.currentSong?.id)
        } finally {
            releaseDeletion.countDown()
        }
    }

    @Test fun explicitLocalSelectionKeepsExactUriAndOccurrence() = runBlocking {
        val exact = PlaybackQueueEntry(
            song = song(ref.canonicalId()).copy(quality = AudioQuality.Standard),
            source = PlaybackQueueSource.ManagedDownload,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/external_primary/audio/media/777"),
        )
        val result = vm.preferStandardLocalRenditions(listOf(exact))
        assertEquals(listOf(exact), result)
        assertEquals(exact.occurrenceId, result.single().occurrenceId)
        assertEquals(exact.sourceContext, result.single().sourceContext)
    }

    @Test fun downloadedStandardSearchAndLiteNativeCommentIdentitiesDoNotChangeLocalAudio() = runBlocking {
        val searchRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "501")
        val standardRequest = DownloadRequestIdentity(searchRef, AudioQuality.HighQuality, hash)
        val standard = completed.copy(
            managedDownloadId = standardRequest.stableId,
            requestIdentity = standardRequest,
            songRef = searchRef,
            mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 502),
        )
        val nativeIdentity = ProviderNativeAlbumDownloadIdentity(null, 721L, null)
        val liteRequest = DownloadRequestIdentity(
            songRef = null,
            requestedQuality = AudioQuality.Standard,
            providerContentKey = hash,
            nativeAlbum = nativeIdentity,
        )
        val lite = completed.copy(
            managedDownloadId = liteRequest.stableId,
            requestIdentity = liteRequest,
            songRef = null,
            requestedQuality = AudioQuality.Standard,
            resolvedQuality = AudioQuality.Standard,
            mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 503),
        )
        repository.putCompleted(standard)
        repository.putCompleted(lite)
        controller.reconcileLiveAssets()

        val remote = remoteEntry(searchRef.canonicalId())
        val preferred = vm.preferStandardLocalRenditions(listOf(remote)).single()
        assertEquals(PlaybackQueueSource.ManagedDownload, preferred.source)
        assertNull(preferred.remoteBinding)
        assertEquals(remote.occurrenceId, preferred.occurrenceId)
        val standardBinding = requireNotNull(vm.commentIdentityForManagedPlayback(preferred))
        val standardTarget = requireNotNull(resolveCommentsTarget(preferred, standardBinding))
        assertEquals(KugouBackend.STANDARD, standardTarget.backend)
        assertEquals(CommentSongLocator.MixSongId("501"), standardTarget.locator)
        assertEquals(remote.occurrenceId, standardTarget.occurrenceId)
        assertNull(vm.commentIdentityForManagedPlayback(preferred.copy(
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/external_primary/audio/media/999"),
        )))

        val liteLocal = requireNotNull(completedDownloadLocalTrack(lite)).asPlaybackQueueEntry()
        assertEquals(PlaybackQueueSource.ManagedDownload, liteLocal.source)
        assertNull(liteLocal.remoteBinding)
        val liteBinding = requireNotNull(vm.commentIdentityForManagedPlayback(liteLocal))
        val liteTarget = requireNotNull(resolveCommentsTarget(liteLocal, liteBinding))
        assertEquals(KugouBackend.LITE, liteTarget.backend)
        assertEquals(CommentSongLocator.AlbumAudioId("721"), liteTarget.locator)
        assertNull(vm.commentIdentityForManagedPlayback(liteLocal.copy(song = song("unknown-local"))))
    }

    @Test fun healthyPreferredLookupUsesExactCompletedUriAndRetainsOccurrence() = runBlocking {
        val remote = remoteEntry(ref.canonicalId())
        val result = vm.preferStandardLocalRenditions(listOf(remote)).single()
        assertEquals(remote.occurrenceId, result.occurrenceId)
        assertEquals(PlaybackQueueSource.ManagedDownload, result.source)
        assertEquals(PlaybackSourceContext.LocalMediaLocation("content://media/external_primary/audio/media/501"), result.sourceContext)
        assertEquals(AudioQuality.HighQuality, result.song?.quality)
        assertNull(result.remoteBinding)
        assertEquals(completed, repository.getCompleted(completed.managedDownloadId))
    }

    private fun remoteEntry(id: String): PlaybackQueueEntry {
        val canonical = RemoteCatalogRef.parseCanonicalId(id)
            ?: RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id)
        return PlaybackQueueEntry(song = song(canonical.canonicalId()), source = PlaybackQueueSource.RemoteCatalog,
            remoteBinding = KugouRemoteBinding(KugouBackendProvenance.Known(KugouBackend.STANDARD),
                KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, canonical.nativeId)))
    }
    private fun song(id: String) = Song(id = id, hash = hash, title = id, artist = "Artist", durationMs = 1000,
        album = null, artworkUrl = null, quality = AudioQuality.Standard, playbackAccess = PlaybackAccess.Free)

    private class FailableStateFile : ManagedDownloadStateFile {
        private var payload: String? = null
        var writeFailure: IOException? = null
        override fun read(): String? = payload
        override fun write(payload: String) {
            writeFailure?.let { throw it }
            this.payload = payload
        }
    }

    private class InspectableAssets : ManagedDownloadMediaStoreGateway {
        var inspection: MediaStoreAssetInspection = MediaStoreAssetInspection.Present(8, false)
        var onDelete: (() -> MediaStoreDeleteResult)? = null
        override fun inspect(assetKey: MediaStoreAssetKey) = inspection
        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult = onDelete?.invoke() ?: error("No delete authorized")
        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>) = 0
        override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket = error("No publish authorized")
        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long = error("No publish authorized")
        override fun finalize(ticket: MediaStorePublicationTicket): Int = error("No publish authorized")
    }

    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun setField(target: Any, name: String, value: Any) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
}
