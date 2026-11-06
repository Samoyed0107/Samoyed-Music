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
        assertTrue(destination.contains("relation = com.wenking.samoyedmusic.feature.account.albumcollect.AlbumCollectionRelation.Unknown"))
        assertTrue(destination.contains("accountBackend == KugouBackend.STANDARD"))
        assertFalse(destination.contains("produceState<"))
        assertTrue(nav.contains("accountBackend = selectedAccountBackend"))
    }

    @Test
    fun liteSavedAccountDetailUnsave_usesLiteV3NotSilentStandardOnlyCallback() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()
        assertTrue(nav.contains("val liteSavedSource = presentation.membership.takeIf"))
        assertTrue(nav.contains("verifiedLitePlaylistSourceFromGid(creator.providerUserId, creator.providerGid)"))
        assertTrue(nav.contains("onAccountUnsaveLitePlaylist(action.canonicalPlaylist, verified)"))
        assertTrue(nav.contains("KugouBackend.STANDARD -> onAccountUnsavePlaylist(action.canonicalPlaylist)"))
        assertTrue(app.contains("onAccountUnsaveLitePlaylist = { canonicalPlaylist, source ->"))
        assertTrue(app.contains("accountWriteStateOwner.unsavePlaylist(current, canonicalPlaylist, source)"))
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
