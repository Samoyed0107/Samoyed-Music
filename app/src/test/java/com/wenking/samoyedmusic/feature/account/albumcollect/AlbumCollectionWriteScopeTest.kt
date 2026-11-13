package com.wenking.samoyedmusic.feature.account.albumcollect

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.write.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AlbumCollectionWriteScopeTest {
    @Test fun collectAndUncollectPublishExactAlbumScopeForBothBackends() = runTest {
        val album = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "789")
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            val context = AuthenticatedRequestContext(
                accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
                sessionGeneration = SessionGeneration(17, namespace),
                provider = AccountProvider.KUGOU,
                deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
                executor = AuthenticatedRequestExecutor { error("Offline owner test") },
                sessionNamespace = namespace,
            )
            val owner = AccountWriteStateOwner(
                repository = AlbumRepository(), currentContext = { context }, requestScope = this,
            )
            if (namespace == KugouSessionNamespace.LITE) {
                owner.collectLiteAlbum(context, LiteAlbumSource2Candidate(789, 3520, "Album"))
            } else {
                owner.collectAlbum(context, CollectAlbumCommand(album, "Album", 3520))
            }
            assertEquals(album.canonicalId(), owner.state.operationScopeOrNull?.targetKey)
            advanceUntilIdle()
            assertTrue(owner.state is AccountWriteState.Succeeded)
            val first = requireNotNull(owner.state.operationScopeOrNull)
            assertEquals(album.canonicalId(), first.targetKey)
            assertEquals(context.accountIdentity, first.accountIdentity)
            assertEquals(context.sessionGeneration, first.sessionGeneration)
            assertEquals(namespace, first.namespace)

            owner.uncollectAlbum(context, album, "9001")
            assertEquals(album.canonicalId(), owner.state.operationScopeOrNull?.targetKey)
            advanceUntilIdle()
            assertTrue(owner.state is AccountWriteState.Succeeded)
            assertEquals(album.canonicalId(), owner.state.operationScopeOrNull?.targetKey)
            assertTrue(requireNotNull(owner.state.operationScopeOrNull).operationGeneration > first.operationGeneration)
        }
    }

    private class AlbumRepository : AccountWriteRepository {
        override suspend fun collectAlbum(context: AuthenticatedRequestContext, command: CollectAlbumCommand) =
            AccountWriteOutcome.Succeeded("9001")
        override suspend fun collectLiteAlbum(context: AuthenticatedRequestContext, candidate: LiteAlbumSource2Candidate,
            mutationAdmission: MutationAdmission) = AccountWriteOutcome.Succeeded("9001")
        override suspend fun uncollectAlbum(context: AuthenticatedRequestContext, canonicalAlbum: RemoteCatalogRef,
            membershipListId: String) = AccountWriteOutcome.Succeeded()
        override suspend fun favoriteSong(context: AuthenticatedRequestContext, song: AccountWriteSong): AccountWriteOutcome = error("Unexpected")
        override suspend fun unfavoriteSong(context: AuthenticatedRequestContext, song: RemoteCatalogRef): AccountWriteOutcome = error("Unexpected")
        override suspend fun createPlaylist(context: AuthenticatedRequestContext, command: CreatePlaylistCommand): AccountWriteOutcome = error("Unexpected")
        override suspend fun renameOwnedPlaylist(context: AuthenticatedRequestContext, command: RenameOwnedPlaylistCommand): AccountWriteOutcome = error("Unexpected")
        override suspend fun deletePlaylist(context: AuthenticatedRequestContext, providerListId: String): AccountWriteOutcome = error("Unexpected")
        override suspend fun savePlaylist(context: AuthenticatedRequestContext, command: SavePlaylistCommand): AccountWriteOutcome = error("Unexpected")
        override suspend fun unsavePlaylist(context: AuthenticatedRequestContext, canonicalPlaylist: RemoteCatalogRef): AccountWriteOutcome = error("Unexpected")
        override suspend fun addTracksToOwnedPlaylists(context: AuthenticatedRequestContext, destinationProviderListIds: List<String>,
            songs: List<AccountWriteSong>): AccountWriteMultiTargetResult = error("Unexpected")
        override suspend fun removeTracksFromOwnedPlaylists(context: AuthenticatedRequestContext, destinationProviderListIds: List<String>,
            songs: List<RemoteCatalogRef>): AccountWriteMultiTargetResult = error("Unexpected")
    }
}
