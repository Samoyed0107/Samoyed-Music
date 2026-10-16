package com.wenking.samoyedmusic.feature.download

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.download.data.persistence.*
import com.wenking.samoyedmusic.feature.localmusic.*
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.songaction.*
import com.wenking.samoyedmusic.feature.video.*
import com.wenking.samoyedmusic.feature.video.download.*
import com.wenking.samoyedmusic.feature.video.download.library.*
import com.wenking.samoyedmusic.playback.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** R15 narrow independent delta probes. Reuses only R13 owner/disk/asset fixture
 * setup. All action resolution, conversion, confirmation, deletion and CAS operations
 * call committed production functions. No production source is changed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h2000dp")
class R15IndependentDeltaProbeTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val store = ViewModelStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var vm: ProductionDownloadRootViewModel
    private lateinit var controller: ProductionDownloadRootController
    private lateinit var audio: ManagedDownloadRepository
    private lateinit var video: AtomicFileVideoDownloadRepository
    private lateinit var videoOwner: VideoDownloadLibraryOwner
    private lateinit var audioFile: ManagedDownloadStateFile
    private lateinit var videoFile: VideoDownloadStateFile
    private val gateway = FixtureAudioAssets()
    private val executor = ControlledExecutor()
    private val missingVideoIds = mutableSetOf<VideoDownloadOperationId>()
    private val videoInspector = VideoDownloadAssetInspector { completed ->
        if (completed.operationId in missingVideoIds) VideoDownloadAssetAvailability.Missing
        else VideoDownloadAssetAvailability.Available(VideoDownloadCurrentAssetMetadata(
            completed.asset.mediaStoreId, completed.asset.byteSize, "video/mp4", "fixture.mp4"))
    }
    private val hash = "0123456789abcdef0123456789abcdef"
    private var visible by mutableStateOf(true)
    private var player by mutableStateOf(emptyPlaybackControllerState())
    private var played = emptyList<PlaybackQueueEntry>()
    private var playedIndex = -1
    private var toggles = 0
    private var videoClicks = emptyList<VideoDownloadOperationId>()
    private var overflow: SongActionRequest? = null

    @Before fun setupRealOwnersWithBoundedHostPorts() {
        vm = ProductionDownloadRootViewModel(app)
        store.put("r11", vm)
        // Empty startup cannot execute a source request. Wait for its actual IO recovery.
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!vm.isRootReady && System.nanoTime() < deadline) Thread.sleep(5)
        assertTrue("Empty production startup recovered", vm.isRootReady)
        controller = field(vm, "controller") as ProductionDownloadRootController
        val audioText = HostTextFile(File(app.cacheDir, "r11-audio-state.json"))
        val videoText = HostTextFile(File(app.cacheDir, "r11-video-state.json"))
        audioFile = object : ManagedDownloadStateFile {
            override fun read() = audioText.read()
            override fun write(payload: String) = audioText.write(payload)
        }
        videoFile = object : VideoDownloadStateFile {
            override fun read() = videoText.read()
            override fun write(payload: String) = videoText.write(payload)
        }
        audio = AtomicFileManagedDownloadRepository(audioFile)
        setField(vm, "repository", audio)
        setField(controller, "repository", audio)
        setField(controller.coordinator, "repository", audio)
        setField(controller, "executor", executor)
        setField(controller, "scope", scope)
        setField(controller.coordinator, "mediaStore", gateway)
        video = AtomicFileVideoDownloadRepository(videoFile)
        videoOwner = newVideoOwner(video)
    }

    @After fun cleanup() { scope.cancel(); store.clear() }


    @Test fun unchangedPlayerMoreOccurrenceCanDeleteItsExactCompletion() {
        val lite = completeAudio(request("same"), "Lite", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard", 102)
        refresh()
        val p = FakePlayerController(emptyList())
        p.playQueueEntries(listOf(completedDownloadLocalTrack(standard)!!.asPlaybackQueueEntry(),
            completedDownloadLocalTrack(lite)!!.asPlaybackQueueEntry()), 0)
        val opened = requireNotNull(com.wenking.samoyedmusic.resolvePlayerMoreRequest(
            p.state, vm, emptyList<LocalExternalTrack>(), SongOverflowAnchor(0, 0, 1, 1), currentPlayerState = { p.state }))
        val resolved = com.wenking.samoyedmusic.resolvePlayerMoreDownload(opened, vm::resolve)
        var confirm: (() -> Unit)? = null
        dispatchSongAction(playerMoreActionsFor(resolved).single { it.id == SongActionId.DeleteDownload },
            resolved, confirmationHandlers { confirm = it })
        requireNotNull(confirm).invoke()
        compose.waitUntil(10_000) { audio.getCompleted(standard.managedDownloadId) == null }
        assertEquals(listOf(standard.mediaStoreAssetKey), gateway.deleted)
        assertEquals(lite, audio.getCompleted(lite.managedDownloadId))
    }

    @Test fun changedPlayingOccurrenceAfterOpeningMoreMustRejectOldDestructiveAction() {
        assertChangedOccurrenceCannotDelete(changeAfterConfirmation = false)
    }

    @Test fun changedPlayingOccurrenceWhileConfirmationPendingMustRejectOldDestructiveAction() {
        assertChangedOccurrenceCannotDelete(changeAfterConfirmation = true)
    }

    private fun assertChangedOccurrenceCannotDelete(changeAfterConfirmation: Boolean) {
        val lite = completeAudio(request("same"), "Lite", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard", 102)
        refresh()
        val p = FakePlayerController(emptyList())
        val entries = listOf(completedDownloadLocalTrack(standard)!!.asPlaybackQueueEntry(),
            completedDownloadLocalTrack(lite)!!.asPlaybackQueueEntry())
        p.playQueueEntries(entries, 0)
        val openedAt = p.state.currentOccurrence!!.occurrenceId
        val opened = requireNotNull(com.wenking.samoyedmusic.resolvePlayerMoreRequest(
            p.state, vm, emptyList<LocalExternalTrack>(), SongOverflowAnchor(0, 0, 1, 1), currentPlayerState = { p.state }))
        if (!changeAfterConfirmation) p.playQueueIndex(1)
        // Same re-resolution used by SamoyedMusicApp's retained Player More request.
        val resolved = com.wenking.samoyedmusic.resolvePlayerMoreDownload(opened, vm::resolve)
        var confirm: (() -> Unit)? = null
        val delete = playerMoreActionsFor(resolved).singleOrNull { it.id == SongActionId.DeleteDownload }
        if (delete != null) dispatchSongAction(delete, resolved, confirmationHandlers { confirm = it })
        if (changeAfterConfirmation) p.playQueueIndex(1)
        assertNotEquals(openedAt, p.state.currentOccurrence!!.occurrenceId)
        assertEquals(entries[1].sourceContext, p.state.currentOccurrence!!.sourceContext)
        confirm?.invoke()
        compose.waitForIdle()
        println("R15 D2-G afterConfirmation=$changeAfterConfirmation opened=$openedAt current=${p.state.currentOccurrence!!.occurrenceId} selected=${resolved.selectedLocalLocation} deleteVisible=${delete != null} deleted=${gateway.deleted} oldRemaining=${audio.getCompleted(standard.managedDownloadId)} currentRemaining=${audio.getCompleted(lite.managedDownloadId)}")
        assertTrue("R15 D2-G: changing the playing occurrence must reject the stale Player More destructive action", gateway.deleted.isEmpty())
        assertEquals(standard, audio.getCompleted(standard.managedDownloadId))
        assertEquals(lite, audio.getCompleted(lite.managedDownloadId))
    }

    @Test fun atomicProductionRepositoryPreservesReplacementWrittenInsidePhysicalDelete(): Unit = runBlocking {
        val old = completeAudio(request("same", KugouBackend.STANDARD), "Old", 102)
        val replacement = old.copy(mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 104), completedAtEpochMillis = 4)
        gateway.onDelete = { key ->
            assertEquals(old.mediaStoreAssetKey, key)
            // Uses real validating atomic repository, not interface default/FakeRepository.
            audio.putCompleted(replacement)
        }
        val result = controller.coordinator.deleteDownloadIfCurrent(old)
        assertEquals(ManagedDownloadDeleteResult.NotFound, result)
        assertEquals(listOf(old.mediaStoreAssetKey), gateway.deleted)
        assertEquals(replacement, audio.getCompleted(old.managedDownloadId))
        assertEquals(replacement, AtomicFileManagedDownloadRepository(audioFile).getCompleted(old.managedDownloadId))
        assertEquals(ManagedDownloadDeleteResult.NotFound, controller.coordinator.deleteDownloadIfCurrent(old))
        assertEquals(1, gateway.deleted.size)
    }

    private fun confirmationHandlers(capture: (() -> Unit) -> Unit) = SongActionHandlers(
        onPlayNext = { error("Unexpected play next") }, onToggleFavorite = { error("Unexpected favorite") },
        onAddToPlaylist = { error("Unexpected playlist") }, onDownload = { error("Unexpected download") },
        onShare = { error("Unexpected share") }, onShowInformation = { error("Unexpected info") },
        onConfirmationRequired = { _, callback -> capture(callback) })


    private fun render() {
        compose.setContent { KugouConceptTheme { if (visible) LocalDownloadScreen(
            playerState = player, onBack = {}, onPlayQueue = { _, _ -> error("Legacy audio route") },
            onQueueNext = {}, onPlayPause = { toggles++ },
            onSongActionRequest = { overflow = vm.resolve(it) },
            externalLibrary = Stage1ExternalLocalLibraryState(), downloadLibrary = vm,
            downloadedVideoLibraryState = videoOwner.state, mediaPermissionGranted = true,
            onPlayQueueEntries = { entries, index -> played = entries; playedIndex = index },
            onDownloadedVideoClick = { videoClicks = videoClicks + it },
        ) } }
    }
    private fun openVideos() { compose.onAllNodesWithText("视频").onFirst().performClick() }
    private fun refresh() = runBlocking { controller.reconcileLiveAssets(); videoOwner.refresh() }
    private fun newVideoOwner(repo: VideoDownloadRepository) = VideoDownloadLibraryOwner(
        RepositoryVideoDownloadLibraryRuntime(repo), VideoDownloadLibraryProjector(videoInspector), ioDispatcher = Dispatchers.Unconfined)
    private fun request(id: String, backend: KugouBackend = KugouBackend.LITE) = DownloadRequestIdentity(
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id), AudioQuality.Standard, hash,
        backendProvenance = KugouBackendProvenance.Known(backend))
    private fun nativeRequest() = DownloadRequestIdentity(null, AudioQuality.Standard, hash, ProviderNativeAlbumDownloadIdentity(41, 52, 63))
    private fun metadata(title: String) = ManagedDownloadPresentationMetadata(title, "Artist", "Album", null, 1000)
    private fun partial(req: DownloadRequestIdentity) = DownloadPartialDescriptor(req, hash, AudioQuality.Standard,
        AudioQuality.Standard, DownloadContainerFamily.Mp3, "mp3", 8, 4)
    private fun attempt(req: DownloadRequestIdentity, title: String, phase: ManagedDownloadAttemptPhase) = ManagedDownloadAttempt(
        req.stableId, req, metadata(title), File(app.cacheDir, "${title.hashCode()}.part").absolutePath, phase,
        resolvedQuality = AudioQuality.Standard, expectedFileSize = 8, partialDescriptor = partial(req), updatedAtEpochMillis = 1)
    private fun completeAudio(req: DownloadRequestIdentity, title: String, mediaId: Long): CompletedDownload = CompletedDownload(
        req.stableId, req, req.songRef, AudioQuality.Standard, AudioQuality.Standard, hash, DownloadContainerFamily.Mp3,
        "mp3", "audio/mpeg", MediaStoreAssetKey("external_primary", mediaId), 8, 2, metadata(title), ManagedDownloadAvailability.Available
    ).also(audio::putCompleted)
    private fun videoIdentity(id: String) = VideoDownloadIdentity(
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, id),
        VideoDownloadRenditionIdentity(RemoteCatalogProvider.Kugou, "AVC_H264", "hd", 1280, 720, 1_000_000, 12,
            "fixture-hd-hash", "mp4", KugouBackend.LITE, "fixture-search-hash"), 12)
    private fun videoAttempt(id: String, title: String, bytes: Long, total: Long): VideoDownloadAttempt {
        val identity = videoIdentity(id)
        return VideoDownloadAttempt(VideoDownloadOperationId("vdo_r11_${id.padEnd(16, '0')}"), identity.managedVideoDownloadId,
            identity, VideoDownloadPresentation(title, 1000), File(app.cacheDir, "$id.part").absolutePath,
            VideoDownloadAttemptPhase.TransferInProgress, partial = VideoDownloadPartialDescriptor(identity, total, bytes), updatedAtEpochMillis = 1)
    }
    private fun completeVideo(id: String, title: String, mediaId: Long): CompletedVideoDownload {
        val identity = videoIdentity(id)
        val operation = VideoDownloadOperationId("vdo_r11_${id.padEnd(16, '0')}")
        val attempt = VideoDownloadAttempt(operation, identity.managedVideoDownloadId, identity, VideoDownloadPresentation(title, 1000),
            File(app.cacheDir, "$id.part").absolutePath, VideoDownloadAttemptPhase.Ready, updatedAtEpochMillis = 1)
        video.putAttempt(attempt)
        val completed = CompletedVideoDownload(operation, identity.managedVideoDownloadId, identity, attempt.presentation,
            VideoPublishedAsset("external_primary", mediaId, "content://media/external_primary/video/media/$mediaId", 12), 2)
        video.commitCompleted(identity.managedVideoDownloadId, completed)
        return completed
    }
    private class FixtureAudioAssets : ManagedDownloadMediaStoreGateway {
        val missing = mutableSetOf<MediaStoreAssetKey>()
        val unverified = mutableSetOf<MediaStoreAssetKey>()
        val deleted = mutableListOf<MediaStoreAssetKey>()
        var onDelete: ((MediaStoreAssetKey) -> Unit)? = null
        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection =
            if (assetKey in missing) MediaStoreAssetInspection.Missing else if (assetKey in unverified) MediaStoreAssetInspection.Unverified("HOST inspection uncertainty") else MediaStoreAssetInspection.Present(8, false)
        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult { deleted += assetKey; onDelete?.invoke(assetKey); missing += assetKey; return MediaStoreDeleteResult.Deleted }
        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>) = 0
        override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket = error("No publication in these probes")
        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long = error("No publication")
        override fun finalize(ticket: MediaStorePublicationTicket): Int = error("No publication")
    }
    private class HostTextFile(private val path: File) {
        fun read(): String? = if (path.exists()) path.readText(Charsets.UTF_8) else null
        fun write(payload: String) {
            val next = File(path.parentFile, path.name + ".next")
            next.writeText(payload, Charsets.UTF_8)
            Files.move(next.toPath(), path.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    }
    private inner class ControlledExecutor : DownloadAttemptExecutor {
        val started = mutableListOf<DownloadRequestIdentity>()
        private val running = mutableMapOf<DownloadRequestIdentity, Pair<CompletableDeferred<DownloadTransferAttemptResult>, DownloadTransferState>>()
        override suspend fun execute(request: DownloadRequestIdentity, partialFile: File, recordedPartial: DownloadPartialDescriptor?, onProgress: (DownloadTransferState) -> Unit): DownloadTransferAttemptResult {
            partialFile.parentFile!!.mkdirs(); partialFile.writeBytes(ByteArray(4))
            val state = DownloadTransferState(request, DownloadTransferPhase.Downloading, 4, 8, partial(request))
            val done = CompletableDeferred<DownloadTransferAttemptResult>()
            running[request] = done to state; started += request; onProgress(state)
            return done.await()
        }
        override fun pause(request: DownloadRequestIdentity, partialFile: File): Boolean {
            val (done, state) = running[request] ?: return false
            return done.complete(DownloadTransferAttemptResult.Transfer(DownloadTransferResult.Paused(state.copy(phase = DownloadTransferPhase.Paused))))
        }
        override fun cancel(request: DownloadRequestIdentity, partialFile: File) = false
    }
    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun setField(target: Any, name: String, value: Any) { target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value) }
}
