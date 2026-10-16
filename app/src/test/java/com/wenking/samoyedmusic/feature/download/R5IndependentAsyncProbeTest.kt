package com.wenking.samoyedmusic.feature.download

import android.app.Application
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.feature.player.CanonicalMiniPlayer
import com.wenking.samoyedmusic.resolvePreferredOrOriginal
import com.wenking.samoyedmusic.playback.PlaybackQueueDiagnosticSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

/** R5 independent probes against exact R4 production VM/coordinator/repository.
 * Physical MediaStore inspection and the player facade are bounded HOST substitutions.
 * The ordering harness copies SamoyedMusicApp.kt:893-899 and :877 exactly in behavior;
 * it does not claim to mount the full App Compose tree or connect PlaybackService.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h2000dp")
class R5IndependentAsyncProbeTest {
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
    private var lastDispatched: List<PlaybackQueueEntry>? = null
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


    @Test fun staleAvailableOnFailurePreservesFullOriginalRemoteQueue() = runBlocking {
        val entries = listOf(remoteEntry("first"), remoteEntry(ref.canonicalId()), remoteEntry("third"))
        assets.inspection = MediaStoreAssetInspection.Missing
        stateFile.writeFailure = IOException("storage failure")
        val result = resolvePreferredOrOriginal(entries, vm::preferStandardLocalRenditions)
        assertSame(entries, result)
        assertEquals(ManagedDownloadAvailability.Available, repository.getCompleted(completed.managedDownloadId)?.availability)
        assertTrue(result.all { it.source == PlaybackQueueSource.RemoteCatalog && it.remoteBinding != null })
        player.playQueueEntries(result, 1, PlaybackQueueDiagnosticSource.entries.first())
        assertEquals(entries[1].song?.id, player.state.currentSong?.id)
        assertEquals(entries.map { it.song?.id }, player.state.queueEntries.map { it.song?.id })
    }

    @Test fun reconciliationCancellationEscapesBothOptionalBoundaries() = runBlocking {
        assets.inspection = MediaStoreAssetInspection.Missing
        stateFile.writeFailure = kotlinx.coroutines.CancellationException("cancel reconciliation")
        var dispatched = false
        try {
            val entries = resolvePreferredOrOriginal(listOf(remoteEntry("cancel")), vm::preferStandardLocalRenditions)
            currentCoroutineContext().ensureActive()
            dispatched = true
            player.playQueueEntries(entries, 0)
            fail("Cancellation was swallowed")
        } catch (_: kotlinx.coroutines.CancellationException) { }
        assertFalse(dispatched)
        assertNull(player.state.currentSong)
    }

    @Test fun inspectionUncertaintyDoesNotRetireOrDeleteAsset() = runBlocking {
        assets.inspection = MediaStoreAssetInspection.Unverified("query uncertain")
        val entries = listOf(remoteEntry(ref.canonicalId()))
        assertEquals(entries, vm.preferStandardLocalRenditions(entries))
        assertEquals(ManagedDownloadAvailability.Unverified, repository.getCompleted(completed.managedDownloadId)?.availability)
    }

    @Test fun authoritativeSqUsesResolvedQualityAndRetainsHq() = runBlocking {
        val request = DownloadRequestIdentity(ref, AudioQuality.SuperQuality, hash)
        val sq = completed.copy(managedDownloadId = request.stableId, requestIdentity = request,
            requestedQuality = AudioQuality.SuperQuality, resolvedQuality = AudioQuality.SuperQuality,
            mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 502))
        repository.putCompleted(sq)
        val chosen = vm.preferStandardLocalRenditions(listOf(remoteEntry(ref.canonicalId()))).single()
        assertEquals(AudioQuality.SuperQuality, chosen.song?.quality)
        assertEquals(PlaybackSourceContext.LocalMediaLocation("content://media/external_primary/audio/media/502"), chosen.sourceContext)
        assertEquals(completed, repository.getCompleted(completed.managedDownloadId))
    }

    private fun CoroutineScope.pendingDispatch(gate: PlaybackSelectionGate, entries: List<PlaybackQueueEntry>, release: CompletableDeferred<Unit>): Job {
        val ticket = gate.accept() // Accepted synchronously before launch, as in the root.
        return launch {
            val selected = resolvePreferredOrOriginal(entries) { release.await(); vm.preferStandardLocalRenditions(it) }
            currentCoroutineContext().ensureActive()
            gate.dispatchIfCurrent(ticket) { lastDispatched = selected; player.playQueueEntries(selected, 0) }
        }
    }

    @Test fun asyncBCompletesBeforeAAndRemainsCurrent() = runBlocking {
        val gate = PlaybackSelectionGate()
        val releaseA = CompletableDeferred<Unit>(); val releaseB = CompletableDeferred<Unit>()
        val a = scope.pendingDispatch(gate, listOf(remoteEntry("async-A")), releaseA)
        val b = scope.pendingDispatch(gate, listOf(remoteEntry("async-B")), releaseB)
        assertFalse(a.isCompleted); assertFalse(b.isCompleted)
        releaseB.complete(Unit); b.join()
        val expected = player.state.currentOccurrence?.occurrenceId
        releaseA.complete(Unit); a.join()
        assertEquals(expected, player.state.currentOccurrence?.occurrenceId)
        assertEquals("async-B", RemoteCatalogRef.parseCanonicalId(player.state.currentSong!!.id)?.nativeId)
    }

    @Test fun sameSongDistinctOccurrencesOnlyLatestDispatches() = runBlocking {
        val gate = PlaybackSelectionGate(); val releaseA = CompletableDeferred<Unit>(); val releaseB = CompletableDeferred<Unit>()
        val first = remoteEntry("same"); val second = remoteEntry("same")
        assertNotEquals(first.occurrenceId, second.occurrenceId)
        val a = scope.pendingDispatch(gate, listOf(first), releaseA)
        val b = scope.pendingDispatch(gate, listOf(second), releaseB)
        releaseB.complete(Unit); b.join(); releaseA.complete(Unit); a.join()
        assertEquals(second.occurrenceId, lastDispatched?.single()?.occurrenceId)
    }

    @Test fun currentAsyncSelectionIsNotStrandedByUnrelatedStateOrNoCompetition() = runBlocking {
        val gate = PlaybackSelectionGate(); val release = CompletableDeferred<Unit>(); val entry = remoteEntry("current")
        val job = scope.pendingDispatch(gate, listOf(entry), release)
        controller.reconcileLiveAssets() // Non-playback download state update must not invalidate.
        release.complete(Unit); job.join()
        assertEquals(entry.occurrenceId, lastDispatched?.single()?.occurrenceId)
    }

    @Test fun cancelledPendingRequestCannotFallbackDispatch() = runBlocking {
        val gate = PlaybackSelectionGate(); val release = CompletableDeferred<Unit>()
        val job = scope.pendingDispatch(gate, listOf(remoteEntry("cancelled")), release)
        job.cancel(); release.complete(Unit); job.join()
        assertNull(player.state.currentSong)
    }

    @Test fun supersededOptionalFailureFallbackIsSuppressedAtFinalBoundary() = runBlocking {
        val gate = PlaybackSelectionGate(); val release = CompletableDeferred<Unit>()
        val job = scope.pendingDispatch(gate, listOf(remoteEntry("failed-old")), release)
        val newer = gate.accept(); val songB = song("direct-B")
        gate.dispatchIfCurrent(newer) { player.playQueue(listOf(songB), 0) }
        assets.inspection = MediaStoreAssetInspection.Missing
        stateFile.writeFailure = IOException("late optional failure")
        release.complete(Unit); job.join()
        assertEquals(songB.id, player.state.currentSong?.id)
    }

    @Test fun miniPlayerNextMustInvalidatePendingTypedSelection() = miniPlayerTraversalMustWin(next = true)
    @Test fun miniPlayerPreviousMustInvalidatePendingTypedSelection() = miniPlayerTraversalMustWin(next = false)

    private fun miniPlayerTraversalMustWin(next: Boolean) = runBlocking {
        val oldEntry = remoteEntry("old-typed-A")
        val first = song("queue-B"); val second = song("queue-C")
        val deletionStarted = CompletableDeferred<Unit>(); val releaseDeletion = CountDownLatch(1)
        assets.onDelete = {
            deletionStarted.complete(Unit)
            check(releaseDeletion.await(10, TimeUnit.SECONDS)) { "Controlled deletion release timed out" }
            MediaStoreDeleteResult.Deleted
        }
        val deletion = async(Dispatchers.IO) { controller.coordinator.deleteDownloadIfCurrent(completed) }
        lateinit var uiScope: CoroutineScope; lateinit var older: Job
        val gate = PlaybackSelectionGate()
        compose.setContent {
            uiScope = rememberCoroutineScope()
            KugouConceptTheme {
                // R6 root callback wiring from SamoyedMusicApp.kt:777-790.
                CanonicalMiniPlayer(state = player.state, onOpenFullPlayer = {},
                    onPlayPause = player::togglePlayPause,
                    onPrevious = { gate.accept(); player.playPrevious() },
                    onNext = { gate.accept(); player.playNext() },
                    onRepeat = player::cyclePlaybackMode, onQueue = {})
            }
        }
        try {
            deletionStarted.await()
            compose.runOnIdle {
                player.playQueue(listOf(first, second), if (next) 0 else 1)
                val ticket = gate.accept()
                older = uiScope.launch {
                    val selected = resolvePreferredOrOriginal(listOf(oldEntry), vm::preferStandardLocalRenditions)
                    currentCoroutineContext().ensureActive()
                    gate.dispatchIfCurrent(ticket) { lastDispatched = selected; player.playQueueEntries(selected, 0) }
                }
            }
            assertFalse("Actual VM reconciliation must be waiting on deletion lane", older.isCompleted)
            compose.onNodeWithContentDescription(if (next) "下一首" else "上一首").performClick()
            val expected = if (next) second.id else first.id
            compose.runOnIdle { assertEquals("MiniPlayer traversal must first take effect", expected, player.state.currentSong?.id) }
            releaseDeletion.countDown(); deletion.await()
            compose.waitUntil(10_000) { older.isCompleted }
            compose.runOnIdle {
                assertEquals("Older typed selection must not overwrite a newer actual MiniPlayer click", expected, player.state.currentSong?.id)
            }
        } finally { releaseDeletion.countDown() }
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
        var writeFailure: Exception? = null
        override fun read(): String? = payload
        override fun write(payload: String) {
            writeFailure?.let { throw it }
            this.payload = payload
        }
    }

    private class InspectableAssets : ManagedDownloadMediaStoreGateway {
        var inspection: MediaStoreAssetInspection = MediaStoreAssetInspection.Present(8, false)
        var onDelete: (() -> MediaStoreDeleteResult)? = null
        var onInspect: (() -> Unit)? = null
        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection { onInspect?.invoke(); return inspection }
        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult = onDelete?.invoke() ?: error("No delete authorized")
        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>) = 0
        override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket = error("No publish authorized")
        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long = error("No publish authorized")
        override fun finalize(ticket: MediaStorePublicationTicket): Int = error("No publish authorized")
    }

    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun setField(target: Any, name: String, value: Any) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
}
