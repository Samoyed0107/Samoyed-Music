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

/** R13 independent probes. Fixture ports reused from the preserved R11 probe. Real screen, ViewModel, controller, coordinator, atomic
 * repositories, codecs and video library owner. Reflection replaces transfer/publisher/scope
 * and state-file IO ports. Windows File.renameTo cannot replace an existing destination as
 * Android AtomicFile expects; HOST NIO file ports emulate atomic replacement on real disk.
 * No production admission, lifecycle, codec, owner or projection behavior is copied.
 * The three safety expectations at the end deliberately remain failing when defective.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h2000dp")
class R13IndependentBoundaryProbeTest {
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

    @Test fun actualStandardOverflowConfirmationDeletesOnlySelectedAudioAndIsIdempotent() {
        val lite = completeAudio(request("same"), "Lite", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard", 102)
        val mv = completeVideo("same", "MV", 102)
        refresh(); render(); compose.onNodeWithText("下载").performClick()
        compose.onNodeWithContentDescription("Standard的更多操作").performClick()
        val resolved = requireNotNull(overflow)
        var confirmation: (() -> Unit)? = null
        val delete = songActionsFor(resolved, false).single { it.id == SongActionId.DeleteDownload }
        dispatchSongAction(delete, resolved, confirmationHandlers { confirmation = it })
        requireNotNull(confirmation).invoke()
        compose.waitUntil(10_000) { audio.getCompleted(standard.managedDownloadId) == null }
        requireNotNull(confirmation).invoke()
        compose.waitForIdle()
        assertEquals(listOf(standard.mediaStoreAssetKey), gateway.deleted)
        assertEquals(lite, audio.getCompleted(lite.managedDownloadId))
        assertEquals(mv, video.getCompleted(mv.managedVideoDownloadId))
        compose.onNodeWithText("Standard").assertDoesNotExist()
        compose.onNodeWithText("Lite").assertExists()
    }

    @Test fun selectedManagedIdWithWrongUriAndTrulySongOnlyLocalActionFailClosed() {
        val lite = completeAudio(request("same"), "Lite", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard", 102)
        refresh()
        val action = localTrackSongActionRequest(completedDownloadLocalTrack(lite)!!, SongActionContext.DownloadCollection)
        val wrong = action.copy(selectedLocalLocation = completedDownloadLocalTrack(standard)!!.localLocation)
        assertEquals(SongDownloadState.Unsupported, vm.resolve(wrong).capabilities.downloadState)
        val songOnly = action.copy(managedDownloadId = null, selectedLocalLocation = null, playbackEntry = null)
        assertEquals(SongDownloadState.Unsupported, vm.resolve(songOnly).capabilities.downloadState)
        assertTrue(gateway.deleted.isEmpty())
    }

    @Test fun staleRenderedRowUriCannotResolveToNewCompletion() {
        val req = request("same")
        val old = completeAudio(req, "Old", 101)
        refresh()
        val oldRowAction = localTrackSongActionRequest(completedDownloadLocalTrack(old)!!, SongActionContext.DownloadCollection)
        val replacement = completeAudio(req, "New", 103)
        refresh()
        assertEquals(SongDownloadState.Unsupported, vm.resolve(oldRowAction).capabilities.downloadState)
        assertEquals(replacement, audio.getCompleted(req.stableId))
        assertTrue(gateway.deleted.isEmpty())
    }

    @Test fun queuedExactLocalDeletionRechecksBeforeCoroutineExecutes() {
        val req = request("same")
        val old = completeAudio(req, "Old", 101)
        refresh()
        val resolved = vm.resolve(localTrackSongActionRequest(completedDownloadLocalTrack(old)!!, SongActionContext.DownloadCollection))
        val pending = mutableListOf<Runnable>()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { pending += block }
        }
        val queuedScope = CoroutineScope(SupervisorJob() + dispatcher)
        setField(controller, "scope", queuedScope)
        (resolved.capabilities.downloadState as SongDownloadState.CompletedManaged).onDeleteConfirmed()
        assertEquals(1, pending.size)
        val replacement = completeAudio(req, "New", 103)
        pending.removeAt(0).run()
        assertTrue(gateway.deleted.isEmpty())
        assertEquals(replacement, audio.getCompleted(req.stableId))
        queuedScope.cancel()
    }

    @Test fun staleRemoteCatalogDeleteConfirmationMustNotDeleteReplacementCompletion() {
        val req = request("same", KugouBackend.STANDARD)
        val old = completeAudio(req, "Old Standard", 102)
        refresh()
        val song = completedDownloadLocalTrack(old)!!.song
        val resolved = vm.resolve(remoteSongActionRequest(song, SongActionContext.RemoteCatalog))
        var confirmation: (() -> Unit)? = null
        val delete = songActionsFor(resolved, false).single { it.id == SongActionId.DeleteDownload }
        dispatchSongAction(delete, resolved, confirmationHandlers { confirmation = it })
        // Legal replacement sequence: external loss, authoritative reconciliation, then a
        // new publication of the same backend/hash/quality with a different MediaStore row.
        gateway.missing += old.mediaStoreAssetKey
        refresh()
        assertEquals(ManagedDownloadAvailability.Missing, audio.getCompleted(req.stableId)!!.availability)
        val replacement = completeAudio(req, "New Standard", 104)
        refresh()
        requireNotNull(confirmation).invoke()
        compose.waitForIdle()
        println("R13 stale remote selected=${old.mediaStoreAssetKey}; replacement=${replacement.mediaStoreAssetKey}; deleted=${gateway.deleted}; remaining=${audio.getCompleted(req.stableId)}")
        assertTrue("An old remote delete confirmation must not delete the newly published asset", gateway.deleted.isEmpty())
        assertEquals(replacement, audio.getCompleted(req.stableId))
    }

    @Test fun playerMoreProductionRoundTripMustRetainExactCurrentManagedDeletionAuthority() {
        val lite = completeAudio(request("same"), "Lite", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard", 102)
        refresh()
        val current = completedDownloadLocalTrack(standard)!!.asPlaybackQueueEntry()
        player = emptyPlaybackControllerState().copy(queueEntries = listOf(current), currentQueueIndex = 0,
            queueProjection = listOf(requireNotNull(current.song)), isPlaying = true)
        val pending = requireNotNull(com.wenking.samoyedmusic.resolvePlayerMoreRequest(
            player, vm, Stage1ExternalLocalLibraryState(), SongOverflowAnchor(0, 0, 1, 1),
            onRemoveImportedExternal = { false }))
        val final = com.wenking.samoyedmusic.resolvePlayerMoreDownload(pending, vm::resolve)
        println("R13 player More current=${current.sourceContext}; pending=${pending.playbackEntry?.sourceContext}; final=${final.capabilities.downloadState}; lite=${lite.mediaStoreAssetKey}")
        assertEquals("Player More must resolve the current local URI", current.sourceContext, final.playbackEntry?.sourceContext)
        assertTrue("Exact completed player occurrence must retain safe DeleteDownload", final.capabilities.downloadState is SongDownloadState.CompletedManaged)
    }

    @Test fun sameSongDifferentQualityLocalRowSelectsItsExactUriWithoutSourceResolution() {
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard", 102)
        val hqReq = DownloadRequestIdentity(standard.songRef, AudioQuality.HighQuality, hash,
            backendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD))
        val hq = standard.copy(managedDownloadId = hqReq.stableId, requestIdentity = hqReq,
            requestedQuality = AudioQuality.HighQuality, resolvedQuality = AudioQuality.HighQuality,
            mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 105), presentation = metadata("HQ"))
        audio.putCompleted(hq)
        refresh()
        val current = completedDownloadLocalTrack(standard)!!.asPlaybackQueueEntry()
        player = emptyPlaybackControllerState().copy(queueEntries = listOf(current), currentQueueIndex = 0,
            queueProjection = listOf(requireNotNull(current.song)), isPlaying = true)
        render(); compose.onNodeWithText("下载").performClick(); compose.onNodeWithText("HQ").performClick()
        assertEquals(0, toggles)
        assertEquals("content://media/external_primary/audio/media/105", (played[playedIndex].sourceContext as PlaybackSourceContext.LocalMediaLocation).location)
        val ready = runBlocking { vm.prepareLocalPlayback(played, playedIndex) } as ManagedLocalPlaybackPreparation.Ready
        assertEquals(played[playedIndex].occurrenceId, ready.entries[ready.startIndex].occurrenceId)
        assertTrue(executor.started.isEmpty())
    }

    @Test fun duplicateSongQueuePositionsRetainDistinctOccurrencesAndExactSelectedIndex(): Unit = runBlocking {
        val asset = completeAudio(request("same"), "Lite", 101)
        refresh()
        val first = completedDownloadLocalTrack(asset)!!.asPlaybackQueueEntry()
        val second = completedDownloadLocalTrack(asset)!!.asPlaybackQueueEntry()
        assertNotEquals(first.occurrenceId, second.occurrenceId)
        val ready = vm.prepareLocalPlayback(listOf(first, second), 1) as ManagedLocalPlaybackPreparation.Ready
        assertEquals(listOf(first, second), ready.entries)
        assertEquals(1, ready.startIndex)
        assertTrue(executor.started.isEmpty())
    }

    @Test fun missingStandardCannotBorrowLiteAndExplicitLiteRemainsExactReady(): Unit = runBlocking {
        val lite = completeAudio(request("same"), "Lite", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard", 102)
        refresh()
        val stale = completedDownloadLocalTrack(standard)!!.asPlaybackQueueEntry()
        val good = completedDownloadLocalTrack(lite)!!.asPlaybackQueueEntry()
        gateway.missing += standard.mediaStoreAssetKey
        assertEquals(ManagedLocalPlaybackPreparation.MissingSelectedAsset, vm.prepareLocalPlayback(listOf(good, stale), 1))
        val ready = vm.prepareLocalPlayback(listOf(stale, good), 1) as ManagedLocalPlaybackPreparation.Ready
        assertEquals(listOf(good), ready.entries)
        assertEquals(0, ready.startIndex)
        assertEquals(lite, audio.getCompleted(lite.managedDownloadId))
        assertTrue(executor.started.isEmpty())
    }

    @Test fun absentSelectedDurableAssetCannotBorrowSameSongCompletion(): Unit = runBlocking {
        val lite = completeAudio(request("same"), "Lite", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard", 102)
        refresh()
        val stale = completedDownloadLocalTrack(lite)!!.asPlaybackQueueEntry()
        audio.removeCompleted(lite.managedDownloadId)
        assertEquals(ManagedLocalPlaybackPreparation.MissingSelectedAsset, vm.prepareLocalPlayback(listOf(stale), 0))
        assertEquals(standard, audio.getCompleted(standard.managedDownloadId))
        assertTrue(gateway.deleted.isEmpty())
    }

    @Test fun uncertainFileInspectionRetainsUnverifiedWithoutMissingRetirement(): Unit = runBlocking {
        val lite = completeAudio(request("same"), "Lite", 101)
        refresh()
        val stale = completedDownloadLocalTrack(lite)!!.asPlaybackQueueEntry()
        gateway.unverified += lite.mediaStoreAssetKey
        val result = vm.prepareLocalPlayback(listOf(stale), 0)
        println("R13 uncertain selected preflight=$result")
        assertEquals(ManagedDownloadAvailability.Unverified, audio.getCompleted(lite.managedDownloadId)!!.availability)
        assertFalse(vm.downloadedTracks.single().isPlayable)
        assertTrue(gateway.deleted.isEmpty())
        assertTrue(executor.started.isEmpty())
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
        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection =
            if (assetKey in missing) MediaStoreAssetInspection.Missing else if (assetKey in unverified) MediaStoreAssetInspection.Unverified("HOST inspection uncertainty") else MediaStoreAssetInspection.Present(8, false)
        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult { deleted += assetKey; missing += assetKey; return MediaStoreDeleteResult.Deleted }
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
