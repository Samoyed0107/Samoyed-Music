package com.wenking.samoyedmusic

import android.app.Application
import android.app.Activity

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.player.usesMiniPlayerScrollBehind
import com.wenking.samoyedmusic.feature.player.FloatingMiniPlayerLayout
import com.wenking.samoyedmusic.feature.player.PlayerAppearance
import com.wenking.samoyedmusic.feature.player.motion.PlayerMotionScene
import com.wenking.samoyedmusic.feature.player.motion.PlayerMorphOverlay
import com.wenking.samoyedmusic.feature.player.motion.rememberPlayerMotion
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.player.PlayerAppearancePreferenceStore
import com.wenking.samoyedmusic.core.navigation.AppDestination
import androidx.compose.foundation.pager.rememberPagerState
import com.wenking.samoyedmusic.core.navigation.KcpNavHost
import com.wenking.samoyedmusic.core.navigation.TopLevelNavigation
import com.wenking.samoyedmusic.core.navigation.navigateToFullPlayer
import com.wenking.samoyedmusic.core.navigation.navigateToSearch
import com.wenking.samoyedmusic.core.navigation.navigateToRecognition
import com.wenking.samoyedmusic.core.navigation.navigateToSettings
import com.wenking.samoyedmusic.core.navigation.navigateToLogin
import com.wenking.samoyedmusic.core.navigation.navigateToTopLevel
import com.wenking.samoyedmusic.core.navigation.restoreAfterLogin
import com.wenking.samoyedmusic.core.sharing.launchSystemShare
import com.wenking.samoyedmusic.core.sharing.textSharePayload
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceOwner
import com.wenking.samoyedmusic.feature.download.standardDownloadConfirmationFeedback
import com.wenking.samoyedmusic.feature.download.liteDownloadConfirmationFeedback
import com.wenking.samoyedmusic.feature.discover.DiscoverTarget
import com.wenking.samoyedmusic.feature.cloud.cloudPlayerMoreActionRequest
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacityStateOwner
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadStateOwner
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteStateOwner
import com.wenking.samoyedmusic.feature.cloud.provider.cloudDeleteAuthBinding
import com.wenking.samoyedmusic.feature.cloud.provider.refreshCloudReadIfCurrent
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRootViewModel
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntimes
import com.wenking.samoyedmusic.data.remote.kugou.KugouRemotePlaybackSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouAuthenticatedSourceRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerClient
import com.wenking.samoyedmusic.feature.account.purchased.KugouPurchasedPlaybackEvidenceSource
import com.wenking.samoyedmusic.feature.account.write.AccountPlaylistSourceEvidenceResolver
import com.wenking.samoyedmusic.feature.account.write.accountFavoriteSourcePreflightAllowed
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSong
import com.wenking.samoyedmusic.feature.account.write.CollectAlbumCommand
import com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate
import com.wenking.samoyedmusic.feature.account.write.accountPlaylistSourceEvidenceEligible
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.accountCloudReadAuthorityOrNull
import com.wenking.samoyedmusic.feature.account.auth.accountCloudWriteAuthorityOrNull
import com.wenking.samoyedmusic.feature.account.auth.accountCollectionReadAuthorityOrNull
import com.wenking.samoyedmusic.feature.account.auth.accountCollectionMutationUiContextOrNull
import com.wenking.samoyedmusic.feature.account.auth.accountListeningRankReadAuthorityOrNull
import com.wenking.samoyedmusic.feature.account.auth.accountProfileReadAuthorityOrNull
import com.wenking.samoyedmusic.feature.account.auth.accountPrivateAuthorityOrNull
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowOwner
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryStateOwner
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistRouteRef
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankStateOwner
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod as ProviderListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.session.AccountSessionController
import com.wenking.samoyedmusic.feature.account.session.AccountSessionControllerSaver
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.account.session.toAccountSessionState
import com.wenking.samoyedmusic.feature.account.write.AccountWriteStateOwner
import com.wenking.samoyedmusic.feature.account.write.AccountWriteState
import com.wenking.samoyedmusic.feature.account.write.acknowledgedPlaylistSave
import com.wenking.samoyedmusic.feature.account.write.blocksLitePlaylistSave
import com.wenking.samoyedmusic.feature.account.write.AccountWritePublishedResult
import com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteWriteAction
import com.wenking.samoyedmusic.feature.account.write.accountSongFavoriteMembership
import com.wenking.samoyedmusic.feature.account.write.rememberAccountFavoriteActionEnabled
import com.wenking.samoyedmusic.feature.account.write.accountWriteSuccessMessage
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.account.write.AccountRemotePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.AccountLiteRemotePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.LitePlaylistSourceIdentity
import com.wenking.samoyedmusic.feature.account.write.AccountRoutePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.CreatePlaylistCommand
import com.wenking.samoyedmusic.feature.account.write.SavePlaylistCommand
import com.wenking.samoyedmusic.feature.account.write.accountFavoriteWriteAction
import com.wenking.samoyedmusic.feature.account.write.accountFavoriteMembership
import com.wenking.samoyedmusic.feature.account.write.accountOwnedAddTargets
import com.wenking.samoyedmusic.feature.account.write.accountLiteWriteSongEvidence
import com.wenking.samoyedmusic.feature.account.write.accountPlaylistAddWriteSongEvidence
import com.wenking.samoyedmusic.feature.account.write.accountResolvedPlaybackWriteSongEvidence
import com.wenking.samoyedmusic.feature.account.write.accountRemotePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.accountLiteRemotePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.accountRoutePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.accountWriteSongEvidence
import com.wenking.samoyedmusic.feature.player.CanonicalMiniPlayer
import com.wenking.samoyedmusic.feature.player.PlayerLyrics
import com.wenking.samoyedmusic.feature.player.PlayerQualityInformationSurface
import com.wenking.samoyedmusic.feature.player.PlayerQualitySelectorContext
import com.wenking.samoyedmusic.feature.entitydetail.FakeVideoPlaybackController
import com.wenking.samoyedmusic.feature.favorite.FakeFavoritesData
import com.wenking.samoyedmusic.feature.player.queue.PlaybackQueueOverlay
import com.wenking.samoyedmusic.feature.player.rememberFakeFavoriteUiState
import com.wenking.samoyedmusic.feature.search.SearchHistoryStateOwner
import com.wenking.samoyedmusic.feature.profile.provider.ProfileStateOwner
import com.wenking.samoyedmusic.feature.songaction.SongAction
import com.wenking.samoyedmusic.feature.songaction.SongActionCapabilities
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.SongActionConfirmationSurface
import com.wenking.samoyedmusic.feature.songaction.SongActionHandlers
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.PlayerMoreActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongInformation
import com.wenking.samoyedmusic.feature.songaction.SongInformationSurface
import com.wenking.samoyedmusic.feature.songaction.SongOverflowSurface
import com.wenking.samoyedmusic.feature.songaction.dispatchSongAction
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.feature.songaction.playerMoreActionsFor
import com.wenking.samoyedmusic.feature.songaction.playbackPresentationInformation
import com.wenking.samoyedmusic.feature.songaction.songActionsFor
import com.wenking.samoyedmusic.feature.songaction.toPlayerMoreActionRequest
import com.wenking.samoyedmusic.feature.songaction.toSongActionRequestOrNull
import com.wenking.samoyedmusic.feature.playlist.NewPlaylistSurface
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddTargetState
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddToSurface
import com.wenking.samoyedmusic.feature.playlist.ExistingPlaylistMembership
import com.wenking.samoyedmusic.feature.playlist.verifiedCreatedOwnedPlaylistRoute
import com.wenking.samoyedmusic.feature.playlist.LiteSongDownloadQualitySurface
import com.wenking.samoyedmusic.feature.playlist.liteDownloadAuthorityGenerationOrNull
import com.wenking.samoyedmusic.feature.playlist.isCurrentLiteDownloadAuthorityGeneration
import com.wenking.samoyedmusic.feature.playlist.StandardSongDownloadQualitySurface
import com.wenking.samoyedmusic.feature.playlist.defaultStage1PlaylistLibraryState
import com.wenking.samoyedmusic.feature.download.ManagedLocalPlaybackPreparation
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.download.DownloadLibraryProjection
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate
import com.wenking.samoyedmusic.feature.download.admitProviderNativeDownloads
import com.wenking.samoyedmusic.feature.download.providerNativeDownloadCandidate
import com.wenking.samoyedmusic.feature.entitydetail.LiteAlbumDownloadConfirmation
import com.wenking.samoyedmusic.feature.download.isLiteDownloadRequest
import com.wenking.samoyedmusic.feature.download.canOfferSongQualityUpgrade
import com.wenking.samoyedmusic.feature.download.ProductionDownloadRootViewModel
import com.wenking.samoyedmusic.feature.localmusic.LocalLibraryProjectionOwner
import com.wenking.samoyedmusic.feature.localmusic.LocalExternalTrack
import com.wenking.samoyedmusic.feature.localmusic.Stage1ExternalLocalLibraryState
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.localTrackSongActionRequest
import com.wenking.samoyedmusic.feature.localmusic.withAuthoritativeLocalRemoval
import com.wenking.samoyedmusic.feature.library.MyCapability
import com.wenking.samoyedmusic.feature.library.MyCapabilityAccess
import com.wenking.samoyedmusic.feature.library.canRetryMyValidation
import com.wenking.samoyedmusic.feature.library.resolveMyCapability
import com.wenking.samoyedmusic.feature.update.AppUpdateContract
import com.wenking.samoyedmusic.feature.update.AppUpdateController
import com.wenking.samoyedmusic.feature.update.AppUpdateDialog
import com.wenking.samoyedmusic.feature.update.AppUpdateUiState
import com.wenking.samoyedmusic.feature.update.openAppUpdateReleasesPage
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueDiagnosticSource
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlayerController
import com.wenking.samoyedmusic.playback.playFromLyric
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val MISSING_MANAGED_LOCAL_PLAYBACK_MESSAGE = "本地文件已不存在，无法播放"

/** All app-root play selections are accepted and finally dispatched on the Compose main thread. */
internal class PlaybackSelectionGate {
    private var generation = 0L
    fun accept(): Long = ++generation
    fun isCurrent(ticket: Long): Boolean = ticket == generation
    fun dispatchIfCurrent(ticket: Long, dispatch: () -> Unit): Boolean {
        if (ticket != generation) return false
        // No suspension between this check and dispatch; both occur on the main thread.
        dispatch()
        return true
    }
}

internal suspend fun resolvePreferredOrOriginal(
    entries: List<PlaybackQueueEntry>,
    resolve: suspend (List<PlaybackQueueEntry>) -> List<PlaybackQueueEntry>,
): List<PlaybackQueueEntry> = try {
    resolve(entries)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    // Reconciliation failure is not proof of Missing; never trust stale Available local metadata.
    entries
}

internal fun accountLibraryStateForCurrentContext(
    state: AccountLibraryState,
    currentContext: AuthenticatedRequestContext?,
): AccountLibraryState {
    if (currentContext == null) return AccountLibraryState.Idle
    val content = state as? AccountLibraryState.Content ?: return state
    return if (content.snapshot.accountIdentity == currentContext.accountIdentity &&
        content.snapshot.sessionGeneration == currentContext.sessionGeneration
    ) {
        content
    } else {
        AccountLibraryState.Idle
    }
}

internal suspend fun dispatchLocalPlaybackWithManagedTruth(
    entries: List<PlaybackQueueEntry>,
    startIndex: Int,
    prepare: suspend (List<PlaybackQueueEntry>, Int) -> ManagedLocalPlaybackPreparation,
    onPlay: (List<PlaybackQueueEntry>, Int) -> Unit,
    onMissing: suspend (String) -> Unit,
) {
    when (val preparation = prepare(entries, startIndex)) {
        is ManagedLocalPlaybackPreparation.Ready -> onPlay(preparation.entries, preparation.startIndex)
        ManagedLocalPlaybackPreparation.MissingSelectedAsset -> onMissing(MISSING_MANAGED_LOCAL_PLAYBACK_MESSAGE)
    }
}
internal fun playbackQueueSourceFor(context: SongActionContext): PlaybackQueueSource =
    if (context == SongActionContext.CloudLibrary) {
        PlaybackQueueSource.PrivateMusicCloud
    } else {
        PlaybackQueueSource.RemoteCatalog
    }

internal fun enqueueSongActionNext(
    playerController: PlayerController,
    request: SongActionRequest,
) {
    if (!request.capabilities.canPlayNext || (request.context == SongActionContext.CloudLibrary && request.playbackEntry == null)) return
    request.playbackEntry?.let { entry ->
        playerController.enqueueNextEntries(listOf(entry))
        return
    }
    playerController.enqueueNextFromSource(
        songs = listOf(request.song),
        source = playbackQueueSourceFor(request.context),
    )
}

internal fun enqueueSongActionNext(
    playerController: PlayerController,
    request: PlayerMoreActionRequest,
) {
    if (!request.capabilities.canPlayNext || (request.context == SongActionContext.CloudLibrary && request.playbackEntry == null)) return
    request.playbackEntry?.let { entry ->
        playerController.enqueueNextEntries(listOf(entry))
        return
    }
    val song = request.song ?: return
    playerController.enqueueNextFromSource(
        songs = listOf(song),
        source = playbackQueueSourceFor(request.context),
    )
}

internal enum class PlayerSidePane { None, Queue, Comments }

internal enum class PlayerSidePaneBackAction { CloseCommentsFloor, ClosePane }

internal fun playerSidePaneBackAction(
    pane: PlayerSidePane,
    commentsFloorOpen: Boolean,
): PlayerSidePaneBackAction =
    if (pane == PlayerSidePane.Comments && commentsFloorOpen) {
        PlayerSidePaneBackAction.CloseCommentsFloor
    } else {
        PlayerSidePaneBackAction.ClosePane
    }

