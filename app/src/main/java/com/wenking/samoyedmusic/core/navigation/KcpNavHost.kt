package com.wenking.samoyedmusic.core.navigation

import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.remote.KugouBackend
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.rememberLazyListState

import android.app.Activity
import android.content.pm.PackageManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import com.wenking.samoyedmusic.feature.player.motion.PlayerMotionDestination
import com.wenking.samoyedmusic.feature.player.motion.playerSpaceEnter
import com.wenking.samoyedmusic.feature.player.motion.playerSpaceExit
import com.wenking.samoyedmusic.core.design.tabContentMotion
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.library.components.collectionSortPreferenceScope
import com.wenking.samoyedmusic.feature.playlist.playlistFavoritePresentation
import com.wenking.samoyedmusic.feature.playlist.liteGidOnlyPlaylistSaveUiState
import com.wenking.samoyedmusic.feature.account.write.blocksLitePlaylistSave
import com.wenking.samoyedmusic.feature.account.write.AccountWriteOperationScope
import com.wenking.samoyedmusic.feature.account.write.litePlaylistWriteScopeTargetKey
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceOwner
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import com.wenking.samoyedmusic.core.sharing.launchSystemShare
import com.wenking.samoyedmusic.core.sharing.textSharePayload
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.accountPrivateAuthorityAvailable
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowOwner
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistRouteRef
import com.wenking.samoyedmusic.feature.account.library.presentation.accountPlaylistDetailProjection
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteWriteAction
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.account.write.AccountWriteState
import com.wenking.samoyedmusic.feature.account.write.operationScopeOrNull
import com.wenking.samoyedmusic.feature.account.write.litePlaylistWriteScopeTargetKey
import com.wenking.samoyedmusic.feature.account.write.CollectAlbumCommand
import com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate
import com.wenking.samoyedmusic.feature.account.write.AccountRemotePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.AccountLiteRemotePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.AccountRoutePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.LitePlaylistSourceIdentity
import com.wenking.samoyedmusic.feature.playlist.verifiedLitePlaylistSourceFromGid
import com.wenking.samoyedmusic.feature.playlist.liteSavedPlaylistSourceOpenCandidate
import com.wenking.samoyedmusic.feature.playlist.rememberLiteSavedPublicSourcePreview
import com.wenking.samoyedmusic.feature.account.write.accountFavoriteWriteAction
import com.wenking.samoyedmusic.feature.account.write.accountFavoriteMembership
import com.wenking.samoyedmusic.feature.account.write.accountFavoriteSourcePreflightAllowed
import com.wenking.samoyedmusic.feature.account.write.accountOwnedAddTargets
import com.wenking.samoyedmusic.feature.account.write.accountLiteRemotePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.accountLiteWriteSongEvidence
import com.wenking.samoyedmusic.feature.account.write.accountResolvedPlaybackWriteSongEvidence
import com.wenking.samoyedmusic.feature.account.write.accountRemotePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.accountRoutePlaylistWriteAction
import com.wenking.samoyedmusic.feature.account.write.accountWriteSongEvidence
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.feature.favorite.AccountFavoriteCategory
import com.wenking.samoyedmusic.feature.favorite.AccountFavoriteCategoryTabs
import com.wenking.samoyedmusic.feature.favorite.AccountFavoritesRelationshipContent
import com.wenking.samoyedmusic.feature.favorite.AccountFavoritesRelationshipCache
import com.wenking.samoyedmusic.feature.favorite.AccountPurchasedCategory
import com.wenking.samoyedmusic.feature.favorite.AccountPurchasedCategoryTabs
import com.wenking.samoyedmusic.feature.favorite.FavoriteCollectionSegment
import com.wenking.samoyedmusic.feature.favorite.PadFavoritesHeader
import com.wenking.samoyedmusic.feature.favorite.PadFavoritesSongsView
import com.wenking.samoyedmusic.feature.favorite.PadPurchasedContent
import com.wenking.samoyedmusic.feature.favorite.rememberPurchasedCatalogState
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginScreen
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginStateOwner
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankState
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod as ProviderListeningRankPeriod
import com.wenking.samoyedmusic.feature.discover.DiscoverTarget
import com.wenking.samoyedmusic.feature.discover.DiscoverScreen
import com.wenking.samoyedmusic.feature.discover.DiscoverLandingProviderStateOwner
import com.wenking.samoyedmusic.feature.discover.DiscoverLandingProviderState
import com.wenking.samoyedmusic.feature.discover.DiscoverPlaylistRecommendationState
import com.wenking.samoyedmusic.feature.discover.discoverLandingPresentation
import com.wenking.samoyedmusic.feature.discover.discoverLandingHeroSongQueue
import com.wenking.samoyedmusic.feature.discover.discoverLandingTodayQueue
import com.wenking.samoyedmusic.feature.discover.DiscoverPlaylistRecommendationStateOwner
import com.wenking.samoyedmusic.feature.discover.DailyRecommendationScreen
import com.wenking.samoyedmusic.feature.discover.MoreRecommendationsScreen
import com.wenking.samoyedmusic.feature.discover.RankingScreen
import com.wenking.samoyedmusic.feature.discover.RecognitionScreen
import com.wenking.samoyedmusic.feature.discover.PlaylistRecommendationScreen
import com.wenking.samoyedmusic.feature.discover.AlbumRecommendationScreen
import com.wenking.samoyedmusic.feature.discover.NewSongRecommendationScreen
import com.wenking.samoyedmusic.feature.entitydetail.*
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.LoginOrigin
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.account.session.authenticatedAccountIdentityOrNull
import com.wenking.samoyedmusic.feature.cloud.CloudSearchScreen
import com.wenking.samoyedmusic.feature.cloud.CloudUploadPickerScreen
import com.wenking.samoyedmusic.feature.cloud.CloudUploadManagerScreen
import com.wenking.samoyedmusic.feature.cloud.CloudUploadStateOwner
import com.wenking.samoyedmusic.feature.cloud.PrivateMusicCloudScreen
import com.wenking.samoyedmusic.feature.cloud.CloudUploadPickerAuthoritySlot
import com.wenking.samoyedmusic.feature.cloud.cloudReadAuthorityBindingOrNull
import com.wenking.samoyedmusic.feature.cloud.cloudReadSessionStateForAuthority
import com.wenking.samoyedmusic.feature.cloud.projectCloudReadStateForAuthority
import com.wenking.samoyedmusic.feature.cloud.cloudMembershipCount
import com.wenking.samoyedmusic.feature.cloud.provider.CloudCapacityState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudDeleteAuthBinding
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteSubmitResult
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsOverlay
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsState
import com.wenking.samoyedmusic.feature.comments.PlayerRepliesState
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsStateOwner
import com.wenking.samoyedmusic.feature.comments.resolveCommentsTarget
import com.wenking.samoyedmusic.feature.comments.remote.defaultKugouSongCommentsRepository
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.library.LibraryScreen
import com.wenking.samoyedmusic.feature.library.MyCapability
import com.wenking.samoyedmusic.feature.library.MyCapabilityAccess
import com.wenking.samoyedmusic.feature.library.MyMusicSummaryProjection
import com.wenking.samoyedmusic.feature.library.MyMusicSource
import com.wenking.samoyedmusic.feature.library.MySecondaryPlaceholderScreen
import com.wenking.samoyedmusic.feature.library.SecondaryPlaceholderRole
import com.wenking.samoyedmusic.feature.library.accountProjectionStatusMessage
import com.wenking.samoyedmusic.feature.library.loginRequestOrNull
import com.wenking.samoyedmusic.feature.library.presentationLabel
import com.wenking.samoyedmusic.feature.library.resolveMyCapability
import com.wenking.samoyedmusic.feature.listeningrank.ListeningRankScreen
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadScreen
import com.wenking.samoyedmusic.feature.localmusic.LocalImportCoordinator
import com.wenking.samoyedmusic.feature.localmusic.LocalLibraryProjectionOwner
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.localmusic.LocalRemovalFeedbackTracker
import com.wenking.samoyedmusic.feature.localmusic.LocalRemovalState
import com.wenking.samoyedmusic.feature.localmusic.derivedLocalTracks
import com.wenking.samoyedmusic.feature.localmusic.localTrackSongActionRequest
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.MediaStoreAudioPermissionContract
import com.wenking.samoyedmusic.feature.localmusic.withAuthoritativeLocalRemoval
import com.wenking.samoyedmusic.feature.player.FakeFavoriteUiState
import com.wenking.samoyedmusic.feature.player.ImmersiveLyricsScreen
import com.wenking.samoyedmusic.feature.player.PageLyricsPresentationPreferenceStore
import com.wenking.samoyedmusic.feature.player.PlayerAppearanceAvailability
import com.wenking.samoyedmusic.feature.player.PlayerAppearancePreferenceStore
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.StandardPlayerScreen
import com.wenking.samoyedmusic.feature.player.PlayerSurface
import com.wenking.samoyedmusic.feature.player.PlayerAppearance
import com.wenking.samoyedmusic.feature.player.apple.ApplePadPlayerScreen
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetail
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetailRouteSource
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetailScreen
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadQualityPolicy
import com.wenking.samoyedmusic.feature.playlist.PlaylistRouteAuthority
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.playlist.RemotePlaylistDetailDestination
import com.wenking.samoyedmusic.feature.playlist.Stage1PlaylistLibraryState
import com.wenking.samoyedmusic.feature.playlist.rememberPlaylistDetailListState
import com.wenking.samoyedmusic.feature.playlist.rememberPlaylistDetailPresentationState
import com.wenking.samoyedmusic.feature.playlist.resolvePlaylistDetailRouteSource
import com.wenking.samoyedmusic.feature.playlist.resolvePlaylistRouteAuthority
import com.wenking.samoyedmusic.feature.playlist.preferredMyPlaylistDetailId
import com.wenking.samoyedmusic.feature.profile.ProfileScreen
import com.wenking.samoyedmusic.feature.profile.profileFavoriteScopeMatches
import com.wenking.samoyedmusic.feature.profile.ProfileBackgroundVisibilityPreferenceStore
import com.wenking.samoyedmusic.feature.profile.provider.ProfileState
import com.wenking.samoyedmusic.feature.recent.PlaybackHistoryAlbumRouteKind
import com.wenking.samoyedmusic.feature.recent.ProductionPlaybackHistoryRepositoryProvider
import com.wenking.samoyedmusic.feature.recent.ProductionRecentSongEntry
import com.wenking.samoyedmusic.feature.recent.RecentPlaybackStateOwner
import com.wenking.samoyedmusic.feature.recent.RecentPlaybackScreen
import com.wenking.samoyedmusic.feature.recent.toPlaybackQueueEntryOrNull
import com.wenking.samoyedmusic.feature.search.SearchHistoryStateOwner
import com.wenking.samoyedmusic.feature.search.SearchScreen
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.SearchVideoStateOwner
import com.wenking.samoyedmusic.feature.settings.*
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongInformation
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.SongSourceRemoval
import com.wenking.samoyedmusic.feature.songaction.SongSourceRemovalKind
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior
import com.wenking.samoyedmusic.feature.video.DownloadedFullscreenVideoPlaybackScreen
import com.wenking.samoyedmusic.feature.video.DownloadedSingleVideoPlaybackScreen
import com.wenking.samoyedmusic.feature.video.LiteVideoForegroundNavigationHandoffRegistry
import com.wenking.samoyedmusic.feature.video.SongRowMvTarget
import com.wenking.samoyedmusic.feature.video.RemoteFullscreenVideoPlaybackScreen
import com.wenking.samoyedmusic.feature.video.RemoteVideoEntryResolution
import com.wenking.samoyedmusic.feature.video.RemoteSingleVideoPlaybackScreen
import com.wenking.samoyedmusic.feature.video.VideoPlaybackSessionOwner
import com.wenking.samoyedmusic.feature.video.defaultVideoRelationRepository
import com.wenking.samoyedmusic.feature.video.failClosedLiteVideoSourceRepository
import com.wenking.samoyedmusic.feature.video.parseDownloadedVideoOperationId
import com.wenking.samoyedmusic.feature.video.parseRemoteVideoRouteRequest
import com.wenking.samoyedmusic.feature.video.productionStandardMvSourceRepository
import com.wenking.samoyedmusic.feature.video.remoteVideoArtistLabel
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductOwner
import com.wenking.samoyedmusic.feature.video.download.platform.ProductionVideoDownloadGraph
import com.wenking.samoyedmusic.feature.video.download.data.mediastore.MediaStoreVideoDownloadAssetInspector
import com.wenking.samoyedmusic.feature.video.download.library.RepositoryVideoDownloadLibraryRuntime
import com.wenking.samoyedmusic.feature.video.download.library.ProductionVideoDownloadLibraryCommands
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryOwner
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryProjector
import com.wenking.samoyedmusic.feature.video.download.tryAutoRequestVideoDownloadNotificationPermission
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.playback.AudioPlaybackAlbumContext
import com.wenking.samoyedmusic.playback.AudioPlaybackCollectionContext
import com.wenking.samoyedmusic.playback.AudioPlaybackPlaylistContext
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueDiagnosticSource
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackRecentContext
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import com.wenking.samoyedmusic.playback.AudioEffectPreferenceOwner
import com.wenking.samoyedmusic.playback.PlaybackAudioPreferenceOwner
import com.wenking.samoyedmusic.playback.SystemLyricsPreferenceOwner
import com.wenking.samoyedmusic.playback.GlobalPlaybackQualityPreferenceOwner
import kotlinx.coroutines.launch

internal class LocalMediaPermissionRefreshState(
    private val permissionQuery: () -> Boolean,
) {
    var generation by mutableIntStateOf(0)
        private set

    fun refresh() {
        generation += 1
    }

    fun isGranted(): Boolean = permissionQuery()
}

internal fun currentProfileState(
    profileState: ProfileState,
    accountIdentity: AccountIdentity?,
    sessionGeneration: SessionGeneration?,
): ProfileState {
    if (accountIdentity == null || sessionGeneration == null) return ProfileState.LoggedOut
    return when (profileState) {
        is ProfileState.Content -> profileState.takeIf {
            it.snapshot.accountIdentity == accountIdentity && it.sessionGeneration == sessionGeneration
        } ?: ProfileState.LoggedOut
        is ProfileState.Loading -> profileState.takeIf {
            it.accountIdentity == accountIdentity && it.sessionGeneration == sessionGeneration
        } ?: ProfileState.LoggedOut
        is ProfileState.Error -> profileState.takeIf {
            it.accountIdentity == accountIdentity && it.sessionGeneration == sessionGeneration
        } ?: ProfileState.LoggedOut
        ProfileState.LoggedOut -> ProfileState.LoggedOut
    }
}

@Composable
internal fun AccountMembershipAutoLoadEffect(
    routeSegment: String,
    sessionGeneration: SessionGeneration?,
    providerListId: String,
    membershipState: AccountPlaylistMembershipPresentationState?,
    invalidationRevision: Long,
    onLoad: (String) -> Unit,
) {
    LaunchedEffect(routeSegment, sessionGeneration, membershipState, invalidationRevision) {
        if (membershipState == AccountPlaylistMembershipPresentationState.NotLoaded) {
            onLoad(providerListId)
        }
    }
}
internal fun topLevelPagerIndex(route: String?): Int? =
    AppDestination.topLevelDestinations.indexOfFirst { it.route == route }
        .takeIf { it >= 0 }

internal fun topLevelSettledDestination(route: String?, page: Int): AppDestination? {
    if (topLevelPagerIndex(route) == null) return null
    val requested = AppDestination.topLevelDestinations.getOrNull(page) ?: return null
    return requested.takeIf { it.route != route }
}

