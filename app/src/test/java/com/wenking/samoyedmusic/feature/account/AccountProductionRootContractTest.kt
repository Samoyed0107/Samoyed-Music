package com.wenking.samoyedmusic.feature.account

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountProductionRootContractTest {
    private fun source(path: String): String = File("src/main/$path").readText()

    @Test
    fun productionRootOwnsOneAccountLibraryAndWriteOwnerOnCanonicalAuthContext() {
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")

        assertTrue(app.contains("AccountLibraryStateOwner.productionFactory"))
        assertTrue(app.contains("AccountWriteStateOwner.productionFactory"))
        assertTrue(app.contains("authRootViewModel.authenticatedRequestContext"))
        assertTrue(app.contains("accountLibraryStateOwner.refreshAuthBinding()"))
        assertTrue(app.contains("accountWriteStateOwner.refreshAuthBinding()"))
        assertTrue(app.contains("accountLibraryStateOwner.refresh()"))
        assertTrue(app.contains("onReconciledSuccess = accountLibraryStateOwner::refreshAfterMutation"))
        assertFalse(app.contains("AccountRootViewModel"))
    }

    @Test
    fun productionLibraryAndRoutesUseAccountProjectionWithoutAccountFakeFallback() {
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")
        val libraryRoute = navigation.substringAfter("composable(AppDestination.Library.route)")
            .substringBefore("composable(AppDestination.Search.route)")
        val accountPlaylistRoute = navigation.substringAfter("composable(AppDestination.PlaylistDetail.route)")
            .substringBefore("composable(AppDestination.ArtistDetail.route)")

        assertTrue(libraryRoute.contains("accountLibraryContent?.owned?.map { it.summary }.orEmpty()"))
        assertTrue(libraryRoute.contains("accountLibraryContent?.saved?.map { it.summary }.orEmpty()"))
        assertTrue(libraryRoute.contains("accountLibraryPresentation = accountLibraryPresentation"))
        assertTrue(navigation.contains("resolvePlaylistRouteAuthority("))
        assertTrue(accountPlaylistRoute.contains("is PlaylistRouteAuthority.Account"))
        assertTrue(accountPlaylistRoute.contains("accountPlaylistDetailProjection"))
        assertTrue(accountPlaylistRoute.contains("AccountMembershipAutoLoadEffect("))
        assertTrue(accountPlaylistRoute.contains("membershipState = membershipState"))
        assertTrue(accountPlaylistRoute.contains("invalidationRevision = membershipInvalidationRevision"))
        assertTrue(accountPlaylistRoute.contains("onLoad = onAccountMembershipLoad"))
        assertTrue(navigation.contains("LaunchedEffect(routeSegment, sessionGeneration, membershipState, invalidationRevision)"))
        assertTrue(navigation.contains("accountMembershipInvalidationRevision(providerListId)"))
        assertFalse(accountPlaylistRoute.contains("FakePlaylistDetailData"))
    }

    @Test
    fun productionWritesRouteThroughSingleOwnerIncludingFinalActivatedWriteRoot() {
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")

        assertTrue(app.contains("accountWriteStateOwner.createPlaylist("))
        assertTrue(app.contains("accountWriteStateOwner.savePlaylist("))
        assertTrue(app.contains("accountWriteStateOwner.removeTracksFromOwnedPlaylists("))
        assertTrue(app.contains("accountWriteStateOwner.unfavoriteSong("))
        assertTrue(app.contains("accountWriteStateOwner.favoriteSong("))
        assertTrue(app.contains("accountWriteStateOwner.addTracksToOwnedPlaylists("))
        assertTrue(app.contains("accountWriteStateOwner.deletePlaylist("))
        assertTrue(app.contains("accountWriteStateOwner.unsavePlaylist("))
        assertFalse(app.contains("playlistAddCoordinator"))
        assertFalse(app.contains("添加到歌单暂不可用"))
        assertTrue(navigation.contains("onAccountDeletePlaylist"))
        assertTrue(navigation.contains("onAccountUnsavePlaylist"))
        assertTrue(navigation.contains("showDeleteAction"))
        assertTrue(navigation.contains("AccountRemotePlaylistWriteAction.Unsave"))
        assertTrue(navigation.contains("AccountRemotePlaylistWriteAction.Save"))
        assertFalse(navigation.contains("providerListVersion != null &&\n                                presentation.membership.providerType != null"))
    }

    @Test
    fun finalWriteRootPreservesOwnerAggregationAndDoesNotOptimisticallyPatchAccountTruth() {
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")

        assertTrue(app.contains("accountWriteStateOwner.addTracksToOwnedPlaylists("))
        assertTrue(
            app.indexOf("accountWriteStateOwner.addTracksToOwnedPlaylists(") ==
                app.lastIndexOf("accountWriteStateOwner.addTracksToOwnedPlaylists("),
        )
        assertFalse(app.contains("accountWriteStateOwner.addTracksToOwnedPlaylists(\n                                    current,\n                                    listOf(destination"))
        assertFalse(app.contains("distinctBy { it.canonicalSong"))
        assertTrue(app.contains("target.summary.copy(id = target.routeRef.segment)"))
        assertFalse(app.contains("target.summary.copy(id = target.routeRef.providerListId)"))
        assertTrue(app.contains("selectedTargets.all { it != null }"))
        assertTrue(app.contains("routeRef.accountIdentity == current.accountIdentity"))
        assertFalse(app.contains("accountLibraryStateOwner.state ="))
        assertFalse(app.contains("providerFsort"))
        // Cloud read authority legitimately uses providerListVersion; the old
        // playlist-write shortcut is what this test must reject.
        assertFalse(app.contains("providerListVersion != null &&"))
        assertFalse(app.contains("providerType"))
        assertTrue(app.contains("accountWriteStateOwner.state is AccountWriteState.Pending"))
    }

    @Test
    fun profileAndFavoritesDoNotUseHistoricalAccountPlaylistTruth() {
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")
        val profileRoute = navigation.substringAfter("composable(AppDestination.Profile.route)")
            .substringBefore("composable(AppDestination.ListeningRank.route)")
        val favoritesRoute = navigation.substringAfter("composable(AppDestination.Favorites.route)")
            .substringBefore("composable(AppDestination.LocalDownload.route)")

        assertTrue(profileRoute.contains("publicPlaylists = null"))
        assertTrue(favoritesRoute.contains("accountLibraryContent?.favorites"))
        assertTrue(favoritesRoute.contains("accountPlaylistDetailProjection"))
        assertFalse(favoritesRoute.contains("FakeFavoritesData"))
        assertFalse(app.contains("initialFavoriteSongs = FakeFavoritesData.songs"))
    }

    @Test
    fun membershipErrorsExposeRetryThroughCanonicalOwnerForFavoritesAndOrdinaryPlaylists() {
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")
        val favoritesRoute = navigation.substringAfter("composable(AppDestination.Favorites.route)")
            .substringBefore("composable(AppDestination.LocalDownload.route)")
        val accountPlaylistRoute = navigation.substringAfter("is PlaylistRouteAuthority.Account ->")
            .substringBefore("is PlaylistRouteAuthority.CanonicalRemote ->")

        assertTrue(app.contains("onAccountMembershipRetry = accountLibraryStateOwner::retryMembership"))
        assertTrue(favoritesRoute.contains("message = \"账号收藏暂时无法加载。\""))
        assertTrue(favoritesRoute.contains("actionLabel = \"重试\""))
        assertTrue(favoritesRoute.contains("onAccountMembershipRetry(favorites.routeRef.providerListId)"))
        assertTrue(accountPlaylistRoute.contains("message = \"歌单暂时无法加载。\""))
        assertTrue(accountPlaylistRoute.contains("actionLabel = \"重试\""))
        assertTrue(accountPlaylistRoute.contains("onAccountMembershipRetry(providerListId)"))
    }

    @Test
    fun deleteConfirmationUsesCurrentRouteExecutabilityForItsConfirmButton() {
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")
        val detail = source("java/com/wenking/samoyedmusic/feature/playlist/PlaylistDetailScreen.kt")
        val surfaces = source("java/com/wenking/samoyedmusic/feature/playlist/PlaylistInteractionSurfaces.kt")
        val route = navigation.substringAfter("val routeWriteAction = accountRoutePlaylistWriteAction(")
            .substringBefore("optimisticRemovalFeedbackEnabled = false")
        val deleteCall = detail.substringAfter("PlaylistDeleteConfirmationSurface(")
            .substringBefore("onConfirm = {")
        val deleteSurface = surfaces.substringAfter("internal fun PlaylistDeleteConfirmationSurface(")
            .substringBefore("internal fun PlaylistFeedbackBanner(")

        assertTrue(route.contains("deleteConfirmEnabled = routeWriteAction is AccountRoutePlaylistWriteAction.DeleteOwned"))
        assertTrue(deleteCall.contains("confirmEnabled = deleteConfirmEnabled"))
        assertTrue(deleteSurface.contains("confirmEnabled: Boolean"))
        assertTrue(deleteSurface.contains("confirmEnabled = confirmEnabled"))
    }

    @Test
    fun favoritePresentationDoesNotProjectUnavailableWriteAsFalse() {
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")
        val player = source("java/com/wenking/samoyedmusic/feature/player/StandardPlayerComponents.kt")
        val standard = source("java/com/wenking/samoyedmusic/feature/player/StandardPlayerScreen.kt")
        val immersive = source("java/com/wenking/samoyedmusic/feature/player/ImmersiveLyricsScreen.kt")

        assertTrue(app.contains("accountFavoriteMembership(accountFavoritesMembership, canonicalSong)"))
        assertTrue(app.contains("favoriteMembershipForSong = ::accountFavoriteMembershipForSong"))
        assertTrue(app.contains("favoriteActionEnabledForSong = ::isAccountFavoriteActionEnabled"))
        assertTrue(navigation.contains("favoriteMembership = favoriteMembershipForSong"))
        assertTrue(navigation.contains("isFavoriteActionEnabled = favoriteActionEnabledForSong"))
        assertTrue(navigation.contains("onFavorite = onAccountFavorite"))
        assertFalse(navigation.contains("fun accountFavoriteMembershipForSong(song: Song)"))
        assertTrue(app.contains("favoriteMembership = accountFavoriteMembershipForSong(request.song)"))
        assertFalse(app.contains("accountFavoriteAction(song) is AccountFavoriteWriteAction.Unfavorite"))
        assertFalse(navigation.contains("accountFavoriteAction(song) is AccountFavoriteWriteAction.Unfavorite"))
        assertTrue(player.contains("AccountFavoriteMembership.Unknown -> null"))
        assertTrue(player.contains("AccountFavoriteMembership.Unknown -> \"收藏状态未知\""))
        assertTrue(player.contains("enabled = favoriteEnabled &&"))
        assertFalse(player.contains("favoriteMembership != AccountFavoriteMembership.Unknown &&"))
        assertTrue(standard.contains("favoriteMembership = canonicalSong?.let(favoriteMembership) ?: AccountFavoriteMembership.Unknown"))
        assertTrue(immersive.contains("favoriteMembership = canonicalSong?.let(favoriteMembership) ?: AccountFavoriteMembership.Unknown"))
    }

    @Test
    fun sourcePreflightOnlyProjectsOptimisticFavoriteAfterWriteOwnerAdmission() {
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")
        val preflight = app.substringAfter("val admitted = accountFavoriteWriteAction(")
            .substringBefore("fun openAccountPlaylistAdd(")
        assertTrue(preflight.contains("accountWriteStateOwner.favoriteSong(latest, admitted.song)"))
        assertTrue(preflight.contains("if (accountWriteStateOwner.state is AccountWriteState.Pending)"))
        assertTrue(preflight.contains("optimisticSongFavorite = canonicalSong to true"))
        assertTrue(app.contains("authenticatedRequestContext?.sessionGeneration"))
        assertTrue(app.contains("authenticatedRequestContext?.sessionNamespace"))
    }
}
