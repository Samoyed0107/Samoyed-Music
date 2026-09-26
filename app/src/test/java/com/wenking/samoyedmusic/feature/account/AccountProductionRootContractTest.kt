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
        assertTrue(app.contains("onReconciledSuccess = accountLibraryStateOwner::refresh"))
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
        assertTrue(accountPlaylistRoute.contains("onAccountMembershipLoad(providerListId)"))
        assertFalse(accountPlaylistRoute.contains("FakePlaylistDetailData"))
    }

    @Test
    fun productionWritesRouteThroughOwnerAndBlockedWritesHaveNoRootDispatch() {
        val app = source("java/com/wenking/samoyedmusic/SamoyedMusicApp.kt")
        val navigation = source("java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt")

        assertTrue(app.contains("accountWriteStateOwner.createPlaylist("))
        assertTrue(app.contains("accountWriteStateOwner.savePlaylist("))
        assertTrue(app.contains("accountWriteStateOwner.removeTracksFromOwnedPlaylists("))
        assertTrue(app.contains("accountWriteStateOwner.unfavoriteSong("))
        assertTrue(app.contains("canAddToPlaylist = false"))
        assertTrue(app.contains("addToPlaylistUnavailableReason = \"添加到歌单暂不可用\""))
        assertFalse(app.contains("playlistAddCoordinator"))
        assertFalse(app.contains("accountWriteStateOwner.favoriteSong("))
        assertFalse(app.contains("accountWriteStateOwner.addTracksToOwnedPlaylists("))
        assertFalse(app.contains("accountWriteStateOwner.deletePlaylist("))
        assertFalse(app.contains("accountWriteStateOwner.unsavePlaylist("))
        assertTrue(navigation.contains("showSaveAction = false"))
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
}