internal class QueueModalBackHandler(
    onDismissQueue: () -> Unit,
) : NavigationEventHandler<NavigationEventInfo.None>(
    initialInfo = NavigationEventInfo.None,
    isBackEnabled = false,
) {
    private var onDismissQueue = onDismissQueue

    fun update(enabled: Boolean, onDismissQueue: () -> Unit) {
        this.onDismissQueue = onDismissQueue
        isBackEnabled = enabled
    }

    override fun onBackCompleted() {
        onDismissQueue()
    }
}

@Composable
private fun QueueModalBackAuthority(
    enabled: Boolean,
    onDismissQueue: () -> Unit,
) {
    val owner = checkNotNull(LocalNavigationEventDispatcherOwner.current) {
        "SamoyedMusicApp requires a NavigationEventDispatcherOwner"
    }
    val handler = remember(owner) { QueueModalBackHandler(onDismissQueue) }

    SideEffect {
        handler.update(enabled = enabled, onDismissQueue = onDismissQueue)
    }
    DisposableEffect(owner, handler) {
        owner.navigationEventDispatcher.addHandler(
            handler = handler,
            priority = NavigationEventDispatcher.PRIORITY_OVERLAY,
        )
        onDispose { handler.remove() }
    }
}

internal fun resolvePlayerMoreRequest(
    playerState: PlayerUiState,
    downloadLibrary: DownloadLibraryProjection,
    externalLocalTracks: List<LocalExternalTrack>,
    anchor: com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor,
    currentPlayerState: (() -> PlayerUiState?)? = null,
    onOccurrenceRejected: () -> Unit = {},
): PlayerMoreActionRequest? {
    val current = playerState.currentOccurrence
    if (playerState.currentQueueSource == PlaybackQueueSource.ProviderNativeRemote) {
        val current = playerState.currentOccurrence ?: return null
        val occurrenceAuthority = com.wenking.samoyedmusic.feature.songaction.PlayerMoreOccurrenceAuthorization(
            original = current.takeIf { entry ->
                playerState.queueEntries.count { it.occurrenceId == entry.occurrenceId } == 1
            },
            currentPlayerState = currentPlayerState,
            onRejected = onOccurrenceRejected,
        )
        val candidate = providerNativeDownloadCandidate(current)
        val nativeDownloadState = candidate?.let {
            downloadLibrary.resolveProviderNativeDownloadState(
                it,
                occurrenceAuthority::authorize,
            )
        } ?: com.wenking.samoyedmusic.feature.songaction.SongDownloadState.Unsupported
        return providerNativePlayerMoreActionRequest(
            current,
            anchor,
            playerState.qualityInfo?.manualSwitchSupported == true,
            canDownload = candidate != null,
            downloadState = nativeDownloadState,
            playerMoreOccurrence = occurrenceAuthority,
        )
    }
    if (playerState.currentQueueSource == PlaybackQueueSource.PrivateMusicCloud) {
        val current = playerState.currentOccurrence ?: return null
        return cloudPlayerMoreActionRequest(current, anchor)
    }
    val song = playerState.currentSong ?: return null
    val currentLocation = (current?.sourceContext as? com.wenking.samoyedmusic.playback.PlaybackSourceContext.LocalMediaLocation)?.location
    val managedDownload = if (current?.source == PlaybackQueueSource.ManagedDownload && currentLocation != null) {
        downloadLibrary.downloadedTracks.singleOrNull { track ->
            track.song.id == song.id && track.managedDownloadId != null && track.localLocation == currentLocation
        }
    } else null
    val externalLocal = if (current?.source == PlaybackQueueSource.LocalLibrary && currentLocation != null) {
        externalLocalTracks.singleOrNull { track ->
            track.membershipAuthoritative && track.asPlaybackSong().id == song.id &&
                track.localLocation == currentLocation
        }
    } else null
    val baseRequest = when {
        managedDownload != null -> localTrackSongActionRequest(
            track = managedDownload,
            context = SongActionContext.DownloadCollection,
            anchor = anchor,
        )
        externalLocal != null -> localTrackSongActionRequest(
            track = externalLocal,
            context = SongActionContext.LocalLibrary,
            anchor = anchor,
        )
        current?.source == PlaybackQueueSource.ManagedDownload ||
            current?.source == PlaybackQueueSource.LocalLibrary -> return PlayerMoreActionRequest(
                song = song, title = current.presentation.title,
                context = SongActionContext.DownloadCollection,
                capabilities = SongActionCapabilities(canPlayNext = true, canDownload = false, canShare = false),
                information = playbackPresentationInformation(current.presentation),
                anchor = anchor, playbackEntry = current,
            )
        else -> remoteSongActionRequest(
            song = song,
            context = SongActionContext.RemoteCatalog,
            anchor = anchor,
        )
    }
    return downloadLibrary.resolve(baseRequest.copy(
        playbackEntry = current,
        playerMoreOccurrence = com.wenking.samoyedmusic.feature.songaction.PlayerMoreOccurrenceAuthorization(
            original = current?.takeIf { entry ->
                playerState.queueEntries.count { it.occurrenceId == entry.occurrenceId } == 1
            },
            currentPlayerState = currentPlayerState,
            onRejected = onOccurrenceRejected,
        ),
    )).toPlayerMoreActionRequest()
}

internal fun providerNativePlayerMoreActionRequest(
    playbackEntry: com.wenking.samoyedmusic.playback.PlaybackQueueEntry,
    anchor: com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor? = null,
    qualitySwitchAvailable: Boolean = false,
    canDownload: Boolean = false,
    downloadState: com.wenking.samoyedmusic.feature.songaction.SongDownloadState =
        com.wenking.samoyedmusic.feature.songaction.SongDownloadState.Unsupported,
    playerMoreOccurrence: com.wenking.samoyedmusic.feature.songaction.PlayerMoreOccurrenceAuthorization? = null,
): PlayerMoreActionRequest? {
    if (playbackEntry.source != PlaybackQueueSource.ProviderNativeRemote) return null
    if (playbackEntry.sourceContext !is com.wenking.samoyedmusic.playback.PlaybackSourceContext.KugouProviderNativeResolution) return null
    if (playbackEntry.song != null) return null
    val nativeRequest = com.wenking.samoyedmusic.feature.songaction.ProviderNativeSongActionRequest(
        title = playbackEntry.presentation.title,
        context = SongActionContext.RemoteCatalog,
        capabilities = SongActionCapabilities(
            canPlayNext = true,
            favoriteSong = null,
            playlistSong = null,
            canAddToPlaylist = false,
            canDownload = canDownload,
            downloadState = downloadState,
            canShare = true,
            canShowInformation = true,
        ),
        information = playbackPresentationInformation(playbackEntry.presentation),
        playbackEntry = playbackEntry,
        anchor = anchor,
        playerMoreOccurrence = playerMoreOccurrence,
    )
    return PlayerMoreActionRequest(
        song = null,
        title = playbackEntry.presentation.title,
        context = SongActionContext.RemoteCatalog,
        capabilities = nativeRequest.capabilities,
        information = nativeRequest.information,
        anchor = anchor,
        playbackEntry = playbackEntry,
        playerMoreOccurrence = playerMoreOccurrence,
        nativeRemoteQualitySwitchAvailable = qualitySwitchAvailable &&
            playbackEntry.remoteBinding?.provenance == com.wenking.samoyedmusic.core.remote.KugouBackendProvenance.Known(
                com.wenking.samoyedmusic.core.remote.KugouBackend.LITE),
        providerNativeRequest = nativeRequest,
    )
}

internal fun resolvePlayerMoreDownload(
    request: PlayerMoreActionRequest,
    resolve: (SongActionRequest) -> SongActionRequest,
): PlayerMoreActionRequest {
    // Keep the completion captured when More opened, including its generation/CAS callback.
    // Re-resolution must not grant an old menu authority over a replacement completion.
    when (request.capabilities.downloadState) {
        is com.wenking.samoyedmusic.feature.songaction.SongDownloadState.CompletedManaged,
        is com.wenking.samoyedmusic.feature.songaction.SongDownloadState.Unverified,
        is com.wenking.samoyedmusic.feature.songaction.SongDownloadState.DeleteFailed,
        -> return request
        else -> Unit
    }
    return request.toSongActionRequestOrNull()?.let(resolve)?.toPlayerMoreActionRequest() ?: request
}

internal fun resolvePlayerMoreRequest(
    playerState: PlayerUiState,
    downloadLibrary: DownloadLibraryProjection,
    externalLocalLibrary: Stage1ExternalLocalLibraryState,
    anchor: com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor,
    removalInProgress: () -> Boolean = { false },
    onRemoveImportedExternal: (MediaStoreAssetKey) -> Boolean,
    currentPlayerState: (() -> PlayerUiState?)? = null,
    onOccurrenceRejected: () -> Unit = {},
): PlayerMoreActionRequest? = resolvePlayerMoreRequest(
    playerState = playerState,
    downloadLibrary = downloadLibrary,
    externalLocalTracks = externalLocalLibrary.externalTracks,
    anchor = anchor,
    currentPlayerState = currentPlayerState,
    onOccurrenceRejected = onOccurrenceRejected,
)?.let { request ->
    val canonicalRequest = request.toSongActionRequestOrNull() ?: return@let request
    canonicalRequest.withAuthoritativeLocalRemoval(
        externalLibrary = externalLocalLibrary,
        removalInProgress = removalInProgress,
        onRemoveImportedExternal = onRemoveImportedExternal,
    ).toPlayerMoreActionRequest()
}