@Composable
fun KcpNavHost(
    navController: NavHostController,
    topLevelPagerState: PagerState = rememberPagerState(pageCount = { AppDestination.topLevelDestinations.size }),
    searchHistoryStateOwner: SearchHistoryStateOwner,
    selectedAccountBackend: KugouBackend,
    cloudUploadCurrentContext: () -> AuthenticatedRequestContext? = { null },
    accountSessionState: AccountSessionState,
    authState: ProductionAuthState,
    artistFollowOwner: ArtistFollowOwner? = null,
    mvCollectOwner: com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOwner? = null,
    accountLibraryState: AccountLibraryState = AccountLibraryState.Idle,
    accountWritePending: Boolean = false,
    accountWriteState: AccountWriteState = AccountWriteState.Idle,
    liteGidPlaylistWriteState: (LitePlaylistSourceIdentity) -> AccountWriteState? = { null },
    onPlaylistMembershipObserved: (AccountWriteOperationScope) -> Unit = {},
    // The App Owner projects authority-scoped pending intent for Player and Lyrics.
    favoriteMembershipForSong: (Song) -> AccountFavoriteMembership = { AccountFavoriteMembership.Unknown },
    favoriteActionEnabledForSong: (Song) -> Boolean = { false },
    accountMembershipInvalidationRevision: (String) -> Long = { 0L },
    onAccountMembershipLoad: (String) -> Unit = {},
    onAccountMembershipRetry: (String) -> Unit = {},
    onAccountPlaylistsRefresh: () -> Unit = {},
    onAccountCollectAlbum: (CollectAlbumCommand) -> Unit = {},
    onAccountCollectLiteAlbum: (LiteAlbumSource2Candidate) -> Unit = {},
    onAccountUncollectAlbum: (RemoteCatalogRef, String) -> Unit = { _, _ -> },
    onAccountSavePlaylist: (RemoteCatalogRef, String) -> Unit = { _, _ -> },
    onAccountSaveLitePlaylist: (RemoteCatalogRef, String, LitePlaylistSourceIdentity) -> Unit = { _, _, _ -> },
    onAccountDeletePlaylist: (AccountPlaylistRouteRef) -> Unit = {},
    onAccountDeleteOwnedPlaylists: (List<String>) -> Unit = {},
    onAccountRenameOwnedPlaylist: (String, String) -> Unit = { _, _ -> },
    onAccountUnsavePlaylist: (RemoteCatalogRef) -> Unit = {},
    onAccountUnsaveLitePlaylist: (LitePlaylistSourceIdentity) -> Unit = {},
    onAccountFavorite: (Song) -> Unit = {},
    onAccountRemoveFromOwned: (String, List<RemoteCatalogRef>) -> Unit = { _, _ -> },
    onAccountUnfavorite: (RemoteCatalogRef) -> Unit = {},
    profileState: ProfileState = ProfileState.LoggedOut,
    listeningRankState: ListeningRankState = ListeningRankState.LoginRequired,
    onListeningRankLoad: (ProviderListeningRankPeriod) -> Unit = {},
    cloudReadState: CloudReadState,
    cloudCapacityState: CloudCapacityState = CloudCapacityState.Idle,
    cloudWriteState: CloudWriteState = CloudWriteState.Idle,
    onCloudRefresh: () -> Unit,
    onCloudCapacityRefresh: () -> Unit = {},
    onCloudCapacityMutationRefresh: () -> Unit = onCloudCapacityRefresh,
    onCloudCapacityRefreshIfStale: () -> Unit = {},
    onCloudDelete: (CloudMembershipId) -> CloudWriteSubmitResult = { CloudWriteSubmitResult.LoginRequired },
    cloudDeleteAuthBinding: CloudDeleteAuthBinding? = null,
    currentCloudDeleteAuthBinding: () -> CloudDeleteAuthBinding? = { cloudDeleteAuthBinding },
    productionLoginStateOwner: ProductionLoginStateOwner,
    playerState: PlayerUiState,
    lyricsState: PlayerLyricsLoadState,
    lyricsDisplayCapabilities: LyricsDisplayCapabilities = LyricsDisplayCapabilities(),
    lyricsDisplayMode: LyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
    onToggleLyricsDisplayMode: (LyricsDisplayMode) -> Unit = {},
    favoriteState: FakeFavoriteUiState,
    playlistLibrary: Stage1PlaylistLibraryState,
    localLibraryProjectionOwner: LocalLibraryProjectionOwner,
    downloadLibrary: ProductionDownloadLibrary,
    videoController: FakeVideoPlaybackController,
    onPauseCanonicalAudio: () -> Unit,
    onVideoShare: (VideoDetail) -> Unit,
    onPlayerPlayQueue: (List<Song>, Int) -> Unit,
    onPlayerPlayQueueWithDiagnosticSource: (List<Song>, Int, PlaybackQueueDiagnosticSource) -> Unit =
        { songs, startIndex, _ -> onPlayerPlayQueue(songs, startIndex) },
    onCloudPlayQueue: (List<PlaybackQueueEntry>, Int) -> Unit,
    onDiscoverPlayQueue: (List<PlaybackQueueEntry>, Int) -> Unit,
    onCloudQueueNext: (List<PlaybackQueueEntry>) -> Unit,
    onPlayerQueueNext: (List<Song>) -> Unit,
    onPlayerPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onPlayerPlayQueueEntriesWithDiagnosticSource: (List<PlaybackQueueEntry>, Int, PlaybackQueueDiagnosticSource) -> Unit =
        { entries, startIndex, _ -> onPlayerPlayQueueEntries(entries, startIndex) },
    onPlayerQueueNextEntries: (List<PlaybackQueueEntry>) -> Unit,
    onLocalPlayQueue: (List<PlaybackQueueEntry>, Int) -> Unit,
    onLocalQueueNext: (List<PlaybackQueueEntry>) -> Unit,
    onPlayerPlayPause: () -> Unit,
    onPlayerPrevious: () -> Unit,
    onPlayerNext: () -> Unit,
    onPlayerRepeat: () -> Unit,
    onPlayerSeek: (Long) -> Unit,
    onPlayerLyricPlay: (Long) -> Unit = onPlayerSeek,
    onPlayerQueue: () -> Unit,
    commentsOpen: Boolean = false,
    commentsBackToTopRequest: Long = 0L,
    onCommentsFloorOpenChanged: (Boolean) -> Unit = {},
    onOpenComments: () -> Unit = {},
    onDismissComments: () -> Unit = {},
    onPlayerMore: (SongOverflowAnchor, (MediaStoreAssetKey) -> Boolean, () -> Boolean) -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onProviderNativeSongInformation: (SongInformation) -> Unit = {},
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onCreatePlaylist: () -> Unit,
    onCollectionSearchActiveChange: (Boolean) -> Unit,
    onDiscoverHeroTarget: (DiscoverTarget) -> Unit,
    onLoginRequested: (LoginRequest) -> Unit,
    onLoginCancelled: () -> Unit,
    onLogout: () -> Unit,
    isCheckingForUpdates: Boolean = false,
    onCheckForUpdates: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    DisposableEffect(navController) {
        val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
            FourIssuePadDiagnostics.navDestinationObserved(destination.route)
        }
        navController.addOnDestinationChangedListener(listener)
        navController.currentDestination?.let { destination ->
            FourIssuePadDiagnostics.navDestinationObserved(destination.route)
        }
        onDispose {
            navController.removeOnDestinationChangedListener(listener)
        }
    }
    remember(context.applicationContext) {
        com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProductionAuthorityRegistry.bindRegisteredStore(context.applicationContext)
        Unit
    }
    var videoDownloadNotificationPermissionAttempted by rememberSaveable { mutableStateOf(false) }
    val videoDownloadNotificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        // Denial deliberately leaves the transient session guard attempted; Android remains grant truth.
    }
    val requestVideoDownloadNotificationPermission: () -> Unit = {
        val permissionGranted =
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        tryAutoRequestVideoDownloadNotificationPermission(
            permissionGranted = permissionGranted,
            attemptedThisSession = videoDownloadNotificationPermissionAttempted,
            setAttemptedThisSession = { videoDownloadNotificationPermissionAttempted = it },
            launchRequest = {
                videoDownloadNotificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            },
        )
    }
    val playbackQualityPreferenceOwner = remember(context.applicationContext) {
        GlobalPlaybackQualityPreferenceOwner.production(context.applicationContext)
    }
    val globalPlaybackQualityPreference by playbackQualityPreferenceOwner.preference.collectAsState()
    val playbackAudioPreferenceOwner = remember(context.applicationContext) {
        PlaybackAudioPreferenceOwner.production(context.applicationContext)
    }
    val playbackAudioPreference by playbackAudioPreferenceOwner.preference.collectAsState()
    val systemLyricsPreferenceOwner = remember(context.applicationContext) {
        SystemLyricsPreferenceOwner.production(context.applicationContext)
    }
    val systemLyricsPreference by systemLyricsPreferenceOwner.preference.collectAsState()
    val kugouBackendPreferenceOwner = remember(context.applicationContext) {
        KugouBackendPreferenceOwner.production(context.applicationContext)
    }
    val kugouBackendPreference by kugouBackendPreferenceOwner.state.collectAsState()
    val liteMvHandoffOwner: SearchVideoStateOwner = viewModel()
    LaunchedEffect(
        kugouBackendPreference.backend,
        kugouBackendPreference.preferenceRevision,
    ) {
        liteMvHandoffOwner.updateLiteVideo1Authority(kugouBackendPreference)
    }
    val navigateLiteCanonicalMv: (SearchVideoResult) -> Unit = { result ->
        liteMvHandoffOwner.prepareLiteVideo1ForegroundNavigationFromCanonicalRelation(
            result = result,
            onPrepared = { prepared ->
                navController.navigate(
                    AppDestination.RemoteVideoGraph.liteRouteFor(
                        videoRef = prepared.video.remoteRef.canonicalId(),
                        relationSongRef = prepared.relatedSongRef?.canonicalId(),
                    ),
                )
            },
        )
        Unit
    }
    val navigateLiteSongRowMv: (SongRowMvTarget) -> Unit = { target ->
        target.video?.let { video ->
            navigateLiteCanonicalMv(
                SearchVideoResult(
                    video = video,
                    relatedSongRef = target.songRef,
                ),
            )
        }
        Unit
    }
    val standardPrivateAuthoritySelected = accountPrivateAuthorityAvailable(selectedAccountBackend)
    val selectedAccountSessionState = accountSessionState
    val privateAccountSessionState =
        if (standardPrivateAuthoritySelected) accountSessionState else AccountSessionState.LoggedOut
    val selectedAuthContext = (authState as? ProductionAuthState.LoggedIn)?.context
    val liteAuthoritySelected =
        selectedAccountBackend == KugouBackend.LITE &&
            selectedAuthContext?.sessionNamespace == KugouSessionNamespace.LITE &&
            selectedAuthContext.sessionGeneration.namespace == KugouSessionNamespace.LITE
    val litePlaylistWritesSelected = liteAuthoritySelected
    val accountPlaylistWriteUiEnabled =
        (standardPrivateAuthoritySelected || litePlaylistWritesSelected) &&
            authState.authenticatedAccountIdentityOrNull() != null
    val artistFollowContext = selectedAuthContext?.takeIf {
        when (selectedAccountBackend) {
            KugouBackend.STANDARD -> standardPrivateAuthoritySelected
            KugouBackend.LITE -> liteAuthoritySelected
        }
    }
    val cloudReadAuthorityBinding = cloudReadAuthorityBindingOrNull(
        selectedAccountBackend,
        selectedAuthContext,
    )
    val cloudReadAccountSessionState = cloudReadSessionStateForAuthority(
        accountSessionState,
        cloudReadAuthorityBinding,
    )
    val privateProfileState = currentProfileState(
        profileState = profileState,
        accountIdentity = selectedAuthContext?.accountIdentity,
        sessionGeneration = selectedAuthContext?.sessionGeneration,
    )
    val privateListeningRankState = listeningRankState
    val privateCloudReadState = projectCloudReadStateForAuthority(cloudReadState, cloudReadAuthorityBinding)
    val cloudWriteAuthorityAvailable = cloudReadAuthorityBinding != null && selectedAuthContext != null
    val privateCloudWriteState = if (cloudWriteAuthorityAvailable) cloudWriteState else CloudWriteState.Idle

    val cloudUploadStateOwner: CloudUploadStateOwner = viewModel(
        factory = remember(context.applicationContext, cloudUploadCurrentContext) {
            CloudUploadStateOwner.productionFactory(context.applicationContext, cloudUploadCurrentContext)
        },
    )
    LaunchedEffect(
        selectedAccountBackend,
        selectedAuthContext?.accountIdentity,
        selectedAuthContext?.sessionGeneration,
    ) {
        cloudUploadStateOwner.refreshAuthBinding()
    }
    val currentCloudUploadTasks = cloudUploadStateOwner.tasksForCurrentAuthority()
    val confirmedUploadTaskIds = currentCloudUploadTasks
        .filter { it.phase == com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase.Succeeded }
        .map { it.taskId }
        .sorted()
    LaunchedEffect(confirmedUploadTaskIds) {
        if (confirmedUploadTaskIds.isNotEmpty()) {
            onCloudRefresh()
            onCloudCapacityMutationRefresh()
        }
    }
    val capacityForegroundRefresh by rememberUpdatedState(onCloudCapacityRefreshIfStale)
    val capacityLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(capacityLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) capacityForegroundRefresh()
        }
        capacityLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { capacityLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val pageLyricsPresentationPreferenceStore = remember(context.applicationContext) {
        PageLyricsPresentationPreferenceStore(context.applicationContext)
    }
    var pageLyricsTypography by remember(pageLyricsPresentationPreferenceStore) {
        mutableStateOf(pageLyricsPresentationPreferenceStore.read())
    }
    val playerAppearancePreferenceStore = remember(context.applicationContext) {
        PlayerAppearancePreferenceStore(context.applicationContext)
    }
    var playerAppearancePreference by remember(playerAppearancePreferenceStore) {
        mutableStateOf(playerAppearancePreferenceStore.read())
    }
    val profileBackgroundVisibilityStore = remember(context.applicationContext) {
        ProfileBackgroundVisibilityPreferenceStore(context.applicationContext)
    }
    var showProfileBackground by remember(profileBackgroundVisibilityStore) {
        mutableStateOf(profileBackgroundVisibilityStore.read())
    }
    // Phone and Pad renderers now have distinct availability signals.
    // Preserve durable appearance preference across device rotations and app restarts.
    val playerConfiguration = LocalConfiguration.current
    val playerAppearanceAvailability = PlayerAppearanceAvailability(
        applePadRendererReady = playerConfiguration.smallestScreenWidthDp >= 600,
        applePhoneRendererReady = playerConfiguration.smallestScreenWidthDp < 600,
    )
    val playerAppearanceForRenderer = playerAppearanceAvailability.effective(playerAppearancePreference)
    val authenticatedAccountIdentity = authState.authenticatedAccountIdentityOrNull()
    fun myCapabilityAccess(capability: MyCapability): MyCapabilityAccess =
        resolveMyCapability(selectedAccountBackend, authState, capability)
    val accountStatusMessage = accountProjectionStatusMessage(authState)
    val accountLibraryPresentation = AccountLibraryPresentationState.from(
        accountLibraryState,
    )
    val accountLibraryContent = accountLibraryPresentation as? AccountLibraryPresentationState.Content
    val latestPlaylistLibrary by rememberUpdatedState(accountLibraryPresentation)
    val latestFavoriteContext by rememberUpdatedState(artistFollowContext)
    val latestFavoritePending by rememberUpdatedState(accountWritePending)
    val latestFavoriteWrite by rememberUpdatedState(accountWriteState)
    val latestLitePlaylistWrite by rememberUpdatedState(liteGidPlaylistWriteState)
    val latestPlaylistMembershipObserved by rememberUpdatedState(onPlaylistMembershipObserved)
    val latestPlaylistRefresh by rememberUpdatedState(onAccountPlaylistsRefresh)
    val latestSavePlaylist by rememberUpdatedState(onAccountSavePlaylist)
    val latestUnsavePlaylist by rememberUpdatedState(onAccountUnsavePlaylist)
    val latestSaveLitePlaylist by rememberUpdatedState(onAccountSaveLitePlaylist)
    val latestUnsaveLitePlaylist by rememberUpdatedState(onAccountUnsaveLitePlaylist)
    val latestFavoriteBackend by rememberUpdatedState(selectedAccountBackend)
    fun playlistMembershipRefreshing(): Boolean = latestPlaylistLibrary == AccountLibraryPresentationState.Loading ||
        (latestPlaylistLibrary as? AccountLibraryPresentationState.Content)?.isRefreshing == true
    val latestCollectAlbum by rememberUpdatedState(onAccountCollectAlbum)
    val latestCollectLiteAlbum by rememberUpdatedState(onAccountCollectLiteAlbum)
    val latestUncollectAlbum by rememberUpdatedState(onAccountUncollectAlbum)


    val externalLocalLibrary = localLibraryProjectionOwner.externalLibrary
    val coordinatorFactory = remember(context.applicationContext, localLibraryProjectionOwner) {
        LocalImportCoordinator.productionFactory(
            context.applicationContext,
            onDurableStateChanged = localLibraryProjectionOwner::onDurableStateChanged,
        )
    }
    val localImportCoordinator: LocalImportCoordinator = viewModel(factory = coordinatorFactory)
    val removalInProgress: () -> Boolean = {
        localImportCoordinator.removalState is LocalRemovalState.Removing
    }
    val removalFeedbackTracker = remember { LocalRemovalFeedbackTracker() }
    var removalNotice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(localImportCoordinator.removalState) {
        removalFeedbackTracker.noticeFor(localImportCoordinator.removalState)?.let { notice ->
            removalNotice = notice
        }
    }
    val removeImportedExternal: (MediaStoreAssetKey) -> Boolean = { key ->
        localImportCoordinator.removeImportedExternal(key).also { admitted ->
            if (admitted) removalFeedbackTracker.onRemovalAdmitted()
        }
    }
    val versionName = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "未知"
    }
    var settingsUiState by rememberSaveable(stateSaver = SettingsUiStateSaver) {
        mutableStateOf(SettingsUiState())
    }
    val projectedSettingsUiState = settingsUiState
        .projectPlaybackAudioPreference(playbackAudioPreference)
        .projectSystemLyricsPreference(systemLyricsPreference)
        .projectPageLyricsTypography(pageLyricsTypography)
        .projectPlayerAppearance(playerAppearanceForRenderer, playerAppearanceAvailability)
        .projectPlaybackQualityPreference(globalPlaybackQualityPreference)
        .projectDefaultMusicService(kugouBackendPreference.backend)
        .projectProfileBackgroundVisibility(showProfileBackground)
        .copy(versionName = versionName)
    val messageCenterState = remember { Stage1MessageCenterState() }
    val recentPlaybackStateOwner = remember(context.applicationContext) {
        RecentPlaybackStateOwner(ProductionPlaybackHistoryRepositoryProvider.get(context.applicationContext))
    }
    DisposableEffect(recentPlaybackStateOwner) {
        onDispose { recentPlaybackStateOwner.close() }
    }
    val recentProjection = recentPlaybackStateOwner.projection
    val playerCommentsScope = rememberCoroutineScope()
    val playerCommentsOwner = remember(playerCommentsScope) {
        PlayerCommentsStateOwner(defaultKugouSongCommentsRepository(), playerCommentsScope)
    }
    val playerCommentsTarget = resolveCommentsTarget(
        playerState.currentOccurrence,
        playerState.currentOccurrence?.let(downloadLibrary::commentIdentityForManagedPlayback),
    )
    val playerCommentsEnabled = playerCommentsTarget != null
    val playerCommentsFloorOpen = playerCommentsOwner.repliesState !is PlayerRepliesState.Closed
    LaunchedEffect(playerCommentsFloorOpen) {
        onCommentsFloorOpenChanged(playerCommentsFloorOpen)
    }
    LaunchedEffect(commentsBackToTopRequest) {
        if (commentsBackToTopRequest > 0L) {
            playerCommentsOwner.closeReplies()
            onCommentsFloorOpenChanged(false)
        }
    }
    val onPlayerComments: () -> Unit = {
        val currentTarget = resolveCommentsTarget(
            playerState.currentOccurrence,
            playerState.currentOccurrence?.let(downloadLibrary::commentIdentityForManagedPlayback),
        )
        if (currentTarget != null) {
            playerCommentsOwner.acceptCurrentTarget(currentTarget)
            onOpenComments()
        }
    }
    LaunchedEffect(commentsOpen, playerCommentsTarget) {
        if (!commentsOpen) {
            playerCommentsOwner.closeReplies()
            onCommentsFloorOpenChanged(false)
            return@LaunchedEffect
        }
        if (playerCommentsTarget == null) {
            playerCommentsOwner.acceptCurrentTarget(null)
            onDismissComments()
        } else {
            playerCommentsOwner.acceptCurrentTarget(playerCommentsTarget)
        }
    }
    val playerCommentsPresentedState = when {
        !playerCommentsEnabled -> PlayerCommentsState.Unavailable
        playerCommentsOwner.state.target == playerCommentsTarget -> playerCommentsOwner.state
        else -> PlayerCommentsState.Loading(checkNotNull(playerCommentsTarget), CommentSortMode.Hot)
    }
    val remotePlaylistArtworkHints = remember { mutableStateMapOf<String, String>() }
    // Not Saveable: restored Lite routes must not reconstruct a qualified clicked row.
    val litePlaylistSelections = remember { mutableStateMapOf<String, com.wenking.samoyedmusic.feature.playlist.LitePlaylistSearchSnapshot>() }
    val localTracks = derivedLocalTracks(externalLocalLibrary.externalTracks, downloadLibrary.downloadedTracks)
    val cloudUploadPickerAuthoritySlot = remember { CloudUploadPickerAuthoritySlot() }
    val cloudUploadPickerState = cloudUploadPickerAuthoritySlot.stateFor(cloudReadAuthorityBinding)
    // Warm read-only favourites membership for My's real album-art projection.
    val myFavorites = accountLibraryContent?.favorites
    LaunchedEffect(accountLibraryContent?.sessionGeneration, myFavorites?.routeRef?.providerListId) {
        val library = accountLibraryContent
        val favorite = library?.favorites
        if (favorite != null &&
            library.membership(favorite.routeRef.providerListId) ==
                AccountPlaylistMembershipPresentationState.NotLoaded
        ) {
            onAccountMembershipLoad(favorite.routeRef.providerListId)
        }
    }
    val myFavoriteArtworks = accountLibraryContent?.let { library ->
        library.favorites?.let { favorite ->
            val membership = library.membership(favorite.routeRef.providerListId)
            (membership as? AccountPlaylistMembershipPresentationState.Content)?.let { content ->
                accountPlaylistDetailProjection(favorite, content.snapshot)
                    .detail.tracks.take(3).map { it.artworkUrl }
            }
        }
    }.orEmpty()
    val myMusicSummary = MyMusicSummaryProjection(
        favoriteSongCount = when (accountLibraryPresentation) {
            AccountLibraryPresentationState.Empty -> 0
            is AccountLibraryPresentationState.Content -> accountLibraryPresentation.favorites?.membership?.trackCount
            else -> null
        },
        recentSongCount = recentPlaybackStateOwner.recentSongCount,
        localTrackCount = localTracks.size,
        cloudUploadedCount = cloudMembershipCount(privateCloudReadState),
        artworkUrlsBySource = mapOf(
            MyMusicSource.AccountCollection to myFavoriteArtworks,
            MyMusicSource.DevicePlaybackHistory to recentProjection.songs.take(3).map { it.song.artworkUrl },
            MyMusicSource.DeviceLocalMedia to localTracks.take(3).map { it.asPlaybackSong().artworkUrl },
            MyMusicSource.AccountPrivateCloud to
                com.wenking.samoyedmusic.feature.cloud.cloudReadItems(privateCloudReadState)
                    .take(3).map { item ->
                        com.wenking.samoyedmusic.feature.metadata.cloudCanonicalSongOrNull(item)?.artworkUrl
                    },
        ),
    )
    val resolvedSongActionRequest: (SongActionRequest) -> Unit = { request ->
        onSongActionRequest(
            downloadLibrary.resolve(
                request.withAuthoritativeLocalRemoval(
                    externalLibrary = externalLocalLibrary,
                    removalInProgress = removalInProgress,
                    onRemoveImportedExternal = removeImportedExternal,
                ),
            ),
        )
    }
    val resolveRecentPlaybackEntry: (ProductionRecentSongEntry) -> PlaybackQueueEntry? = { recent ->
        recent.toPlaybackQueueEntryOrNull { localKey ->
            externalLocalLibrary.externalTracks
                .firstOrNull { track ->
                    track.membershipAuthoritative && track.isPlayable && track.mediaStoreAssetKey == localKey
                }
                ?.localLocation
        }
    }
    val playRecentQueue: (List<ProductionRecentSongEntry>, Int) -> Unit = { recentEntries, selectedIndex ->
        val resolved = recentEntries.mapIndexedNotNull { index, recent ->
            resolveRecentPlaybackEntry(recent)?.let { index to it }
        }
        val resolvedIndex = resolved.indexOfFirst { it.first == selectedIndex }
        if (resolvedIndex >= 0) onPlayerPlayQueueEntries(resolved.map { it.second }, resolvedIndex)
    }
    val queueRecentNext: (List<ProductionRecentSongEntry>) -> Unit = { recentEntries ->
        val resolved = recentEntries.mapNotNull(resolveRecentPlaybackEntry)
        if (resolved.isNotEmpty()) onPlayerQueueNextEntries(resolved)
    }
    val recentSongOverflow: (ProductionRecentSongEntry, SongOverflowAnchor?) -> Unit = { recent, anchor ->
        val removal = SongSourceRemoval(
            kind = SongSourceRemovalKind.Recent,
            onConfirmed = { recentPlaybackStateOwner.removeSongs(listOf(recent.key)) },
        )
        val request = if (recent.localAssetKey != null) {
            externalLocalLibrary.externalTracks
                .firstOrNull { track ->
                    track.membershipAuthoritative && track.mediaStoreAssetKey == recent.localAssetKey
                }
                ?.let { track ->
                    localTrackSongActionRequest(track, SongActionContext.Recent, anchor).copy(
                        song = recent.song,
                        sourceRemoval = removal,
                        playbackEntry = resolveRecentPlaybackEntry(recent),
                    )
                }
        } else {
            remoteSongActionRequest(
                song = recent.song,
                context = SongActionContext.Recent,
                anchor = anchor,
                sourceRemoval = removal,
            ).copy(playbackEntry = resolveRecentPlaybackEntry(recent))
        }
        request?.let { onSongActionRequest(downloadLibrary.resolve(it)) }
    }
    val resolvedPlayerMore: (SongOverflowAnchor) -> Unit = { anchor ->
        onPlayerMore(anchor, removeImportedExternal, removalInProgress)
    }
    // One page/scroll state across both NavHost top-level destinations.
    // The actual NavController remains authoritative only after a settled swipe.
    val discoverListState = rememberLazyListState()
    val libraryListState = rememberLazyListState()
    val landingOwner: DiscoverLandingProviderStateOwner = viewModel()
    val playlistOwner: DiscoverPlaylistRecommendationStateOwner = viewModel()
    val topLevelEntry by navController.currentBackStackEntryAsState()
    val topLevelRoute = topLevelEntry?.destination?.route
    var previousPagerRoute by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(topLevelRoute) {
        val page = topLevelPagerIndex(topLevelRoute)
        if (page != null && topLevelPagerState.settledPage != page) {
            if (AppDestination.topLevelDestinations.any { it.route == previousPagerRoute }) {
                topLevelPagerState.animateScrollToPage(page)
            } else {
                topLevelPagerState.scrollToPage(page)
            }
        }
        previousPagerRoute = topLevelRoute
    }
    LaunchedEffect(topLevelPagerState.settledPage) {
        topLevelSettledDestination(topLevelRoute, topLevelPagerState.settledPage)
            ?.let(navController::navigateToTopLevel)
    }
    LaunchedEffect(topLevelRoute, topLevelPagerState.settledPage) {
        // No Discover requests merely because its neighbor is precomposed.
        if (topLevelRoute == AppDestination.Discover.route &&
            topLevelPagerState.settledPage == 0
        ) {
            landingOwner.ensureLoaded()
            playlistOwner.ensureLoaded()
        }
    }

    // Both real Discover song feeds use the Standard anonymous request profile.
    val playDiscoverSongs: (List<Song>, Int) -> Unit = { songs, index ->
        onDiscoverPlayQueue(songs.asKugouCatalogPlaybackEntries(KugouBackend.STANDARD), index)
    }
    val discoverSongAction: (SongActionRequest) -> Unit = { request ->
        val entry = listOf(request.song).asKugouCatalogPlaybackEntries(KugouBackend.STANDARD).singleOrNull()
        resolvedSongActionRequest(request.copy(playbackEntry = entry))
    }
    val discoverPage: @Composable () -> Unit = {
            val presentationState = discoverLandingPresentation(landingOwner.state, playlistOwner.state)
            DiscoverScreen(
                listState = discoverListState,
                presentationState = presentationState,
                onRetry = {
                    if (landingOwner.state is DiscoverLandingProviderState.Empty) {
                        landingOwner.refresh()
                    } else {
                        landingOwner.retry()
                    }
                    if (playlistOwner.state is DiscoverPlaylistRecommendationState.Empty) {
                        playlistOwner.refresh()
                    } else {
                        playlistOwner.retry()
                    }
                },
                onHeroClick = { target ->
                    onDiscoverHeroTarget(target)
                    when (target) {
                        DiscoverTarget.PlaylistRecommendations -> navController.navigate(
                            AppDestination.DiscoverPlaylistRecommendations.route,
                        )
                        DiscoverTarget.AlbumRecommendations -> navController.navigate(
                            AppDestination.DiscoverAlbumRecommendations.route,
                        )
                        DiscoverTarget.NewSongRecommendations -> navController.navigate(
                            AppDestination.DiscoverNewSongRecommendations.route,
                        )
                        is DiscoverTarget.Playlist -> navController.navigate(
                            AppDestination.PlaylistDetail.routeFor(target.playlistId),
                        )
                        is DiscoverTarget.Album -> navController.navigate(
                            AppDestination.AlbumDetail.routeFor(target.albumId),
                        )
                        is DiscoverTarget.Song -> discoverLandingHeroSongQueue(presentationState, target)
                            ?.let { playDiscoverSongs(it, 0) }
                        DiscoverTarget.None -> Unit
                    }
                },
                onRecommendedSongClick = { startIndex ->
                    discoverLandingTodayQueue(presentationState, startIndex)
                        ?.let { (queue, index) -> playDiscoverSongs(queue, index) }
                },
                onSongActionRequest = discoverSongAction,
                onPlaylistClick = { playlist ->
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlist.id))
                },
                onSeeMore = { navController.navigate(AppDestination.DiscoverPlaylistRecommendations.route) },
            )
    }
    val libraryPage: @Composable () -> Unit = {
            LibraryScreen(
                listState = libraryListState,
                sessionState = selectedAccountSessionState,
                accountIdentity = authenticatedAccountIdentity,
                profileSnapshot = (privateProfileState as? ProfileState.Content)?.snapshot,
                musicSummary = myMusicSummary,
                capabilityAccess = ::myCapabilityAccess,
                accountStatusMessage = accountStatusMessage,
                showProfileBackground = showProfileBackground,
                onProfileClick = { navController.navigate(AppDestination.Profile.route) },
                onMusicEntryClick = { destination -> navController.navigate(destination.route) },
                onListeningRankClick = { navController.navigate(AppDestination.ListeningRank.route) },
                onPlaylistClick = { playlist ->
                    navController.navigate(
                        AppDestination.PlaylistDetail.routeFor(
                            preferredMyPlaylistDetailId(playlist.id, selectedAccountBackend, accountLibraryContent?.snapshot),
                        ),
                    )
                },
                ownedPlaylists = accountLibraryContent?.owned?.map { it.summary }.orEmpty(),
                savedPlaylists = accountLibraryContent?.saved?.map { it.summary }.orEmpty(),
                accountLibraryPresentation = accountLibraryPresentation,
                allowOwnedPlaylistCreate =
                    (standardPrivateAuthoritySelected || liteAuthoritySelected) &&
                        authenticatedAccountIdentity != null,
                allowOwnedPlaylistSort = true,
                selectedAccountBackend = selectedAccountBackend,
                accountWritePending = accountWritePending,
                accountWriteState = accountWriteState,
                onDeleteOwnedPlaylists = onAccountDeleteOwnedPlaylists,
                onRenameOwnedPlaylist = onAccountRenameOwnedPlaylist,
                onCreatePlaylist = onCreatePlaylist,
                onRefreshPlaylists = onAccountPlaylistsRefresh,
                onLoginRequested = onLoginRequested,
            )
    }
    val topLevelSwipeContent: @Composable () -> Unit = {
        HorizontalPager(
            state = topLevelPagerState,
            modifier = Modifier.fillMaxSize(),
            key = { AppDestination.topLevelDestinations[it].route },
        ) { page ->
            if (page == 0) discoverPage() else libraryPage()
        }
    }
    NavHost(
        navController = navController,
        startDestination = AppDestination.Discover.route,
        modifier = modifier,
        enterTransition = { rootMediaEnter(initialState.destination.route, targetState.destination.route) },
        exitTransition = { rootMediaExit(initialState.destination.route, targetState.destination.route) },
        popEnterTransition = { rootSideSwipePopEnter(initialState.destination.route, targetState.destination.route) },
        popExitTransition = {
            rootSideSwipePopExit(
                initialState.destination.route,
                targetState.destination.route,
                isPad = playerConfiguration.smallestScreenWidthDp >= 600,
            )
        },
    ) {
        val secondaryPages = SecondaryPageDestinations(this)
        composable(
            AppDestination.Discover.route,
            enterTransition = { if (initialState.destination.route == AppDestination.Library.route) EnterTransition.None else primaryTabEnter(initialState.destination.route, targetState.destination.route) },
            exitTransition = { if (targetState.destination.route == AppDestination.Library.route) ExitTransition.None else primaryTabExit(initialState.destination.route, targetState.destination.route) },
            popEnterTransition = { if (initialState.destination.route == AppDestination.Library.route) EnterTransition.None else primaryTabEnter(initialState.destination.route, targetState.destination.route) },
            popExitTransition = { if (targetState.destination.route == AppDestination.Library.route) ExitTransition.None else primaryTabExit(initialState.destination.route, targetState.destination.route) },
        ) {
            topLevelSwipeContent()
        }
        secondaryPages.composable(AppDestination.DiscoverMore.route) {
            MoreRecommendationsScreen(
                onBack = navController::navigateUp,
                onDailyClick = { navController.navigate(AppDestination.DailyRecommendation.route) },
                onRankingClick = { navController.navigate(AppDestination.DiscoverRanking.route) },
                onPlaylistClick = { playlist ->
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlist.id))
                },
            )
        }
        secondaryPages.composable(AppDestination.DailyRecommendation.route) {
            DailyRecommendationScreen(
                playerState = playerState,
                downloadLibrary = downloadLibrary,
                onBack = navController::navigateUp,
                onPlayQueue = onPlayerPlayQueue,
                onQueueNext = onPlayerQueueNext,
                onPlayPause = onPlayerPlayPause,
                onSongActionRequest = resolvedSongActionRequest,
                onAddToPlaylist = onAddToPlaylist,
                onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
            )
        }
        secondaryPages.composable(AppDestination.DiscoverRanking.route) {
            RankingScreen(
                playerState = playerState,
                downloadLibrary = downloadLibrary,
                onBack = navController::navigateUp,
                onPlayQueueEntries = onPlayerPlayQueueEntries,
                onQueueNextEntries = onPlayerQueueNextEntries,
                onPlayPause = onPlayerPlayPause,
                onShareEntry = { entry ->
                    context.launchSystemShare(
                        textSharePayload(
                            title = entry.presentation.title,
                            creator = entry.presentation.artist,
                            chooserTitle = "分享歌曲",
                        ),
                    )
                },
                onShowInformation = onProviderNativeSongInformation,
                onRemoteVideoClick = { target ->
                    navigateLiteSongRowMv(target)
                },
            )
        }
        secondaryPages.composable(AppDestination.DiscoverPlaylistRecommendations.route) {
            val discoverPlaylistRecommendationStateOwner: DiscoverPlaylistRecommendationStateOwner = viewModel()
            LaunchedEffect(discoverPlaylistRecommendationStateOwner) {
                discoverPlaylistRecommendationStateOwner.ensureLoaded()
            }
            PlaylistRecommendationScreen(
                recommendationState = discoverPlaylistRecommendationStateOwner.state,
                onRetry = discoverPlaylistRecommendationStateOwner::retry,
                onBack = navController::navigateUp,
                onPlaylistClick = { playlist ->
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlist.id))
                },
            )
        }
        secondaryPages.composable(AppDestination.DiscoverAlbumRecommendations.route) {
            AlbumRecommendationScreen(
                onBack = navController::navigateUp,
                onAlbumClick = { album ->
                    navController.navigate(AppDestination.AlbumDetail.routeFor(album.id))
                },
            )
        }
        secondaryPages.composable(AppDestination.DiscoverNewSongRecommendations.route) {
            LaunchedEffect(landingOwner) { landingOwner.ensureLoaded() }
            NewSongRecommendationScreen(
                feed = landingOwner.newSongFeed,
                qualifyPlayback = { it.asKugouCatalogPlaybackEntries(KugouBackend.STANDARD) },
                onRetry = landingOwner::refresh,
                playerState = playerState,
                downloadLibrary = downloadLibrary,
                onBack = navController::navigateUp,
                onPlayQueue = playDiscoverSongs,
                onQueueNext = { songs ->
                    onPlayerQueueNextEntries(songs.asKugouCatalogPlaybackEntries(KugouBackend.STANDARD))
                },
                onPlayPause = onPlayerPlayPause,
                onSongActionRequest = discoverSongAction,
                onAddToPlaylist = onAddToPlaylist,
                onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
            )
        }
        secondaryPages.composable(AppDestination.Recognition.route) {
            RecognitionScreen(
                onBack = navController::navigateUp,
                backendPreferenceState = kugouBackendPreference,
                onPauseCanonicalAudio = onPauseCanonicalAudio,
                onMatchedSong = { match ->
                    onPlayerPlayQueueEntries(listOf(match.toPlaybackQueueEntry()), 0)
                    navController.navigateToFullPlayer()
                },
                onMatchedArtist = { artistRef ->
                    navController.navigate(AppDestination.ArtistDetail.routeFor(artistRef.id))
                },
            )
        }
        composable(
            AppDestination.Library.route,
            enterTransition = { if (initialState.destination.route == AppDestination.Discover.route) EnterTransition.None else primaryTabEnter(initialState.destination.route, targetState.destination.route) },
            exitTransition = { if (targetState.destination.route == AppDestination.Discover.route) ExitTransition.None else primaryTabExit(initialState.destination.route, targetState.destination.route) },
            popEnterTransition = { if (initialState.destination.route == AppDestination.Discover.route) EnterTransition.None else primaryTabEnter(initialState.destination.route, targetState.destination.route) },
            popExitTransition = { if (targetState.destination.route == AppDestination.Discover.route) ExitTransition.None else primaryTabExit(initialState.destination.route, targetState.destination.route) },
        ) {
            topLevelSwipeContent()
        }
        composable(AppDestination.Search.route) {
            SearchScreen(
                onBack = navController::navigateUp,
                onCancel = navController::navigateUp,
                searchHistoryStateOwner = searchHistoryStateOwner,
                playerState = playerState,
                backendPreferenceState = kugouBackendPreference,
                onPlayQueueEntries = onPlayerPlayQueueEntries,
                onPlayPause = onPlayerPlayPause,
                onSongActionRequest = resolvedSongActionRequest,
                onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                onCanonicalVideoClick = { result ->
                    navController.navigate(
                        AppDestination.RemoteVideoGraph.routeFor(
                            videoRef = result.video.id,
                            relationSongRef = result.relatedSongRef?.canonicalId(),
                        ),
                    )
                },
                onLiteCanonicalVideoClick = { result ->
                    navController.navigate(
                        AppDestination.RemoteVideoGraph.liteRouteFor(
                            videoRef = result.video.id,
                            relationSongRef = result.relatedSongRef?.canonicalId(),
                        ),
                    )
                },
                onArtistClick = { artistRef ->
                    navController.navigate(AppDestination.ArtistDetail.routeFor(artistRef.id))
                },
                onAlbumClick = { album ->
                    navController.navigate(AppDestination.AlbumDetail.routeFor(album.id))
                },
                canSaveLiteGidOnlyPlaylist = { candidate ->
                    val persisted = liteGidPlaylistWriteState(candidate.source)
                    val unresolved = persisted.blocksLitePlaylistSave()
                    selectedAccountBackend == KugouBackend.LITE &&
                        litePlaylistWritesSelected && authenticatedAccountIdentity != null &&
                        !unresolved &&
                        accountLiteRemotePlaylistWriteAction(
                            presentation = accountLibraryPresentation,
                            canonicalPlaylist = candidate.canonicalPlaylist,
                            source = candidate.source,
                            authenticated = true,
                            writePending = accountWritePending,
                        ) is AccountLiteRemotePlaylistWriteAction.Save
                },
                liteGidOnlyPlaylistSaveState = { candidate ->
                    val authorityAvailable =
                        selectedAccountBackend == KugouBackend.LITE &&
                            litePlaylistWritesSelected &&
                            authenticatedAccountIdentity != null
                    if (!authorityAvailable) {
                        com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveUiState.Unavailable
                    } else {
                        val relationshipAction = accountLiteRemotePlaylistWriteAction(
                            presentation = accountLibraryPresentation,
                            canonicalPlaylist = candidate.canonicalPlaylist,
                            source = candidate.source,
                            authenticated = true,
                            writePending = false,
                        )
                        liteGidOnlyPlaylistSaveUiState(relationshipAction, liteGidPlaylistWriteState(candidate.source))
                    }
                },
                onSaveLiteGidOnlyPlaylist = { candidate ->
                    if (selectedAccountBackend == KugouBackend.LITE &&
                        litePlaylistWritesSelected && authenticatedAccountIdentity != null &&
                        accountLiteRemotePlaylistWriteAction(
                            presentation = accountLibraryPresentation,
                            canonicalPlaylist = candidate.canonicalPlaylist,
                            source = candidate.source,
                            authenticated = true,
                            writePending = accountWritePending,
                        ) is AccountLiteRemotePlaylistWriteAction.Save
                    ) {
                        onAccountSaveLitePlaylist(candidate.canonicalPlaylist, candidate.name, candidate.source)
                    }
                },
                onVerifyLiteGidOnlyPlaylist = if (playlistMembershipRefreshing()) null else {
                    { latestPlaylistRefresh() }
                },
                onLiteGidOnlyPlaylistMembershipObserved = { candidate ->
                    val action = accountLiteRemotePlaylistWriteAction(
                        latestPlaylistLibrary, candidate.canonicalPlaylist, candidate.source,
                        latestFavoriteContext?.sessionNamespace == KugouSessionNamespace.LITE, false,
                    )
                    val ui = playlistFavoritePresentation(
                        action !is AccountLiteRemotePlaylistWriteAction.Unavailable,
                        action is AccountLiteRemotePlaylistWriteAction.Unsave,
                        latestFavoritePending, latestLitePlaylistWrite(candidate.source) ?: AccountWriteState.Idle,
                        latestFavoriteContext, litePlaylistWriteScopeTargetKey(candidate.source),
                        membershipRefreshing = playlistMembershipRefreshing(),
                    )
                    ui.acknowledgedScope?.let(latestPlaylistMembershipObserved)
                },
                onPlaylistClick = { result ->
                    if (result.playlist.id.startsWith("lite-public-search-specialid:")) {
                        val selected = result.qualifiedLiteSelection
                        if (selected?.matches(result.playlist.id) != true) return@SearchScreen
                        litePlaylistSelections.clear()
                        val token = java.util.UUID.randomUUID().toString()
                        litePlaylistSelections[token] = selected
                    }
                    result.artworkUrl?.let { artworkUrl ->
                        remotePlaylistArtworkHints[result.playlist.id] = artworkUrl
                    }
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(result.playlist.id))
                    if (result.qualifiedLiteSelection != null) {
                        val token = litePlaylistSelections.entries.singleOrNull()?.key
                        if (token != null) navController.currentBackStackEntry?.savedStateHandle?.set("litePlaylistSearchToken", token)
                    }
                },
            )
        }
        composable(
            route = AppDestination.FullPlayer.route,
            enterTransition = { playerSpaceEnter(initialState.destination.route, targetState.destination.route) },
            exitTransition = { playerSpaceExit(initialState.destination.route, targetState.destination.route) },
            popEnterTransition = { playerSpaceEnter(initialState.destination.route, targetState.destination.route) },
            popExitTransition = { playerSpaceExit(initialState.destination.route, targetState.destination.route) },
        ) {
            PlayerMotionDestination {
            if (playerAppearanceForRenderer == PlayerAppearance.AppleMusic) {
            ApplePadPlayerScreen(
                surface = PlayerSurface.Standard,
                playerState = playerState,
                lyricsState = lyricsState,
                lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                lyricsDisplayMode = lyricsDisplayMode,
                onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
                favoriteMembership = favoriteMembershipForSong,
                isFavoriteActionEnabled = favoriteActionEnabledForSong,
                onFavorite = onAccountFavorite,
                lyricTypography = projectedSettingsUiState.pageLyricsTypography,
                onBack = navController::navigateUp,
                onDismissPlayer = navController::navigateUp,
                onMore = resolvedPlayerMore,
                onArtistClick = { artistRef ->
                    navController.navigate(AppDestination.ArtistDetail.routeFor(artistRef.id))
                },
                commentsEnabled = playerCommentsEnabled,
                onComments = onPlayerComments,
                onLyrics = navController::navigateToImmersiveLyrics,
                onPlayPause = onPlayerPlayPause,
                onPrevious = onPlayerPrevious,
                onNext = onPlayerNext,
                onRepeat = onPlayerRepeat,
                onSeek = onPlayerSeek,
                onLyricPlay = onPlayerLyricPlay,
                onQueue = onPlayerQueue,
            )
            } else {
            StandardPlayerScreen(
                playerState = playerState,
                lyricsState = lyricsState,
                lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                lyricsDisplayMode = lyricsDisplayMode,
                onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
                favoriteMembership = favoriteMembershipForSong,
                isFavoriteActionEnabled = favoriteActionEnabledForSong,
                onFavorite = onAccountFavorite,
                lyricTypography = projectedSettingsUiState.pageLyricsTypography,
                onBack = navController::navigateUp,
                onDismissPlayer = navController::navigateUp,
                onMore = resolvedPlayerMore,
                onArtistClick = { artistRef ->
                    navController.navigate(AppDestination.ArtistDetail.routeFor(artistRef.id))
                },
                commentsEnabled = playerCommentsEnabled,
                onComments = onPlayerComments,
                onLyrics = navController::navigateToImmersiveLyrics,
                onPlayPause = onPlayerPlayPause,
                onPrevious = onPlayerPrevious,
                onNext = onPlayerNext,
                onRepeat = onPlayerRepeat,
                onSeek = onPlayerSeek,
                onLyricPlay = onPlayerLyricPlay,
                onQueue = onPlayerQueue,
            )
            }
            }
        }
        composable(
            route = AppDestination.ImmersiveLyrics.route,
            enterTransition = { playerSpaceEnter(initialState.destination.route, targetState.destination.route) },
            exitTransition = { playerSpaceExit(initialState.destination.route, targetState.destination.route) },
            popEnterTransition = { playerSpaceEnter(initialState.destination.route, targetState.destination.route) },
            popExitTransition = { playerSpaceExit(initialState.destination.route, targetState.destination.route) },
        ) {
            if (playerAppearanceForRenderer == PlayerAppearance.AppleMusic) {
            ApplePadPlayerScreen(
                surface = PlayerSurface.ImmersiveLyrics,
                playerState = playerState,
                lyricsState = lyricsState,
                lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                lyricsDisplayMode = lyricsDisplayMode,
                onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
                favoriteMembership = favoriteMembershipForSong,
                isFavoriteActionEnabled = favoriteActionEnabledForSong,
                onFavorite = onAccountFavorite,
                lyricTypography = projectedSettingsUiState.pageLyricsTypography,
                onBack = navController::navigateUp,
                onDismissPlayer = {
                    navController.popBackStack(AppDestination.FullPlayer.route, inclusive = true)
                },
                onMore = resolvedPlayerMore,
                onArtistClick = { artistRef ->
                    navController.navigate(AppDestination.ArtistDetail.routeFor(artistRef.id))
                },
                onLyrics = navController::navigateToImmersiveLyrics,
                commentsEnabled = playerCommentsEnabled,
                onComments = onPlayerComments,
                onPlayPause = onPlayerPlayPause,
                onPrevious = onPlayerPrevious,
                onNext = onPlayerNext,
                onRepeat = onPlayerRepeat,
                onSeek = onPlayerSeek,
                onLyricPlay = onPlayerLyricPlay,
                onQueue = onPlayerQueue,
            )
            } else {
            ImmersiveLyricsScreen(
                playerState = playerState,
                lyricsState = lyricsState,
                lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                lyricsDisplayMode = lyricsDisplayMode,
                onToggleLyricsDisplayMode = onToggleLyricsDisplayMode,
                favoriteMembership = favoriteMembershipForSong,
                isFavoriteActionEnabled = favoriteActionEnabledForSong,
                onFavorite = onAccountFavorite,
                lyricTypography = projectedSettingsUiState.pageLyricsTypography,
                onBack = navController::navigateUp,
                onDismissPlayer = {
                    navController.popBackStack(AppDestination.FullPlayer.route, inclusive = true)
                },
                onMore = resolvedPlayerMore,
                onArtistClick = { artistRef ->
                    navController.navigate(AppDestination.ArtistDetail.routeFor(artistRef.id))
                },
                commentsEnabled = playerCommentsEnabled,
                onComments = onPlayerComments,
                onPlayPause = onPlayerPlayPause,
                onPrevious = onPlayerPrevious,
                onNext = onPlayerNext,
                onRepeat = onPlayerRepeat,
                onSeek = onPlayerSeek,
                onLyricPlay = onPlayerLyricPlay,
                onQueue = onPlayerQueue,
            )
            }
        }
        composable(AppDestination.RecentPlayback.route) {
            RecentPlaybackScreen(
                sortPreferenceScope = collectionSortPreferenceScope(
                    "recent-songs", selectedAccountBackend.name,
                    authenticatedAccountIdentity?.provider?.toString().orEmpty(),
                    authenticatedAccountIdentity?.nativeUserId.orEmpty(),
                ),
                playerState = playerState,
                onBack = navController::navigateUp,
                onPlayQueue = playRecentQueue,
                onQueueNext = queueRecentNext,
                onPlayPause = onPlayerPlayPause,
                onSongOverflow = recentSongOverflow,
                downloadLibrary = downloadLibrary,
                projection = recentProjection,
                onPlaylistSelected = { playlist ->
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlist.key))
                },
                onAlbumSelected = { album ->
                    when (album.routeKind) {
                        PlaybackHistoryAlbumRouteKind.REMOTE_CATALOG -> navController.navigate(AppDestination.AlbumDetail.routeFor(album.key))
                        PlaybackHistoryAlbumRouteKind.LOCAL_LIBRARY -> navController.navigate(AppDestination.LocalAlbumSongs.routeFor(album.key))
                        PlaybackHistoryAlbumRouteKind.MANAGED_DOWNLOAD -> navController.navigate(AppDestination.DownloadAlbumSongs.routeFor(album.key))
                    }
                },
                onVideoSelected = { video ->
                    navController.navigate(
                        AppDestination.RemoteVideoGraph.routeFor(
                            videoRef = video.key,
                            relationSongRef = video.relationSongKey,
                        ),
                    )
                },
                onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                onAddToPlaylist = onAddToPlaylist,
                onRemoveHistoryEntries = { keys ->
                    recentPlaybackStateOwner.removeSongs(keys)
                    Unit
                },
            )
        }
        secondaryPages.composable(AppDestination.Favorites.route) {
            val favoritesPresentationScope =
                "favorites:${selectedAccountBackend.name}:${authenticatedAccountIdentity}"
            val favoritesPresentationState =
                rememberPlaylistDetailPresentationState(favoritesPresentationScope)
            val favoritesListState = rememberPlaylistDetailListState(favoritesPresentationScope)
            val access = myCapabilityAccess(MyCapability.Favorites)
            val loginRequest = access.loginRequestOrNull()
            if (access != MyCapabilityAccess.Available) {
                MySecondaryPlaceholderScreen(
                    title = AppDestination.Favorites.label,
                    message = access.presentationLabel() ?: accountStatusMessage ?: "账号收藏暂不可用。",
                    onBack = navController::navigateUp,
                    actionLabel = loginRequest?.let { if (access is MyCapabilityAccess.ReAuthRequired) "重新验证" else "登录" },
                    onAction = loginRequest?.let { request -> { onLoginRequested(request) } },
                    presentationRole = access.toSecondaryPlaceholderRole(),
                )
            } else {
                var selectedCollection by rememberSaveable {
                    mutableStateOf(FavoriteCollectionSegment.Favorites)
                }
                val favoritePagerState = rememberPagerState(
                    pageCount = { AccountFavoriteCategory.entries.size },
                )
                val favoritePagerScope = rememberCoroutineScope()
                val favoriteRelationshipCache = remember(
                    favoritesPresentationScope,
                    artistFollowContext?.sessionGeneration,
                    artistFollowContext?.sessionNamespace,
                ) { AccountFavoritesRelationshipCache() }
                val purchasedPagerState = rememberPagerState(
                    pageCount = { AccountPurchasedCategory.entries.size },
                )
                val purchasedCatalog = rememberPurchasedCatalogState(
                    artistFollowContext,
                    selectedCollection == FavoriteCollectionSegment.Purchased,
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFF8FCFF)),
                ) {
                    PadFavoritesHeader(
                        selectedCollection = selectedCollection,
                        onCollectionSelected = { selectedCollection = it },
                        onBack = navController::navigateUp,
                    )
                    when (selectedCollection) {
                        FavoriteCollectionSegment.Favorites -> {
                            AccountFavoriteCategoryTabs(
                                selected = AccountFavoriteCategory.entries[favoritePagerState.currentPage],
                                onSelected = { category ->
                                    favoritePagerScope.launch {
                                        favoritePagerState.animateScrollToPage(category.ordinal)
                                    }
                                },
                            )
                        }
                        FavoriteCollectionSegment.Purchased -> {
                            AccountPurchasedCategoryTabs(
                                selected = AccountPurchasedCategory.entries[purchasedPagerState.currentPage],
                                onSelected = { category ->
                                    favoritePagerScope.launch {
                                        purchasedPagerState.animateScrollToPage(category.ordinal)
                                    }
                                },
                            )
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        if (selectedCollection == FavoriteCollectionSegment.Purchased) {
                            HorizontalPager(
                                state = purchasedPagerState,
                                modifier = Modifier.fillMaxSize(),
                                key = { AccountPurchasedCategory.entries[it].name },
                            ) { page ->
                            PadPurchasedContent(
                                selectedCategory = AccountPurchasedCategory.entries[page],
                                context = artistFollowContext,
                                catalogState = purchasedCatalog,
                                playerState = playerState,
                                onPlayQueue = { songs, index ->
                                    val entries = songs.asAccountPlaylistPlaybackEntries(selectedAccountBackend)
                                    if (entries.size == songs.size && index in entries.indices) {
                                        onPlayerPlayQueueEntries(entries, index)
                                    }
                                },
                                onQueueNext = { songs ->
                                    val entries = songs.asAccountPlaylistPlaybackEntries(selectedAccountBackend)
                                    if (entries.size == songs.size) onPlayerQueueNextEntries(entries)
                                },
                                onPlayPause = onPlayerPlayPause,
                                onSongActionRequest = { request ->
                                    val entries = listOf(request.song).asAccountPlaylistPlaybackEntries(selectedAccountBackend)
                                    if (entries.size == 1) {
                                        resolvedSongActionRequest(request.copy(playbackEntry = entries.single()))
                                    }
                                },
                                downloadLibrary = downloadLibrary,
                                onAddToPlaylist = onAddToPlaylist,
                                onAlbumClick = { nativeAlbumId ->
                                    navController.navigate(
                                        AppDestination.AlbumDetail.routeFor(
                                            if (selectedAccountBackend == KugouBackend.LITE)
                                                liteAlbumDetailRouteId(nativeAlbumId)
                                            else RemoteCatalogRef(
                                                com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou,
                                                RemoteCatalogEntityKind.Album, nativeAlbumId,
                                            ).canonicalId()
                                        )
                                    )
                                },
                                onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                            )
                            }
                        } else {
                            HorizontalPager(
                                state = favoritePagerState,
                                modifier = Modifier.fillMaxSize(),
                                key = { AccountFavoriteCategory.entries[it].name },
                            ) { page ->
                            val favoriteCategory = AccountFavoriteCategory.entries[page]
                            if (favoriteCategory != AccountFavoriteCategory.Songs) {
                            AccountFavoritesRelationshipContent(
                                selected = favoriteCategory,
                                backend = selectedAccountBackend,
                                context = artistFollowContext,
                                cache = favoriteRelationshipCache,
                                savedPlaylists = accountLibraryContent?.saved.orEmpty(),
                                rootReady = accountLibraryContent != null,
                                onArtistClick = { ref ->
                                    navController.navigate(AppDestination.ArtistDetail.routeFor(ref.canonicalId()))
                                },
                                onAlbumClick = { nativeAlbumId ->
                                    navController.navigate(
                                        AppDestination.AlbumDetail.routeFor(
                                            if (selectedAccountBackend == KugouBackend.LITE)
                                                liteAlbumDetailRouteId(nativeAlbumId)
                                            else RemoteCatalogRef(
                                                com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou,
                                                RemoteCatalogEntityKind.Album, nativeAlbumId,
                                            ).canonicalId()
                                        )
                                    )
                                },
                                onMvClick = { verified ->
                                    if (selectedAccountBackend == KugouBackend.LITE) {
                                        navigateLiteCanonicalMv(verified)
                                    } else {
                                        navController.navigate(
                                            AppDestination.RemoteVideoGraph.routeFor(
                                            verified.video.remoteRef.canonicalId(),
                                            verified.relatedSongRef?.canonicalId(),
                                            ),
                                        )
                                    }
                                },
                                onPlaylistClick = { playlistId ->
                                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlistId))
                                },
                            )
                            } else {
                            val favorites = accountLibraryContent?.favorites
                            if (favorites == null) {
                                MySecondaryPlaceholderScreen(
                                    title = AppDestination.Favorites.label,
                                    message = when (accountLibraryPresentation) {
                                        AccountLibraryPresentationState.Idle,
                                        AccountLibraryPresentationState.Loading,
                                        -> "正在加载账号收藏…"
                                        AccountLibraryPresentationState.Empty -> "账号收藏为空。"
                                        is AccountLibraryPresentationState.Error,
                                        AccountLibraryPresentationState.InvalidSnapshot,
                                        -> "账号收藏暂时无法加载。"
                                        is AccountLibraryPresentationState.Content -> "账号未返回可用的收藏歌单。"
                                    },
                                    onBack = navController::navigateUp,
                                    presentationRole = when (accountLibraryPresentation) {
                                        AccountLibraryPresentationState.Idle,
                                        AccountLibraryPresentationState.Loading,
                                        -> SecondaryPlaceholderRole.Loading
                                        AccountLibraryPresentationState.Empty -> SecondaryPlaceholderRole.Empty
                                        is AccountLibraryPresentationState.Error,
                                        AccountLibraryPresentationState.InvalidSnapshot,
                                        -> SecondaryPlaceholderRole.Error
                                        is AccountLibraryPresentationState.Content -> SecondaryPlaceholderRole.Unavailable
                                    },
                                )
                            } else {
                                val membershipState = accountLibraryContent.membership(favorites.routeRef.providerListId)
                                LaunchedEffect(favorites.routeRef.segment, accountLibraryContent.sessionGeneration) {
                                    if (membershipState == AccountPlaylistMembershipPresentationState.NotLoaded) {
                                        onAccountMembershipLoad(favorites.routeRef.providerListId)
                                    }
                                }
                                when (membershipState) {
                                    is AccountPlaylistMembershipPresentationState.Content -> {
                                        val projection = accountPlaylistDetailProjection(favorites, membershipState.snapshot)
                                        PadFavoritesSongsView(
                                            sortPreferenceScope = collectionSortPreferenceScope(
                                                "favorite-songs", selectedAccountBackend.name,
                                                authenticatedAccountIdentity?.provider?.toString().orEmpty(),
                                                authenticatedAccountIdentity?.nativeUserId.orEmpty(),
                                            ),
                                            songs = projection.detail.tracks,
                                            playerState = playerState,
                                            onPlayQueue = { songs, index ->
                                                val entries = songs.asAccountPlaylistPlaybackEntries(selectedAccountBackend)
                                                if (entries.size == songs.size && index in entries.indices) {
                                                    com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
                                                        .playbackSelection("FAVORITES", entries[index])
                                                    onPlayerPlayQueueEntries(entries, index)
                                                }
                                            },
                                            onQueueNext = { songs ->
                                                val entries = songs.asAccountPlaylistPlaybackEntries(selectedAccountBackend)
                                                if (entries.size == songs.size) onPlayerQueueNextEntries(entries)
                                            },
                                            onPlayPause = onPlayerPlayPause,
                                            onSongActionRequest = { request ->
                                                val entries = listOf(request.song).asAccountPlaylistPlaybackEntries(selectedAccountBackend)
                                                if (entries.size == 1) {
                                                    resolvedSongActionRequest(request.copy(playbackEntry = entries.single()))
                                                }
                                            },
                                            downloadLibrary = downloadLibrary,
                                            onAddToPlaylist = onAddToPlaylist,
                                            onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                                        )
                                    }
                                    AccountPlaylistMembershipPresentationState.Empty -> MySecondaryPlaceholderScreen(
                                        title = AppDestination.Favorites.label,
                                        message = "账号收藏为空。",
                                        onBack = navController::navigateUp,
                                        presentationRole = SecondaryPlaceholderRole.Empty,
                                    )
                                    is AccountPlaylistMembershipPresentationState.Error -> MySecondaryPlaceholderScreen(
                                        title = AppDestination.Favorites.label,
                                        message = "账号收藏暂时无法加载。",
                                        onBack = navController::navigateUp,
                                        actionLabel = "重试",
                                        onAction = { onAccountMembershipRetry(favorites.routeRef.providerListId) },
                                        presentationRole = SecondaryPlaceholderRole.Error,
                                    )
                                    AccountPlaylistMembershipPresentationState.Loading,
                                    AccountPlaylistMembershipPresentationState.NotLoaded,
                                    null,
                                    -> MySecondaryPlaceholderScreen(
                                        title = AppDestination.Favorites.label,
                                        message = "正在加载账号收藏…",
                                        onBack = navController::navigateUp,
                                        presentationRole = SecondaryPlaceholderRole.Loading,
                                    )
                                }
                            }
                        }
                        }
                        }
                    }
                }
            }
        }
        secondaryPages.composable(AppDestination.LocalDownload.route) {
            val activity = remember(context) { context.findActivity() }
            val lifecycleOwner = LocalLifecycleOwner.current
            val videoDownloadGraph = remember(context.applicationContext) {
                ProductionVideoDownloadGraph.get(context.applicationContext)
            }
            val downloadedVideoLibraryOwner = remember(context.applicationContext) {
                VideoDownloadLibraryOwner(
                    runtime = RepositoryVideoDownloadLibraryRuntime(
                        videoDownloadGraph.repository,
                    ),
                    projector = VideoDownloadLibraryProjector(
                        MediaStoreVideoDownloadAssetInspector(context.applicationContext),
                    ),
                    commands = ProductionVideoDownloadLibraryCommands(videoDownloadGraph),
                )
            }
            val downloadedVideoLibraryState = downloadedVideoLibraryOwner.state
            val downloadedVideoRefreshScope = rememberCoroutineScope()
            var downloadedVideosVisible by remember { mutableStateOf(false) }
            suspend fun refreshDownloadedVideoLibrary() {
                downloadedVideoLibraryOwner.refresh()
            }
            LaunchedEffect(downloadedVideoLibraryOwner) {
                refreshDownloadedVideoLibrary()
            }
            DisposableEffect(lifecycleOwner, downloadedVideoLibraryOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        if (downloadedVideosVisible) {
                            downloadedVideoLibraryOwner.startVisibleRefresh(downloadedVideoRefreshScope)
                        }
                        downloadedVideoRefreshScope.launch { refreshDownloadedVideoLibrary() }
                    } else if (event == Lifecycle.Event.ON_STOP) {
                        downloadedVideoLibraryOwner.stopVisibleRefresh()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    downloadedVideoLibraryOwner.stopVisibleRefresh()
                }
            }
            val mediaPermissionRefreshState = remember(context) {
                LocalMediaPermissionRefreshState {
                    MediaStoreAudioPermissionContract.isGranted(context)
                }
            }
            DisposableEffect(lifecycleOwner, mediaPermissionRefreshState) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        mediaPermissionRefreshState.refresh()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }
            val mediaPermissionRefreshGeneration = mediaPermissionRefreshState.generation
            val mediaPermissionGranted = remember(context, mediaPermissionRefreshGeneration) {
                mediaPermissionRefreshState.isGranted()
            }
            val audioPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                val permanentlyDenied = !granted && activity?.let { host ->
                    !ActivityCompat.shouldShowRequestPermissionRationale(
                        host,
                        MediaStoreAudioPermissionContract.requiredPermission,
                    )
                } == true
                localImportCoordinator.onPermissionResult(granted, permanentlyDenied)
                localLibraryProjectionOwner.refreshPermissionAccess()
                mediaPermissionRefreshState.refresh()
            }
            val audioSettingsLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) {
                localLibraryProjectionOwner.refreshPermissionAccess()
                mediaPermissionRefreshState.refresh()
                if (MediaStoreAudioPermissionContract.isGranted(context)) {
                    localImportCoordinator.onPermissionResult(granted = true, permanentlyDenied = false)
                }
            }
            LocalDownloadScreen(
                playerState = playerState,
                onBack = navController::navigateUp,
                onPlayQueue = onPlayerPlayQueue,
                onQueueNext = onPlayerQueueNext,
                onPlayPause = onPlayerPlayPause,
                onSongActionRequest = resolvedSongActionRequest,
                externalLibrary = externalLocalLibrary,
                downloadLibrary = downloadLibrary,
                downloadedVideoLibraryState = downloadedVideoLibraryState,
                mediaPermissionGranted = mediaPermissionGranted,
                onPlayQueueEntries = onLocalPlayQueue,
                onQueueNextEntries = onLocalQueueNext,
                onLocalArtistSongs = { artist ->
                    navController.navigate(AppDestination.LocalArtistSongs.routeFor(artist.id))
                },
                onLocalAlbumSongs = { album ->
                    navController.navigate(AppDestination.LocalAlbumSongs.routeFor(album.id))
                },
                onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                onDownloadedVideoClick = { operationId ->
                    navController.navigate(AppDestination.DownloadedVideoGraph.routeFor(operationId.value))
                },
                onDownloadedVideosVisible = {
                    downloadedVideosVisible = true
                    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        downloadedVideoLibraryOwner.startVisibleRefresh(downloadedVideoRefreshScope)
                    }
                    downloadedVideoRefreshScope.launch { refreshDownloadedVideoLibrary() }
                },
                onDownloadedVideosHidden = {
                    downloadedVideosVisible = false
                    downloadedVideoLibraryOwner.stopVisibleRefresh()
                },
                onVideoDownloadPause = { operationId ->
                    downloadedVideoRefreshScope.launch { downloadedVideoLibraryOwner.pause(operationId) }
                },
                onVideoDownloadResume = { operationId ->
                    downloadedVideoRefreshScope.launch { downloadedVideoLibraryOwner.resume(operationId) }
                },
                onVideoDownloadCancel = { operationId ->
                    downloadedVideoRefreshScope.launch { downloadedVideoLibraryOwner.cancel(operationId) }
                },
                onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                onAddToPlaylist = onAddToPlaylist,
                localImportStateOwner = localImportCoordinator.uiStateOwner,
                onRequestLocalAudioPermission = {
                    if (MediaStoreAudioPermissionContract.isGranted(context)) {
                        localImportCoordinator.onPermissionResult(granted = true, permanentlyDenied = false)
                        localLibraryProjectionOwner.refreshPermissionAccess()
                        mediaPermissionRefreshState.refresh()
                    } else {
                        audioPermissionLauncher.launch(MediaStoreAudioPermissionContract.requiredPermission)
                    }
                },
                onOpenLocalAudioSettings = {
                    audioSettingsLauncher.launch(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}"),
                        ),
                    )
                },
                onLocalScanRequested = localImportCoordinator::startScan,
                onConfirmLocalImports = { keys -> localImportCoordinator.confirmImports(keys) },
            )
        }
        composable(AppDestination.Login.route) {
            ProductionLoginScreen(
                owner = productionLoginStateOwner,
                authState = authState,
                onBack = {
                    onLoginCancelled()
                    navController.navigateUp()
                },
            )
        }
        composable(AppDestination.Settings.route) {
            val audioEffectPreference = remember(context.applicationContext) {
                AudioEffectPreferenceOwner.production(context.applicationContext)
            }
            val audioEffectPreset by audioEffectPreference.preset.collectAsState()
            SettingsScreen(
                state = projectedSettingsUiState.copy(
                    audioEffectPreset = audioEffectPreset,
                    checkingForUpdates = isCheckingForUpdates,
                ),
                onAction = { action ->
                    val audioEffectEdit = action.audioEffectPresetEditOrNull()
                    val playbackQualityEdit = action.globalPlaybackQualityPreferenceEditOrNull()
                    val backendPreferenceEdit = action.defaultMusicServiceBackendEditOrNull()
                    val playbackAudioEdit = action.playbackAudioPreferenceEditOrNull(
                        playbackAudioPreferenceOwner.currentPreference,
                    )
                    val systemLyricsEdit = action.systemLyricsPreferenceEditOrNull(
                        systemLyricsPreferenceOwner.currentPreference,
                    )
                    val pageLyricsFontEdit = action.pageLyricsFontEditOrNull()
                    val pageLyricsSizeEdit = action.pageLyricsSizeEditOrNull()
                    val playerAppearanceEdit = action.playerAppearanceEditOrNull(playerAppearanceAvailability)
                    val profileBackgroundEdit = action.profileBackgroundVisibilityEditOrNull(showProfileBackground)
                    when {
                        audioEffectEdit != null -> audioEffectPreference.setPreset(audioEffectEdit)
                        backendPreferenceEdit != null -> kugouBackendPreferenceOwner.setBackend(backendPreferenceEdit)
                        playbackQualityEdit != null -> playbackQualityPreferenceOwner.setPreference(playbackQualityEdit)
                        playbackAudioEdit != null -> playbackAudioPreferenceOwner.setPlayWithOtherApps(
                            playbackAudioEdit.playWithOtherApps,
                        )
                        systemLyricsEdit != null -> {
                            systemLyricsPreferenceOwner.setCarBluetoothLyrics(systemLyricsEdit.carBluetoothLyrics)
                            systemLyricsPreferenceOwner.setLockScreenLyrics(systemLyricsEdit.lockScreenLyrics)
                        }
                        pageLyricsFontEdit != null -> {
                            pageLyricsPresentationPreferenceStore.setFont(pageLyricsFontEdit)
                            pageLyricsTypography = pageLyricsPresentationPreferenceStore.read()
                        }
                        pageLyricsSizeEdit != null -> {
                            pageLyricsPresentationPreferenceStore.setSize(pageLyricsSizeEdit)
                            pageLyricsTypography = pageLyricsPresentationPreferenceStore.read()
                        }
                        playerAppearanceEdit != null -> {
                            playerAppearancePreferenceStore.set(playerAppearanceEdit)
                            playerAppearancePreference = playerAppearancePreferenceStore.read()
                        }
                        profileBackgroundEdit != null -> {
                            profileBackgroundVisibilityStore.set(profileBackgroundEdit)
                            showProfileBackground = profileBackgroundVisibilityStore.read()
                        }
                        else -> settingsUiState = updateSettingsState(settingsUiState, action)
                    }
                },
                onNavigate = { control ->
                    when (control) {
                        SettingsControl.AccountBinding -> navController.navigate(AppDestination.SettingsAccount.route)
                        SettingsControl.MessageCenter -> navController.navigate(AppDestination.MessageCenter.route)
                        SettingsControl.CheckForUpdates -> onCheckForUpdates()
                        SettingsControl.ProjectSource, SettingsControl.PrivacyPolicy -> {
                            val destination = if (control == SettingsControl.PrivacyPolicy) {
                                "https://github.com/Samoyed0107/Samoyed-Music/blob/main/PRIVACY.md"
                            } else {
                                "https://github.com/Samoyed0107/Samoyed-Music"
                            }
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(destination))
                                        .addCategory(Intent.CATEGORY_BROWSABLE),
                                )
                            }.onFailure {
                                android.widget.Toast.makeText(context, "无法打开浏览器，请检查网络", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                        else -> control.documentIdOrNull()?.let { documentId ->
                            navController.navigate(AppDestination.SettingsDocument.routeFor(documentId.routeId))
                        }
                    }
                },
                onBack = navController::navigateUp,
            )
        }
        composable(AppDestination.SettingsAccount.route) {
            AccountBindingScreen(
                authState = authState,
                onLogin = {
                    onLoginRequested(LoginRequest(LoginOrigin.Settings, AccountCapability.AccountSettings))
                },
                onLogout = onLogout,
                onBack = navController::navigateUp,
            )
        }
        composable(AppDestination.MessageCenter.route) {
            MessageCenterScreen(
                sessionState = privateAccountSessionState,
                state = messageCenterState,
                onMessageClick = { messageId ->
                    messageCenterState.markRead(messageId)
                    navController.navigate(AppDestination.MessageDetail.routeFor(messageId))
                },
                onLogin = {
                    onLoginRequested(LoginRequest(LoginOrigin.Settings, AccountCapability.MessageCenter))
                },
                onBack = navController::navigateUp,
            )
        }
        composable(AppDestination.MessageDetail.route) { entry ->
            val messageId = entry.arguments?.getString(AppDestination.MessageDetail.messageIdArgument)
            MessageDetailScreen(
                message = messageCenterState.message(messageId),
                onBack = navController::navigateUp,
            )
        }
        composable(AppDestination.SettingsDocument.route) { entry ->
            val documentId = SettingsDocumentId.fromRouteId(
                entry.arguments?.getString(AppDestination.SettingsDocument.documentIdArgument),
            )
            if (documentId == null) {
                SettingsDocumentScreen(
                    document = SettingsDocument("设置说明", listOf("该内容不存在或暂时无法访问。")),
                    onBack = navController::navigateUp,
                )
            } else {
                SettingsDocumentScreen(
                    document = settingsDocument(documentId, versionName),
                    onBack = navController::navigateUp,
                )
            }
        }
        secondaryPages.composable(AppDestination.Profile.route) {
            ProfileScreen(
                sessionState = selectedAccountSessionState,
                accountIdentity = authenticatedAccountIdentity,
                profileState = privateProfileState,
                listeningRankState = privateListeningRankState,
                publicPlaylists = null,
                // Reuse My/Favorites owner with BOTH verified account and session generation.
                // Never display a previous Standard/Lite session's cover/count after account change.
                favoriteCount = if (
                    myCapabilityAccess(MyCapability.Favorites) == MyCapabilityAccess.Available &&
                    profileFavoriteScopeMatches(
                        authenticatedAccountIdentity,
                        selectedAuthContext?.sessionGeneration,
                        accountLibraryContent?.accountIdentity,
                        accountLibraryContent?.sessionGeneration,
                    )
                ) myMusicSummary.favoriteSongCount else null,
                favoriteArtworkUrls = if (
                    myCapabilityAccess(MyCapability.Favorites) == MyCapabilityAccess.Available &&
                    profileFavoriteScopeMatches(
                        authenticatedAccountIdentity,
                        selectedAuthContext?.sessionGeneration,
                        accountLibraryContent?.accountIdentity,
                        accountLibraryContent?.sessionGeneration,
                    )
                ) myFavoriteArtworks.filterNotNull().filter(String::isNotBlank).take(3) else emptyList(),
                showProfileBackground = showProfileBackground,
                capabilityAccess = myCapabilityAccess(MyCapability.Profile),
                onBack = navController::navigateUp,
                onLoginRequested = onLoginRequested,
                onListeningRankClick = {
                    navController.navigate(AppDestination.ListeningRank.route)
                },
                onFavoriteSongsClick = {
                    // Favorites destination owns authorization and defaults to 收藏 > 歌曲.
                    navController.navigate(AppDestination.Favorites.route)
                },
                onPlaylistClick = { playlist ->
                    navController.navigate(AppDestination.PlaylistDetail.routeFor(playlist.id))
                },
            )
        }
        secondaryPages.composable(AppDestination.ListeningRank.route) {
            val access = myCapabilityAccess(MyCapability.ListeningRank)
            val loginRequest = access.loginRequestOrNull()
            if (access != MyCapabilityAccess.Available) {
                MySecondaryPlaceholderScreen(
                    title = AppDestination.ListeningRank.label,
                    message = access.presentationLabel() ?: accountStatusMessage ?: "听歌排行暂不可用。",
                    onBack = navController::navigateUp,
                    actionLabel = loginRequest?.let { if (access is MyCapabilityAccess.ReAuthRequired) "重新验证" else "登录" },
                    onAction = loginRequest?.let { request -> { onLoginRequested(request) } },
                    presentationRole = access.toSecondaryPlaceholderRole(),
                )
            } else {
                ListeningRankScreen(
                    sessionState = selectedAccountSessionState,
                    state = privateListeningRankState,
                    onLoadPeriod = onListeningRankLoad,
                    playerState = playerState,
                    onBack = navController::navigateUp,
                    onLoginRequested = onLoginRequested,
                    onPlayQueue = onPlayerPlayQueueEntriesWithDiagnosticSource,
                    onPlayPause = onPlayerPlayPause,
                    onSongActionRequest = resolvedSongActionRequest,
                    downloadLibrary = downloadLibrary,
                    onQueueNextEntries = onPlayerQueueNextEntries,
                    onProviderNativeShare = { entry ->
                        context.launchSystemShare(
                            textSharePayload(
                                title = entry.presentation.title,
                                creator = entry.presentation.artist,
                                chooserTitle = "分享歌曲",
                            ),
                        )
                    },
                    onProviderNativeSongInformation = onProviderNativeSongInformation,
                    onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                    onRemoteVideoClick = { target ->
                        if (selectedAccountBackend == KugouBackend.LITE) {
                            navigateLiteSongRowMv(target)
                        } else {
                            navController.navigate(
                                AppDestination.RemoteVideoGraph.routeFor(
                                    videoRef = target.videoRef.canonicalId(),
                                    relationSongRef = target.songRef.canonicalId(),
                                ),
                            )
                        }
                    },
                )
            }
        }
        secondaryPages.composable(AppDestination.PrivateMusicCloud.route) {
            val access = myCapabilityAccess(MyCapability.PrivateMusicCloud)
            val loginRequest = access.loginRequestOrNull()
            LaunchedEffect(Unit) { onCloudCapacityRefreshIfStale() }
            if (access != MyCapabilityAccess.Available) {
                MySecondaryPlaceholderScreen(
                    title = AppDestination.PrivateMusicCloud.label,
                    message = access.presentationLabel() ?: accountStatusMessage ?: "私人云盘暂不可用。",
                    onBack = navController::navigateUp,
                    actionLabel = loginRequest?.let { if (access is MyCapabilityAccess.ReAuthRequired) "重新验证" else "登录" },
                    onAction = loginRequest?.let { request -> { onLoginRequested(request) } },
                    presentationRole = access.toSecondaryPlaceholderRole(),
                )
            } else {
                PrivateMusicCloudScreen(
                    sessionState = cloudReadAccountSessionState,
                    state = privateCloudReadState,
                    capacityState = cloudCapacityState,
                    writeState = privateCloudWriteState,
                    downloadBackend = selectedAccountBackend,
                    downloadLibrary = downloadLibrary,
                    playerState = playerState,
                    onLogin = {
                        onLoginRequested(LoginRequest(LoginOrigin.My, AccountCapability.PrivateMusicCloud))
                    },
                    onBack = navController::navigateUp,
                    onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                    onRetry = onCloudRefresh,
                    onDelete = { id -> if (cloudWriteAuthorityAvailable) onCloudDelete(id) else CloudWriteSubmitResult.LoginRequired },
                    deleteAuthBinding = cloudDeleteAuthBinding.takeIf { cloudWriteAuthorityAvailable },
                    currentDeleteAuthBinding = { if (cloudWriteAuthorityAvailable) currentCloudDeleteAuthBinding() else null },
                    uploadTasks = currentCloudUploadTasks,
                    onUploads = { navController.navigate(AppDestination.PrivateMusicCloudUploads.route) },
                    onUpload = {
                        cloudUploadPickerState.openProductionUploadPicker(localTracks, preselectAllEligible = false)
                        navController.navigate(AppDestination.PrivateMusicCloudUpload.route)
                    },
                    onPlayQueue = onCloudPlayQueue,
                    onQueueNext = onCloudQueueNext,
                    onPlayPause = onPlayerPlayPause,
                    onSongActionRequest = resolvedSongActionRequest,
                    onAddToPlaylist = onAddToPlaylist,
                    onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                    videoIdForSong = { FakeEntityDetailCatalog.videoForSong(it)?.id },
                )
            }
        }
        secondaryPages.composable(AppDestination.PrivateMusicCloudSearch.route) {
            val access = myCapabilityAccess(MyCapability.PrivateMusicCloud)
            val loginRequest = access.loginRequestOrNull()
            if (access != MyCapabilityAccess.Available) {
                MySecondaryPlaceholderScreen(
                    title = AppDestination.PrivateMusicCloudSearch.label,
                    message = access.presentationLabel() ?: accountStatusMessage ?: "私人云盘搜索暂不可用。",
                    onBack = navController::navigateUp,
                    actionLabel = loginRequest?.let { if (access is MyCapabilityAccess.ReAuthRequired) "重新验证" else "登录" },
                    onAction = loginRequest?.let { request -> { onLoginRequested(request) } },
                    presentationRole = access.toSecondaryPlaceholderRole(),
                )
            } else {
                CloudSearchScreen(
                    sessionState = cloudReadAccountSessionState,
                    state = privateCloudReadState,
                    writeState = privateCloudWriteState,
                    downloadBackend = selectedAccountBackend,
                    downloadLibrary = downloadLibrary,
                    localTracks = localTracks,
                    playerState = playerState,
                    onLogin = {
                        onLoginRequested(LoginRequest(LoginOrigin.My, AccountCapability.PrivateMusicCloud))
                    },
                    onBack = navController::navigateUp,
                    onRetry = onCloudRefresh,
                    onDelete = { id -> if (cloudWriteAuthorityAvailable) onCloudDelete(id) else CloudWriteSubmitResult.LoginRequired },
                    deleteAuthBinding = cloudDeleteAuthBinding.takeIf { cloudWriteAuthorityAvailable },
                    currentDeleteAuthBinding = { if (cloudWriteAuthorityAvailable) currentCloudDeleteAuthBinding() else null },
                    onPlayQueue = onCloudPlayQueue,
                    onPlayPause = onPlayerPlayPause,
                    onSongActionRequest = resolvedSongActionRequest,
                )
            }
        }
        secondaryPages.composable(AppDestination.PrivateMusicCloudUpload.route) {
            val access = myCapabilityAccess(MyCapability.PrivateMusicCloud)
            val loginRequest = access.loginRequestOrNull()
            if (access != MyCapabilityAccess.Available) {
                MySecondaryPlaceholderScreen(
                    title = AppDestination.PrivateMusicCloudUpload.label,
                    message = access.presentationLabel() ?: accountStatusMessage ?: "私人云盘上传暂不可用。",
                    onBack = navController::navigateUp,
                    actionLabel = loginRequest?.let { if (access is MyCapabilityAccess.ReAuthRequired) "重新验证" else "登录" },
                    onAction = loginRequest?.let { request -> { onLoginRequested(request) } },
                    presentationRole = access.toSecondaryPlaceholderRole(),
                )
            } else {
                CloudUploadPickerScreen(
                    sessionState = cloudReadAccountSessionState,
                    pickerStateOwner = cloudUploadPickerState,
                    onLogin = {
                        onLoginRequested(LoginRequest(LoginOrigin.My, AccountCapability.PrivateMusicCloud))
                    },
                    onCancel = navController::navigateUp,
                    onSubmit = cloudUploadStateOwner::admit,
                    onAdmitted = {
                        navController.navigate(AppDestination.PrivateMusicCloudUploads.route) {
                            popUpTo(AppDestination.PrivateMusicCloudUpload.route) { inclusive = true }
                        }
                    },
                )
            }
        }
        secondaryPages.composable(AppDestination.PrivateMusicCloudUploads.route) {
            CloudUploadManagerScreen(
                tasks = currentCloudUploadTasks,
                onBack = navController::navigateUp,
                onCancel = cloudUploadStateOwner::cancel,
                onDismiss = cloudUploadStateOwner::dismiss,
                onRetry = { cloudUploadStateOwner.retry(it) },
                onRecheck = cloudUploadStateOwner::recheck,
            )
        }
        secondaryPages.composable(AppDestination.PlaylistDetail.route) { entry ->
            val playlistId = entry.arguments?.getString(AppDestination.PlaylistDetail.playlistIdArgument)
            val playlistSortScope = playlistId?.takeIf(String::isNotBlank)?.let { qualifiedId ->
                collectionSortPreferenceScope(
                    "playlist-song", selectedAccountBackend.name,
                    authenticatedAccountIdentity?.provider?.toString().orEmpty(),
                    authenticatedAccountIdentity?.nativeUserId.orEmpty(), qualifiedId,
                )
            }
            val playlistPresentationScope = playlistSortScope ?: "playlist:${playlistId.orEmpty()}"
            val playlistPresentationState =
                rememberPlaylistDetailPresentationState(playlistPresentationScope)
            val playlistListState = rememberPlaylistDetailListState(playlistPresentationScope)
            val authority = resolvePlaylistRouteAuthority(
                playlistId = playlistId,
                playlistLibrary = playlistLibrary,
                accountSnapshot = accountLibraryContent?.snapshot,
            )
            val legacyPlaylistContent: @Composable (PlaylistDetail) -> Unit = { detail ->
                val collectionContext = detail.toPlaybackCollectionContextOrNull()
                val playPlaylistQueue: (List<Song>, Int) -> Unit = { songs, startIndex ->
                    if (collectionContext == null) onPlayerPlayQueue(songs, startIndex)
                    else onPlayerPlayQueueEntries(songs.asRemotePlaybackEntries(collectionContext), startIndex)
                }
                val enqueuePlaylistNext: (List<Song>) -> Unit = { songs ->
                    if (collectionContext == null) onPlayerQueueNext(songs)
                    else onPlayerQueueNextEntries(songs.asRemotePlaybackEntries(collectionContext))
                }
                PlaylistDetailScreen(
                    detail = detail,
                    playerState = playerState,
                    onBack = navController::navigateUp,
                    onPlayQueue = playPlaylistQueue,
                    onEnqueueNext = enqueuePlaylistNext,
                    onPlayPause = onPlayerPlayPause,
                    onSongActionRequest = resolvedSongActionRequest,
                    onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                    onRemoteVideoClick = { target ->
                        navController.navigate(
                            AppDestination.RemoteVideoGraph.routeFor(
                                videoRef = target.videoRef.canonicalId(),
                                relationSongRef = target.songRef.canonicalId(),
                            ),
                        )
                    },
                    onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                    onAddToPlaylist = onAddToPlaylist,
                    onRemoveFromPlaylist = { trackIds -> playlistLibrary.removeFromPlaylist(detail.id, trackIds) },
                    isDownloadRootReady = downloadLibrary.isRootReady,
                    downloadQualityCapabilityRepository = downloadLibrary.standardDownloadCapabilities,
                    onDownloadsAdmitted = downloadLibrary::admitDownloads,
                    // Historical Stage-1 playlists have no verified account write authority.
                    showSaveAction = false,
                    sortPreferenceScope = playlistSortScope,
                                presentationState = playlistPresentationState,
                    listState = playlistListState,
                )
            }
            when (authority) {
                is PlaylistRouteAuthority.Account -> {
                    val presentation = authority.presentation
                    val providerListId = presentation.routeRef.providerListId
                    val membershipState = accountLibraryContent?.membership(providerListId)
                    val membershipInvalidationRevision = accountMembershipInvalidationRevision(providerListId)
                    AccountMembershipAutoLoadEffect(
                        routeSegment = presentation.routeRef.segment,
                        sessionGeneration = accountLibraryContent?.sessionGeneration,
                        providerListId = providerListId,
                        membershipState = membershipState,
                        invalidationRevision = membershipInvalidationRevision,
                        onLoad = onAccountMembershipLoad,
                    )
                    val routeWriteAction = accountRoutePlaylistWriteAction(
                        presentation = presentation,
                        authenticated = accountPlaylistWriteUiEnabled,
                        writePending = accountWritePending,
                    )
                    val accountUnsaveAction =
                        routeWriteAction as? AccountRoutePlaylistWriteAction.UnsaveSaved
                    val showAccountUnsave = when (selectedAccountBackend) {
                        KugouBackend.STANDARD -> accountUnsaveAction?.canonicalPlaylist != null
                        KugouBackend.LITE -> accountUnsaveAction?.liteSourceIdentity != null
                    }
                    val authoritativeSnapshot = when (membershipState) {
                        is AccountPlaylistMembershipPresentationState.Content -> membershipState.snapshot
                        AccountPlaylistMembershipPresentationState.Empty -> AccountPlaylistTrackSnapshot(
                            providerListId = providerListId,
                            providerTotalCount = 0,
                            rawRowCount = 0,
                            unresolvedRowCount = 0,
                            items = emptyList(),
                            listName = presentation.summary.title,
                        )
                        else -> null
                    }
                    if (authoritativeSnapshot != null) {
                        val projection = accountPlaylistDetailProjection(presentation, authoritativeSnapshot)
                        val liteOriginalSource = liteSavedPlaylistSourceOpenCandidate(
                            backend = selectedAccountBackend,
                            accountRoot = accountLibraryContent?.snapshot,
                            presentation = presentation,
                            membershipTracks = authoritativeSnapshot,
                        )
                        val emptyLiteSavedShell = selectedAccountBackend == KugouBackend.LITE &&
                            presentation.membership.relationship == AccountPlaylistRelationship.Saved &&
                            presentation.membership.providerType == 1 &&
                            presentation.membership.providerSource == 1 &&
                            authoritativeSnapshot.providerTotalCount == 0 &&
                            authoritativeSnapshot.rawRowCount == 0 &&
                            authoritativeSnapshot.unresolvedRowCount == 0 &&
                            authoritativeSnapshot.items.isEmpty()
                        val originalPreview = rememberLiteSavedPublicSourcePreview(
                            membership = presentation.membership.takeIf { emptyLiteSavedShell },
                            canPreviewEmptyMembership = emptyLiteSavedShell,
                            authorityKey = accountLibraryContent?.snapshot?.accountIdentity to
                                accountLibraryContent?.sessionGeneration,
                        )
                        val displayedPublicSource = originalPreview?.detail?.copy(
                            description = (if (originalPreview.exactSourceGid)
                                "原始公开歌单曲目；账号收藏副本仍为 0 首。"
                                else "按名称检索到的公开歌单来源候选；并非账号已复制的歌曲。") +
                                "\n" + (originalPreview.detail.description.orEmpty()),
                        )
                        val displayedSourceIsPublic = displayedPublicSource != null
                        val canRemoveOwned = presentation.membership.relationship == AccountPlaylistRelationship.Owned &&
                            accountPlaylistWriteUiEnabled && !accountWritePending
                        val canAddAccountTracks = accountLibraryContent?.let { content ->
                            accountOwnedAddTargets(
                                content = content,
                                authenticated = accountPlaylistWriteUiEnabled,
                                writePending = accountWritePending,
                            ).isNotEmpty()
                        } == true
                        PlaylistDetailScreen(
                            detail = displayedPublicSource ?: projection.detail,
                            // GID is not a Lite browse specialid. Source songs are
                            // already rendered above from a verified Search4 target.
                            onOpenOriginalPublicPlaylist = null,
                            playerState = playerState,
                            onBack = navController::navigateUp,
                            qualifiedPlaybackEntries = { songs ->
                                if (displayedSourceIsPublic) songs.asLitePlaylistPlaybackEntries()
                                else songs.asAccountPlaylistPlaybackEntries(selectedAccountBackend)
                            },
                            onPlayQueue = { songs, index ->
                                val entries = if (displayedSourceIsPublic)
                                    songs.asLitePlaylistPlaybackEntries()
                                else songs.asAccountPlaylistPlaybackEntries(selectedAccountBackend)
                                if (entries.size == songs.size && index in entries.indices) {
                                    onPlayerPlayQueueEntries(entries, index)
                                }
                            },
                            onEnqueueNext = { songs ->
                                val entries = if (displayedSourceIsPublic)
                                    songs.asLitePlaylistPlaybackEntries()
                                else songs.asAccountPlaylistPlaybackEntries(selectedAccountBackend)
                                if (entries.size == songs.size) onPlayerQueueNextEntries(entries)
                            },
                            onPlayPause = onPlayerPlayPause,
                            onSongActionRequest = { request ->
                                val entries = if (displayedSourceIsPublic)
                                    listOf(request.song).asLitePlaylistPlaybackEntries()
                                else listOf(request.song).asAccountPlaylistPlaybackEntries(selectedAccountBackend)
                                if (entries.size == 1) {
                                    resolvedSongActionRequest(request.copy(playbackEntry = entries.single()))
                                }
                            },
                            onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                            onRemoteVideoClick = { target ->
                                if (selectedAccountBackend == KugouBackend.LITE) {
                                    navigateLiteSongRowMv(target)
                                } else {
                                    navController.navigate(
                                        AppDestination.RemoteVideoGraph.routeFor(
                                            videoRef = target.videoRef.canonicalId(),
                                            relationSongRef = target.songRef.canonicalId(),
                                        ),
                                    )
                                }
                            },
                            onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                            onAddToPlaylist = onAddToPlaylist,
                            canAddToPlaylist = canAddAccountTracks,
                            canRemoveFromSource = canRemoveOwned,
                            canRemoveTrack = { song ->
                                canRemoveOwned && projection.renderedOccurrences.count { occurrence ->
                                    occurrence.membership.canonicalSong.canonicalId() == song.id
                                } == 1
                            },
                            onRemoveFromPlaylist = { trackIds ->
                                val uniqueIds = trackIds.distinct()
                                val refs = uniqueIds.mapNotNull { id -> RemoteCatalogRef.parseCanonicalId(id) }
                                if (canRemoveOwned && refs.isNotEmpty() && refs.size == uniqueIds.size) {
                                    onAccountRemoveFromOwned(providerListId, refs)
                                    refs.size
                                } else {
                                    0
                                }
                            },
                            showSaveAction = showAccountUnsave,
                            isSaved = showAccountUnsave,
                            onToggleSaved = {
                                val action = routeWriteAction as? AccountRoutePlaylistWriteAction.UnsaveSaved
                                if (action != null && showAccountUnsave) {
                                    when (selectedAccountBackend) {
                                        KugouBackend.STANDARD ->
                                            action.canonicalPlaylist?.let(onAccountUnsavePlaylist)
                                        KugouBackend.LITE ->
                                            action.liteSourceIdentity?.let(onAccountUnsaveLitePlaylist)
                                    }
                                }
                            },
                            showDeleteAction = routeWriteAction is AccountRoutePlaylistWriteAction.DeleteOwned,
                            deleteConfirmEnabled = routeWriteAction is AccountRoutePlaylistWriteAction.DeleteOwned,
                            onDeletePlaylistConfirmed = {
                                if (routeWriteAction is AccountRoutePlaylistWriteAction.DeleteOwned) {
                                    onAccountDeletePlaylist(routeWriteAction.routeRef)
                                }
                            },
                            optimisticRemovalFeedbackEnabled = false,
                            isDownloadRootReady = downloadLibrary.isRootReady,
                            downloadQualityCapabilityRepository = if (selectedAccountBackend == KugouBackend.LITE) {
                                downloadLibrary.liteDownloadCapabilities
                            } else {
                                downloadLibrary.standardDownloadCapabilities
                            },
                            downloadQualityPolicy = if (selectedAccountBackend == KugouBackend.LITE) {
                                PlaylistDownloadQualityPolicy.LiteSingleTruthful
                            } else {
                                PlaylistDownloadQualityPolicy.ProviderCapabilities
                            },
                            onDownloadsAdmitted = if (selectedAccountBackend == KugouBackend.LITE) {
                                downloadLibrary::admitLiteDownloads
                            } else {
                                downloadLibrary::admitDownloads
                            },
                            sortPreferenceScope = playlistSortScope,
                                presentationState = playlistPresentationState,
                            listState = playlistListState,
                        )
                    } else {
                        when (membershipState) {
                            is AccountPlaylistMembershipPresentationState.Error -> MySecondaryPlaceholderScreen(
                                title = presentation.summary.title,
                                message = "歌单暂时无法加载。",
                                onBack = navController::navigateUp,
                                actionLabel = "重试",
                                onAction = { onAccountMembershipRetry(providerListId) },
                                presentationRole = SecondaryPlaceholderRole.Error,
                            )
                            AccountPlaylistMembershipPresentationState.Loading,
                            AccountPlaylistMembershipPresentationState.NotLoaded,
                            null,
                            -> MySecondaryPlaceholderScreen(
                                title = presentation.summary.title,
                                message = "正在加载歌单。",
                                onBack = navController::navigateUp,
                                presentationRole = SecondaryPlaceholderRole.Loading,
                            )
                            else -> Unit
                        }
                    }
                }
                is PlaylistRouteAuthority.LitePublic -> {
                    val liteSearchSnapshot = entry.savedStateHandle
                        .getStateFlow("litePlaylistSearchToken", "")
                        .collectAsState().value
                        .takeIf(String::isNotBlank)
                        ?.let(litePlaylistSelections::get)
                    val liteSourceIdentity = liteSearchSnapshot?.verifiedSaveSourceOrNull()
                    val liteCanonicalPlaylist = liteSearchSnapshot?.let { snapshot ->
                        RemoteCatalogRef(
                            provider = com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou,
                            entityKind = RemoteCatalogEntityKind.Playlist,
                            nativeId = snapshot.nativeSpecialId.toString(),
                        )
                    }
                    val liteWriteAction = liteCanonicalPlaylist?.let { canonical ->
                        accountLiteRemotePlaylistWriteAction(
                            presentation = latestPlaylistLibrary,
                            canonicalPlaylist = canonical,
                            source = liteSourceIdentity,
                            authenticated = latestFavoriteContext?.sessionNamespace == KugouSessionNamespace.LITE,
                            writePending = false,
                        )
                    } ?: AccountLiteRemotePlaylistWriteAction.Unavailable
                    val liteFavoriteUi = playlistFavoritePresentation(
                        available = liteWriteAction !is AccountLiteRemotePlaylistWriteAction.Unavailable,
                        saved = liteWriteAction is AccountLiteRemotePlaylistWriteAction.Unsave,
                        writePending = latestFavoritePending,
                        writeState = liteSourceIdentity?.let { latestLitePlaylistWrite(it) } ?: latestFavoriteWrite,
                        context = latestFavoriteContext,
                        targetKey = liteSourceIdentity?.let(::litePlaylistWriteScopeTargetKey).orEmpty(),
                        membershipRefreshing = playlistMembershipRefreshing(),
                    )
                    SideEffect { liteFavoriteUi.acknowledgedScope?.let(latestPlaylistMembershipObserved) }
                    val canAddLiteTracks = litePlaylistWritesSelected &&
                        authenticatedAccountIdentity != null &&
                        accountLibraryContent?.let { content ->
                            accountOwnedAddTargets(
                                content = content,
                                authenticated = true,
                                writePending = accountWritePending,
                            ).isNotEmpty()
                        } == true
                    RemotePlaylistDetailDestination(
                        canonicalPlaylistId = authority.searchId,
                        liteSearchSnapshot = liteSearchSnapshot,
                        onBack = navController::navigateUp,
                        content = { detail ->
                            PlaylistDetailScreen(
                                detail = detail, playerState = playerState, onBack = navController::navigateUp,
                                qualifiedPlaybackEntries = { songs -> songs.asLitePlaylistPlaybackEntries() },
                                onPlayQueue = { songs, index ->
                                    val entries = songs.asLitePlaylistPlaybackEntries()
                                    if (entries.size == songs.size && index in entries.indices) onPlayerPlayQueueEntries(entries, index)
                                },
                                onEnqueueNext = { songs ->
                                    val entries = songs.asLitePlaylistPlaybackEntries()
                                    if (entries.size == songs.size) onPlayerQueueNextEntries(entries)
                                }, onPlayPause = onPlayerPlayPause,
                                onSongActionRequest = { request ->
                                    val entries = listOf(request.song).asLitePlaylistPlaybackEntries()
                                    if (entries.size == 1) resolvedSongActionRequest(request.copy(playbackEntry = entries.single()))
                                }, onVideoClick = {},
                                onRemoteVideoClick = { target ->
                                    navController.navigate(
                                        AppDestination.RemoteVideoGraph.liteRouteFor(
                                            videoRef = target.videoRef.canonicalId(),
                                            relationSongRef = target.songRef.canonicalId(),
                                        ),
                                    )
                                },
                                onAddToPlaylist = onAddToPlaylist,
                                canAddToPlaylist = canAddLiteTracks,
                                canRemoveFromSource = false,
                                showSaveAction = liteFavoriteUi.visible,
                                isSaved = liteFavoriteUi.selected,
                                saveActionEnabled = liteFavoriteUi.enabled,
                                saveActionLabel = liteFavoriteUi.label,
                                onToggleSaved = {
                                    val action = liteCanonicalPlaylist?.let {
                                        accountLiteRemotePlaylistWriteAction(latestPlaylistLibrary, it, liteSourceIdentity,
                                            latestFavoriteContext?.sessionNamespace == KugouSessionNamespace.LITE, false)
                                    } ?: AccountLiteRemotePlaylistWriteAction.Unavailable
                                    val currentUi = playlistFavoritePresentation(
                                        action !is AccountLiteRemotePlaylistWriteAction.Unavailable,
                                        action is AccountLiteRemotePlaylistWriteAction.Unsave,
                                        latestFavoritePending,
                                        liteSourceIdentity?.let { latestLitePlaylistWrite(it) } ?: latestFavoriteWrite,
                                        latestFavoriteContext,
                                        liteSourceIdentity?.let(::litePlaylistWriteScopeTargetKey).orEmpty(),
                                        membershipRefreshing = playlistMembershipRefreshing(),
                                    )
                                    if (currentUi.refreshOnly) latestPlaylistRefresh()
                                    else if (currentUi.enabled && currentUi.selected && liteSourceIdentity != null) {
                                        latestUnsaveLitePlaylist(liteSourceIdentity)
                                    } else if (currentUi.enabled) when (action) {
                                        is AccountLiteRemotePlaylistWriteAction.Save ->
                                            latestSaveLitePlaylist(action.canonicalPlaylist, detail.playlist.title, action.source)
                                        is AccountLiteRemotePlaylistWriteAction.Unsave ->
                                            latestUnsaveLitePlaylist(action.source)
                                        AccountLiteRemotePlaylistWriteAction.Unavailable -> Unit
                                    }
                                },
                                catalogActionsEnabled = true,
                                isDownloadRootReady = downloadLibrary.isRootReady,
                                downloadQualityCapabilityRepository = downloadLibrary.liteDownloadCapabilities,
                                downloadQualityPolicy = PlaylistDownloadQualityPolicy.LiteSingleTruthful,
                                onDownloadsAdmitted = downloadLibrary::admitLiteDownloads,
                                onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                                sortPreferenceScope = playlistSortScope,
                                presentationState = playlistPresentationState,
                                listState = playlistListState,
                            )
                        },
                    )
                }
                is PlaylistRouteAuthority.CanonicalRemote -> {
                    val remoteWriteAction = accountRemotePlaylistWriteAction(
                        presentation = latestPlaylistLibrary,
                        canonicalPlaylist = authority.ref,
                        authenticated = latestFavoriteContext?.sessionNamespace == KugouSessionNamespace.STANDARD,
                        writePending = false,
                    )
                    val remoteFavoriteUi = playlistFavoritePresentation(
                        available = remoteWriteAction !is AccountRemotePlaylistWriteAction.Unavailable,
                        saved = remoteWriteAction is AccountRemotePlaylistWriteAction.Unsave,
                        writePending = latestFavoritePending, writeState = latestFavoriteWrite,
                        context = latestFavoriteContext, targetKey = "playlist:" + authority.ref.nativeId,
                        membershipRefreshing = playlistMembershipRefreshing(),
                    )
                    SideEffect { remoteFavoriteUi.acknowledgedScope?.let(latestPlaylistMembershipObserved) }
                    RemotePlaylistDetailDestination(
                        canonicalPlaylistId = authority.ref.canonicalId(),
                        onBack = navController::navigateUp,
                        artworkUrlHint = remotePlaylistArtworkHints[authority.ref.canonicalId()],
                        content = { detail ->
                            val collectionContext = detail.toPlaybackCollectionContextOrNull()
                            PlaylistDetailScreen(
                                detail = detail,
                                playerState = playerState,
                                onBack = navController::navigateUp,
                                onPlayQueue = { songs, startIndex ->
                                    if (collectionContext == null) onPlayerPlayQueue(songs, startIndex)
                                    else onPlayerPlayQueueEntries(songs.asRemotePlaybackEntries(collectionContext), startIndex)
                                },
                                onEnqueueNext = { songs ->
                                    if (collectionContext == null) onPlayerQueueNext(songs)
                                    else onPlayerQueueNextEntries(songs.asRemotePlaybackEntries(collectionContext))
                                },
                                onPlayPause = onPlayerPlayPause,
                                onSongActionRequest = resolvedSongActionRequest,
                                onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                                onRemoteVideoClick = { target ->
                                    navController.navigate(
                                        AppDestination.RemoteVideoGraph.routeFor(
                                            videoRef = target.videoRef.canonicalId(),
                                            relationSongRef = target.songRef.canonicalId(),
                                        ),
                                    )
                                },
                                onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                                onAddToPlaylist = onAddToPlaylist,
                                canAddToPlaylist = standardPrivateAuthoritySelected &&
                                    authenticatedAccountIdentity != null &&
                                    accountLibraryContent?.owned?.isNotEmpty() == true &&
                                    !accountWritePending,
                                canRemoveFromSource = false,
                                canRemoveTrack = { false },
                                showSaveAction = remoteFavoriteUi.visible,
                                isSaved = remoteFavoriteUi.selected,
                                saveActionEnabled = remoteFavoriteUi.enabled,
                                saveActionLabel = remoteFavoriteUi.label,
                                onToggleSaved = {
                                    val action = accountRemotePlaylistWriteAction(latestPlaylistLibrary, authority.ref,
                                        latestFavoriteContext?.sessionNamespace == KugouSessionNamespace.STANDARD, false)
                                    val currentUi = playlistFavoritePresentation(
                                        action !is AccountRemotePlaylistWriteAction.Unavailable,
                                        action is AccountRemotePlaylistWriteAction.Unsave,
                                        latestFavoritePending, latestFavoriteWrite, latestFavoriteContext,
                                        "playlist:" + authority.ref.nativeId,
                                        membershipRefreshing = playlistMembershipRefreshing(),
                                    )
                                    if (currentUi.refreshOnly) latestPlaylistRefresh()
                                    else if (currentUi.enabled && currentUi.selected) latestUnsavePlaylist(authority.ref)
                                    else if (currentUi.enabled) when (action) {
                                        is AccountRemotePlaylistWriteAction.Save ->
                                            latestSavePlaylist(authority.ref, detail.title)
                                        is AccountRemotePlaylistWriteAction.Unsave ->
                                            latestUnsavePlaylist(authority.ref)
                                        AccountRemotePlaylistWriteAction.Unavailable -> Unit
                                    }
                                },
                                isDownloadRootReady = downloadLibrary.isRootReady,
                                downloadQualityCapabilityRepository = downloadLibrary.standardDownloadCapabilities,
                                onDownloadsAdmitted = downloadLibrary::admitDownloads,
                                sortPreferenceScope = playlistSortScope,
                                presentationState = playlistPresentationState,
                                listState = playlistListState,
                            )
                        },
                    )
                }
                is PlaylistRouteAuthority.HistoricalStage1 -> when (
                    val source = resolvePlaylistDetailRouteSource(authority.playlistId, playlistLibrary)
                ) {
                    is PlaylistDetailRouteSource.Owned -> legacyPlaylistContent(source.detail)
                    is PlaylistDetailRouteSource.DeferredFake -> legacyPlaylistContent(source.detail)
                    is PlaylistDetailRouteSource.Remote -> RemotePlaylistDetailDestination(
                        canonicalPlaylistId = source.canonicalPlaylistId,
                        onBack = navController::navigateUp,
                        artworkUrlHint = remotePlaylistArtworkHints[source.canonicalPlaylistId],
                        content = legacyPlaylistContent,
                    )
                    PlaylistDetailRouteSource.Missing -> MySecondaryPlaceholderScreen(
                        title = AppDestination.PlaylistDetail.label,
                        message = "歌单不存在或暂时无法访问。",
                        onBack = navController::navigateUp,
                        presentationRole = SecondaryPlaceholderRole.Unavailable,
                    )
                }
                PlaylistRouteAuthority.Missing -> MySecondaryPlaceholderScreen(
                    title = AppDestination.PlaylistDetail.label,
                    message = "歌单不存在或当前账号无权访问。",
                    onBack = navController::navigateUp,
                    presentationRole = SecondaryPlaceholderRole.Unavailable,
                )
            }
        }
        secondaryPages.composable(AppDestination.ArtistDetail.route) { entry ->
            val artistId = entry.arguments?.getString(AppDestination.ArtistDetail.artistIdArgument)
            when (val source = resolveArtistDetailRouteSource(artistId)) {
                is ArtistDetailRouteSource.Remote -> RemoteArtistDetailDestination(
                    canonicalArtistId = source.canonicalArtistId,
                    playerState = playerState,
                    onBack = navController::navigateUp,
                    onPlayQueue = { songs, startIndex ->
                        onPlayerPlayQueueEntries(
                            songs.asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD),
                            startIndex,
                        )
                    },
                    onPlayPause = onPlayerPlayPause,
                    onSongActionRequest = resolvedSongActionRequest,
                    onAlbumClick = { navController.navigate(AppDestination.AlbumDetail.routeFor(it)) },
                    onRemoteVideoClick = { target ->
                        navController.navigate(
                            AppDestination.RemoteVideoGraph.routeFor(
                                videoRef = target.videoRef.canonicalId(),
                                relationSongRef = target.songRef.canonicalId(),
                            ),
                        )
                    },
                    onCatalogVideoClick = { result ->
                        navController.navigate(
                            AppDestination.RemoteVideoGraph.routeFor(
                                videoRef = result.video.id,
                                relationSongRef = result.relatedSongRef?.canonicalId(),
                            ),
                        )
                    },
                    favoriteOwner = artistFollowOwner,
                    favoriteContext = artistFollowContext,
                )
                is ArtistDetailRouteSource.DeferredFake -> ArtistDetailScreen(
                    detail = source.detail,
                    playerState = playerState,
                    onBack = navController::navigateUp,
                    onPlayQueue = onPlayerPlayQueue,
                    onPlayPause = onPlayerPlayPause,
                    onSongActionRequest = resolvedSongActionRequest,
                    onAlbumClick = { navController.navigate(AppDestination.AlbumDetail.routeFor(it)) },
                    onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                    isFavorite = false,
                    onFavoriteToggle = null,
                    favoriteStatusLabel = "账号收藏尚未接入此演示入口",
                )
                ArtistDetailRouteSource.Missing -> EntityNotFound(AppDestination.ArtistDetail.label, navController::navigateUp)
            }
        }
        secondaryPages.composable(AppDestination.AlbumDetail.route) { entry ->
            val albumId = entry.arguments?.getString(AppDestination.AlbumDetail.albumIdArgument)
            when (val source = resolveAlbumDetailRouteSource(albumId)) {
                is AlbumDetailRouteSource.Lite -> LiteAlbumDetailDestination(
                    albumId = source.albumId,
                    accountContext = latestFavoriteContext,
                    accountWritePending = latestFavoritePending,
                    accountWriteState = latestFavoriteWrite,
                    onCollectAlbum = latestCollectLiteAlbum,
                    onUncollectAlbum = { canonical, membership ->
                        if (latestFavoriteBackend == KugouBackend.LITE) latestUncollectAlbum(canonical, membership)
                    },
                    onDownloadsAdmitted = { candidates -> downloadLibrary.admitLiteAlbumDownloads(candidates) },
                    downloadCapabilities = downloadLibrary.liteDownloadCapabilities,
                    onDownloadsAdmittedAtQuality = { candidates, quality ->
                        downloadLibrary.admitLiteAlbumDownloads(candidates, quality)
                    },
                    resolveProviderNativeDownloadState = downloadLibrary::resolveProviderNativeDownloadState,
                    onQueueNextEntry = { entry -> onPlayerQueueNextEntries(listOf(entry)) },
                    onShareEntry = { entry ->
                        context.launchSystemShare(
                            textSharePayload(
                                title = entry.presentation.title,
                                creator = entry.presentation.artist,
                                chooserTitle = "分享歌曲",
                            ),
                        )
                    },
                    onShowInformation = onProviderNativeSongInformation,
                    activeDownloads = downloadLibrary.activeDownloads,
                    completedDownloads = downloadLibrary.downloadedTracks,
                    onActiveDownloadAction = downloadLibrary::performActiveDownloadAction,
                    onReconcileDownloads = downloadLibrary::reconcileDownloads,
                    playerState = playerState,
                    onPlayQueueEntries = onPlayerPlayQueueEntries,
                    onPlayPause = onPlayerPlayPause,
                    onBack = navController::navigateUp,
                )
                is AlbumDetailRouteSource.Remote -> RemoteAlbumDetailDestination(
                    canonicalAlbumId = source.canonicalAlbumId,
                    playerState = playerState,
                    onBack = navController::navigateUp,
                    onPlayQueue = onPlayerPlayQueue,
                    onEnqueueNext = onPlayerQueueNext,
                    onPlayQueueWithDetail = { detail, songs, startIndex ->
                        val collection = detail.toPlaybackCollectionContextOrNull()
                        if (collection == null) onPlayerPlayQueue(songs, startIndex)
                        else onPlayerPlayQueueEntries(songs.asRemotePlaybackEntries(collection), startIndex)
                    },
                    onEnqueueNextWithDetail = { detail, songs ->
                        val collection = detail.toPlaybackCollectionContextOrNull()
                        if (collection == null) onPlayerQueueNext(songs)
                        else onPlayerQueueNextEntries(songs.asRemotePlaybackEntries(collection))
                    },
                    onPlayPause = onPlayerPlayPause,
                    onSongActionRequest = resolvedSongActionRequest,
                    onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                    onRemoteVideoClick = { target ->
                        navController.navigate(
                            AppDestination.RemoteVideoGraph.routeFor(
                                videoRef = target.videoRef.canonicalId(),
                                relationSongRef = target.songRef.canonicalId(),
                            ),
                        )
                    },
                    isFavorite = false,
                    onFavoriteToggle = null,
                    onCollectAlbum = { detail ->
                        val albumRef = RemoteCatalogRef.parseCanonicalId(detail.id)
                        val artistIds = detail.artistRefs.map { artist ->
                            RemoteCatalogRef.parseCanonicalId(artist.id)
                                ?.takeIf { ref ->
                                    ref.provider == com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou &&
                                        ref.entityKind == com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Artist
                                }?.nativeId?.toLongOrNull()?.takeIf { it > 0L }
                        }
                        if (latestFavoriteBackend == KugouBackend.STANDARD &&
                            latestFavoriteContext?.sessionNamespace == KugouSessionNamespace.STANDARD && !latestFavoritePending &&
                            albumRef?.provider == com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou &&
                            albumRef.entityKind == com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Album
                        ) {
                            latestCollectAlbum(CollectAlbumCommand(
                                canonicalAlbum = albumRef,
                                albumName = detail.title,
                                artistProviderId = artistIds.takeIf { ids -> ids.all { it != null } }
                                    ?.distinct()?.singleOrNull(),
                            ))
                        }
                    },
                    onUncollectAlbum = { detail, relation ->
                        val exact = RemoteCatalogRef.parseCanonicalId(detail.id)
                        if (latestFavoriteBackend == KugouBackend.STANDARD &&
                            latestFavoriteContext?.sessionNamespace == KugouSessionNamespace.STANDARD && !latestFavoritePending &&
                            exact?.provider == com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou &&
                            exact.entityKind == com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Album &&
                            relation.providerMembershipListId.toLongOrNull()?.let { it > 0L } == true
                        ) latestUncollectAlbum(exact, relation.providerMembershipListId)
                    },
                    accountWritePending = latestFavoritePending,
                    accountWriteState = latestFavoriteWrite,
                    accountContext = latestFavoriteContext,
                    accountBackend = latestFavoriteBackend,
                    onArtistClick = { artistRef ->
                        navController.navigate(AppDestination.ArtistDetail.routeFor(artistRef.id))
                    },
                    onAddToPlaylist = onAddToPlaylist,
                )
                is AlbumDetailRouteSource.DeferredFake -> AlbumDetailScreen(
                    detail = source.detail,
                    playerState = playerState,
                    onBack = navController::navigateUp,
                    onPlayQueue = { songs, startIndex ->
                        val collection = source.detail.toPlaybackCollectionContextOrNull()
                        if (collection == null) onPlayerPlayQueue(songs, startIndex)
                        else onPlayerPlayQueueEntries(songs.asRemotePlaybackEntries(collection), startIndex)
                    },
                    onEnqueueNext = { songs ->
                        val collection = source.detail.toPlaybackCollectionContextOrNull()
                        if (collection == null) onPlayerQueueNext(songs)
                        else onPlayerQueueNextEntries(songs.asRemotePlaybackEntries(collection))
                    },
                    onPlayPause = onPlayerPlayPause,
                    onSongActionRequest = resolvedSongActionRequest,
                    onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                    isFavorite = false,
                    onFavoriteToggle = null,
                    favoriteStatusLabel = "账号收藏尚未接入此演示入口",
                    onArtistClick = { artistRef ->
                        navController.navigate(AppDestination.ArtistDetail.routeFor(artistRef.id))
                    },
                    onAddToPlaylist = onAddToPlaylist,
                )
                AlbumDetailRouteSource.Missing -> EntityNotFound(AppDestination.AlbumDetail.label, navController::navigateUp)
            }
        }
        navigation(
            startDestination = AppDestination.RemoteVideoPlayback.route,
            route = AppDestination.RemoteVideoGraph.route,
            arguments = listOf(
                navArgument(AppDestination.RemoteVideoGraph.videoRefArgument) {
                    type = NavType.StringType
                },
                navArgument(AppDestination.RemoteVideoGraph.relationSongRefArgument) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(AppDestination.RemoteVideoGraph.playbackModeArgument) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) {
            SecondaryPageDestinations(this).composable(AppDestination.RemoteVideoPlayback.route) { entry ->
                val parentEntry = remember(entry) {
                    navController.getBackStackEntry(AppDestination.RemoteVideoGraph.route)
                }
                val request = parseRemoteVideoRouteRequest(
                    videoRefCanonicalId = parentEntry.arguments?.getString(AppDestination.RemoteVideoGraph.videoRefArgument),
                    relationSongRefCanonicalId = parentEntry.arguments?.getString(AppDestination.RemoteVideoGraph.relationSongRefArgument),
                )
                val litePlayback =
                    parentEntry.arguments?.getString(AppDestination.RemoteVideoGraph.playbackModeArgument) ==
                        AppDestination.RemoteVideoGraph.litePlaybackMode
                val liteHandoff = remember(parentEntry, request?.videoRef, litePlayback) {
                    if (litePlayback && request != null) {
                        LiteVideoForegroundNavigationHandoffRegistry.consume(request.videoRef)
                    } else {
                        null
                    }
                }
                val liteOwnerRef = remember(parentEntry) {
                    java.util.concurrent.atomic.AtomicReference<VideoPlaybackSessionOwner?>()
                }
                val liteRepository = remember(parentEntry, liteHandoff, litePlayback) {
                    if (litePlayback) {
                        liteHandoff?.sourceRepository {
                            liteOwnerRef.get()?.leaveVideoRouteFamily()
                        }
                    } else {
                        null
                    }
                }
                val ownerFactory = remember(
                    parentEntry,
                    context.applicationContext,
                    onPauseCanonicalAudio,
                    litePlayback,
                    liteRepository,
                ) {
                    VideoPlaybackSessionOwner.productionFactory(
                        context = context.applicationContext,
                        pauseCanonicalAudio = onPauseCanonicalAudio,
                        sourceRepository = if (litePlayback) {
                            liteRepository ?: failClosedLiteVideoSourceRepository()
                        } else {
                            productionStandardMvSourceRepository(
                                context.applicationContext,
                                StandardMvBehavior.PLAY,
                            )
                        },
                    )
                }
                val videoOwner: VideoPlaybackSessionOwner = viewModel(
                    viewModelStoreOwner = parentEntry,
                    factory = ownerFactory,
                )
                if (litePlayback) liteOwnerRef.set(videoOwner)
                RemoteVideoActivityStopPolicy(videoOwner)
                val relationRepository = remember(parentEntry) { defaultVideoRelationRepository() }
                val downloadOwnerFactory = remember(parentEntry, context.applicationContext, relationRepository, litePlayback, liteHandoff) {
                    VideoDownloadProductOwner.productionFactory(
                        context.applicationContext, relationRepository,
                        backend = if (litePlayback) KugouBackend.LITE else KugouBackend.STANDARD,
                        liteSearchMvHash = liteHandoff?.provisionalRendition?.providerHash,
                    )
                }
                val downloadOwner: VideoDownloadProductOwner = viewModel(
                    viewModelStoreOwner = parentEntry,
                    factory = downloadOwnerFactory,
                )
                val liteEntryResolution = if (litePlayback) {
                    val existingVideo = videoOwner.state.video?.takeIf { it.remoteRef == request?.videoRef }
                    if (existingVideo != null) {
                        RemoteVideoEntryResolution.Ready(
                            video = existingVideo,
                            renditions = videoOwner.state.availableRenditions,
                        )
                    } else {
                        liteHandoff?.let {
                            RemoteVideoEntryResolution.Ready(
                                video = it.video,
                                renditions = listOf(it.provisionalRendition),
                            )
                        } ?: RemoteVideoEntryResolution.Unavailable
                    }
                } else {
                    null
                }
                val remoteVideo = videoOwner.state.video?.takeIf { it.remoteRef == request?.videoRef }
                val mvCollectUi = mvCollectOwner?.let {
                    com.wenking.samoyedmusic.feature.video.rememberRealMvCollectUi(
                        video = remoteVideo,
                        entryKey = parentEntry.id,
                        owner = it,
                        context = selectedAuthContext,
                        selectedBackend = when {
                            litePlayback && selectedAccountBackend == KugouBackend.LITE -> KugouBackend.LITE
                            !litePlayback && selectedAccountBackend == KugouBackend.STANDARD -> KugouBackend.STANDARD
                            else -> null
                        },
                    )
                }
                RemoteSingleVideoPlaybackScreen(
                    request = request,
                    owner = videoOwner,
                    downloadOwner = downloadOwner,
                    relationRepository = relationRepository,
                    entryResolutionOverride = liteEntryResolution,
                    onBack = navController::navigateUp,
                    onFullscreen = {
                        navController.navigate(AppDestination.RemoteFullscreenVideoPlayback.route)
                    },
                    isFavorite = mvCollectUi?.collected == true,
                    onFavoriteToggle = { mvCollectUi?.onToggle?.invoke() },
                    favoriteLabel = mvCollectUi?.label ?: "收藏状态未开放",
                    favoriteEnabled = mvCollectUi?.enabled == true,
                    onShare = {
                        remoteVideo?.let { video ->
                            context.launchSystemShare(remoteVideoSharePayload(video))
                        }
                    },
                    onVideoDownloadScheduled = requestVideoDownloadNotificationPermission,
                )
            }
            composable(AppDestination.RemoteFullscreenVideoPlayback.route) { entry ->
                val parentEntry = remember(entry) {
                    navController.getBackStackEntry(AppDestination.RemoteVideoGraph.route)
                }
                val litePlayback =
                    parentEntry.arguments?.getString(AppDestination.RemoteVideoGraph.playbackModeArgument) ==
                        AppDestination.RemoteVideoGraph.litePlaybackMode
                val ownerFactory = remember(parentEntry, context.applicationContext, onPauseCanonicalAudio, litePlayback) {
                    VideoPlaybackSessionOwner.productionFactory(
                        context = context.applicationContext,
                        pauseCanonicalAudio = onPauseCanonicalAudio,
                        sourceRepository = if (litePlayback) {
                            failClosedLiteVideoSourceRepository()
                        } else {
                            productionStandardMvSourceRepository(
                                context.applicationContext,
                                StandardMvBehavior.PLAY,
                            )
                        },
                    )
                }
                val videoOwner: VideoPlaybackSessionOwner = viewModel(
                    viewModelStoreOwner = parentEntry,
                    factory = ownerFactory,
                )
                RemoteVideoActivityStopPolicy(videoOwner)
                val remoteVideo = videoOwner.state.video
                val request = parseRemoteVideoRouteRequest(
                    videoRefCanonicalId = parentEntry.arguments?.getString(AppDestination.RemoteVideoGraph.videoRefArgument),
                    relationSongRefCanonicalId = parentEntry.arguments?.getString(AppDestination.RemoteVideoGraph.relationSongRefArgument),
                )
                val mvCollectUi = mvCollectOwner?.let {
                    com.wenking.samoyedmusic.feature.video.rememberRealMvCollectUi(
                        video = remoteVideo,
                        entryKey = parentEntry.id,
                        owner = it,
                        context = selectedAuthContext,
                        selectedBackend = when {
                            litePlayback && selectedAccountBackend == KugouBackend.LITE -> KugouBackend.LITE
                            !litePlayback && selectedAccountBackend == KugouBackend.STANDARD -> KugouBackend.STANDARD
                            else -> null
                        },
                    )
                }
                RemoteFullscreenVideoPlaybackScreen(
                    owner = videoOwner,
                    showPlaybackQualityControl = !litePlayback,
                    onBack = navController::navigateUp,
                    isFavorite = mvCollectUi?.collected == true,
                    onFavoriteToggle = { mvCollectUi?.onToggle?.invoke() },
                    favoriteLabel = mvCollectUi?.label ?: "收藏状态未开放",
                    favoriteEnabled = mvCollectUi?.enabled == true,
                )
            }
        }
        navigation(
            startDestination = AppDestination.DownloadedVideoPlayback.route,
            route = AppDestination.DownloadedVideoGraph.route,
            arguments = listOf(
                navArgument(AppDestination.DownloadedVideoGraph.operationIdArgument) {
                    type = NavType.StringType
                },
            ),
        ) {
            SecondaryPageDestinations(this).composable(AppDestination.DownloadedVideoPlayback.route) { entry ->
                val parentEntry = remember(entry) {
                    navController.getBackStackEntry(AppDestination.DownloadedVideoGraph.route)
                }
                val ownerFactory = remember(parentEntry, context.applicationContext, onPauseCanonicalAudio) {
                    VideoPlaybackSessionOwner.downloadedProductionFactory(
                        context = context.applicationContext,
                        pauseCanonicalAudio = onPauseCanonicalAudio,
                    )
                }
                val videoOwner: VideoPlaybackSessionOwner = viewModel(
                    viewModelStoreOwner = parentEntry,
                    factory = ownerFactory,
                )
                val operationId = parseDownloadedVideoOperationId(
                    parentEntry.arguments?.getString(AppDestination.DownloadedVideoGraph.operationIdArgument),
                )
                DownloadedSingleVideoPlaybackScreen(
                    operationId = operationId,
                    owner = videoOwner,
                    onBack = navController::navigateUp,
                    onFullscreen = {
                        navController.navigate(AppDestination.DownloadedFullscreenVideoPlayback.route)
                    },
                )
            }
            composable(AppDestination.DownloadedFullscreenVideoPlayback.route) { entry ->
                val parentEntry = remember(entry) {
                    navController.getBackStackEntry(AppDestination.DownloadedVideoGraph.route)
                }
                val ownerFactory = remember(parentEntry, context.applicationContext, onPauseCanonicalAudio) {
                    VideoPlaybackSessionOwner.downloadedProductionFactory(
                        context = context.applicationContext,
                        pauseCanonicalAudio = onPauseCanonicalAudio,
                    )
                }
                val videoOwner: VideoPlaybackSessionOwner = viewModel(
                    viewModelStoreOwner = parentEntry,
                    factory = ownerFactory,
                )
                val operationId = parseDownloadedVideoOperationId(
                    parentEntry.arguments?.getString(AppDestination.DownloadedVideoGraph.operationIdArgument),
                )
                DownloadedFullscreenVideoPlaybackScreen(
                    operationId = operationId,
                    owner = videoOwner,
                    onBack = navController::navigateUp,
                )
            }
        }
        secondaryPages.composable(AppDestination.VideoPlayback.route) { entry ->
            val detail = FakeEntityDetailCatalog.video(entry.arguments?.getString(AppDestination.VideoPlayback.videoIdArgument))
            if (detail == null) EntityNotFound(AppDestination.VideoPlayback.label, navController::navigateUp) else SingleVideoPlaybackScreen(
                video = detail,
                controller = videoController,
                onBack = navController::navigateUp,
                onFullscreen = { navController.navigate(AppDestination.FullscreenVideoPlayback.routeFor(it)) },
                isFavorite = false,
                onFavoriteToggle = null,
                onShare = { onVideoShare(detail) },
                onArtistClick = { artistRef ->
                    navController.navigate(AppDestination.ArtistDetail.routeFor(artistRef.id))
                },
            )
        }
        composable(AppDestination.FullscreenVideoPlayback.route) { entry ->
            val detail = FakeEntityDetailCatalog.video(entry.arguments?.getString(AppDestination.FullscreenVideoPlayback.videoIdArgument))
            if (detail == null) EntityNotFound(AppDestination.FullscreenVideoPlayback.label, navController::navigateUp) else FullscreenVideoPlaybackScreen(
                video = detail,
                controller = videoController,
                onBack = navController::navigateUp,
                isFavorite = false,
                onFavoriteToggle = null,
            )
        }
        secondaryPages.composable(AppDestination.LocalArtistSongs.route) { entry ->
            val detail = realLocalArtistDetail(
                entry.arguments?.getString(AppDestination.LocalArtistSongs.artistIdArgument),
                localTracks,
            )
            if (detail == null) EntityNotFound(AppDestination.LocalArtistSongs.label, navController::navigateUp) else LocalArtistSongsScreen(
                detail = detail,
                playerState = playerState,
                onBack = navController::navigateUp,
                onPlayQueue = onPlayerPlayQueue,
                onQueueNext = onPlayerQueueNext,
                onPlayQueueEntries = onLocalPlayQueue,
                onQueueNextEntries = onLocalQueueNext,
                onPlayPause = onPlayerPlayPause,
                onSongActionRequest = resolvedSongActionRequest,
                onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                onRemoveExternalTracks = { _ -> 0 },
                onDeleteDownloadTracks = downloadLibrary::deleteTracks,
                onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                onAddToPlaylist = onAddToPlaylist,
            )
        }
        secondaryPages.composable(AppDestination.LocalAlbumSongs.route) { entry ->
            val detail = realLocalAlbumDetail(
                entry.arguments?.getString(AppDestination.LocalAlbumSongs.albumIdArgument),
                localTracks,
            )
            if (detail == null) EntityNotFound(AppDestination.LocalAlbumSongs.label, navController::navigateUp) else LocalAlbumSongsScreen(
                detail = detail,
                playerState = playerState,
                onBack = navController::navigateUp,
                onPlayQueue = onPlayerPlayQueue,
                onQueueNext = onPlayerQueueNext,
                onPlayQueueEntries = onLocalPlayQueue,
                onQueueNextEntries = onLocalQueueNext,
                onPlayPause = onPlayerPlayPause,
                onSongActionRequest = resolvedSongActionRequest,
                onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                onRemoveExternalTracks = { _ -> 0 },
                onDeleteDownloadTracks = downloadLibrary::deleteTracks,
                onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                onAddToPlaylist = onAddToPlaylist,
            )
        }
        secondaryPages.composable(AppDestination.DownloadArtistSongs.route) { entry ->
            val detail = FakeEntityDetailCatalog.downloadArtist(
                entry.arguments?.getString(AppDestination.DownloadArtistSongs.artistIdArgument),
                downloadLibrary.downloadedTracks,
            )
            if (detail == null) EntityNotFound(AppDestination.DownloadArtistSongs.label, navController::navigateUp) else LocalArtistSongsScreen(
                detail = detail,
                playerState = playerState,
                onBack = navController::navigateUp,
                onPlayQueue = onPlayerPlayQueue,
                onQueueNext = onPlayerQueueNext,
                onPlayQueueEntries = onLocalPlayQueue,
                onQueueNextEntries = onLocalQueueNext,
                onPlayPause = onPlayerPlayPause,
                onSongActionRequest = resolvedSongActionRequest,
                onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                onRemoveExternalTracks = { _ -> 0 },
                onDeleteDownloadTracks = downloadLibrary::deleteTracks,
                onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                onAddToPlaylist = onAddToPlaylist,
            )
        }
        secondaryPages.composable(AppDestination.DownloadAlbumSongs.route) { entry ->
            val detail = FakeEntityDetailCatalog.downloadAlbum(
                entry.arguments?.getString(AppDestination.DownloadAlbumSongs.albumIdArgument),
                downloadLibrary.downloadedTracks,
            )
            if (detail == null) EntityNotFound(AppDestination.DownloadAlbumSongs.label, navController::navigateUp) else LocalAlbumSongsScreen(
                detail = detail,
                playerState = playerState,
                onBack = navController::navigateUp,
                onPlayQueue = onPlayerPlayQueue,
                onQueueNext = onPlayerQueueNext,
                onPlayQueueEntries = onLocalPlayQueue,
                onQueueNextEntries = onLocalQueueNext,
                onPlayPause = onPlayerPlayPause,
                onSongActionRequest = resolvedSongActionRequest,
                onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) },
                onRemoveExternalTracks = { _ -> 0 },
                onDeleteDownloadTracks = downloadLibrary::deleteTracks,
                onCollectionSearchActiveChange = onCollectionSearchActiveChange,
                onAddToPlaylist = onAddToPlaylist,
            )
        }
    }
    PlayerCommentsOverlay(
        isOpen = commentsOpen && playerCommentsEnabled,
        applePlayerAppearance = playerAppearanceForRenderer == PlayerAppearance.AppleMusic,
        title = playerState.currentPresentation?.title ?: "当前歌曲",
        state = playerCommentsPresentedState,
        stateForSort = { sort ->
            when {
                !playerCommentsEnabled -> PlayerCommentsState.Unavailable
                playerCommentsOwner.stateForSort(sort).target == playerCommentsTarget ->
                    playerCommentsOwner.stateForSort(sort)
                else -> PlayerCommentsState.Loading(checkNotNull(playerCommentsTarget), sort)
            }
        },
        repliesState = playerCommentsOwner.repliesState,
        onDismiss = {
            playerCommentsOwner.closeReplies()
            onCommentsFloorOpenChanged(false)
            onDismissComments()
        },
        onRetry = playerCommentsOwner::retry,
        onSort = playerCommentsOwner::selectSort,
        onAppend = playerCommentsOwner::append,
        onOpenReplies = { comment ->
            playerCommentsOwner.openReplies(comment)
            onCommentsFloorOpenChanged(playerCommentsOwner.repliesState !is PlayerRepliesState.Closed)
        },
        onCloseReplies = {
            playerCommentsOwner.closeReplies()
            onCommentsFloorOpenChanged(false)
        },
        onRetryReplies = playerCommentsOwner::retryReplies,
        onAppendReplies = playerCommentsOwner::appendReplies,
    )
    removalNotice?.let { notice ->
        LocalNoticeSurface(notice = notice, onDismiss = { removalNotice = null })
    }
}

