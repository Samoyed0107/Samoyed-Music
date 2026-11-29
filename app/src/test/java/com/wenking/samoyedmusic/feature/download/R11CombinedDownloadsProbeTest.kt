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

/** Independent exact-R10B probes. Real screen, ViewModel, controller, coordinator, atomic
 * repositories, codecs and video library owner. Reflection replaces transfer/publisher/scope
 * and state-file IO ports. Windows File.renameTo cannot replace an existing destination as
 * Android AtomicFile expects; HOST NIO file ports emulate atomic replacement on real disk.
 * No production admission, lifecycle, codec, owner or projection behavior is copied.
 * The three safety expectations at the end deliberately remain failing when defective.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h2000dp")
class R11CombinedDownloadsProbeTest {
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
        // These R10B coordinator/UI probes replace the transfer executor and have no account
        // or Provider source fixture. Use the existing port override explicitly; authenticated
        // production admission/guard coverage lives in the R37 factory integration tests.
        vm = ProductionDownloadRootViewModel(app, preparationPort = UnsupportedVipPreparationPort)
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

    @Test fun simultaneousSixRecordsRenderInActualSharedScreenAndSurviveCategoryAndNavigationChanges() {
        val search = attempt(request("search"), "Search downloading", ManagedDownloadAttemptPhase.TransferInProgress)
        val album = attempt(nativeRequest(), "Album paused", ManagedDownloadAttemptPhase.Paused)
        val failed = attempt(request("retry"), "Retryable failed", ManagedDownloadAttemptPhase.FailedTransfer)
        audio.putAttempt(search); audio.putAttempt(album); audio.putAttempt(failed)
        completeAudio(request("playlist"), "Playlist completed", 101)
        completeAudio(request("history", KugouBackend.STANDARD), "Standard historical", 102)
        completeVideo("mv-complete", "MV completed", 101)
        refresh()
        val beforeAudio = audio.loadState()
        val beforeVideo = video.loadState()
        render()
        compose.onNodeWithText("下载").performClick()
        listOf("Search downloading", "Album paused", "Retryable failed", "Playlist completed", "Standard historical", "已暂停", "下载失败", "下载中 3 首").forEach {
            compose.onNodeWithText(it).assertExists()
        }
        compose.onAllNodesWithText("50%").assertCountEquals(3)
        compose.onNodeWithText("MV completed").assertDoesNotExist()
        openVideos()
        compose.onNodeWithText("MV completed").assertExists()
        compose.onNodeWithText("1个视频").assertExists()
        compose.onNodeWithText("Search downloading").assertDoesNotExist()
        compose.onAllNodesWithText("歌曲").onFirst().performClick()
        compose.onNodeWithText("Playlist completed").assertExists()
        assertEquals(beforeAudio, audio.loadState()); assertEquals(beforeVideo, video.loadState())
        compose.runOnIdle { visible = false }
        compose.runOnIdle { visible = true }
        compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("Album paused").assertExists()
        openVideos()
        compose.onNodeWithText("MV completed").assertExists()
        assertEquals(beforeAudio, audio.loadState()); assertEquals(beforeVideo, video.loadState())
    }

    @Test fun realAudioOwnerPauseResumeRetryAndVideoProgressCoexistWithoutCrossTaskMutation() {
        val search = attempt(request("search"), "Search active", ManagedDownloadAttemptPhase.Paused)
        val album = attempt(nativeRequest(), "Album paused", ManagedDownloadAttemptPhase.Paused)
        val failed = attempt(request("retry"), "Retryable failed", ManagedDownloadAttemptPhase.FailedTransfer)
        audio.putAttempt(search); audio.putAttempt(album); audio.putAttempt(failed)
        val mv = videoAttempt("mv-active", "MV active", 3, 12)
        video.putAttempt(mv)
        refresh()
        assertTrue(vm.performActiveDownloadAction(search.managedDownloadId, ManagedDownloadActiveAction.Resume))
        compose.waitUntil(10_000) { vm.activeDownloads.any { it.managedDownloadId == search.managedDownloadId && it.phase == ManagedDownloadActivePhase.Transferring } }
        render()
        compose.onNodeWithText("下载").performClick()
        compose.onAllNodesWithText("50%").assertCountEquals(3)
        compose.onNodeWithContentDescription("暂停").performClick()
        compose.waitUntil(10_000) { audio.getAttempt(search.managedDownloadId)?.phase == ManagedDownloadAttemptPhase.Paused }
        assertEquals(album, audio.getAttempt(album.managedDownloadId))
        assertEquals(mv, video.getAttempt(mv.managedVideoDownloadId))
        compose.onAllNodesWithContentDescription("继续").onFirst().performClick()
        compose.waitUntil(10_000) { executor.started.count { it == search.requestIdentity } == 2 }
        // Retry through the real Compose button; only this exact failed request executes.
        compose.onNodeWithContentDescription("重试").performClick()
        compose.waitUntil(10_000) { failed.requestIdentity in executor.started }
        assertEquals(setOf(search.requestIdentity, failed.requestIdentity), executor.started.toSet())
        openVideos()
        compose.onNodeWithText("3 B / 12 B").assertExists()
        val beforeAudio = audio.loadState()
        video.putAttempt(mv.copy(partial = VideoDownloadPartialDescriptor(mv.identity, 12, 9)))
        runBlocking { videoOwner.refresh() }
        compose.onNodeWithText("9 B / 12 B").assertExists()
        assertEquals(beforeAudio, audio.loadState())
    }

    @Test fun bothAtomicRepositoriesAndNewOwnersReconstructTogether(): Unit = runBlocking {
        audio.putAttempt(attempt(nativeRequest(), "Album paused", ManagedDownloadAttemptPhase.Paused))
        audio.putAttempt(attempt(request("retry"), "Retryable failed", ManagedDownloadAttemptPhase.FailedTransfer))
        completeAudio(request("playlist"), "Playlist completed", 101)
        completeVideo("mv-complete", "MV completed", 101)
        refresh()
        val reopenedAudio = AtomicFileManagedDownloadRepository(audioFile)
        val reopenedVideo = AtomicFileVideoDownloadRepository(videoFile)
        assertEquals(audio.loadState(), reopenedAudio.loadState())
        assertEquals(video.loadState(), reopenedVideo.loadState())
        val restored = ProductionDownloadRootController(reopenedAudio,
            ManagedDownloadCoordinator(reopenedAudio, gateway), executor, scope,
            { File(app.cacheDir, "restored.part") }, { 200L })
        restored.recoverStartup()
        val restoredVideoOwner = newVideoOwner(reopenedVideo)
        restoredVideoOwner.refresh()
        assertEquals(vm.rootState.durableState, restored.state.durableState)
        assertEquals(videoOwner.state, restoredVideoOwner.state)
        // Rebind the actual ViewModel's state/controller to newly constructed production owners.
        setField(vm, "controller", restored)
        setField(vm, "rootState$" + "delegate", mutableStateOf(restored.state))
        videoOwner = restoredVideoOwner
        render()
        compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("Album paused").assertExists()
        compose.onNodeWithText("Playlist completed").assertExists()
        openVideos(); compose.onNodeWithText("MV completed").assertExists()
    }

    @Test fun missingMvRetirementPreservesAudioAndConvergesInBothCategories() {
        val a = completeAudio(request("playlist"), "Valid audio", 101)
        val v = completeVideo("mv-missing", "Missing MV", 101)
        refresh(); render()
        compose.onNodeWithText("下载").performClick(); openVideos()
        compose.onNodeWithText("Missing MV").assertExists()
        missingVideoIds += v.operationId
        runBlocking { videoOwner.refresh() }
        compose.onNodeWithText("Missing MV").assertDoesNotExist()
        assertNull(video.getCompleted(v.managedVideoDownloadId))
        assertEquals(a, audio.getCompleted(a.managedDownloadId))
        compose.onAllNodesWithText("歌曲").onFirst().performClick()
        compose.onNodeWithText("Valid audio").assertExists()
        openVideos(); compose.onNodeWithText("Missing MV").assertDoesNotExist()
    }

    @Test fun missingAudioReconciliationPreservesMvAndDoesNotResurrectOnNavigation() {
        val a = completeAudio(request("playlist"), "Missing audio", 101)
        val v = completeVideo("mv-valid", "Valid MV", 101)
        refresh(); render(); compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("Missing audio").assertExists()
        gateway.missing += a.mediaStoreAssetKey
        runBlocking { controller.reconcileLiveAssets() }
        compose.onNodeWithText("Missing audio").assertDoesNotExist()
        assertEquals(ManagedDownloadAvailability.Missing, audio.getCompleted(a.managedDownloadId)!!.availability)
        assertEquals(v, video.getCompleted(v.managedVideoDownloadId))
        openVideos(); compose.onNodeWithText("Valid MV").assertExists()
        compose.onAllNodesWithText("歌曲").onFirst().performClick()
        compose.onNodeWithText("Missing audio").assertDoesNotExist()
    }

    @Test fun exactBulkAudioDeletionPreservesOtherBackendAndVideoWithSameMediaStoreNumericId() = runBlocking {
        val lite = completeAudio(request("same"), "Lite", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard", 102)
        val mv = completeVideo("same", "MV", 101)
        refresh()
        val selected = vm.downloadedTracks.single { it.managedDownloadId == lite.managedDownloadId }
        val result = vm.deleteTracks(listOf(selected.id))
        assertEquals(1, result.deletedCount)
        assertNull(audio.getCompleted(lite.managedDownloadId))
        assertEquals(standard, audio.getCompleted(standard.managedDownloadId))
        assertEquals(mv, video.getCompleted(mv.managedVideoDownloadId))
        assertEquals(listOf(lite.mediaStoreAssetKey), gateway.deleted)
    }

    @Test fun completedAudioAndMvClicksUseExactLocalPlaybackBoundaries() {
        val a = completeAudio(request("playlist"), "Audio local", 101)
        val native = completeAudio(nativeRequest(), "Album local", 102)
        val v = completeVideo("mv", "Video local", 101)
        refresh(); render(); compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("Audio local").performClick()
        val selected = played[playedIndex]
        assertEquals(PlaybackQueueSource.ManagedDownload, selected.source)
        assertEquals("content://media/external_primary/audio/media/101", (selected.sourceContext as PlaybackSourceContext.LocalMediaLocation).location)
        val preparation = runBlocking { vm.prepareLocalPlayback(played, playedIndex) }
        assertTrue(preparation is ManagedLocalPlaybackPreparation.Ready)
        val adaptation = Media3PlaybackSourceAdapter().describe(selected) as MediaItemAdaptation.Available
        assertEquals("content://media/external_primary/audio/media/101", adaptation.descriptor.uri)
        compose.onNodeWithText("Album local").performClick()
        val nativeEntry = played[playedIndex]
        assertEquals(native.requestIdentity.sourceKey, nativeEntry.song!!.id)
        assertEquals("content://media/external_primary/audio/media/102", (nativeEntry.sourceContext as PlaybackSourceContext.LocalMediaLocation).location)
        assertTrue(runBlocking { vm.prepareLocalPlayback(played, playedIndex) } is ManagedLocalPlaybackPreparation.Ready)
        openVideos()
        compose.onNodeWithTag("downloaded_video_card:${v.operationId.value}").performClick()
        assertEquals(listOf(v.operationId), videoClicks)
        val localVideo = DownloadedVideoPlaybackRuntime(video, videoInspector).resolve(v.operationId) as DownloadedVideoPlaybackResolution.Ready
        assertEquals(v.asset.contentUri, localVideo.source.contentUri)
        assertEquals(a.requestIdentity.sourceKey, selected.song!!.id)
        assertEquals(0, toggles)
    }

    @Test fun searchAndPlaylistCanonicalAdmissionDeduplicatesInRealCoordinatorWhileStandardRemainsIndependent(): Unit = runBlocking {
        val req = request("123")
        val song = Song(req.sourceKey, hash, "Canonical", "Artist", null, null, 1000, AudioQuality.Standard, PlaybackAccess.Free)
        val first = controller.admitAndAwait(song, AudioQuality.Standard, KugouBackendProvenance.Known(KugouBackend.LITE))
        val sameFromPlaylist = controller.admitAndAwait(song, AudioQuality.Standard, KugouBackendProvenance.Known(KugouBackend.LITE))
        val standard = controller.admitAndAwait(song, AudioQuality.Standard, KugouBackendProvenance.Known(KugouBackend.STANDARD))
        assertEquals(ManagedDownloadAdmissionOutcome.Admitted, first)
        assertEquals(ManagedDownloadAdmissionOutcome.AlreadyManaged, sameFromPlaylist)
        assertEquals(ManagedDownloadAdmissionOutcome.Admitted, standard)
        assertEquals(2, audio.listAttempts().size)
        assertEquals(2, audio.listAttempts().map { it.requestIdentity.ownershipKey }.toSet().size)
    }

    // Safety requirements: these assertions are intentionally NOT inverted into passing witnesses.
    @Test fun selectingLiteCompletedOverflowMustDeleteThatLiteAssetAndPreserveStandard() {
        val lite = completeAudio(request("same"), "Lite completed", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard completed", 102)
        completeVideo("same", "MV completed", 101)
        refresh(); render(); compose.onNodeWithText("下载").performClick()
        compose.onNodeWithContentDescription("Lite completed的更多操作").performClick()
        val resolved = requireNotNull(overflow)
        val state = resolved.capabilities.downloadState as SongDownloadState.CompletedManaged
        compose.runOnIdle { state.onDeleteConfirmed() }
        compose.waitUntil(10_000) { gateway.deleted.isNotEmpty() }
        println("R11 overflow selected=${lite.managedDownloadId}; deleted=${gateway.deleted}; standardRemaining=${audio.getCompleted(standard.managedDownloadId) != null}; liteRemaining=${audio.getCompleted(lite.managedDownloadId) != null}")
        assertEquals("Selected Lite row must own the delete callback", listOf(lite.mediaStoreAssetKey), gateway.deleted)
        assertNotNull(audio.getCompleted(standard.managedDownloadId))
    }

    @Test fun selectingDifferentBackendLocalFileWithSameSongMustPlaySelectedUriInsteadOfToggling() {
        val lite = completeAudio(request("same"), "Lite completed", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard completed", 102)
        refresh()
        val current = completedDownloadLocalTrack(standard)!!.asPlaybackQueueEntry()
        player = emptyPlaybackControllerState().copy(queueEntries = listOf(current), currentQueueIndex = 0, isPlaying = true,
            queueProjection = listOf(requireNotNull(current.song)))
        render(); compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("Lite completed").performClick()
        println("R11 local row selected=${lite.managedDownloadId}; playQueueCalls=${if (played.isEmpty()) 0 else 1}; toggleCalls=$toggles")
        assertEquals("A different local asset must not toggle the current Standard file", 0, toggles)
        assertEquals("content://media/external_primary/audio/media/101", (played[playedIndex].sourceContext as PlaybackSourceContext.LocalMediaLocation).location)
    }

    @Test fun staleMissingLiteQueueEntryMustBeRejectedEvenWhenStandardFileOfSameSongExists() = runBlocking {
        val lite = completeAudio(request("same"), "Lite completed", 101)
        completeAudio(request("same", KugouBackend.STANDARD), "Standard completed", 102)
        refresh()
        val staleEntry = completedDownloadLocalTrack(lite)!!.asPlaybackQueueEntry()
        gateway.missing += lite.mediaStoreAssetKey
        val result = vm.prepareLocalPlayback(listOf(staleEntry), 0)
        println("R11 stale missing selected=${lite.mediaStoreAssetKey}; preparation=$result")
        assertEquals("Exact missing local URI must fail closed", ManagedLocalPlaybackPreparation.MissingSelectedAsset, result)
    }

    @Test fun selectingStandardManagedCompletionDeletesOnlyStandardAsset() {
        val lite = completeAudio(request("same"), "Lite completed", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard completed", 102)
        refresh()
        val request = vm.resolve(localTrackSongActionRequest(completedDownloadLocalTrack(standard)!!, SongActionContext.DownloadCollection))
        val state = request.capabilities.downloadState as SongDownloadState.CompletedManaged
        state.onDeleteConfirmed()
        compose.waitUntil(10_000) { gateway.deleted.isNotEmpty() }
        assertEquals(listOf(standard.mediaStoreAssetKey), gateway.deleted)
        assertNotNull(audio.getCompleted(lite.managedDownloadId))
    }

    @Test fun ambiguousSongOnlyDownloadCollectionActionFailsClosed() {
        val lite = completeAudio(request("same"), "Lite completed", 101)
        completeAudio(request("same", KugouBackend.STANDARD), "Standard completed", 102)
        refresh()
        val action = localTrackSongActionRequest(completedDownloadLocalTrack(lite)!!, SongActionContext.DownloadCollection)
            .copy(managedDownloadId = null)
        val resolved = vm.resolve(action)
        assertEquals(SongDownloadState.Unsupported, resolved.capabilities.downloadState)
        assertTrue(gateway.deleted.isEmpty())
    }

    @Test fun staleManagedSelectionCannotDeleteReplacementAsset() {
        val req = request("same")
        val selected = completeAudio(req, "Old Lite", 101)
        refresh()
        val action = vm.resolve(localTrackSongActionRequest(completedDownloadLocalTrack(selected)!!, SongActionContext.DownloadCollection))
        val callback = action.capabilities.downloadState as SongDownloadState.CompletedManaged
        val replacement = completeAudio(req, "New Lite", 103)
        callback.onDeleteConfirmed()
        assertTrue(gateway.deleted.isEmpty())
        assertNotNull(audio.getCompleted(replacement.managedDownloadId))
    }

    @Test fun exactPlayingLocalOccurrenceTogglesInsteadOfRequeue() {
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard completed", 102)
        refresh()
        val current = completedDownloadLocalTrack(standard)!!.asPlaybackQueueEntry()
        player = emptyPlaybackControllerState().copy(queueEntries = listOf(current), currentQueueIndex = 0, isPlaying = true,
            queueProjection = listOf(requireNotNull(current.song)))
        render(); compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("Standard completed").performClick()
        assertEquals(1, toggles)
        assertTrue(played.isEmpty())
    }

    @Test fun reverseLocalOccurrenceSelectionSwitchesFromLiteToStandard() {
        val lite = completeAudio(request("same"), "Lite completed", 101)
        completeAudio(request("same", KugouBackend.STANDARD), "Standard completed", 102)
        refresh()
        val current = completedDownloadLocalTrack(lite)!!.asPlaybackQueueEntry()
        player = emptyPlaybackControllerState().copy(queueEntries = listOf(current), currentQueueIndex = 0, isPlaying = true,
            queueProjection = listOf(requireNotNull(current.song)))
        render(); compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("Standard completed").performClick()
        assertEquals(0, toggles)
        assertEquals("content://media/external_primary/audio/media/102", (played[playedIndex].sourceContext as PlaybackSourceContext.LocalMediaLocation).location)
    }

    @Test fun validStandardLocalAssetRemainsReadyWhenLiteAssetIsMissing() = runBlocking {
        val lite = completeAudio(request("same"), "Lite completed", 101)
        val standard = completeAudio(request("same", KugouBackend.STANDARD), "Standard completed", 102)
        refresh()
        gateway.missing += lite.mediaStoreAssetKey
        val selected = completedDownloadLocalTrack(standard)!!.asPlaybackQueueEntry()
        val result = vm.prepareLocalPlayback(listOf(selected), 0)
        assertTrue(result is ManagedLocalPlaybackPreparation.Ready)
        assertNotNull(audio.getCompleted(standard.managedDownloadId))
    }


    @Test fun nativeAlbumCompletionDeletionDoesNotCaptureCanonicalSongAsset() {
        val album = completeAudio(nativeRequest(), "Album native", 201)
        val canonical = completeAudio(request("same"), "Canonical Lite", 202)
        refresh()
        val req = vm.resolve(localTrackSongActionRequest(completedDownloadLocalTrack(album)!!, SongActionContext.DownloadCollection))
        val callback = req.capabilities.downloadState as SongDownloadState.CompletedManaged
        callback.onDeleteConfirmed()
        compose.waitUntil(10_000) { gateway.deleted.isNotEmpty() }
        assertEquals(listOf(album.mediaStoreAssetKey), gateway.deleted)
        assertNotNull(audio.getCompleted(canonical.managedDownloadId))
    }

    @Test fun unavailableLocalRowRetainsManagedActionIdentityWithoutPlayableEntry() {
        val lite = completeAudio(request("same"), "Lite completed", 101)
        completeAudio(request("same", KugouBackend.STANDARD), "Standard completed", 102)
        refresh()
        val unavailable = completedDownloadLocalTrack(lite.copy(availability = ManagedDownloadAvailability.Unverified))!!
        assertFalse(unavailable.isPlayable)
        val req = localTrackSongActionRequest(unavailable, SongActionContext.DownloadCollection)
        assertNull(req.playbackEntry)
        assertEquals(lite.managedDownloadId, req.managedDownloadId)
        val resolved = vm.resolve(req)
        assertTrue(resolved.capabilities.downloadState is SongDownloadState.CompletedManaged)
    }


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
        val deleted = mutableListOf<MediaStoreAssetKey>()
        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection =
            if (assetKey in missing) MediaStoreAssetInspection.Missing else MediaStoreAssetInspection.Present(8, false)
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
