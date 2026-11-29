package com.wenking.samoyedmusic.feature.download

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouDownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.entitydetail.*
import com.wenking.samoyedmusic.feature.localmusic.*
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.playlist.*
import com.wenking.samoyedmusic.feature.search.*
import com.wenking.samoyedmusic.feature.songaction.*
import com.wenking.samoyedmusic.playback.*
import kotlin.coroutines.Continuation
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

/** Actual Compose surfaces; only Provider/root ports are fake. Root app wiring is audited separately. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h1600dp", shadows = [R6DownloadCapabilityShadow::class],
    instrumentedPackages = ["com.wenking.samoyedmusic.data.remote.kugou.download"])
class R6AudioDownloadComposeAcceptanceTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = ViewModelStore()
    private val hash = "0123456789abcdef0123456789abcdef"
    private val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123")
    private val song = Song(ref.canonicalId(), hash, "R5 Song", "Artist", null, null, 1000, AudioQuality.HiRes, PlaybackAccess.Free)
    private val liteAuthority = LiteDownloadAuthorityGeneration(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        backend = KugouBackend.LITE,
        sessionNamespace = KugouSessionNamespace.LITE,
        sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE),
    )
    @Before fun resetProviderFakes() {
        R6DownloadCapabilityShadow.access = DownloadAccess.Free
        R6DownloadCapabilityShadow.queries = 0
    }
    @After fun close() { store.clear(); scope.cancel() }
    private val repository = DownloadQualityCapabilityRepository { query -> DownloadCapabilityResult.Success(
        listOf(DownloadQualityCapability(AudioQuality.Standard, query.providerContentHash, DownloadAccess.Free))) }

    @Test fun realLiteSongPickerUsesProviderAdvertisedTiersAndSubmitsSelectedHq() {
        val submitted = mutableListOf<AudioQuality>()
        val providerRepository = DownloadQualityCapabilityRepository { query ->
            DownloadCapabilityResult.Success(
                listOf(
                    DownloadQualityCapability(AudioQuality.Standard, query.providerContentHash, DownloadAccess.Free),
                    DownloadQualityCapability(AudioQuality.HighQuality, "11111111111111111111111111111111", DownloadAccess.Free),
                    DownloadQualityCapability(AudioQuality.SuperQuality, "22222222222222222222222222222222", DownloadAccess.Free),
                    DownloadQualityCapability(AudioQuality.HiRes, "33333333333333333333333333333333", DownloadAccess.Free),
                ),
            )
        }
        compose.setContent { KugouConceptTheme {
            LiteSongDownloadQualitySurface(song, true, { _, q -> submitted += q }, {}, providerRepository)
        } }
        compose.onNodeWithText("标准音质").assertExists()
        compose.onNodeWithText("HQ 高品音质").assertIsEnabled().performClick()
        compose.onNodeWithText("SQ 无损音质").assertIsEnabled()
        compose.onNodeWithText("Hi-Res 音质").assertIsEnabled()
        compose.onNodeWithText("下载已选歌曲").performClick()
        assertEquals(listOf(AudioQuality.HighQuality), submitted)
    }

    @Test fun vipRequiredLiteSongPickerDefersCurrentEntitlementDecisionToAdmission() {
        val submitted = mutableListOf<AudioQuality>()
        compose.setContent { KugouConceptTheme { LiteSongDownloadQualitySurface(song, true, { _, q -> submitted += q }, {},
            DownloadQualityCapabilityRepository { query -> DownloadCapabilityResult.Success(listOf(
                DownloadQualityCapability(AudioQuality.Standard, query.providerContentHash, DownloadAccess.VipRequired))) }) } }
        compose.onNodeWithText("标准音质").assertExists()
        compose.onNodeWithText("下载已选歌曲").assertIsEnabled().performClick()
        assertEquals(listOf(AudioQuality.Standard), submitted)
    }

    @Test fun liteProgressiveFatalTerminalRevokesEarlyAvailableConfirmation() {
        val submitted = mutableListOf<AudioQuality>()
        val progressive = object : ProgressiveDownloadQualityCapabilityRepository {
            override suspend fun query(request: DownloadCapabilityQuery): DownloadCapabilityResult =
                DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)

            override suspend fun queryProgressive(
                request: DownloadCapabilityQuery,
                onTier: suspend (AudioQuality, DownloadTierCapabilityResult) -> Unit,
            ): DownloadCapabilityResult {
                onTier(
                    AudioQuality.Standard,
                    DownloadTierCapabilityResult.Available(
                        DownloadQualityCapability(AudioQuality.Standard, request.providerContentHash, DownloadAccess.Free),
                    ),
                )
                return DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)
            }
        }
        compose.setContent { KugouConceptTheme {
            LiteSongDownloadQualitySurface(
                song, true, { _, q -> submitted += q }, {}, progressive,
                authorityGeneration = liteAuthority,
                isAuthorityCurrent = { it == liteAuthority },
            )
        } }
        compose.waitForIdle()
        compose.onNodeWithText("下载音质查询失败，请重试").assertExists()
        compose.onNodeWithText("下载已选歌曲").assertIsNotEnabled()
        assertTrue(submitted.isEmpty())
    }

    @Test fun liteProgressiveZeroCallbackFailureEndsCheckingAndOffersRetry() {
        val progressive = object : ProgressiveDownloadQualityCapabilityRepository {
            override suspend fun query(request: DownloadCapabilityQuery): DownloadCapabilityResult =
                DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)

            override suspend fun queryProgressive(
                request: DownloadCapabilityQuery,
                onTier: suspend (AudioQuality, DownloadTierCapabilityResult) -> Unit,
            ): DownloadCapabilityResult = DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)
        }
        compose.setContent { KugouConceptTheme {
            LiteSongDownloadQualitySurface(
                song, true, { _, _ -> fail("must not submit") }, {}, progressive,
                authorityGeneration = liteAuthority,
                isAuthorityCurrent = { it == liteAuthority },
            )
        } }
        compose.waitForIdle()
        compose.onNodeWithText("下载音质查询失败，请重试").assertExists()
        compose.onNodeWithText("重试").assertExists()
    }

    @Test fun realSearchScreenOverflowPassesLiteIdentityAndDownloadActionIsClickable() { searchClick(KugouBackend.LITE) }
    @Test fun realStandardSearchScreenOverflowAndDownloadActionStillWork() { searchClick(KugouBackend.STANDARD) }
    private fun searchClick(backend: KugouBackend) {
        fun put(vm: ViewModel) { store.put("androidx.lifecycle.ViewModelProvider.DefaultKey:${vm.javaClass.canonicalName}", vm) }
        val result = SearchSongResults(1, listOf(SearchSongResult(song.id, song, null, null, song.id)))
        val registry = KugouRepositoryRegistry(standardSearchRepository = SearchRepository { RemoteDataResult.Success(result) },
            liteSearchRepository = SearchRepository { RemoteDataResult.Success(result) })
        put(SearchSongStateOwner(searchPort = SearchSongsPort(registry), requestScope = scope))
        put(SearchAlbumStateOwner(repository = SearchAlbumRepository { RemoteDataResult.Success(SearchAlbumResults.Empty) }, requestScope = scope))
        put(SearchPlaylistStateOwner(repository = SearchPlaylistRepository { RemoteDataResult.Success(SearchPlaylistResults.Empty) }, requestScope = scope))
        put(SearchVideoStateOwner(repository = SearchVideoRepository { RemoteDataResult.Success(SearchVideoResults.Empty) }, requestScope = scope))
        put(SearchSuggestionStateOwner(repository = SearchSuggestionRepository { RemoteDataResult.Success(emptyList()) }, requestScope = scope))
        var pending by mutableStateOf<SongActionRequest?>(null)
        var received: SongActionRequest? = null
        var downloads = 0
        compose.setContent { KugouConceptTheme { CompositionLocalProvider(LocalViewModelStoreOwner provides object : ViewModelStoreOwner { override val viewModelStore = store }) {
            SearchScreen({}, {}, SearchHistoryStateOwner(), emptyPlaybackControllerState(), { _, _ -> }, {},
                { received = it; pending = it.copy(anchor = null, capabilities = it.capabilities.copy(downloadState = SongDownloadState.Available)) }, {}, {}, {}, {}, backendPreferenceState = KugouBackendPreferenceState(backend, 1))
            pending?.let { request -> SongOverflowSurface(request, songActionsFor(request, isFavorite = false), { if (it.id == SongActionId.Download) downloads++ }, {}) }
        } } }
        compose.onNodeWithContentDescription("搜索输入框").performTextReplacement("R5")
        compose.onNodeWithContentDescription("搜索输入框").performImeAction()
        compose.waitForIdle()
        compose.onNodeWithText("R5 Song").assertExists()
        compose.onNodeWithContentDescription("R5 Song的更多操作").performClick()
        assertEquals(KugouBackendProvenance.Known(backend), received!!.playbackEntry!!.remoteBinding!!.provenance)
        assertEquals(song.id, received!!.song.id)
        if (backend == KugouBackend.LITE) {
            assertNull(received!!.capabilities.favoriteSong)
            assertNull(received!!.capabilities.playlistSong)
            assertFalse(received!!.capabilities.canAddToPlaylist)
        }
        compose.onNodeWithText("下载").performClick()
        assertEquals(1, downloads)
    }

    @Test fun realPlaylistRowDownloadAndHeaderQualityActionAreClickable() {
        val detail = PlaylistDetail(PlaylistSummary("lite-public-search-specialid:99", "R5 Playlist", 1, null,
            PlaylistOrigin.RemoteCatalog, PlaylistWriteOwnership.ReadOnly), null, null, emptyList(), listOf(song), emptyList())
        var pending by mutableStateOf<SongActionRequest?>(null)
        var clicked = 0
        val qualities = mutableListOf<AudioQuality?>()
        compose.setContent { KugouConceptTheme {
            PlaylistDetailScreen(detail, emptyPlaybackControllerState(), {}, { _, _ -> }, {}, {}, { pending = it.copy(anchor = null, capabilities = it.capabilities.copy(downloadState = SongDownloadState.Available)) }, {},
                canAddToPlaylist = false, canRemoveFromSource = false, showSaveAction = false,
                isDownloadRootReady = true, downloadQualityCapabilityRepository = repository,
                downloadQualityPolicy = PlaylistDownloadQualityPolicy.LiteStandardOnly,
                onDownloadsAdmitted = { songs, q -> qualities += q; ManagedDownloadBatchResult(songs.size, songs.size, 0, 0, 0, 0) })
            pending?.let { request -> SongOverflowSurface(request, songActionsFor(request, isFavorite = false), { if (it.id == SongActionId.Download) { clicked++; pending = null } }, { pending = null }) }
        } }
        compose.onNodeWithContentDescription("R5 Song的更多操作").performClick()
        compose.onAllNodesWithText("下载").onLast().performClick()
        assertEquals(1, clicked)
        compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("HQ 高品音质").assertIsNotEnabled().performClick()
        compose.onNodeWithText("下载整个歌单").performClick()
        assertEquals(listOf(AudioQuality.Standard), qualities)
    }

    private fun albumOwner(): Pair<LiteAlbumId, LiteAlbumStateOwner> {
        val id = LiteAlbumId.of(960399)
        fun fixture(name: String) = javaClass.classLoader!!.getResource("lite-album-real/$name")!!.readText()
        val detail = (KugouLiteAlbumRealResponse.detail(id, 200, fixture("detail.json")) as LiteAlbumParsed.Success).value
        val page = (KugouLiteAlbumRealResponse.songs(id, 1, 30, 200, fixture("songlist.json")) as LiteAlbumParsed.Success).value
        return id to LiteAlbumStateOwner(LiteAlbumRepository { LiteAlbumLoad.Content(detail, page.copy(members = page.members.take(1))) }, scope)
    }

    @Test fun downloadsPageObservesSharedProgressPauseResumeCompletionAndLocalQueue() {
        val native = ProviderNativeAlbumDownloadIdentity(41, 52, 63)
        val request = DownloadRequestIdentity(null, AudioQuality.Standard, hash, native)
        var active by mutableStateOf(listOf(ActiveManagedDownload(request.stableId, native.stableKey, "R5 Download", "Artist", null, null,
            1000, AudioQuality.Standard, AudioQuality.Standard, ManagedDownloadActivePhase.Transferring, 4, 8, 0.5)))
        var completed by mutableStateOf<List<DownloadedKugouTrack>>(emptyList())
        val actions = mutableListOf<ManagedDownloadActiveAction>()
        val library = object : ProductionDownloadLibrary {
            override val downloadedTracks get() = completed
            override val downloadedVideos: List<com.wenking.samoyedmusic.core.model.VideoEntity> = emptyList()
            override val activeDownloads get() = active
            override val isRootReady = true
            override fun resolve(request: SongActionRequest) = request
            override fun planDownloads(songs: Collection<Song>): ManagedDownloadPlan = error("Unused")
            override suspend fun confirmDownloads(
                plan: ManagedDownloadPlan,
                quality: AudioQuality,
            ): ManagedDownloadBatchResult = error("Unused")
            override suspend fun admitDownloads(songs: Collection<Song>, quality: AudioQuality?): ManagedDownloadBatchResult = error("Unused")
            override suspend fun admitLiteDownloads(songs: Collection<Song>, quality: AudioQuality?): ManagedDownloadBatchResult = error("Unused")
            override suspend fun admitLiteAlbumDownloads(candidates: Collection<LiteAlbumDownloadCandidate>): LiteAlbumDownloadBatchResult = error("Unused")
            override fun admit(song: Song, quality: AudioQuality) = false
            override fun performActiveDownloadAction(managedDownloadId: String, action: ManagedDownloadActiveAction): Boolean {
                assertEquals(request.stableId, managedDownloadId); actions += action
                active = active.map { it.copy(phase = if (action == ManagedDownloadActiveAction.Pause) ManagedDownloadActivePhase.Paused else ManagedDownloadActivePhase.Transferring) }
                return true
            }
            override suspend fun prepareLocalPlayback(entries: List<PlaybackQueueEntry>, startIndex: Int) = ManagedLocalPlaybackPreparation.Ready(entries, startIndex)
            override suspend fun deleteTracks(trackIds: Collection<String>): ManagedDownloadDeleteSummary = error("Unused")
        }
        var played: List<PlaybackQueueEntry> = emptyList()
        var visible by mutableStateOf(true)
        compose.setContent { KugouConceptTheme { if (visible) LocalDownloadScreen(emptyPlaybackControllerState(), {}, { _, _ -> }, {}, {}, {},
            Stage1ExternalLocalLibraryState(), library, mediaPermissionGranted = true, onPlayQueueEntries = { entries, _ -> played = entries }) } }
        compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("50%").assertExists()
        compose.onNodeWithContentDescription("暂停").performClick()
        compose.onNodeWithText("已暂停").assertExists()
        compose.runOnIdle { visible = false }
        compose.runOnIdle { visible = true }
        compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("已暂停").assertExists()
        compose.onNodeWithText("50%").assertExists()
        compose.onNodeWithContentDescription("继续").performClick()
        assertEquals(listOf(ManagedDownloadActiveAction.Pause, ManagedDownloadActiveAction.Resume), actions)
        compose.runOnIdle { active = active.map { it.copy(bytesTransferred = 6, progressFraction = 0.75) } }
        compose.onNodeWithText("75%").assertExists()
        compose.runOnIdle { active = active.map { it.copy(phase = ManagedDownloadActivePhase.FailedTransfer) } }
        compose.onNodeWithContentDescription("重试").performClick()
        assertEquals(ManagedDownloadActiveAction.Retry, actions.last())
        compose.runOnIdle {
            val asset = CompletedDownload(request.stableId, request, null, AudioQuality.Standard, AudioQuality.Standard, hash,
                DownloadContainerFamily.Mp3, "mp3", "audio/mpeg", MediaStoreAssetKey("external_primary", 123), 8, 1,
                ManagedDownloadPresentationMetadata("R5 Download", "Artist", null, null, 1000), ManagedDownloadAvailability.Available)
            active = emptyList(); completed = listOf(completedDownloadLocalTrack(asset)!!)
        }
        compose.onNodeWithText("50%").assertDoesNotExist()
        compose.onNodeWithText("R5 Download").performClick()
        compose.runOnIdle {
            val entry = played.single()
            assertEquals(PlaybackQueueSource.ManagedDownload, entry.source)
            assertTrue(entry.sourceContext is PlaybackSourceContext.LocalMediaLocation)
            val description = Media3PlaybackSourceAdapter().describe(entry) as MediaItemAdaptation.Available
            assertTrue(description.descriptor.uri!!.startsWith("content://media/"))
        }
    }
    @Test fun realAlbumHeaderOpensNativeConfirmationAndAdmitsTypedIdentity() { albumClick(false) }
    @Test fun realAlbumRowOpensNativeConfirmationAndAdmitsTypedIdentity() { albumClick(true) }
    private fun albumClick(row: Boolean) {
        val (id, owner) = albumOwner()
        var admitted: List<LiteAlbumDownloadCandidate> = emptyList()
        compose.setContent { KugouConceptTheme { LiteAlbumDetailDestination(id, {}, emptyPlaybackControllerState(), { _, _ -> }, {},
            onDownloadsAdmitted = { candidates -> admitted = candidates.toList(); LiteAlbumDownloadBatchResult(
                ManagedDownloadBatchResult(candidates.size, candidates.size, 0, 0, 0, 0), 0, 0, 0) }, stateOwner = owner) } }
        if (row) {
            compose.onAllNodes(hasContentDescription("的更多操作", substring = true)).onFirst().performClick()
            compose.onAllNodesWithText("下载").onLast().performClick()
        } else {
            compose.onNodeWithText("下载").performClick()
        }
        compose.onNodeWithText("选择下载音质").assertExists()
        compose.onNodeWithText("标准音质").assertIsEnabled()
        listOf("HQ 高品音质", "SQ 无损音质", "Hi-Res 音质").forEach { label ->
            compose.onNodeWithText(label).assertIsNotEnabled().performClick()
        }
        compose.onNodeWithText("下载已选歌曲").performClick()
        compose.runOnIdle {
            assertEquals(1, admitted.size)
            assertEquals(id.value, admitted.single().identity.albumId)
            assertTrue(R6DownloadCapabilityShadow.queries > 0)
        }
        compose.onNodeWithText("已加入下载 1 首", substring = true).assertExists()
    }

    private fun albumCandidate(): Pair<LiteAlbumId, LiteAlbumDownloadCandidate> {
        val id = LiteAlbumId.of(960399)
        fun fixture(name: String) = javaClass.classLoader!!.getResource("lite-album-real/$name")!!.readText()
        val detail = (KugouLiteAlbumRealResponse.detail(id, 200, fixture("detail.json")) as LiteAlbumParsed.Success).value
        val page = (KugouLiteAlbumRealResponse.songs(id, 1, 30, 200, fixture("songlist.json")) as LiteAlbumParsed.Success).value
        return id to requireNotNull(liteAlbumDownloadCandidate(detail, page.members.first()))
    }

    @Test fun realAlbumPageObservesPersistentProgressActionsCompletionAndLocalPlayback() {
        val (id, candidate) = albumCandidate()
        val (_, owner) = albumOwner()
        val request = DownloadRequestIdentity(
            songRef = null,
            requestedQuality = AudioQuality.Standard,
            providerContentKey = candidate.candidateHash,
            nativeAlbum = candidate.identity,
        )
        var active by mutableStateOf(
            listOf(
                ActiveManagedDownload(
                    managedDownloadId = request.stableId,
                    songId = candidate.identity.stableKey,
                    title = candidate.presentation.title,
                    artist = candidate.presentation.artist,
                    album = candidate.presentation.album,
                    artworkUrl = candidate.presentation.artworkUrl,
                    durationMs = candidate.presentation.durationMs,
                    requestedQuality = AudioQuality.Standard,
                    resolvedQuality = AudioQuality.Standard,
                    phase = ManagedDownloadActivePhase.Transferring,
                    bytesTransferred = 4,
                    expectedBytes = 8,
                    progressFraction = 0.5,
                ),
            ),
        )
        var completed by mutableStateOf<List<DownloadedKugouTrack>>(emptyList())
        val actions = mutableListOf<ManagedDownloadActiveAction>()
        var played = emptyList<PlaybackQueueEntry>()
        var visible by mutableStateOf(true)
        var reconciliations = 0

        compose.setContent {
            KugouConceptTheme {
                if (visible) {
                    LiteAlbumDetailDestination(
                        albumId = id,
                        onBack = {},
                        playerState = emptyPlaybackControllerState(),
                        onPlayQueueEntries = { entries, _ -> played = entries },
                        onPlayPause = {},
                        onDownloadsAdmitted = { error("Managed Album row must not duplicate-admit") },
                        activeDownloads = active,
                        completedDownloads = completed,
                        onActiveDownloadAction = { managedId, action ->
                            assertEquals(request.stableId, managedId)
                            actions += action
                            active = active.map {
                                it.copy(
                                    phase = when (action) {
                                        ManagedDownloadActiveAction.Pause -> ManagedDownloadActivePhase.Paused
                                        ManagedDownloadActiveAction.Resume,
                                        ManagedDownloadActiveAction.Retry -> ManagedDownloadActivePhase.Transferring
                                        ManagedDownloadActiveAction.Cancel -> ManagedDownloadActivePhase.FailedTransfer
                                    },
                                )
                            }
                            true
                        },
                        onReconcileDownloads = { reconciliations++ },
                        stateOwner = owner,
                    )
                }
            }
        }

        compose.onNodeWithText("下载中 50%").assertExists()
        compose.onNodeWithText("暂停").performClick()
        compose.onNodeWithText("已暂停 50%").assertExists()
        compose.runOnIdle { visible = false }
        compose.runOnIdle { visible = true }
        compose.onNodeWithText("已暂停 50%").assertExists()
        compose.onNodeWithText("继续").performClick()
        compose.runOnIdle { active = active.map { it.copy(phase = ManagedDownloadActivePhase.FailedTransfer) } }
        compose.onNodeWithText("重试").performClick()
        assertEquals(
            listOf(
                ManagedDownloadActiveAction.Pause,
                ManagedDownloadActiveAction.Resume,
                ManagedDownloadActiveAction.Retry,
            ),
            actions,
        )

        compose.runOnIdle {
            val durable = CompletedDownload(
                managedDownloadId = request.stableId,
                requestIdentity = request,
                songRef = null,
                requestedQuality = AudioQuality.Standard,
                resolvedQuality = AudioQuality.Standard,
                providerRenditionHash = candidate.candidateHash,
                containerFamily = DownloadContainerFamily.Mp3,
                extension = "mp3",
                mimeType = "audio/mpeg",
                mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 321),
                byteSize = 8,
                completedAtEpochMillis = 1,
                presentation = candidate.presentation,
                availability = ManagedDownloadAvailability.Available,
            )
            active = emptyList()
            completed = listOf(requireNotNull(completedDownloadLocalTrack(durable)))
        }
        compose.onNodeWithText("已下载").assertExists()
        compose.onAllNodesWithText(candidate.presentation.title).onLast().performClick()
        compose.runOnIdle {
            val entry = played.single()
            assertEquals(PlaybackQueueSource.ManagedDownload, entry.source)
            assertTrue(entry.sourceContext is PlaybackSourceContext.LocalMediaLocation)
            val adaptation = Media3PlaybackSourceAdapter().describe(entry) as MediaItemAdaptation.Available
            assertTrue(adaptation.descriptor.uri!!.startsWith("content://media/"))
        }

        compose.runOnIdle { completed = emptyList() }
        compose.onNodeWithText("已下载").assertDoesNotExist()
        assertTrue(reconciliations >= 2)
    }
}

/** Injects only the otherwise noninjectable Album capability boundary; sockets remain forbidden. */
@Implements(value = KugouDownloadQualityCapabilityRepository::class, isInAndroidSdk = false)
class R6DownloadCapabilityShadow {
    @Implementation fun query(request: DownloadCapabilityQuery, continuation: Continuation<DownloadCapabilityResult>): Any {
        queries++
        return DownloadCapabilityResult.Success(listOf(DownloadQualityCapability(AudioQuality.Standard, request.providerContentHash, access)))
    }
    companion object { var queries = 0; var access: DownloadAccess = DownloadAccess.Free }
}