private fun PlaylistDetail.toPlaybackCollectionContextOrNull(): AudioPlaybackCollectionContext? {
    val ref = RemoteCatalogRef.parseCanonicalId(id)
        ?.takeIf { it.entityKind == RemoteCatalogEntityKind.Playlist }
        ?: return null
    return AudioPlaybackCollectionContext(
        playlist = AudioPlaybackPlaylistContext(
            playlistRef = ref,
            title = title,
            creator = creator,
            songCount = sourceTrackCount,
            artworkUrl = artworkUrl,
        ),
    )
}

private fun AlbumDetail.toPlaybackCollectionContextOrNull(): AudioPlaybackCollectionContext? {
    val ref = RemoteCatalogRef.parseCanonicalId(id)
        ?.takeIf { it.entityKind == RemoteCatalogEntityKind.Album }
        ?: return null
    return AudioPlaybackCollectionContext(
        album = AudioPlaybackAlbumContext(
            albumRef = ref,
            title = title,
            artist = artist,
            songCount = songs.size,
            artworkUrl = artworkUrl,
        ),
    )
}

internal fun List<Song>.asAccountPlaylistPlaybackEntries(
    backend: KugouBackend,
): List<PlaybackQueueEntry> = asKugouCatalogPlaybackEntries(backend)