@Composable
fun SamoyedMusicApp(
    playerController: PlayerController,
    playerLyrics: PlayerLyrics,
    searchHistoryStateOwner: SearchHistoryStateOwner,
    authRootViewModel: ProductionAuthRootViewModel,
    downloadRootViewModel: ProductionDownloadRootViewModel,
    onLoginRequested: (LoginRequest) -> Unit = {},
    onQueueRequested: () -> Unit = {},
    onPlayerMoreRequested: () -> Unit = {},
    onDiscoverHeroTargetRequested: (DiscoverTarget) -> Unit = {},
    onLoginSuccess: () -> Unit = {},
    appUpdateController: AppUpdateController? = null,
    isSplashFinished: Boolean = true,
    onOpenAppUpdateReleases: ((String) -> Boolean)? = null,
) {
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val playbackSelectionGate = remember { PlaybackSelectionGate() }
    val snackbarHostState = remember { SnackbarHostState() }
    val appUpdateUiState = if (appUpdateController != null) {
        appUpdateController.uiState.collectAsState().value
    } else {
        AppUpdateUiState()
    }
    LaunchedEffect(isSplashFinished, appUpdateController) {
        if (isSplashFinished) {
            appUpdateController?.triggerAutoCheckIfNeeded()
        }
    }
    LaunchedEffect(appUpdateController) {
        val controller = appUpdateController ?: return@LaunchedEffect
        var lastShownFeedbackId = 0L
        controller.uiState.collect { state ->
            val feedback = state.manualFeedback ?: return@collect
            if (feedback.id != lastShownFeedbackId) {
                lastShownFeedbackId = feedback.id
                controller.consumeManualFeedback(feedback.id)
                uiScope.launch {
                    snackbarHostState.showSnackbar(feedback.message)
                }
            }
        }
    }
    val navController = rememberNavController()
    val topLevelPagerState = rememberPagerState(pageCount = { AppDestination.topLevelDestinations.size })
    val accountSessionController = rememberSaveable(saver = AccountSessionControllerSaver) {
        AccountSessionController()
    }
    val backendPreferenceOwner = remember(context.applicationContext) {
        KugouBackendPreferenceOwner.production(context.applicationContext)
    }
    val backendPreference by backendPreferenceOwner.state.collectAsState()
    val selectedBackend = backendPreference.backend
    val authState = authRootViewModel.authState(selectedBackend)
    val accountSessionState = authState.toAccountSessionState()
    val liteDownloadAuthorityGeneration = liteDownloadAuthorityGenerationOrNull(
        selectedBackend = selectedBackend,
        context = authRootViewModel.authenticatedRequestContext(KugouBackend.LITE),
    )
    // Collection-only mutation intent authority. Exact Lite operation gates remain in Repository.
    val authenticatedRequestContext = accountCollectionMutationUiContextOrNull(
        selectedBackend,
        authRootViewModel.authenticatedRequestContext(selectedBackend),
    )
    val cloudReadAuthenticatedRequestContext = accountCloudReadAuthorityOrNull(
        selectedBackend,
        authRootViewModel.authenticatedRequestContext(selectedBackend),
    )
    val profileAuthenticatedRequestContext = accountProfileReadAuthorityOrNull(
        selectedBackend,
        authRootViewModel.authenticatedRequestContext(selectedBackend),
    )
    val collectionAuthenticatedRequestContext = accountCollectionReadAuthorityOrNull(
        selectedBackend,
        authRootViewModel.authenticatedRequestContext(selectedBackend),
    )
    val listeningRankAuthenticatedRequestContext = accountListeningRankReadAuthorityOrNull(
        selectedBackend,
        authRootViewModel.authenticatedRequestContext(selectedBackend),
    )
    val cloudWriteAuthenticatedRequestContext = accountCloudWriteAuthorityOrNull(
        selectedBackend,
        authRootViewModel.authenticatedRequestContext(selectedBackend),
    )
    val cloudUploadCurrentContext = remember(authRootViewModel, backendPreferenceOwner) {
        {
            val backend = backendPreferenceOwner.state.value.backend
            accountCloudWriteAuthorityOrNull(
                backend,
                authRootViewModel.authenticatedRequestContext(backend),
            )
        }
    }
    val cloudDeleteAuthBinding = cloudWriteAuthenticatedRequestContext?.cloudDeleteAuthBinding()
    val cloudReadStateOwner: CloudReadStateOwner = viewModel(
        factory = remember(authRootViewModel, backendPreferenceOwner) {
            CloudReadStateOwner.productionFactory {
                val backend = backendPreferenceOwner.state.value.backend
                accountCloudReadAuthorityOrNull(
                    backend,
                    authRootViewModel.authenticatedRequestContext(backend),
                )
            }
        },
    )
    val cloudCapacityStateOwner: CloudCapacityStateOwner = viewModel(
        factory = remember(authRootViewModel, backendPreferenceOwner, cloudReadStateOwner) {
            CloudCapacityStateOwner.productionFactory(
                currentContext = {
                    val backend = backendPreferenceOwner.state.value.backend
                    accountCloudReadAuthorityOrNull(
                        backend,
                        authRootViewModel.authenticatedRequestContext(backend),
                    )
                },
                currentProviderListVersion = {
                    when (val cloudState = cloudReadStateOwner.state) {
                        is CloudReadState.Content -> cloudState.snapshot.providerListVersion
                        is CloudReadState.Empty -> cloudState.snapshot.providerListVersion
                        else -> null
                    }
                },
            )
        },
    )
    val cloudWriteStateOwner: CloudWriteStateOwner = viewModel(
        factory = remember(authRootViewModel, backendPreferenceOwner) {
            CloudWriteStateOwner.productionFactory {
                val backend = backendPreferenceOwner.state.value.backend
                accountCloudWriteAuthorityOrNull(
                    backend,
                    authRootViewModel.authenticatedRequestContext(backend),
                )
            }
        },
    )
    val accountLibraryStateOwner: AccountLibraryStateOwner = viewModel(
        factory = remember(authRootViewModel, backendPreferenceOwner) {
            AccountLibraryStateOwner.productionFactory(
                currentContext = {
                    val backend = backendPreferenceOwner.state.value.backend
                    accountCollectionReadAuthorityOrNull(
                        backend,
                        authRootViewModel.authenticatedRequestContext(backend),
                    )
                },
                onTerminalAuthorizationFailure = { context, failure ->
                    val authFailure = when (failure) {
                        com.wenking.samoyedmusic.feature.account.library.AccountReadFailure.SessionExpired ->
                            com.wenking.samoyedmusic.feature.account.auth.AuthFailure.SessionExpired
                        is com.wenking.samoyedmusic.feature.account.library.AccountReadFailure.RiskVerificationRequired ->
                            com.wenking.samoyedmusic.feature.account.auth.AuthFailure.RiskVerificationRequired(failure.eventId)
                        else -> null
                    }
                    if (authFailure != null) {
                        authRootViewModel.reportAccountReadAuthorizationFailureIfCurrent(context, authFailure)
                    }
                },
            )
        },
    )
    val accountWriteStateOwner: AccountWriteStateOwner = viewModel(
        factory = remember(authRootViewModel, backendPreferenceOwner, accountLibraryStateOwner, context.applicationContext) {
            AccountWriteStateOwner.productionFactory(
                currentContext = {
                    val backend = backendPreferenceOwner.state.value.backend
                    accountCollectionMutationUiContextOrNull(
                        backend,
                        authRootViewModel.authenticatedRequestContext(backend),
                    )
                },
                onReconciledSuccess = accountLibraryStateOwner::refreshAfterMutation,
                onUnverifiedCreate = accountLibraryStateOwner::refreshAfterMutation,
                currentBackendAuthorityRevision = {
                    backendPreferenceOwner.state.value.preferenceRevision
                },
                preserveLitePreparationAuthority = { expectedIdentity, sourceGeneration, current ->
                    authRootViewModel.isLiteRegistrationRecoveryContinuation(
                        accountIdentity = expectedIdentity,
                        sourceGeneration = sourceGeneration,
                        current = current,
                    )
                },
            )
        },
    )
    val artistFollowOwner: ArtistFollowOwner = viewModel(
        key = "artist-follow-${selectedBackend.name}",
        factory = remember(authRootViewModel, backendPreferenceOwner, selectedBackend) {
            ArtistFollowOwner.productionReadOnlyFactory(
                currentContext = {
                    val backend = backendPreferenceOwner.state.value.backend
                    accountCollectionMutationUiContextOrNull(
                        backend,
                        authRootViewModel.authenticatedRequestContext(backend),
                    )
                },
                currentBackendAuthorityRevision = {
                    backendPreferenceOwner.state.value.preferenceRevision
                },
                backend = selectedBackend,
            )
        },
    )
    val mvCollectOwner: com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOwner = viewModel(
        // Separate ViewModel identity on backend switch; old in-flight writes are revoked.
        key = "mv-collect-${selectedBackend.name}",
        factory = remember(authRootViewModel, backendPreferenceOwner, selectedBackend) {
            com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOwner.productionDebugGatedFactory(
                currentContext = {
                    val backend = backendPreferenceOwner.state.value.backend
                    accountCollectionMutationUiContextOrNull(
                        backend,
                        authRootViewModel.authenticatedRequestContext(backend),
                    )
                },
                currentBackendAuthorityRevision = {
                    backendPreferenceOwner.state.value.preferenceRevision
                },
                profile = when (selectedBackend) {
                    KugouBackend.STANDARD -> com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectBackendProfile.Standard1005_20489
                    KugouBackend.LITE -> com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectBackendProfile.Lite3116_11440
                },
            )
        },
    )
    LaunchedEffect(
        selectedBackend,
        backendPreference.preferenceRevision,
        authRootViewModel.authenticatedRequestContext(selectedBackend)?.accountIdentity,
        authRootViewModel.authenticatedRequestContext(selectedBackend)?.sessionGeneration,
    ) {
        artistFollowOwner.refreshAuthBinding()
        mvCollectOwner.refreshAuthBinding()
    }
    val profileStateOwner: ProfileStateOwner = viewModel(
        factory = remember(authRootViewModel, backendPreferenceOwner) {
            ProfileStateOwner.productionFactory {
                val backend = backendPreferenceOwner.state.value.backend
                accountProfileReadAuthorityOrNull(
                    backend,
                    authRootViewModel.authenticatedRequestContext(backend),
                )
            }
        },
    )
    val listeningRankStateOwner: ListeningRankStateOwner = viewModel(
        factory = remember(authRootViewModel, backendPreferenceOwner) {
            ListeningRankStateOwner.productionFactory {
                val backend = backendPreferenceOwner.state.value.backend
                accountListeningRankReadAuthorityOrNull(
                    backend,
                    authRootViewModel.authenticatedRequestContext(backend),
                )
            }
        },
    )
    LaunchedEffect(
        selectedBackend,
        backendPreference.preferenceRevision,
        cloudReadAuthenticatedRequestContext?.accountIdentity,
        cloudReadAuthenticatedRequestContext?.sessionGeneration,
    ) {
        cloudReadStateOwner.refreshAuthBinding()
        cloudCapacityStateOwner.refreshAuthBinding()
        if (cloudReadAuthenticatedRequestContext != null) {
            cloudReadStateOwner.refresh()
            cloudCapacityStateOwner.refresh()
        }
    }
    LaunchedEffect(
        selectedBackend,
        backendPreference.preferenceRevision,
        cloudWriteAuthenticatedRequestContext?.accountIdentity,
        cloudWriteAuthenticatedRequestContext?.sessionGeneration,
    ) {
        cloudWriteStateOwner.refreshAuthBinding()
    }
    LaunchedEffect(
        selectedBackend,
        backendPreference.preferenceRevision,
        authenticatedRequestContext?.accountIdentity,
        authenticatedRequestContext?.sessionGeneration,
    ) {
        accountWriteStateOwner.refreshAuthBinding()
    }
    LaunchedEffect(
        selectedBackend,
        backendPreference.preferenceRevision,
        listeningRankAuthenticatedRequestContext?.accountIdentity,
        listeningRankAuthenticatedRequestContext?.sessionGeneration,
    ) {
        listeningRankStateOwner.refreshAuthBinding()
    }
    LaunchedEffect(
        selectedBackend,
        backendPreference.preferenceRevision,
        collectionAuthenticatedRequestContext?.accountIdentity,
        collectionAuthenticatedRequestContext?.sessionGeneration,
    ) {
        accountLibraryStateOwner.refreshAuthBinding()
        if (collectionAuthenticatedRequestContext != null) {
            accountLibraryStateOwner.refresh()
        }
    }
    LaunchedEffect(
        selectedBackend,
        backendPreference.preferenceRevision,
        profileAuthenticatedRequestContext?.accountIdentity,
        profileAuthenticatedRequestContext?.sessionGeneration,
    ) {
        profileStateOwner.refresh()
    }
    LaunchedEffect(cloudWriteStateOwner.state, cloudDeleteAuthBinding) {
        val currentBinding = cloudWriteAuthenticatedRequestContext?.cloudDeleteAuthBinding()
        cloudWriteStateOwner.state.refreshCloudReadIfCurrent(
            currentBinding = currentBinding,
            refresh = {
                cloudReadStateOwner.refresh()
                cloudCapacityStateOwner.refreshAfterConfirmedMutation()
            },
        )
    }
    var wasAuthenticated by remember(authRootViewModel, selectedBackend) {
        mutableStateOf(authState is ProductionAuthState.LoggedIn)
    }
    val playerState = playerController.state
    val lyricsState = playerLyrics.state
    var playerSidePane by rememberSaveable { mutableStateOf(PlayerSidePane.None) }
    var commentsFloorOpen by remember { mutableStateOf(false) }
    var commentsBackToTopRequest by rememberSaveable { mutableStateOf(0L) }
    QueueModalBackAuthority(
        enabled = playerSidePane != PlayerSidePane.None,
        onDismissQueue = {
            when (playerSidePaneBackAction(playerSidePane, commentsFloorOpen)) {
                PlayerSidePaneBackAction.CloseCommentsFloor -> commentsBackToTopRequest += 1L
                PlayerSidePaneBackAction.ClosePane -> {
                    playerSidePane = PlayerSidePane.None
                    commentsFloorOpen = false
                }
            }
        },
    )
    val openQueue: () -> Unit = {
        commentsFloorOpen = false
        playerSidePane = PlayerSidePane.Queue
        onQueueRequested()
    }
    // Never seed production account Favorites with demo artists/albums/videos.
    // Actual Songs are driven by Account Library; unproven category browse stays empty.
    val favoriteState = rememberFakeFavoriteUiState()
    var activeSongActionRequest by remember { mutableStateOf<SongActionRequest?>(null) }
    var activePlayerMoreRequest by remember { mutableStateOf<PlayerMoreActionRequest?>(null) }
    var activeSongInformation by remember { mutableStateOf<SongInformation?>(null) }
    var activeQualityInformation by remember { mutableStateOf<PlayerQualitySelectorContext?>(null) }
    var pendingSongConfirmation by remember { mutableStateOf<PendingSongConfirmation?>(null) }
    var pendingLiteDownloadSong by remember { mutableStateOf<Song?>(null) }
    var pendingStandardDownloadSong by remember { mutableStateOf<Song?>(null) }
    var pendingProviderNativeDownloads by remember {
        mutableStateOf<List<LiteAlbumDownloadCandidate>?>(null)
    }
    val playlistLibrary = remember { defaultStage1PlaylistLibraryState() }
    val localLibraryProjectionOwner: LocalLibraryProjectionOwner = viewModel(
        factory = remember(context.applicationContext) {
            LocalLibraryProjectionOwner.productionFactory(context.applicationContext)
        },
    )
    val downloadLibrary: ProductionDownloadLibrary = downloadRootViewModel
    var newPlaylistContext by remember { mutableStateOf<NewPlaylistContext?>(null) }
    var newPlaylistName by remember { mutableStateOf("") }
    var pendingPlaylistCreateFromAdd by remember { mutableStateOf<PendingPlaylistCreateFromAdd?>(null) }
    var accountPlaylistAddRequest by remember { mutableStateOf<PlaylistAddRequest?>(null) }
    var accountPlaylistAddEvidence by remember { mutableStateOf<List<AccountWriteSong>?>(null) }
    var accountPlaylistAddEvidenceAuthority by remember { mutableStateOf<AuthenticatedRequestContext?>(null) }
    var accountPlaylistResolvePending by remember { mutableStateOf(false) }
    var accountPlaylistResolveEpoch by remember { mutableStateOf(0L) }
    var accountFavoriteResolveEpoch by remember { mutableStateOf(0L) }
    var accountFavoriteResolvePending by remember { mutableStateOf(false) }
    // Visual intent is scoped to the current account/backend/session. Never written
    // into the Provider snapshot. The same projection is used by player and menus.
    var optimisticSongFavorite by remember(
        selectedBackend,
        authenticatedRequestContext?.accountIdentity,
        authenticatedRequestContext?.sessionGeneration,
        authenticatedRequestContext?.sessionNamespace,
    ) { mutableStateOf<Pair<RemoteCatalogRef, Boolean>?>(null) }
    val accountPlaylistSourceResolver = remember(context.applicationContext) {
        val runtime = ProductionAuthRuntimes.production(context.applicationContext as Application).standard
        val privilegeContext = KugouAnonymousContext()
        val privilegeSource = KugouPrivilegeRemoteDataSource(
            KugouHttpClient(),
            KugouPrivilegeRequestFactory(privilegeContext),
        )
        AccountPlaylistSourceEvidenceResolver(
            sourceRepository = KugouRemotePlaybackSourceRepository(
                authenticatedSourceDataSource = KugouAuthenticatedSourceRemoteDataSource(
                    KugouAuthenticatedTrackerClient(runtime),
                ),
                purchasedPlaybackEvidenceSource = KugouPurchasedPlaybackEvidenceSource(runtime),
            ),
            metadataOnlyResolver = { hash ->
                val read = privilegeSource.fetch(hash)
                (read as? com.wenking.samoyedmusic.core.remote.RemoteDataResult.Success)
                    ?.value?.writeMetadataByQuality?.get(AudioQuality.Standard)
                    ?.takeIf { it.providerHash.equals(hash, ignoreCase = true) }
            },
        )
    }
    var selectedAccountOwnedRouteIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val videoController = remember { FakeVideoPlaybackController() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    // Player-only system bar treatment. The rest of the app retains its light
    // surface and inset contract; no global edge-to-edge layout rewrite.
    val playerPageVisible = currentRoute == AppDestination.FullPlayer.route ||
        currentRoute == AppDestination.ImmersiveLyrics.route
    val fullscreenVideoPageVisible = currentRoute == AppDestination.RemoteFullscreenVideoPlayback.route ||
        currentRoute == AppDestination.DownloadedFullscreenVideoPlayback.route
    val applePlayerChrome = remember(currentRoute, context.applicationContext) {
        playerPageVisible && PlayerAppearancePreferenceStore(context.applicationContext).read() ==
            PlayerAppearance.AppleMusic
    }
    SideEffect {
        (context as? Activity)?.takeUnless { fullscreenVideoPageVisible }?.let { activity ->
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            controller.isAppearanceLightStatusBars = !applePlayerChrome
            controller.isAppearanceLightNavigationBars = !applePlayerChrome
        }
    }
    // Refresh after returning to My so playlists created on another device appear
    // without restarting the app. Single-flight protects concurrent Root reads.
    LaunchedEffect(
        currentRoute,
        selectedBackend,
        collectionAuthenticatedRequestContext?.accountIdentity,
        collectionAuthenticatedRequestContext?.sessionGeneration,
    ) {
        if (currentRoute == AppDestination.Library.route &&
            collectionAuthenticatedRequestContext != null
        ) accountLibraryStateOwner.refreshIfStale(
            // Standard Root reads also invalidate in-flight owned-playlist membership.
            // Returning from a detail route should not re-read the Root every minute.
            // Explicit refresh, verified mutations, and authority changes still bypass this.
            maxAgeMillis = if (selectedBackend == KugouBackend.STANDARD) 300_000L else 60_000L,
        )
    }
    val currentDestination = AppDestination.fromRoute(currentRoute)
    val collectionSearchPresentation = remember { CollectionSearchPresentationState() }
    val presentedAccountLibraryState = accountLibraryStateForCurrentContext(
        accountLibraryStateOwner.state,
        collectionAuthenticatedRequestContext,
    )
    val accountLibraryPresentation = AccountLibraryPresentationState.from(presentedAccountLibraryState)
    val accountLibraryContent = accountLibraryPresentation as? AccountLibraryPresentationState.Content
    val accountWritePending = accountWriteStateOwner.state is AccountWriteState.Pending
    val accountFavoritesMembership = accountLibraryContent?.favorites?.let { favorites ->
        accountLibraryContent.membership(favorites.routeRef.providerListId)
    }
    LaunchedEffect(accountLibraryStateOwner.state) {
        val content = AccountLibraryPresentationState.from(accountLibraryStateOwner.state)
            as? AccountLibraryPresentationState.Content ?: return@LaunchedEffect
        val favorites = content.favorites ?: return@LaunchedEffect
        if (content.membership(favorites.routeRef.providerListId) ==
            com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState.NotLoaded
        ) {
            accountLibraryStateOwner.loadMembership(favorites.routeRef.providerListId)
        }
    }
    fun currentAccountFavoriteContent(): AccountLibraryPresentationState.Content? =
        AccountLibraryPresentationState.from(
            accountLibraryStateForCurrentContext(accountLibraryStateOwner.state, authenticatedRequestContext),
        ) as? AccountLibraryPresentationState.Content

    fun accountFavoriteMembershipForSong(song: Song): AccountFavoriteMembership {
        val content = currentAccountFavoriteContent() ?: return AccountFavoriteMembership.Unknown
        val canonicalSong = RemoteCatalogRef.parseCanonicalId(song.id) ?: return AccountFavoriteMembership.Unknown
        val membership = content.favorites?.let { content.membership(it.routeRef.providerListId) }
        return accountSongFavoriteMembership(membership, canonicalSong, optimisticSongFavorite, accountWriteStateOwner.state)
    }
    fun accountFavoriteAction(song: Song): AccountFavoriteWriteAction {
        val content = currentAccountFavoriteContent() ?: return AccountFavoriteWriteAction.Unavailable
        val canonicalSong = RemoteCatalogRef.parseCanonicalId(song.id)
            ?: return AccountFavoriteWriteAction.Unavailable
        val favoritesMembership = content.favorites?.let { content.membership(it.routeRef.providerListId) }
        val projectedMembership = accountFavoriteMembershipForSong(song)
        val currentPlayerState = playerController.state
        val currentPlaybackSong = currentPlayerState.currentSong
        val currentPlaybackCanonicalSong = currentPlaybackSong
            ?.let { RemoteCatalogRef.parseCanonicalId(it.id) }
        val currentResolvedPlaybackSong = currentPlaybackSong?.takeIf {
            currentPlaybackCanonicalSong == canonicalSong &&
                currentPlayerState.hasCurrentResolvedRemoteSourceAuthority
        }
        val commonArgs = {
            accountFavoriteWriteAction(
                authenticated = authenticatedRequestContext != null,
                writePending = accountWriteStateOwner.state is AccountWriteState.Pending,
                favoritesMembership = favoritesMembership,
                favoriteMembership = projectedMembership,
                canonicalSong = canonicalSong,
                writeSongEvidence = accountWriteSongEvidence(content, song.id)
                    ?: if (selectedBackend == KugouBackend.LITE) {
                        accountLiteWriteSongEvidence(song)
                    } else {
                        null
                    },
            )
        }
        if (currentResolvedPlaybackSong == null) {
            return commonArgs()
        }
        return accountFavoriteWriteAction(
            authenticated = authenticatedRequestContext != null,
            writePending = accountWriteStateOwner.state is AccountWriteState.Pending,
            favoritesMembership = favoritesMembership,
            favoriteMembership = projectedMembership,
            canonicalSong = canonicalSong,
            writeSongEvidence = accountWriteSongEvidence(content, song.id)
                ?: if (selectedBackend == KugouBackend.LITE) {
                    accountLiteWriteSongEvidence(song)
                } else {
                    null
                },
            currentPlaybackWriteSongEvidence = accountResolvedPlaybackWriteSongEvidence(
                song = currentResolvedPlaybackSong,
                metadata = currentPlayerState.currentFavoriteWriteMetadata,
            ) ?: if (selectedBackend == KugouBackend.LITE) {
                accountLiteWriteSongEvidence(currentResolvedPlaybackSong)
            } else {
                null
            },
        )
    }
    LaunchedEffect(accountWriteStateOwner.state, accountFavoritesMembership, optimisticSongFavorite) {
        val intent = optimisticSongFavorite ?: return@LaunchedEffect
        val serverState = accountFavoriteMembership(accountFavoritesMembership, intent.first)
        when (accountWriteStateOwner.state) {
            is AccountWriteState.Failed, is AccountWriteState.Ambiguous,
            AccountWriteState.Idle -> optimisticSongFavorite = null
            is AccountWriteState.Succeeded ->
                if ((intent.second && serverState == AccountFavoriteMembership.Favorite) ||
                    (!intent.second && serverState == AccountFavoriteMembership.NotFavorite)
                ) optimisticSongFavorite = null
            is AccountWriteState.Partial -> optimisticSongFavorite = null
            is AccountWriteState.Pending -> Unit
        }
    }
    fun canStartFavoriteSourcePreflight(song: Song): Boolean =
        selectedBackend == KugouBackend.STANDARD &&
            !accountFavoriteResolvePending &&
            accountFavoriteSourcePreflightAllowed(
                song,
                accountFavoriteMembershipForSong(song),
                authenticatedRequestContext != null,
                accountWritePending,
            )
    val isAccountFavoriteActionEnabled = rememberAccountFavoriteActionEnabled(
        actionForSong = { accountFavoriteAction(it) },
        canStartPreflight = { canStartFavoriteSourcePreflight(it) },
    )
    fun accountPlaylistSongEvidence(
        content: AccountLibraryPresentationState.Content,
        song: Song,
    ) = accountPlaylistAddWriteSongEvidence(
        content = content,
        requestedSong = song,
        currentPlaybackSong = playerState.currentSong,
        currentPlaybackHasAuthority = playerState.hasCurrentResolvedRemoteSourceAuthority,
        currentPlaybackMetadata = playerState.currentFavoriteWriteMetadata,
    )
    fun canAddAccountSong(song: Song): Boolean {
        val liteSelected = selectedBackend == KugouBackend.LITE
        if ((selectedBackend != KugouBackend.STANDARD && !liteSelected) || accountPlaylistResolvePending) return false
        val content = accountLibraryContent ?: return false
        val directEvidence = accountPlaylistSongEvidence(content, song)
            ?: if (liteSelected) accountLiteWriteSongEvidence(song) else null
        if (directEvidence == null && (!accountPlaylistSourceEvidenceEligible(song) || liteSelected)) return false
        return accountOwnedAddTargets(
            content = content,
            authenticated = authenticatedRequestContext != null,
            writePending = accountWritePending,
        ).isNotEmpty()
    }
    fun accountActionUnavailableReason(
        access: MyCapabilityAccess,
        loginReason: String,
        reauthReason: String,
        unsupportedReason: String,
        pendingReason: String,
    ): String = when (access) {
        is MyCapabilityAccess.LoginRequired -> loginReason
        is MyCapabilityAccess.ReAuthRequired -> reauthReason
        MyCapabilityAccess.NotSupported -> unsupportedReason
        MyCapabilityAccess.ValidationPending -> "账号验证中，相关账号操作暂不可用"
        is MyCapabilityAccess.TemporarilyUnavailable -> "账号状态暂时无法验证，相关账号操作暂不可用"
        MyCapabilityAccess.Available,
        MyCapabilityAccess.Unavailable,
        -> pendingReason
    }
    fun productionSongActionRequest(request: SongActionRequest): SongActionRequest {
        val favoriteAction = request.capabilities.favoriteSong?.let(::accountFavoriteAction)
        val favoritePreflightReady = request.capabilities.favoriteSong?.let(::canStartFavoriteSourcePreflight) == true
        val addReady = request.capabilities.playlistSong?.let(::canAddAccountSong) == true
        val favoriteAccess = resolveMyCapability(selectedBackend, authState, MyCapability.Favorites)
        val playlistAccess = resolveMyCapability(selectedBackend, authState, MyCapability.SyncedPlaylists)
        return request.copy(
            capabilities = request.capabilities.copy(
                favoriteUnavailableReason = when {
                    request.capabilities.favoriteSong == null -> request.capabilities.favoriteUnavailableReason
                    favoriteAction !is AccountFavoriteWriteAction.Unavailable || favoritePreflightReady -> null
                    selectedBackend == KugouBackend.LITE -> "当前音乐服务暂不支持账号收藏写入"
                    else -> accountActionUnavailableReason(
                        access = favoriteAccess,
                        loginReason = "登录后可管理账号收藏",
                        reauthReason = "重新验证账号后可管理账号收藏",
                        unsupportedReason = "当前音乐服务暂不支持账号收藏",
                        pendingReason = "账号收藏状态或写入信息尚未就绪",
                    )
                },
                canAddToPlaylist = request.capabilities.playlistSong != null && addReady,
                addToPlaylistUnavailableReason = when {
                    request.capabilities.playlistSong == null -> request.capabilities.addToPlaylistUnavailableReason
                    addReady -> null
                    selectedBackend == KugouBackend.LITE -> "当前音乐服务暂不支持账号歌单写入"
                    else -> accountActionUnavailableReason(
                        access = playlistAccess,
                        loginReason = "登录后可添加到账号歌单",
                        reauthReason = "重新验证账号后可添加到账号歌单",
                        unsupportedReason = "当前音乐服务暂不支持账号歌单写入",
                        pendingReason = "账号歌单或歌曲写入信息尚未就绪",
                    )
                },
            ),
        )
    }
    fun productionPlayerMoreActionRequest(request: PlayerMoreActionRequest): PlayerMoreActionRequest {
        val favoriteAction = request.capabilities.favoriteSong?.let(::accountFavoriteAction)
        val favoritePreflightReady = request.capabilities.favoriteSong?.let(::canStartFavoriteSourcePreflight) == true
        val addReady = request.capabilities.playlistSong?.let(::canAddAccountSong) == true
        val favoriteAccess = resolveMyCapability(selectedBackend, authState, MyCapability.Favorites)
        val playlistAccess = resolveMyCapability(selectedBackend, authState, MyCapability.SyncedPlaylists)
        return request.copy(
            capabilities = request.capabilities.copy(
                favoriteUnavailableReason = when {
                    request.capabilities.favoriteSong == null -> request.capabilities.favoriteUnavailableReason
                    favoriteAction !is AccountFavoriteWriteAction.Unavailable || favoritePreflightReady -> null
                    selectedBackend == KugouBackend.LITE -> "当前音乐服务暂不支持账号收藏写入"
                    else -> accountActionUnavailableReason(
                        access = favoriteAccess,
                        loginReason = "登录后可管理账号收藏",
                        reauthReason = "重新验证账号后可管理账号收藏",
                        unsupportedReason = "当前音乐服务暂不支持账号收藏",
                        pendingReason = "账号收藏状态或写入信息尚未就绪",
                    )
                },
                canAddToPlaylist = request.capabilities.playlistSong != null && addReady,
                addToPlaylistUnavailableReason = when {
                    request.capabilities.playlistSong == null -> request.capabilities.addToPlaylistUnavailableReason
                    addReady -> null
                    selectedBackend == KugouBackend.LITE -> "当前音乐服务暂不支持账号歌单写入"
                    else -> accountActionUnavailableReason(
                        access = playlistAccess,
                        loginReason = "登录后可添加到账号歌单",
                        reauthReason = "重新验证账号后可添加到账号歌单",
                        unsupportedReason = "当前音乐服务暂不支持账号歌单写入",
                        pendingReason = "账号歌单或歌曲写入信息尚未就绪",
                    )
                },
            ),
        )
    }
    fun toggleAccountFavorite(song: Song) {
        val current = authenticatedRequestContext ?: return
        if (accountWriteStateOwner.state is AccountWriteState.Pending) return
        // Use the same Lite/Standard metadata + membership admission as the displayed menu.
        currentAccountFavoriteContent() ?: return
        val canonicalSong = RemoteCatalogRef.parseCanonicalId(song.id) ?: return
        val action = accountFavoriteAction(song)
        when (action) {
            is AccountFavoriteWriteAction.Favorite -> {
                accountWriteStateOwner.favoriteSong(current, action.song)
                if (accountWriteStateOwner.state is AccountWriteState.Pending) {
                    optimisticSongFavorite = canonicalSong to true
                }
            }
            is AccountFavoriteWriteAction.Unfavorite -> {
                accountWriteStateOwner.unfavoriteSong(current, action.canonicalSong)
                if (accountWriteStateOwner.state is AccountWriteState.Pending) {
                    optimisticSongFavorite = canonicalSong to false
                }
            }
            AccountFavoriteWriteAction.Unavailable -> {
                if (!canStartFavoriteSourcePreflight(song)) return
                val captured = current
                val epoch = ++accountFavoriteResolveEpoch
                accountFavoriteResolvePending = true
                uiScope.launch {
                    val evidence = try {
                        withTimeoutOrNull(25_000L) { accountPlaylistSourceResolver.resolve(song) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (epoch != accountFavoriteResolveEpoch) return@launch
                    accountFavoriteResolvePending = false
                    val backend = backendPreferenceOwner.state.value.backend
                    val latest = accountPrivateAuthorityOrNull(
                        backend,
                        authRootViewModel.authenticatedRequestContext(KugouBackend.STANDARD),
                    ) ?: return@launch
                    if (backend != KugouBackend.STANDARD ||
                        latest.accountIdentity != captured.accountIdentity ||
                        latest.sessionGeneration != captured.sessionGeneration ||
                        latest.sessionNamespace != captured.sessionNamespace ||
                        accountWriteStateOwner.state is AccountWriteState.Pending
                    ) return@launch
                    val latestContent = AccountLibraryPresentationState.from(
                        accountLibraryStateForCurrentContext(accountLibraryStateOwner.state, latest),
                    ) as? AccountLibraryPresentationState.Content ?: return@launch
                    val latestFavorites = latestContent.favorites?.let { favorites ->
                        latestContent.membership(favorites.routeRef.providerListId)
                    }
                    val latestFavoriteMembership = accountSongFavoriteMembership(
                        latestFavorites, canonicalSong, optimisticSongFavorite, accountWriteStateOwner.state,
                    )
                    if (latestFavoriteMembership !=
                        AccountFavoriteMembership.NotFavorite
                    ) return@launch
                    val verified = evidence?.takeIf { it.canonicalSong == canonicalSong }
                    if (verified == null) {
                        snackbarHostState.showSnackbar("Provider 未返回完整收藏写入信息，未执行收藏")
                        return@launch
                    }
                    val admitted = accountFavoriteWriteAction(
                        authenticated = true,
                        writePending = false,
                        favoritesMembership = latestFavorites,
                        favoriteMembership = latestFavoriteMembership,
                        canonicalSong = canonicalSong,
                        writeSongEvidence = verified,
                    )
                    if (admitted is AccountFavoriteWriteAction.Favorite &&
                        accountWriteStateOwner.state !is AccountWriteState.Pending
                    ) {
                        accountWriteStateOwner.favoriteSong(latest, admitted.song)
                        if (accountWriteStateOwner.state is AccountWriteState.Pending) {
                            // Preflight is READ-ONLY; only mark visual intent after write admission.
                            optimisticSongFavorite = canonicalSong to true
                        }
                    }
                }
            }
        }
    }
    val latestFavoriteMembershipForSong by rememberUpdatedState { song: Song -> accountFavoriteMembershipForSong(song) }
    val latestFavoriteActionEnabled = isAccountFavoriteActionEnabled
    val latestToggleAccountFavorite by rememberUpdatedState { song: Song -> toggleAccountFavorite(song) }

    fun openAccountPlaylistAddWithPreferred(request: PlaylistAddRequest, preferredProviderListId: String?) {
        val content = accountLibraryContent
        val captured = authenticatedRequestContext
        val capturedBackend = selectedBackend
        val liteSelected = capturedBackend == KugouBackend.LITE
        if ((capturedBackend != KugouBackend.STANDARD && !liteSelected) || content == null || captured == null ||
            accountWriteStateOwner.state is AccountWriteState.Pending || accountPlaylistResolvePending
        ) {
            uiScope.launch { snackbarHostState.showSnackbar("账号歌单写入暂不可用") }
            return
        }
        val targets = accountOwnedAddTargets(content, authenticated = true, writePending = false)
        // An empty owned-list is a valid create-only picker state, never a valid Add target.
        if (request.songs.isEmpty() || request.songs.size > 30 ||
            request.songs.any { song ->
                val direct = accountPlaylistSongEvidence(content, song)
                    ?: if (liteSelected) accountLiteWriteSongEvidence(song) else null
                direct == null && (!accountPlaylistSourceEvidenceEligible(song) || liteSelected)
            }
        ) {
            uiScope.launch { snackbarHostState.showSnackbar("当前歌曲缺少可验证的账号歌单写入身份，或批量数量超过30首") }
            return
        }
        val epoch = ++accountPlaylistResolveEpoch
        accountPlaylistResolvePending = true
        uiScope.launch {
            val resolved = try {
                withTimeoutOrNull(25_000L) {
                    request.songs.map { song ->
                        accountPlaylistSongEvidence(content, song)
                            ?: if (liteSelected) accountLiteWriteSongEvidence(song)
                            else accountPlaylistSourceResolver.resolve(song)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (epoch != accountPlaylistResolveEpoch) return@launch
            accountPlaylistResolvePending = false
            val backend = backendPreferenceOwner.state.value.backend
            val latest = when {
                backend == KugouBackend.STANDARD -> accountPrivateAuthorityOrNull(
                    backend,
                    authRootViewModel.authenticatedRequestContext(KugouBackend.STANDARD),
                )
                backend == KugouBackend.LITE ->
                    authRootViewModel.authenticatedRequestContext(KugouBackend.LITE)
                else -> null
            }
            if (latest == null || latest.accountIdentity != captured.accountIdentity ||
                latest.sessionGeneration != captured.sessionGeneration ||
                latest.sessionNamespace != captured.sessionNamespace ||
                backend != capturedBackend
            ) return@launch
            if (resolved == null || resolved.size != request.songs.size ||
                resolved.any { it == null } ||
                resolved.filterNotNull().map { it.canonicalSong.canonicalId() } != request.songs.map { it.id }
            ) {
                snackbarHostState.showSnackbar("Provider 暂未返回完整的歌曲写入元数据，未发起添加操作")
                return@launch
            }
            accountPlaylistAddEvidence = resolved.filterNotNull()
            accountPlaylistAddEvidenceAuthority = captured
            accountPlaylistAddRequest = request
            selectedAccountOwnedRouteIds = targets.singleOrNull { target ->
                target.routeRef.providerListId == preferredProviderListId
            }?.let { setOf(it.routeRef.segment) }.orEmpty()
        }
    }
    // Keep the existing one-argument function reference contract throughout Song Action routes.
    fun openAccountPlaylistAdd(request: PlaylistAddRequest) {
        // An explicitly new song intent supersedes any earlier deferred create return.
        pendingPlaylistCreateFromAdd = null
        openAccountPlaylistAddWithPreferred(request, preferredProviderListId = null)
    }

    fun currentAccountLibraryPresentation(): AccountLibraryPresentationState =
        AccountLibraryPresentationState.from(
            accountLibraryStateForCurrentContext(
                accountLibraryStateOwner.state,
                authenticatedRequestContext,
            ),
        )
    // Resume the original song intent only after a confirmed Create and fresh Root ID
    // re-read. Never infer provider ID by title and never auto-send an Add mutation.
    LaunchedEffect(
        pendingPlaylistCreateFromAdd,
        accountWriteStateOwner.state,
        accountLibraryContent,
        selectedBackend,
        backendPreference.preferenceRevision,
    ) {
        val pending = pendingPlaylistCreateFromAdd ?: return@LaunchedEffect
        val origin = pending.origin
        if (!origin.isCurrentForPlaylistCreate(
                authenticatedRequestContext, selectedBackend, backendPreference.preferenceRevision,
            )
        ) {
            pendingPlaylistCreateFromAdd = null
            return@LaunchedEffect
        }
        val verifiedId = pending.expectedProviderListId
        if (verifiedId != null) {
            val fresh = accountLibraryContent
            if (fresh != null && !fresh.isRefreshing &&
                fresh.accountIdentity == origin.authority.accountIdentity &&
                fresh.sessionGeneration == origin.authority.sessionGeneration &&
                verifiedCreatedOwnedPlaylistRoute(
                    verifiedId, origin.priorOwnedProviderIds, fresh.owned,
                ) != null
            ) {
                pendingPlaylistCreateFromAdd = null
                openAccountPlaylistAddWithPreferred(origin.request, verifiedId)
            }
            return@LaunchedEffect
        }
        when (val writeState = accountWriteStateOwner.state) {
            is AccountWriteState.Succeeded -> {
                val succeeded = (writeState.result as? AccountWritePublishedResult.Single)
                    ?.outcome as? AccountWriteOutcome.Succeeded
                val createdId = succeeded?.providerListId?.takeIf { id ->
                    id.toLongOrNull()?.let { it > 0L } == true &&
                        id !in origin.priorOwnedProviderIds
                }
                if (createdId != null) {
                    pendingPlaylistCreateFromAdd = pending.copy(expectedProviderListId = createdId)
                } else {
                    pendingPlaylistCreateFromAdd = null
                    snackbarHostState.showSnackbar(
                        "歌单创建已确认，但未取得可验证的新歌单 ID，请刷新后手动选择",
                    )
                }
            }
            is AccountWriteState.Failed -> {
                pendingPlaylistCreateFromAdd = null
                // Reopening performs source preflight again; nothing is added automatically.
                openAccountPlaylistAdd(origin.request)
            }
            is AccountWriteState.Ambiguous, is AccountWriteState.Partial -> {
                pendingPlaylistCreateFromAdd = null
                // The existing failure snackbar warns against blind repeat Create.
            }
            AccountWriteState.Idle, is AccountWriteState.Pending -> Unit
        }
    }
    LaunchedEffect(pendingPlaylistCreateFromAdd?.origin) {
        val origin = pendingPlaylistCreateFromAdd?.origin ?: return@LaunchedEffect
        delay(60_000L)
        if (pendingPlaylistCreateFromAdd?.origin == origin) {
            pendingPlaylistCreateFromAdd = null
            snackbarHostState.showSnackbar(
                "创建后尚未确认新增歌单的权威回读，请刷新歌单后再手动添加歌曲",
            )
        }
    }
    LaunchedEffect(
        selectedBackend,
        backendPreference.preferenceRevision,
        authenticatedRequestContext?.accountIdentity,
        authenticatedRequestContext?.sessionGeneration,
        authenticatedRequestContext?.sessionNamespace,
    ) {
        pendingPlaylistCreateFromAdd = null
        if (newPlaylistContext is NewPlaylistContext.AddToPlaylist) {
            newPlaylistContext = null
            newPlaylistName = ""
        }
        accountPlaylistAddRequest = null
        selectedAccountOwnedRouteIds = emptySet()
        accountPlaylistResolveEpoch++
        accountPlaylistResolvePending = false
        accountFavoriteResolveEpoch++
        accountFavoriteResolvePending = false
        accountPlaylistAddEvidence = null
        accountPlaylistAddEvidenceAuthority = null
    }
    LaunchedEffect(accountWriteStateOwner.state) {
        val message = when (accountWriteStateOwner.state) {
            is AccountWriteState.Succeeded -> accountWriteSuccessMessage(accountWriteStateOwner.state)
            is AccountWriteState.Partial -> "账号操作部分完成，已同步权威状态"
            is AccountWriteState.Failed -> {
                val failureState = accountWriteStateOwner.state as AccountWriteState.Failed
                val failure = (failureState.result as? com.wenking.samoyedmusic.feature.account.write.AccountWritePublishedResult.Single)
                    ?.outcome as? com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome.Failed
                val diagnostic = when (val reason = failure?.failure) {
                    is com.wenking.samoyedmusic.feature.account.write.AccountWriteFailure.ReadFailure ->
                        "ReadFailure:\${reason.failure.javaClass.simpleName}"
                    null -> "MultiTargetFailure"
                    else -> reason.javaClass.simpleName
                }
                if (com.wenking.samoyedmusic.BuildConfig.DEBUG) "账号操作失败（$diagnostic）"
                else "账号操作失败"
            }
            is AccountWriteState.Ambiguous -> {
                val single = (accountWriteStateOwner.state as AccountWriteState.Ambiguous)
                    .result as? com.wenking.samoyedmusic.feature.account.write.AccountWritePublishedResult.Single
                if (single?.outcome == com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome.AmbiguousCreateOutcome)
                    "新建结果待核对，已自动同步账号歌单；请勿重复创建"
                else "账号操作结果暂无法确认，请刷新后核对"
            }
            AccountWriteState.Idle,
            is AccountWriteState.Pending,
            -> null
        }
        message?.let { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(authState, currentRoute) {
        val isAuthenticated = authState is ProductionAuthState.LoggedIn
        val becameAuthenticated = isAuthenticated && !wasAuthenticated
        wasAuthenticated = isAuthenticated
        if (becameAuthenticated && currentRoute == AppDestination.Login.route) {
            val completedRequest = accountSessionController.completeLogin()
            onLoginSuccess()
            navController.restoreAfterLogin(completedRequest)
        }
    }
    LaunchedEffect(currentRoute) {
        collectionSearchPresentation.onRouteChanged(currentRoute)
        activeSongActionRequest = null
        activePlayerMoreRequest = null
        activeSongInformation = null
        activeQualityInformation = null
        pendingSongConfirmation = null
        pendingLiteDownloadSong = null
        pendingStandardDownloadSong = null
    }
    val showTopLevelNavigation = currentRoute == null || currentDestination?.isTopLevel == true
    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val showMiniPlayer = shouldShowMiniPlayer(
        currentRoute = currentRoute,
        destination = currentDestination,
        isImeVisible = isImeVisible,
        isCollectionSearchActive = collectionSearchPresentation.isActiveFor(currentRoute),
    )
    val fullPlayerRoute = currentRoute == AppDestination.FullPlayer.route
    val immersivePlayerRoute = currentRoute == AppDestination.ImmersiveLyrics.route
    val playerMotion = rememberPlayerMotion(fullPlayerRoute, immersivePlayerRoute, showMiniPlayer)
    val inVideoRoute = currentDestination in setOf(
        AppDestination.VideoPlayback,
        AppDestination.FullscreenVideoPlayback,
        AppDestination.RemoteVideoPlayback,
        AppDestination.RemoteFullscreenVideoPlayback,
        AppDestination.DownloadedVideoPlayback,
        AppDestination.DownloadedFullscreenVideoPlayback,
    )
    // Keep the MV-only enter transition briefly on return; audio Mini↔Full uses None.
    var returningFromVideo by remember { mutableStateOf(false) }
    LaunchedEffect(inVideoRoute) {
        if (inVideoRoute) {
            returningFromVideo = true
        } else if (returningFromVideo) {
            kotlinx.coroutines.delay(250L)
            returningFromVideo = false
        }
    }
    val miniVideoMotion = inVideoRoute || returningFromVideo
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = if (applePlayerChrome) Color(0xFF21363D) else KcpTheme.colors.background,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            PlayerMotionScene(playerMotion, fullPlayerRoute, immersivePlayerRoute) {
            FloatingMiniPlayerLayout(
                visible = showMiniPlayer,
                videoMotion = miniVideoMotion,
                edgeToEdge = shouldDrawContentEdgeToEdge(currentRoute),
                commentsAboveMini = playerSidePane == PlayerSidePane.Comments,
                scrollBehind = usesMiniPlayerScrollBehind(
                    if (currentRoute == null) AppDestination.Discover else currentDestination,
                ),
                mini = {
                    CanonicalMiniPlayer(
                        state = playerState,
                        onOpenFullPlayer = {
                            playerMotion.open()
                            navController.navigateToFullPlayer()
                        },
                        onPlayPause = playerController::togglePlayPause,
                        onPrevious = {
                            playbackSelectionGate.accept()
                            playerController.playPrevious()
                        },
                        onNext = {
                            playbackSelectionGate.accept()
                            playerController.playNext()
                        },
                        onRepeat = playerController::cyclePlaybackMode,
                        onQueue = openQueue,
                    )
                },
            ) { miniFootprint, viewportClearance ->
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = if (applePlayerChrome) Color.Transparent else KcpTheme.colors.background,
                snackbarHost = {
                    SnackbarHost(snackbarHostState, Modifier.padding(bottom = miniFootprint))
                },
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    if (showTopLevelNavigation) {
                        TopLevelNavigation(
                            currentDestination = currentDestination,
                            indicatorFollowFraction = (
                                topLevelPagerState.currentPage + topLevelPagerState.currentPageOffsetFraction
                            ).coerceIn(0f, (AppDestination.topLevelDestinations.size - 1).toFloat()),
                            onDestinationSelected = navController::navigateToTopLevel,
                            onSearch = navController::navigateToSearch,
                            onRecognition = navController::navigateToRecognition,
                            onSettings = navController::navigateToSettings,
                        )
                    }
                },
            ) { contentPadding ->
                val playQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit = { entries, startIndex ->
                    val ticket = playbackSelectionGate.accept()
                    playbackSelectionGate.dispatchIfCurrent(ticket) {
                        playerController.playQueueEntries(entries, startIndex)
                    }
                }
                KcpNavHost(
                    navController = navController,
                    topLevelPagerState = topLevelPagerState,
                    searchHistoryStateOwner = searchHistoryStateOwner,
                    selectedAccountBackend = selectedBackend,
                    cloudUploadCurrentContext = cloudUploadCurrentContext,
                    accountSessionState = accountSessionState,
                    authState = authState,
                    artistFollowOwner = artistFollowOwner,
                    mvCollectOwner = mvCollectOwner,
                    accountLibraryState = presentedAccountLibraryState,
                    accountWritePending = accountWritePending,
                    accountWriteState = accountWriteStateOwner.state,
                    onPlaylistMembershipObserved = accountWriteStateOwner::acknowledgePlaylistMembership,
                    liteGidPlaylistWriteState = { source ->
                        accountWriteStateOwner.litePlaylistWriteState(
                            authenticatedRequestContext,
                            source,
                        )
                    },
                    favoriteMembershipForSong = { latestFavoriteMembershipForSong(it) },
                    favoriteActionEnabledForSong = { latestFavoriteActionEnabled(it) },
                    accountMembershipInvalidationRevision = accountLibraryStateOwner::membershipInvalidationRevision,
                    onAccountMembershipLoad = accountLibraryStateOwner::loadMembership,
                    onAccountMembershipRetry = accountLibraryStateOwner::retryMembership,
                    onAccountPlaylistsRefresh = accountLibraryStateOwner::refresh,
                    onAccountCollectLiteAlbum = { candidate: LiteAlbumSource2Candidate ->
                        val current = authenticatedRequestContext
                        if (current != null && selectedBackend == KugouBackend.LITE &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending
                        ) accountWriteStateOwner.collectLiteAlbum(current, candidate)
                    },
                    onAccountCollectAlbum = { command: CollectAlbumCommand ->
                        val current = authenticatedRequestContext
                        if (current != null && selectedBackend == KugouBackend.STANDARD &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending
                        ) accountWriteStateOwner.collectAlbum(current, command)
                    },
                    onAccountUncollectAlbum = { canonicalAlbum, membershipListId ->
                        val current = authenticatedRequestContext
                        if (current != null &&
                            (selectedBackend == KugouBackend.STANDARD || selectedBackend == KugouBackend.LITE) &&
                            current.sessionNamespace.backend == selectedBackend &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending
                        ) {
                            accountWriteStateOwner.uncollectAlbum(current, canonicalAlbum, membershipListId)
                        }
                    },
                    onAccountSavePlaylist = { canonicalPlaylist, name ->
                        val current = authenticatedRequestContext
                        if (current != null && selectedBackend == KugouBackend.STANDARD &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending &&
                            accountRemotePlaylistWriteAction(
                                currentAccountLibraryPresentation(),
                                canonicalPlaylist,
                                authenticated = true,
                                writePending = false,
                            ) is AccountRemotePlaylistWriteAction.Save
                        ) {
                            accountWriteStateOwner.savePlaylist(
                                current,
                                SavePlaylistCommand(canonicalPlaylist, name, providerPrivateFlag = 0),
                            )
                        }
                    },
                    onAccountSaveLitePlaylist = { canonicalPlaylist, name, source ->
                        val current = authenticatedRequestContext
                        val persisted = accountWriteStateOwner.litePlaylistWriteState(current, source)
                        val unresolved = persisted.blocksLitePlaylistSave()
                        val action = if (current != null && selectedBackend == KugouBackend.LITE) {
                            accountLiteRemotePlaylistWriteAction(
                                presentation = currentAccountLibraryPresentation(),
                                canonicalPlaylist = canonicalPlaylist,
                                source = source,
                                authenticated = true,
                                writePending =
                                    accountWriteStateOwner.state is AccountWriteState.Pending || unresolved,
                            )
                        } else {
                            AccountLiteRemotePlaylistWriteAction.Unavailable
                        }
                        if (current != null && !unresolved &&
                            action is AccountLiteRemotePlaylistWriteAction.Save
                        ) {
                            accountWriteStateOwner.savePlaylist(
                                current,
                                SavePlaylistCommand(
                                    canonicalPlaylist = canonicalPlaylist,
                                    name = name,
                                    providerPrivateFlag = 0,
                                    liteSourceIdentity = source,
                                ),
                            )
                        }
                    },
                    onAccountDeletePlaylist = { routeRef: AccountPlaylistRouteRef ->
                        val current = authenticatedRequestContext
                        val content = currentAccountLibraryPresentation() as? AccountLibraryPresentationState.Content
                        val presentation = content?.playlist(routeRef.providerListId)
                        if (current != null && routeRef.accountIdentity == current.accountIdentity && presentation != null &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending &&
                            accountRoutePlaylistWriteAction(presentation, true, false) ==
                            AccountRoutePlaylistWriteAction.DeleteOwned(routeRef)
                        ) {
                            accountWriteStateOwner.deletePlaylist(current, routeRef.providerListId)
                        }
                    },
                    onAccountDeleteOwnedPlaylists = { providerListIds ->
                        val current = authenticatedRequestContext
                        val content = currentAccountLibraryPresentation() as? AccountLibraryPresentationState.Content
                        if (current != null &&
                            (selectedBackend == KugouBackend.STANDARD ||
                                selectedBackend == KugouBackend.LITE) &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending &&
                            providerListIds.isNotEmpty() && providerListIds.distinct().size == providerListIds.size &&
                            providerListIds.all { id ->
                                val presentation = content?.playlist(id)
                                presentation != null &&
                                    presentation.routeRef.accountIdentity == current.accountIdentity &&
                                    accountRoutePlaylistWriteAction(presentation, true, false) ==
                                        AccountRoutePlaylistWriteAction.DeleteOwned(presentation.routeRef)
                            }
                        ) {
                            accountWriteStateOwner.deleteOwnedPlaylists(current, providerListIds)
                        }
                    },
                    onAccountRenameOwnedPlaylist = { providerListId, requestedName ->
                        val current = authenticatedRequestContext
                        val content = currentAccountLibraryPresentation() as? AccountLibraryPresentationState.Content
                        val presentation = content?.playlist(providerListId)
                        val normalizedName = requestedName.trim()
                        if (current != null && selectedBackend == KugouBackend.STANDARD &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending &&
                            normalizedName.isNotBlank() &&
                            presentation != null &&
                            presentation.routeRef.accountIdentity == current.accountIdentity &&
                            presentation.routeRef.providerListId.toLongOrNull()?.let { it > 0L } == true &&
                            normalizedName != presentation.summary.title &&
                            accountRoutePlaylistWriteAction(presentation, true, false) ==
                                AccountRoutePlaylistWriteAction.DeleteOwned(presentation.routeRef)
                        ) {
                            accountWriteStateOwner.renameOwnedPlaylist(
                                current,
                                com.wenking.samoyedmusic.feature.account.write.RenameOwnedPlaylistCommand(
                                    providerListId = providerListId,
                                    newName = normalizedName,
                                ),
                            )
                        }
                    },
                    onAccountUnsavePlaylist = { canonicalPlaylist ->
                        val current = authenticatedRequestContext
                        if (current != null && selectedBackend == KugouBackend.STANDARD &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending &&
                            (accountRemotePlaylistWriteAction(
                                currentAccountLibraryPresentation(),
                                canonicalPlaylist,
                                authenticated = true,
                                writePending = false,
                            ) is AccountRemotePlaylistWriteAction.Unsave ||
                                accountWriteStateOwner.state.acknowledgedPlaylistSave(current,
                                    "playlist:" + canonicalPlaylist.nativeId) != null)
                        ) {
                            accountWriteStateOwner.unsavePlaylist(current, canonicalPlaylist)
                        }
                    },
                    onAccountUnsaveLitePlaylist = { source ->
                        val current = authenticatedRequestContext
                        if (current != null && selectedBackend == KugouBackend.LITE &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending
                        ) {
                            accountWriteStateOwner.unsaveLitePlaylist(current, source)
                        }
                    },
                    onAccountFavorite = { latestToggleAccountFavorite(it) },
                    onAccountRemoveFromOwned = { providerListId, songs ->
                        val current = authenticatedRequestContext
                        val content = currentAccountLibraryPresentation() as? AccountLibraryPresentationState.Content
                        val presentation = content?.playlist(providerListId)
                        if (current != null && presentation?.membership?.relationship ==
                            com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship.Owned &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending
                        ) {
                            accountWriteStateOwner.removeTracksFromOwnedPlaylists(
                                current,
                                listOf(providerListId),
                                songs,
                            )
                        }
                    },
                    onAccountUnfavorite = { song ->
                        val current = authenticatedRequestContext
                        val content = currentAccountLibraryPresentation() as? AccountLibraryPresentationState.Content
                        val favoritesMembership = content?.favorites?.let { favorites ->
                            content.membership(favorites.routeRef.providerListId)
                        }
                        val action = if (content != null) {
                            accountFavoriteWriteAction(
                                authenticated = current != null,
                                writePending = accountWriteStateOwner.state is AccountWriteState.Pending,
                                favoritesMembership = favoritesMembership,
                                canonicalSong = song,
                                writeSongEvidence = accountWriteSongEvidence(content, song.canonicalId()),
                            )
                        } else {
                            AccountFavoriteWriteAction.Unavailable
                        }
                        if (current != null && action is AccountFavoriteWriteAction.Unfavorite) {
                            accountWriteStateOwner.unfavoriteSong(current, song)
                        }
                    },
                    profileState = profileStateOwner.state,
                    listeningRankState = listeningRankStateOwner.stateFor(listeningRankAuthenticatedRequestContext),
                    onListeningRankLoad = { period ->
                        if (listeningRankAuthenticatedRequestContext != null) {
                            listeningRankStateOwner.load(period, reuseCompleted = true)
                        }
                    },
                    cloudReadState = cloudReadStateOwner.state,
                    cloudCapacityState = cloudCapacityStateOwner.state,
                    cloudWriteState = cloudWriteStateOwner.state,
                    onCloudRefresh = {
                        if (cloudReadAuthenticatedRequestContext != null) {
                            cloudReadStateOwner.refresh()
                            cloudCapacityStateOwner.refresh()
                        }
                    },
                    onCloudCapacityRefresh = cloudCapacityStateOwner::refresh,
                    onCloudCapacityMutationRefresh = cloudCapacityStateOwner::refreshAfterConfirmedMutation,
                    onCloudCapacityRefreshIfStale = cloudCapacityStateOwner::refreshIfStale,
                    // Cloud-W has its own Standard/Lite authority seam; broad private writes stay Standard-only.
                    onCloudDelete = cloudWriteStateOwner::delete,
                    cloudDeleteAuthBinding = cloudDeleteAuthBinding,
                    currentCloudDeleteAuthBinding = {
                        accountCloudWriteAuthorityOrNull(
                            selectedBackend,
                            authRootViewModel.authenticatedRequestContext(selectedBackend),
                        )?.cloudDeleteAuthBinding()
                    },
                    productionLoginStateOwner = authRootViewModel.loginStateOwner(selectedBackend),
                    playerState = playerState,
                    lyricsState = lyricsState,
                    lyricsDisplayCapabilities = playerLyrics.displayCapabilities,
                    lyricsDisplayMode = playerLyrics.displayMode,
                    onToggleLyricsDisplayMode = playerLyrics::toggleDisplayMode,
                    favoriteState = favoriteState,
                    playlistLibrary = playlistLibrary,
                    localLibraryProjectionOwner = localLibraryProjectionOwner,
                    downloadLibrary = downloadLibrary,
                    videoController = videoController,
                    onPauseCanonicalAudio = playerController::pause,
                    onVideoShare = { video ->
                        context.launchSystemShare(
                            textSharePayload(
                                title = video.title,
                                creator = video.artist,
                                chooserTitle = "分享视频",
                                stableUrl = video.ownedShareUrl,
                            ),
                        )
                    },
                    onPlayerPlayQueue = { songs, startIndex ->
                        val ticket = playbackSelectionGate.accept()
                        playbackSelectionGate.dispatchIfCurrent(ticket) {
                            playerController.playQueue(songs, startIndex)
                        }
                    },
                    onPlayerPlayQueueWithDiagnosticSource = { songs, startIndex, diagnosticSource ->
                        val ticket = playbackSelectionGate.accept()
                        playbackSelectionGate.dispatchIfCurrent(ticket) {
                            playerController.playQueue(songs, startIndex, diagnosticSource)
                        }
                    },
                    onPlayerPlayQueueEntriesWithDiagnosticSource = { entries, startIndex, diagnosticSource ->
                        val ticket = playbackSelectionGate.accept()
                        uiScope.launch {
                            val selected = resolvePreferredOrOriginal(entries, downloadLibrary::preferStandardLocalRenditions)
                            currentCoroutineContext().ensureActive()
                            playbackSelectionGate.dispatchIfCurrent(ticket) {
                                playerController.playQueueEntries(selected, startIndex, diagnosticSource)
                            }
                        }
                    },
                    onCloudPlayQueue = playQueueEntries,
                    onDiscoverPlayQueue = playQueueEntries,
                    onCloudQueueNext = playerController::enqueueNextEntries,
                    onPlayerQueueNext = playerController::enqueueNext,
                    onPlayerPlayQueueEntries = { entries, startIndex ->
                        val ticket = playbackSelectionGate.accept()
                        uiScope.launch {
                            val selected = resolvePreferredOrOriginal(entries, downloadLibrary::preferStandardLocalRenditions)
                            currentCoroutineContext().ensureActive()
                            playbackSelectionGate.dispatchIfCurrent(ticket) {
                                playerController.playQueueEntries(selected, startIndex)
                            }
                        }
                    },
                    onPlayerQueueNextEntries = playerController::enqueueNextEntries,
                    onLocalPlayQueue = { entries, startIndex ->
                        val ticket = playbackSelectionGate.accept()
                        uiScope.launch {
                            dispatchLocalPlaybackWithManagedTruth(
                                entries = entries,
                                startIndex = startIndex,
                                prepare = downloadLibrary::prepareLocalPlayback,
                                onPlay = { ready, index ->
                                    playbackSelectionGate.dispatchIfCurrent(ticket) {
                                        playerController.playQueueEntries(ready, index)
                                    }
                                },
                                onMissing = { message ->
                                    currentCoroutineContext().ensureActive()
                                    if (playbackSelectionGate.isCurrent(ticket)) snackbarHostState.showSnackbar(message)
                                    Unit
                                },
                            )
                        }
                    },
                    onLocalQueueNext = playerController::enqueueNextEntries,
                    onPlayerPlayPause = playerController::togglePlayPause,
                    onPlayerPrevious = {
                        playbackSelectionGate.accept()
                        playerController.playPrevious()
                    },
                    onPlayerNext = {
                        playbackSelectionGate.accept()
                        playerController.playNext()
                    },
                    onPlayerRepeat = playerController::cyclePlaybackMode,
                    onPlayerSeek = playerController::seekTo,
                    onPlayerLyricPlay = playerController::playFromLyric,
                    onPlayerQueue = openQueue,
                    commentsOpen = playerSidePane == PlayerSidePane.Comments,
                    commentsBackToTopRequest = commentsBackToTopRequest,
                    onCommentsFloorOpenChanged = { commentsFloorOpen = it },
                    onOpenComments = {
                        commentsFloorOpen = false
                        playerSidePane = PlayerSidePane.Comments
                    },
                    onDismissComments = {
                        commentsFloorOpen = false
                        if (playerSidePane == PlayerSidePane.Comments) playerSidePane = PlayerSidePane.None
                    },
                    onPlayerMore = { anchor, onRemoveImportedExternal, removalInProgress ->
                        activePlayerMoreRequest = resolvePlayerMoreRequest(
                            playerState = playerController.state,
                            downloadLibrary = downloadLibrary,
                            externalLocalLibrary = localLibraryProjectionOwner.externalLibrary,
                            anchor = anchor,
                            removalInProgress = removalInProgress,
                            onRemoveImportedExternal = onRemoveImportedExternal,
                            currentPlayerState = { playerController.destructiveActionState },
                            onOccurrenceRejected = {
                                uiScope.launch { snackbarHostState.showSnackbar("播放项目已变化或无法核实，已取消删除；请重新打开更多菜单") }
                            },
                        ) ?: return@KcpNavHost
                        onPlayerMoreRequested()
                    },
                    onSongActionRequest = { request -> activeSongActionRequest = productionSongActionRequest(request) },
                    onProviderNativeSongInformation = { information ->
                        activeSongInformation = information
                    },
                    onAddToPlaylist = ::openAccountPlaylistAdd,
                    onCreatePlaylist = {
                        pendingPlaylistCreateFromAdd = null
                        newPlaylistName = ""
                        newPlaylistContext = NewPlaylistContext.My
                    },
                    onCollectionSearchActiveChange = { active ->
                        collectionSearchPresentation.report(currentRoute, active)
                    },
                    onDiscoverHeroTarget = onDiscoverHeroTargetRequested,
                    onLoginRequested = { request ->
                        if (authState.canRetryMyValidation()) {
                            authRootViewModel.retryValidation(selectedBackend)
                        } else {
                            accountSessionController.requestLogin(request)
                            onLoginRequested(request)
                            navController.navigateToLogin()
                        }
                    },
                    onLoginCancelled = accountSessionController::cancelLogin,
                    onLogout = {
                        accountSessionController.cancelLogin()
                        authRootViewModel.logout(selectedBackend)
                    },
                    isCheckingForUpdates = appUpdateUiState.isManualCheckInProgress,
                    onCheckForUpdates = { appUpdateController?.checkManually() },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding)
                        .padding(bottom = viewportClearance),
                )
            }

            } // FloatingMiniPlayerLayout
            } // PlayerMotionScene
            PlayerMorphOverlay(
                motion = playerMotion,
                fullRoute = fullPlayerRoute,
                artworkIdentity = metadataArtworkIdentity(
                    playerState.currentPresentation?.artworkSeed.orEmpty(),
                    playerState.currentPresentation?.artworkUrl,
                ),
                apple = applePlayerChrome,
            )

            PlaybackQueueOverlay(
                isOpen = playerSidePane == PlayerSidePane.Queue,
                state = playerState,
                onDismiss = {
                    commentsFloorOpen = false
                    playerSidePane = PlayerSidePane.None
                },
                onPlayIndex = { index ->
                    playbackSelectionGate.accept()
                    playerController.playQueueIndex(index)
                },
                onRemoveIndex = playerController::removeQueueItem,
                onClearQueue = playerController::clearQueue,
                onPlaybackModeSelected = playerController::setPlaybackMode,
                appearance = if (applePlayerChrome) PlayerAppearance.AppleMusic else PlayerAppearance.Native,
                phoneLandscapePlayerContext = fullPlayerRoute || immersivePlayerRoute,
            )

            activePlayerMoreRequest?.let { pendingRequest ->
                val downloadResolvedRequest = resolvePlayerMoreDownload(pendingRequest, downloadLibrary::resolve)
                val request = productionPlayerMoreActionRequest(downloadResolvedRequest)
                com.wenking.samoyedmusic.feature.songaction.PlayerMoreActionSurface(
                    request = request,
                    onDismiss = { activePlayerMoreRequest = null },
                    onQualityRequested = {
                        val playbackState = playerController.state
                        val occurrenceId = playbackState.currentOccurrence?.occurrenceId
                        val qualityInfo = playbackState.qualityInfo
                        activeQualityInformation = if (occurrenceId != null && qualityInfo != null) {
                            PlayerQualitySelectorContext(occurrenceId, qualityInfo)
                        } else null
                    },
                    handlers = SongActionHandlers(
                        onPlayNext = { enqueueSongActionNext(playerController, it) },
                        onToggleFavorite = ::toggleAccountFavorite,
                        onAddToPlaylist = ::openAccountPlaylistAdd,
                        onDownload = { song ->
                            if (request.playbackEntry?.remoteBinding?.provenance ==
                                com.wenking.samoyedmusic.core.remote.KugouBackendProvenance.Known(
                                    com.wenking.samoyedmusic.core.remote.KugouBackend.LITE,
                                )
                            ) {
                                pendingLiteDownloadSong = song
                            } else {
                                pendingStandardDownloadSong = song
                            }
                        },
                        onShare = { song ->
                            context.launchSystemShare(
                                textSharePayload(
                                    title = song.title,
                                    creator = song.artist,
                                    chooserTitle = "分享歌曲",
                                ),
                            )
                        },
                        onShowInformation = { activeSongInformation = it },
                        onActionUnavailable = {
                            uiScope.launch { snackbarHostState.showSnackbar("无法核实播放项目，已取消删除；请重新打开更多菜单") }
                        },
                        onConfirmationRequired = { destructiveAction, onConfirmed ->
                            pendingSongConfirmation = PendingSongConfirmation(
                                action = destructiveAction,
                                songTitle = request.title,
                                onConfirmed = onConfirmed,
                            )
                        },
                        onProviderNativePlayNext = { entry ->
                            playerController.enqueueNextEntries(listOf(entry))
                        },
                        onProviderNativeDownload = { entry ->
                            providerNativeDownloadCandidate(entry)?.let { candidate ->
                                pendingProviderNativeDownloads = listOf(candidate)
                            }
                        },
                        onProviderNativeShare = { entry ->
                            context.launchSystemShare(
                                textSharePayload(
                                    title = entry.presentation.title,
                                    creator = entry.presentation.artist,
                                    chooserTitle = "分享歌曲",
                                ),
                            )
                        },
                    ),
                )
            }

            pendingProviderNativeDownloads?.let { candidates ->
                LiteAlbumDownloadConfirmation(
                    candidates = candidates,
                    repository = downloadLibrary.liteDownloadCapabilities,
                    onConfirm = { confirmed, quality ->
                        pendingProviderNativeDownloads = null
                        uiScope.launch {
                            downloadLibrary.admitProviderNativeDownloads(confirmed, quality)
                        }
                    },
                    onDismiss = { pendingProviderNativeDownloads = null },
                )
            }

            activeSongActionRequest?.let { pendingRequest ->
                val request = downloadLibrary.resolve(productionSongActionRequest(pendingRequest))
                SongOverflowSurface(
                    request = request,
                    actions = songActionsFor(
                        request = request,
                        favoriteMembership = accountFavoriteMembershipForSong(request.song),
                        allowQualityUpgrade = canOfferSongQualityUpgrade(
                            request,
                            if (request.isLiteDownloadRequest()) downloadLibrary.liteQualityState(request.song).completedResolvedQualities
                            else downloadLibrary.standardResolvedQualities(request.song),
                        ),
                    ),
                    onAction = { action ->
                        activeSongActionRequest = null
                        dispatchSongAction(
                            action = action,
                            request = request,
                            handlers = SongActionHandlers(
                                onPlayNext = { enqueueSongActionNext(playerController, it) },
                                onToggleFavorite = ::toggleAccountFavorite,
                                onAddToPlaylist = ::openAccountPlaylistAdd,
                                onDownload = { song ->
                                    if (request.isLiteDownloadRequest()) {
                                        pendingLiteDownloadSong = song
                                    } else {
                                        pendingStandardDownloadSong = song
                                    }
                                },
                                onShare = { song ->
                                    context.launchSystemShare(
                                        textSharePayload(
                                            title = song.title,
                                            creator = song.artist,
                                            chooserTitle = "分享歌曲",
                                        ),
                                    )
                                },
                                onShowInformation = { activeSongInformation = it },
                                onConfirmationRequired = { destructiveAction, onConfirmed ->
                                    pendingSongConfirmation = PendingSongConfirmation(
                                        action = destructiveAction,
                                        songTitle = request.song.title,
                                        onConfirmed = onConfirmed,
                                    )
                                },
                            ),
                        )
                    },
                    onDismiss = { activeSongActionRequest = null },
                )
            }

            pendingLiteDownloadSong?.let { song ->
                LiteSongDownloadQualitySurface(
                    song = song,
                    isDownloadRootReady = downloadLibrary.isRootReady,
                    repository = downloadLibrary.liteDownloadCapabilities,
                    durableQualityState = downloadLibrary.liteQualityState(song),
                    authorityGeneration = liteDownloadAuthorityGeneration,
                    isAuthorityCurrent = { expected ->
                        isCurrentLiteDownloadAuthorityGeneration(
                            expected = expected,
                            selectedBackend = backendPreferenceOwner.state.value.backend,
                            context = authRootViewModel.authenticatedRequestContext(KugouBackend.LITE),
                        )
                    },
                    onConfirm = { confirmedSong, quality ->
                        uiScope.launch {
                            val result = try {
                                downloadLibrary.admitLiteDownloads(listOf(confirmedSong), quality)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                            snackbarHostState.showSnackbar(liteDownloadConfirmationFeedback(result))
                        }
                    },
                    onDismiss = { pendingLiteDownloadSong = null },
                )
            }

            pendingStandardDownloadSong?.let { song ->
                StandardSongDownloadQualitySurface(
                    song = song,
                    isDownloadRootReady = downloadLibrary.isRootReady,
                    downloadedResolvedQualities = downloadLibrary.standardResolvedQualities(song),
                    completedRequestedQualities = downloadLibrary.standardCompletedRequestQualities(song),
                    activeRequestedQualities = downloadLibrary.standardActiveRequestQualities(song),
                    admissionRepository = downloadLibrary,
                    vipPreparationSupported = downloadLibrary.standardVipPreparationSupported,
                    repository = downloadLibrary.standardDownloadCapabilities,
                    authorityGeneration = downloadLibrary.standardDownloadAuthorityGeneration,
                    isAuthorityCurrent = downloadLibrary::isCurrentStandardDownloadAuthority,
                    onConfirm = { confirmedSong, quality ->
                        uiScope.launch {
                            val result = try {
                                downloadLibrary.admitDownloads(listOf(confirmedSong), quality)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                            standardDownloadConfirmationFeedback(quality, result)?.let { message ->
                                snackbarHostState.showSnackbar(message)
                            }
                        }
                    },
                    onDismiss = { pendingStandardDownloadSong = null },
                )
            }

            activeSongInformation?.let { information ->
                SongInformationSurface(
                    information = information,
                    onDismiss = { activeSongInformation = null },
                )
            }

            activeQualityInformation?.let { qualityContext ->
                PlayerQualityInformationSurface(
                    context = qualityContext,
                    onQualityRequested = { quality ->
                        playerController.requestPlaybackQuality(qualityContext.occurrenceId, quality)
                        activeQualityInformation = null
                    },
                    onDismiss = { activeQualityInformation = null },
                )
            }

            pendingSongConfirmation?.let { pending ->
                SongActionConfirmationSurface(
                    action = pending.action,
                    songTitle = pending.songTitle,
                    onConfirm = {
                        pending.onConfirmed()
                        pendingSongConfirmation = null
                    },
                    onDismiss = { pendingSongConfirmation = null },
                )
            }

            val windowWidthDp = LocalConfiguration.current.screenWidthDp
            accountPlaylistAddRequest?.let { request ->
                val content = accountLibraryContent
                val targets = if (content != null) {
                    accountOwnedAddTargets(
                        content = content,
                        authenticated = authenticatedRequestContext != null,
                        writePending = accountWritePending,
                    )
                } else {
                    emptyList()
                }
                PlaylistAddToSurface(
                    targets = targets.map { target ->
                        PlaylistAddTargetState(
                            playlist = target.summary.copy(id = target.routeRef.segment),
                            existingMembership = ExistingPlaylistMembership.None,
                            pending = target.routeRef.segment in selectedAccountOwnedRouteIds,
                        )
                    },
                    selectedSongCount = request.songs.size,
                    windowWidthDp = windowWidthDp,
                    onTargetToggled = { routeId ->
                        selectedAccountOwnedRouteIds = if (routeId in selectedAccountOwnedRouteIds) {
                            selectedAccountOwnedRouteIds - routeId
                        } else {
                            selectedAccountOwnedRouteIds + routeId
                        }
                    },
                    onCreatePlaylist = {
                        val authority = accountPlaylistAddEvidenceAuthority
                        val contentNow = accountLibraryContent
                        val current = authenticatedRequestContext
                        if (accountPlaylistAddRequest !== request ||
                            authority == null || contentNow == null || current == null ||
                            authority.accountIdentity != current.accountIdentity ||
                            authority.sessionGeneration != current.sessionGeneration ||
                            authority.sessionNamespace != current.sessionNamespace ||
                            accountWritePending
                        ) {
                            uiScope.launch {
                                snackbarHostState.showSnackbar("账号写入权限已变化，请重新打开添加歌单")
                            }
                        } else {
                            newPlaylistContext = NewPlaylistContext.AddToPlaylist(
                                request = request,
                                authority = authority,
                                backend = selectedBackend,
                                backendRevision = backendPreference.preferenceRevision,
                                priorOwnedProviderIds = contentNow.owned
                                    .mapTo(linkedSetOf()) { it.routeRef.providerListId },
                            )
                            accountPlaylistAddRequest = null
                            accountPlaylistAddEvidence = null
                            accountPlaylistAddEvidenceAuthority = null
                            accountPlaylistResolveEpoch++
                            selectedAccountOwnedRouteIds = emptySet()
                            newPlaylistName = ""
                        }
                    },
                    onConfirm = {
                        val current = authenticatedRequestContext
                        val currentContent = currentAccountLibraryPresentation()
                            as? AccountLibraryPresentationState.Content
                        val currentTargets = currentContent?.let {
                            accountOwnedAddTargets(it, authenticated = current != null, writePending = false)
                        }.orEmpty()
                        val currentTargetsByRoute = currentTargets.associateBy { it.routeRef.segment }
                        val selectedTargets = selectedAccountOwnedRouteIds.map { currentTargetsByRoute[it] }
                        val writeSongs = accountPlaylistAddEvidence.orEmpty()
                        val evidenceAuthority = accountPlaylistAddEvidenceAuthority
                        val currentBackend = backendPreferenceOwner.state.value.backend
                        if (current != null && currentContent != null &&
                            (currentBackend == KugouBackend.STANDARD ||
                                currentBackend == KugouBackend.LITE) &&
                            evidenceAuthority?.accountIdentity == current.accountIdentity &&
                            evidenceAuthority.sessionGeneration == current.sessionGeneration &&
                            evidenceAuthority.sessionNamespace == current.sessionNamespace &&
                            accountWriteStateOwner.state !is AccountWriteState.Pending &&
                            selectedTargets.isNotEmpty() && selectedTargets.all { it != null } &&
                            writeSongs.size == request.songs.size &&
                            writeSongs.map { it.canonicalSong.canonicalId() } == request.songs.map { it.id }
                        ) {
                            accountPlaylistAddRequest = null
                            accountPlaylistAddEvidence = null
                            accountPlaylistAddEvidenceAuthority = null
                            accountPlaylistResolveEpoch++
                            selectedAccountOwnedRouteIds = emptySet()
                            accountWriteStateOwner.addTracksToOwnedPlaylists(
                                current,
                                selectedTargets.filterNotNull().map { it.routeRef.providerListId },
                                writeSongs,
                            )
                        }
                    },
                    onDismiss = {
                        accountPlaylistAddRequest = null
                        accountPlaylistAddEvidence = null
                        accountPlaylistAddEvidenceAuthority = null
                        accountPlaylistResolveEpoch++
                        selectedAccountOwnedRouteIds = emptySet()
                    },
                )
            }
            newPlaylistContext?.let { context ->
                NewPlaylistSurface(
                    name = newPlaylistName,
                    windowWidthDp = windowWidthDp,
                    onNameChange = { newPlaylistName = it },
                    onConfirm = {
                        if (accountWriteStateOwner.state is AccountWriteState.Pending) return@NewPlaylistSurface
                        val current = authenticatedRequestContext
                        if (current == null) {
                            uiScope.launch { snackbarHostState.showSnackbar("当前账号写入权限尚未就绪，请检查登录及音乐服务") }
                            return@NewPlaylistSurface
                        }
                        val name = newPlaylistName.trim()
                        if (name.isBlank()) return@NewPlaylistSurface
                        val addOrigin = context as? NewPlaylistContext.AddToPlaylist
                        if (addOrigin != null && !addOrigin.isCurrentForPlaylistCreate(
                                current, selectedBackend, backendPreference.preferenceRevision,
                            )
                        ) {
                            newPlaylistContext = null
                            newPlaylistName = ""
                            return@NewPlaylistSurface
                        }
                        accountWriteStateOwner.createPlaylist(
                            current,
                            CreatePlaylistCommand(name, providerPrivateFlag = 0),
                        )
                        val admitted = accountWriteStateOwner.state is AccountWriteState.Pending
                        if (addOrigin != null && admitted) {
                            pendingPlaylistCreateFromAdd = PendingPlaylistCreateFromAdd(addOrigin)
                        }
                        newPlaylistContext = null
                        newPlaylistName = ""
                    },
                    onDismiss = {
                        val addOrigin = context as? NewPlaylistContext.AddToPlaylist
                        newPlaylistContext = null
                        newPlaylistName = ""
                        if (addOrigin != null && addOrigin.isCurrentForPlaylistCreate(
                                authenticatedRequestContext,
                                selectedBackend,
                                backendPreference.preferenceRevision,
                            )
                        ) {
                            // A cancel does not create or add. Re-run the read-only song preflight.
                            openAccountPlaylistAdd(addOrigin.request)
                        }
                    },
                )
            }

            val hasBlockingModalOrAuth = isLoginRoute(currentRoute) ||
                inVideoRoute ||
                playerSidePane != PlayerSidePane.None ||
                activeSongActionRequest != null ||
                activePlayerMoreRequest != null ||
                activeSongInformation != null ||
                activeQualityInformation != null ||
                pendingSongConfirmation != null ||
                pendingLiteDownloadSong != null ||
                pendingStandardDownloadSong != null ||
                pendingProviderNativeDownloads != null ||
                accountPlaylistAddRequest != null ||
                newPlaylistContext != null

            val pendingAppUpdate = appUpdateUiState.availableUpdateDialog
            if (isSplashFinished && !hasBlockingModalOrAuth && pendingAppUpdate != null) {
                AppUpdateDialog(
                    remoteVersion = pendingAppUpdate,
                    onDismiss = { appUpdateController?.dismissUpdateDialog() },
                    onDownload = {
                        appUpdateController?.onDownloadActionTriggered()
                        val opened = onOpenAppUpdateReleases?.invoke(AppUpdateContract.RELEASES_URL)
                            ?: openAppUpdateReleasesPage(context, AppUpdateContract.RELEASES_URL)
                        if (!opened) {
                            uiScope.launch {
                                snackbarHostState.showSnackbar("无法打开浏览器，请前往 GitHub Releases 下载")
                            }
                        }
                    },
                )
            }
        }
    }
}

private sealed interface NewPlaylistContext {
    data object My : NewPlaylistContext

    data class AddToPlaylist(
        val request: PlaylistAddRequest,
        val authority: AuthenticatedRequestContext,
        val backend: KugouBackend,
        val backendRevision: Long,
        val priorOwnedProviderIds: Set<String>,
    ) : NewPlaylistContext
}

private data class PendingPlaylistCreateFromAdd(
    val origin: NewPlaylistContext.AddToPlaylist,
    val expectedProviderListId: String? = null,
)

private fun NewPlaylistContext.AddToPlaylist.isCurrentForPlaylistCreate(
    current: AuthenticatedRequestContext?,
    currentBackend: KugouBackend,
    currentRevision: Long,
): Boolean = current != null &&
    backend == currentBackend &&
    backendRevision == currentRevision &&
    authority.accountIdentity == current.accountIdentity &&
    authority.sessionGeneration == current.sessionGeneration &&
    authority.sessionNamespace == current.sessionNamespace

internal fun shouldDrawContentEdgeToEdge(currentRoute: String?): Boolean =
    currentRoute == AppDestination.FullPlayer.route || currentRoute == AppDestination.ImmersiveLyrics.route ||
        currentRoute == AppDestination.RemoteFullscreenVideoPlayback.route ||
        currentRoute == AppDestination.DownloadedFullscreenVideoPlayback.route

internal fun shouldShowMiniPlayer(
    currentRoute: String?,
    destination: AppDestination?,
    isImeVisible: Boolean,
    isCollectionSearchActive: Boolean = false,
): Boolean = !isLoginRoute(currentRoute) &&
    destination != AppDestination.FullPlayer &&
    destination != AppDestination.ImmersiveLyrics &&
    destination != AppDestination.Recognition &&
    !isSettingsSystemRoute(currentRoute) &&
    destination != AppDestination.VideoPlayback &&
    destination != AppDestination.FullscreenVideoPlayback &&
    destination != AppDestination.RemoteVideoPlayback &&
    destination != AppDestination.RemoteFullscreenVideoPlayback &&
    destination != AppDestination.DownloadedVideoPlayback &&
    destination != AppDestination.DownloadedFullscreenVideoPlayback &&
    !isCollectionSearchActive &&
    !(destination in setOf(AppDestination.Search, AppDestination.PrivateMusicCloudSearch) && isImeVisible)

private fun isLoginRoute(route: String?): Boolean =
    route == "login" || route?.startsWith("login/") == true

private fun isSettingsSystemRoute(route: String?): Boolean =
    route == AppDestination.Settings.route || route?.startsWith("settings/") == true

private data class PendingSongConfirmation(
    val action: SongAction,
    val songTitle: String,
    val onConfirmed: () -> Unit,
)
