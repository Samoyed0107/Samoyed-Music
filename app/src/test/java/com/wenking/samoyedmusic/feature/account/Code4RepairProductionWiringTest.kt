package com.wenking.samoyedmusic.feature.account

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Code4RepairProductionWiringTest {
    @Test
    fun artistAndMvProductionOwners_followCurrentSelectedBackendAuthority() {
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()

        assertTrue(app.contains("remember(authRootViewModel, backendPreferenceOwner)"))
        assertTrue(app.contains("val backend = backendPreferenceOwner.state.value.backend"))
        assertTrue(app.contains("authRootViewModel.authenticatedRequestContext(backend)"))
        assertTrue(app.contains("artistFollowOwner.refreshAuthBinding()"))
        assertTrue(app.contains("mvCollectOwner.refreshAuthBinding()"))
        assertTrue(app.contains("backendPreferenceOwner.state.value.preferenceRevision"))
        assertTrue(app.split("currentBackendAuthorityRevision = {").size - 1 >= 3)
        assertFalse(
            app.contains(
                "ArtistFollowOwner.productionReadOnlyFactory {\n" +
                    "                accountPrivateAuthorityOrNull(\n" +
                    "                    KugouBackend.STANDARD,",
            ),
        )
    }

    @Test
    fun albumRelationshipProjection_resetsOnAuthorityAndBackendChange() {
        val destination = File(
            "src/main/java/com/wenking/samoyedmusic/feature/entitydetail/RemoteAlbumDetailDestination.kt",
        ).readText()
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()

        assertTrue(destination.contains("val albumAuthorityKey = \"\${accountBackend.name}:\""))
        assertTrue(destination.contains("var relation by remember(catalogAlbum, albumAuthorityKey"))
        assertTrue(destination.contains("LaunchedEffect(catalogAlbum, albumAuthorityKey"))
        // Auth/backend changes still invalidate via remember authority key;
        // unrelated accountWriteState changes must NOT blank a known Album relation.
        assertTrue(destination.contains("albumReconcileRevision"))
        assertFalse(destination.contains(
            "LaunchedEffect(catalogAlbum, albumAuthorityKey, loadedAlbum?.id, accountWriteState)",
        ))
        assertTrue(destination.contains("accountBackend == KugouBackend.STANDARD"))
        assertFalse(destination.contains("produceState<"))
        assertTrue(nav.contains("accountBackend = selectedAccountBackend"))
    }

    @Test
    fun liteSavedAccountDetailUnsave_usesExactRootSourceWithoutCanonicalCatalogDependency() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()
        val capabilities = File("src/main/java/com/wenking/samoyedmusic/feature/account/write/AccountProductionWriteCapabilities.kt").readText()
        assertTrue(capabilities.contains("val liteSource = accountLiteSavedSourceIdentity(presentation.membership)"))
        assertTrue(capabilities.contains("AccountRoutePlaylistWriteAction.UnsaveSaved(canonical, liteSource)"))
        assertTrue(nav.contains("action.liteSourceIdentity?.let(onAccountUnsaveLitePlaylist)"))
        assertTrue(nav.contains("action.canonicalPlaylist?.let(onAccountUnsavePlaylist)"))
        assertTrue(app.contains("onAccountUnsaveLitePlaylist = { source ->"))
        assertTrue(app.contains("accountWriteStateOwner.unsaveLitePlaylist(current, source)"))
    }

    @Test
    fun liteMyFavoriteTabs_useBackendNativeReadAndRealRootWithoutStandardOnlyBlock() {
        val tabs = File(
            "src/main/java/com/wenking/samoyedmusic/feature/favorite/AccountFavoritesRelationshipContent.kt",
        ).readText()
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        assertFalse(tabs.contains("backend != KugouBackend.STANDARD"))
        assertTrue(tabs.contains("KugouArtistFollowReadRepository(isCurrent, backend)"))
        assertTrue(tabs.contains("MvCollectBackendProfile.Lite3116_11440"))
        assertTrue(tabs.contains("row.membership.creator?.providerListId"))
        assertTrue(nav.contains("onAlbumClick = { nativeAlbumId"))
        assertTrue(nav.contains("AppDestination.RemoteVideoGraph.liteRouteFor("))
    }

    @Test
    fun liteEmptySavedShellShowsReadOnlyOriginalGidNavigationWithoutReplacingSavedRoute() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val detail = File("src/main/java/com/wenking/samoyedmusic/feature/playlist/PlaylistDetailScreen.kt").readText()
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/playlist/LiteSavedPlaylistEmptyShellSource.kt").readText()
        assertTrue(nav.contains("liteSavedPlaylistSourceOpenCandidate("))
        assertTrue(nav.contains("membershipTracks = authoritativeSnapshot"))
        assertTrue(nav.contains("rememberLiteSavedPublicSourcePreview("))
        assertTrue(nav.contains("detail = displayedPublicSource ?: projection.detail"))
        assertTrue(nav.contains("songs.asLitePlaylistPlaybackEntries()"))
        assertTrue(detail.contains("if (onOpenOriginalPublicPlaylist != null)"))
        assertTrue(detail.contains("查看原始公开歌单歌曲"))
        assertTrue(source.contains("root.sessionGeneration.namespace"))
        assertTrue(source.contains("membershipTracks.providerTotalCount != 0"))
        assertTrue(source.contains("membershipTracks.unresolvedRowCount != 0"))
        // Account Saved route stays available for exact Lite V3 Unsave.
        assertTrue(nav.contains("action.liteSourceIdentity?.let(onAccountUnsaveLitePlaylist)"))
        assertTrue(source.contains("return liteEmptySavedPlaylistSourceOrNull(membership)"))
    }

    @Test
    fun ownedPlaylistRename_isWiredFromMyManagementUiToExistingOwner() {
        val dialog = File(
            "src/main/java/com/wenking/samoyedmusic/feature/library/OwnedPlaylistManagementDialog.kt",
        ).readText()
        val library = File("src/main/java/com/wenking/samoyedmusic/feature/library/LibraryScreen.kt").readText()
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()

        assertTrue(dialog.contains("onRename: (String, String) -> Unit"))
        assertTrue(dialog.contains("Text(\"重命名\")"))
        assertTrue(dialog.contains("normalizedName.isNotBlank()"))
        assertTrue(library.contains("onRename = onRenameOwnedPlaylist"))
        assertTrue(nav.contains("onRenameOwnedPlaylist = onAccountRenameOwnedPlaylist"))
        assertTrue(app.contains("onAccountRenameOwnedPlaylist = { providerListId, requestedName ->"))
        assertTrue(app.contains("accountWriteStateOwner.renameOwnedPlaylist("))
        assertTrue(app.contains("AccountRoutePlaylistWriteAction.DeleteOwned(presentation.routeRef)"))
    }
}