internal fun List<Song>.asKugouCatalogPlaybackEntries(
    backend: KugouBackend,
): List<PlaybackQueueEntry> = mapNotNull { song ->
    val ref = com.wenking.samoyedmusic.core.model.RemoteCatalogRef.parseCanonicalId(song.id)
        ?.takeIf { it.provider == com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou &&
            it.entityKind == com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Song }
        ?: return@mapNotNull null
    val provenAlbumAudioId = song.providerAlbumAudioId
        ?.takeIf { it.toLongOrNull()?.let { value -> value > 0L } == true }
        ?.takeIf { it == ref.nativeId }
    PlaybackQueueEntry(
        song = song,
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
        remoteBinding = com.wenking.samoyedmusic.core.remote.KugouRemoteBinding(
            provenance = com.wenking.samoyedmusic.core.remote.KugouBackendProvenance.Known(backend),
            nativeIdentity = com.wenking.samoyedmusic.core.remote.KugouNativeIdentity(
                if (provenAlbumAudioId != null) {
                    com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole.ALBUM_AUDIO_ID
                } else {
                    com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole.MIX_SONG_ID
                },
                provenAlbumAudioId ?: ref.nativeId,
            ),
        ),
    )
}

internal fun List<Song>.asLitePlaylistPlaybackEntries(): List<PlaybackQueueEntry> =
    asAccountPlaylistPlaybackEntries(KugouBackend.LITE)

