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
import com.wenking.samoyedmusic.playback.*
import com.wenking.samoyedmusic.resolvePlayerMoreDownload
import com.wenking.samoyedmusic.resolvePlayerMoreRequest
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Real App menu surface/dispatcher -> production root/controller/coordinator -> durable repository.
 * Only player transitions and physical asset access are bounded HOST substitutions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h2000dp")
class R16PlayerMoreOccurrenceTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val store = ViewModelStore()
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var vm: ProductionDownloadRootViewModel
    private lateinit var controller: ProductionDownloadRootController
    private lateinit var repository: AtomicFileManagedDownloadRepository
    private val assets = RecordingAssets()
    private val player = FakePlayerController(emptyList())
    private lateinit var standard: CompletedDownload
    private lateinit var lite: CompletedDownload
    private var rejected = 0
    private val hash = "0123456789abcdef0123456789abcdef"

    @Before fun setup() {
        vm = ProductionDownloadRootViewModel(app)
        store.put("r16", vm)
        compose.waitUntil(10_000) { vm.isRootReady }
        controller = field(vm, "controller") as ProductionDownloadRootController
        // The production validating repository/codec is retained; its file port is HOST-local.
        val file = File(app.cacheDir, "r16-durable.json")
        repository = AtomicFileManagedDownloadRepository(object : ManagedDownloadStateFile {
            override fun read(): String? = if (file.exists()) file.readText() else null
            override fun write(payload: String) { file.writeText(payload) }
        })
        setField(vm, "repository", repository)
        setField(controller, "repository", repository)
        setField(controller, "scope", scope)
        setField(controller.coordinator, "repository", repository)
        setField(controller.coordinator, "mediaStore", assets)
        lite = complete(KugouBackend.LITE, 101)
        standard = complete(KugouBackend.STANDARD, 102)
        refresh()
        player.playQueueEntries(listOf(entry(standard), entry(lite)), 0)
    }

    @After fun cleanup() { scope.cancel(); store.clear() }

    @Test fun appMenuDispatchRejectsAdvanceOnSameRouteWithSameCanonicalSong() {
        val opened = open()
        assertEquals(player.state.currentOccurrence!!.occurrenceId, opened.playbackEntry!!.occurrenceId)
        assertEquals(standard.requestIdentity.sourceKey, lite.requestIdentity.sourceKey)
        renderMenu(opened)
        compose.runOnIdle { player.playNext() }
        compose.onNodeWithText("删除下载").performClick()
        compose.onNodeWithText("取消").assertDoesNotExist()
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun appConfirmationRejectsAdvanceAfterDialogOpened() {
        renderMenu(open())
        compose.onNodeWithText("删除下载").performClick()
        compose.onNodeWithText("取消").assertExists()
        compose.runOnIdle { player.playQueueIndex(1) }
        compose.onAllNodesWithText("删除下载").onLast().performClick()
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun appConfirmationDeletesOnlyUnchangedExactCompletion() {
        renderMenu(open())
        compose.onNodeWithText("删除下载").performClick()
        compose.onAllNodesWithText("删除下载").onLast().performClick()
        compose.waitUntil(10_000) { repository.getCompleted(standard.managedDownloadId) == null }
        assertEquals(listOf(standard.mediaStoreAssetKey), assets.deleted)
        assertEquals(lite, repository.getCompleted(lite.managedDownloadId))
        assertEquals(0, rejected)
    }

    @Test fun sameUriWithNewOccurrenceCannotReviveOldConfirmation() {
        val opened = open()
        val confirm = confirmation(opened)
        val originalId = player.state.currentOccurrence!!.occurrenceId
        player.playNext()
        player.playQueueEntries(listOf(entry(standard)), 0)
        assertNotEquals(originalId, player.state.currentOccurrence!!.occurrenceId)
        assertEquals(opened.selectedLocalLocation,
            (player.state.currentOccurrence!!.sourceContext as PlaybackSourceContext.LocalMediaLocation).location)
        confirm()
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun missingOriginalLiveReaderFailsClosed() {
        val opened = requireNotNull(resolvePlayerMoreRequest(player.state, vm,
            emptyList<LocalExternalTrack>(), SongOverflowAnchor(0, 0, 1, 1), onOccurrenceRejected = { rejected++ }))
        assertNull(dispatch(opened))
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun missingCurrentOccurrenceFailsClosed() {
        val confirm = confirmation(open())
        player.clearQueue()
        confirm()
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun unavailableLiveReaderFailsClosedWithFeedback() {
        val opened = open(currentPlayerState = { error("Disconnected playback authority") })
        assertNull(dispatch(opened))
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun unavailableOriginalAuthorityCannotBeRevivedByLaterMatchingProjection() {
        var live: PlayerUiState? = null
        val opened = open(currentPlayerState = { live })
        live = player.destructiveActionState
        assertNull(dispatch(opened))
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun disconnectedProductionFacadeCannotAuthorizeCachedQueueProjection() {
        val facade = Media3PlaybackController(app, connectImmediately = false)
        try {
            // Model the real facade's retained presentation after loss of service connection.
            @Suppress("UNCHECKED_CAST")
            val cached = field(facade, "state\$delegate") as MutableState<PlayerUiState>
            cached.value = player.state
            assertEquals(player.state.currentOccurrence, facade.state.currentOccurrence)
            assertNull(facade.destructiveActionState)
            assertNull(dispatch(open(currentPlayerState = { facade.destructiveActionState })))
            assertEquals(1, rejected)
            assertBothRemain()
        } finally { facade.release() }
    }

    @Test fun requestConversionRetainsDispatchAndConfirmationAuthorization() {
        val opened = open()
        val canonical = requireNotNull(opened.toSongActionRequestOrNull())
        assertSame(opened.playerMoreOccurrence, canonical.playerMoreOccurrence)
        assertSame(opened.playerMoreOccurrence, canonical.toPlayerMoreActionRequest().playerMoreOccurrence)
        val action = playerMoreActionsFor(opened).single { it.id == SongActionId.DeleteDownload }
        var confirm: (() -> Unit)? = null
        dispatchSongAction(action, canonical, handlers { _, callback -> confirm = callback })
        assertNotNull(confirm)
        player.playNext()
        requireNotNull(confirm)()
        assertEquals(1, rejected)
        confirm = null
        dispatchSongAction(action, canonical, handlers { _, callback -> confirm = callback })
        assertNull(confirm)
        assertEquals(2, rejected)
        assertBothRemain()
    }

    @Test fun ambiguousOriginalOccurrenceRemainsUntrustedEvenWhenCurrentBecomesUnique() {
        val current = player.state.currentOccurrence!!
        val ambiguous = state(listOf(current, current))
        val opened = requireNotNull(resolvePlayerMoreRequest(ambiguous, vm,
            emptyList<LocalExternalTrack>(), SongOverflowAnchor(0, 0, 1, 1),
            currentPlayerState = { player.state }, onOccurrenceRejected = { rejected++ }))
        assertNull(dispatch(opened))
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun ambiguousCurrentOccurrenceFailsClosed() {
        var live = player.state
        val confirm = confirmation(open(currentPlayerState = { live }))
        val current = live.currentOccurrence!!
        live = state(listOf(current, current))
        confirm()
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun changedQualityEvenWithReusedIdAndUriFailsClosed() {
        var live = player.state
        val confirm = confirmation(open(currentPlayerState = { live }))
        val current = live.currentOccurrence!!
        live = state(listOf(current.copy(song = current.song!!.copy(quality = AudioQuality.HighQuality))))
        confirm()
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun changedUriEvenWithReusedOccurrenceIdFailsClosed() {
        var live = player.state
        val confirm = confirmation(open(currentPlayerState = { live }))
        val current = live.currentOccurrence!!
        live = state(listOf(current.copy(sourceContext = entry(lite).sourceContext)))
        confirm()
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun sameUriCompletionRegeneratedWhileMenuOpenCannotRefreshOldAuthorization() {
        val opened = open()
        val replacement = standard.copy(completedAtEpochMillis = standard.completedAtEpochMillis + 1)
        repository.putCompleted(replacement)
        refresh()
        confirmation(resolvePlayerMoreDownload(opened, vm::resolve))()
        assertTrue(assets.deleted.isEmpty())
        assertEquals(replacement, repository.getCompleted(standard.managedDownloadId))
        assertEquals(lite, repository.getCompleted(lite.managedDownloadId))
    }

    @Test fun queuedDeletionRechecksPlaybackBeforePhysicalExecution() {
        val queued = QueuedDispatcher()
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + queued)
        setField(controller, "scope", scope)
        confirmation(open())()
        assertTrue(queued.pending.isNotEmpty())
        player.playNext()
        queued.drain()
        assertEquals(1, rejected)
        assertBothRemain()
        assertFalse(controller.state.qualifiedStates[standard.managedDownloadId] == ProductionDownloadState.Deleting)
    }

    @Test fun ownershipLaneWaitRechecksPlaybackAfterLockAcquired(): Unit = runBlocking {
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        setField(controller, "scope", scope)
        val lane = controller.coordinator.javaClass.getDeclaredMethod("lane", String::class.java)
            .apply { isAccessible = true }.invoke(controller.coordinator, standard.requestIdentity.ownershipKey) as Mutex
        lane.lock()
        confirmation(open())()
        assertTrue(assets.deleted.isEmpty())
        player.playNext()
        lane.unlock()
        assertEquals(1, rejected)
        assertBothRemain()
    }

    @Test fun serviceAdvanceBeforeFacadeDeliveryRejectsWaitingDeletion(): Unit = runBlocking {
        val engine = LocalEngine()
        val service = ServicePlaybackCoordinator(engine,
            publishDestructiveAuthority = PlaybackServiceOccurrenceAuthority::publish)
        val facade = Media3PlaybackController(app, connectImmediately = false)
        try {
            assertTrue(service.replaceQueue(listOf(entry(standard), entry(lite)), 0, true))
            val serviceState = state(service.snapshot.queueEntries)
            setField(facade, "destructiveProjection", serviceState)
            assertNotNull(facade.destructiveActionState)
            val opened = requireNotNull(resolvePlayerMoreRequest(serviceState, vm,
                emptyList<LocalExternalTrack>(), SongOverflowAnchor(0, 0, 1, 1),
                currentPlayerState = { facade.destructiveActionState }, onOccurrenceRejected = { rejected++ }))
            scope.cancel()
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            setField(controller, "scope", scope)
            val lane = controller.coordinator.javaClass.getDeclaredMethod("lane", String::class.java)
                .apply { isAccessible = true }.invoke(controller.coordinator, standard.requestIdentity.ownershipKey) as Mutex
            lane.lock()
            confirmation(opened)()
            assertTrue(service.playOccurrence(service.snapshot.queueEntries[1].occurrenceId))
            assertNotEquals(serviceState.currentOccurrence!!.occurrenceId, service.snapshot.currentOccurrence!!.occurrenceId)
            // Intentionally do not deliver the new snapshot to the facade.
            lane.unlock()
            assertEquals(1, rejected)
            assertBothRemain()
        } finally { service.release(); facade.release() }
    }

    @Test fun serviceReleaseInvalidatesRetainedConfirmation() {
        val service = ServicePlaybackCoordinator(LocalEngine(),
            publishDestructiveAuthority = PlaybackServiceOccurrenceAuthority::publish)
        val facade = Media3PlaybackController(app, connectImmediately = false)
        try {
            assertTrue(service.replaceQueue(listOf(entry(standard), entry(lite)), 0, true))
            val serviceState = state(service.snapshot.queueEntries)
            setField(facade, "destructiveProjection", serviceState)
            val opened = requireNotNull(resolvePlayerMoreRequest(serviceState, vm,
                emptyList<LocalExternalTrack>(), SongOverflowAnchor(0, 0, 1, 1),
                currentPlayerState = { facade.destructiveActionState }, onOccurrenceRejected = { rejected++ }))
            val confirm = confirmation(opened)
            service.release()
            confirm()
            assertEquals(1, rejected)
            assertBothRemain()
        } finally { service.release(); facade.release() }
    }

    @Test fun playPauseAndNonDestructiveMenuActionsDoNotRequireDeletionAuthority() {
        val opened = open()
        player.togglePlayPause()
        assertFalse(player.state.isPlaying)
        player.togglePlayPause()
        assertTrue(player.state.isPlaying)
        player.playNext()
        var information: SongInformation? = null
        dispatchSongAction(playerMoreActionsFor(opened).single { it.id == SongActionId.SongInfo }, opened,
            handlers { _, _ -> error("No confirmation") }.copy(onShowInformation = { information = it }))
        assertEquals(opened.information, information)
        assertEquals(0, rejected)
        assertBothRemain()
    }

    private fun open(currentPlayerState: () -> PlayerUiState? = { player.destructiveActionState }) = requireNotNull(
        resolvePlayerMoreRequest(player.state, vm, emptyList<LocalExternalTrack>(), SongOverflowAnchor(0, 0, 1, 1),
            currentPlayerState = currentPlayerState, onOccurrenceRejected = { rejected++ }))

    private fun dispatch(request: PlayerMoreActionRequest): (() -> Unit)? {
        var callback: (() -> Unit)? = null
        dispatchSongAction(playerMoreActionsFor(request).single { it.id == SongActionId.DeleteDownload }, request,
            handlers { _, onConfirmed -> callback = onConfirmed })
        return callback
    }
    private fun confirmation(request: PlayerMoreActionRequest) = requireNotNull(dispatch(request))

    private fun renderMenu(request: PlayerMoreActionRequest) {
        var menu by mutableStateOf(true)
        var pending by mutableStateOf<Pair<SongAction, () -> Unit>?>(null)
        compose.setContent { KugouConceptTheme {
            if (menu) PlayerMoreActionSurface(request,
                handlers { action, callback -> pending = action to callback },
                onDismiss = { menu = false }, onQualityRequested = {})
            pending?.let { (action, callback) -> SongActionConfirmationSurface(action, request.title,
                onConfirm = { callback(); pending = null }, onDismiss = { pending = null }) }
        } }
    }

    private fun handlers(confirmation: (SongAction, () -> Unit) -> Unit) = SongActionHandlers(
        onPlayNext = {}, onToggleFavorite = {}, onAddToPlaylist = {}, onDownload = {}, onShare = {},
        onShowInformation = {}, onConfirmationRequired = confirmation, onActionUnavailable = { rejected++ })

    private fun assertBothRemain() {
        compose.waitForIdle()
        assertTrue(assets.deleted.isEmpty())
        assertEquals(standard, repository.getCompleted(standard.managedDownloadId))
        assertEquals(lite, repository.getCompleted(lite.managedDownloadId))
    }

    private fun state(entries: List<PlaybackQueueEntry>) = PlayerUiState(entries, 0, true, 0, 1000, 0,
        PlaybackMode.Sequential, PlaybackPhase.Ready, null, false, entries.size > 1, null)
    private fun entry(completed: CompletedDownload) = completedDownloadLocalTrack(completed)!!.asPlaybackQueueEntry()
    private fun refresh() = runBlocking { controller.reconcileLiveAssets() }
    private fun complete(backend: KugouBackend, mediaId: Long): CompletedDownload {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "same")
        val request = DownloadRequestIdentity(ref, AudioQuality.Standard, hash,
            backendProvenance = KugouBackendProvenance.Known(backend))
        return CompletedDownload(request.stableId, request, ref, AudioQuality.Standard, AudioQuality.Standard, hash,
            DownloadContainerFamily.Mp3, "mp3", "audio/mpeg", MediaStoreAssetKey("external_primary", mediaId), 8, 2,
            ManagedDownloadPresentationMetadata(backend.name, "Artist", "Album", null, 1000),
            ManagedDownloadAvailability.Available).also(repository::putCompleted)
    }

    private class RecordingAssets : ManagedDownloadMediaStoreGateway {
        val deleted = mutableListOf<MediaStoreAssetKey>()
        override fun inspect(assetKey: MediaStoreAssetKey) = if (assetKey in deleted) MediaStoreAssetInspection.Missing
            else MediaStoreAssetInspection.Present(8, false)
        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult {
            deleted += assetKey
            return MediaStoreDeleteResult.Deleted
        }
        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>) = 0
        override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket = error("No publish")
        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long = error("No publish")
        override fun finalize(ticket: MediaStorePublicationTicket): Int = error("No publish")
    }
    private class QueuedDispatcher : CoroutineDispatcher() {
        val pending = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { pending.addLast(block) }
        fun drain() { while (pending.isNotEmpty()) pending.removeFirst().run() }
    }
    private class LocalEngine : PlaybackEngine {
        private var observer: (() -> Unit)? = null
        private val items = mutableListOf<MediaItemDescriptor>()
        private var index = -1
        override val currentMediaItemIndex get() = index
        override val currentMediaId get() = items.getOrNull(index)?.occurrenceId?.value
        override var isPlaying = false
        override val positionMs = 0L
        override val durationMs = 1000L
        override val bufferedPositionMs = 0L
        override val phase get() = if (index >= 0) PlaybackPhase.Ready else PlaybackPhase.Idle
        override val error: PlaybackError.EngineFailure? = null
        override fun setObserver(observer: (() -> Unit)?) { this.observer = observer }
        override fun preflightItems(items: List<MediaItemDescriptor>) = Unit
        override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) {
            this.items.clear(); this.items.addAll(items); index = startIndex; observer?.invoke()
        }
        override fun addItems(index: Int, items: List<MediaItemDescriptor>) { this.items.addAll(index, items); observer?.invoke() }
        override fun removeItem(index: Int) { items.removeAt(index); observer?.invoke() }
        override fun clearItems() { items.clear(); index = -1; observer?.invoke() }
        override fun applyTimelinePolicy(policy: Media3TimelinePolicy) = Unit
        override fun prepare(playWhenReady: Boolean) { isPlaying = playWhenReady; observer?.invoke() }
        override fun seekToItem(index: Int, playWhenReady: Boolean) { this.index = index; isPlaying = playWhenReady; observer?.invoke() }
    }
    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun setField(target: Any, name: String, value: Any) { target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value) }
}