private fun List<Song>.asRemotePlaybackEntries(
    collection: AudioPlaybackCollectionContext,
): List<PlaybackQueueEntry> =
    asAccountPlaylistPlaybackEntries(KugouBackend.STANDARD).map { entry ->
        entry.copy(recentContext = PlaybackRecentContext(collection = collection))
    }

internal fun remoteVideoActivityLifecycleObserver(
    onStop: () -> Unit,
    onStart: () -> Unit,
): LifecycleEventObserver =
    LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_STOP -> onStop()
            Lifecycle.Event.ON_START -> onStart()
            else -> Unit
        }
    }

@Composable
private fun RemoteVideoActivityStopPolicy(owner: VideoPlaybackSessionOwner) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() } as? LifecycleOwner ?: return
    DisposableEffect(activity, owner) {
        val observer = remoteVideoActivityLifecycleObserver(
            onStop = owner::suspendForLifecycle,
            onStart = owner::resumeFromLifecycle,
        )
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        val base = current.baseContext
        if (base === current) break
        current = base
    }
    return current as? Activity
}

private fun MyCapabilityAccess.toSecondaryPlaceholderRole(): SecondaryPlaceholderRole = when (this) {
    is MyCapabilityAccess.LoginRequired,
    is MyCapabilityAccess.ReAuthRequired,
    -> SecondaryPlaceholderRole.LoggedOut
    MyCapabilityAccess.ValidationPending -> SecondaryPlaceholderRole.Loading
    is MyCapabilityAccess.TemporarilyUnavailable,
    MyCapabilityAccess.Unavailable,
    -> SecondaryPlaceholderRole.Unavailable
    MyCapabilityAccess.NotSupported -> SecondaryPlaceholderRole.Unsupported
    MyCapabilityAccess.Available -> SecondaryPlaceholderRole.Existing
}

@Composable
private fun EntityNotFound(title: String, onBack: () -> Unit) {
    MySecondaryPlaceholderScreen(
        title = title,
        message = "该条目不存在或暂时无法访问。",
        onBack = onBack,
        presentationRole = SecondaryPlaceholderRole.Unavailable,
    )
}

fun NavHostController.navigateToFullPlayer() {
    navigate(AppDestination.FullPlayer.route) {
        launchSingleTop = true
    }
}

fun NavHostController.navigateToImmersiveLyrics() {
    navigate(AppDestination.ImmersiveLyrics.route) {
        launchSingleTop = true
    }
}

fun NavHostController.navigateToSearch() {
    navigate(AppDestination.Search.route) {
        launchSingleTop = true
    }
}

fun NavHostController.navigateToRecognition() {
    navigate(AppDestination.Recognition.route) {
        launchSingleTop = true
    }
}

fun NavHostController.navigateToLogin() {
    navigate(AppDestination.Login.route) {
        launchSingleTop = true
    }
}

fun NavHostController.navigateToSettings() {
    navigate(AppDestination.Settings.route) {
        launchSingleTop = true
    }
}

fun NavHostController.navigateToTopLevel(destination: AppDestination) {
    require(destination.isTopLevel) { "Destination must be top-level: ${destination.route}" }

    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

internal fun remoteVideoSharePayload(video: Video) = textSharePayload(
    title = video.title,
    creator = remoteVideoArtistLabel(video).orEmpty(),
    chooserTitle = "分享视频",
)
