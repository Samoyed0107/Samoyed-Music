package com.wenking.samoyedmusic.feature.account.albumcollect

import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.library.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LiteAlbumCollectionReadResolverTest {
    private val identity = AccountIdentity(AccountProvider.KUGOU, "42")
    private val generation = SessionGeneration(17, KugouSessionNamespace.LITE)
    private val context = AuthenticatedRequestContext(
        accountIdentity = identity, sessionGeneration = generation, provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { error("Offline Root fake must never use Provider transport") },
        sessionNamespace = KugouSessionNamespace.LITE,
    )
    private val candidate = LiteAlbumSource2Candidate(789, 3520, "专辑")
    private fun row(i: Int, source: Int = 2): AccountPlaylistMembership = AccountPlaylistMembership(
        providerListId = (9000 + i).toString(),
        canonicalPlaylist = null,
        relationship = AccountPlaylistRelationship.Saved,
        providerType = 1,
        providerListVersion = 1,
        title = "Album $i",
        description = null,
        artworkUrl = null,
        creator = AccountPlaylistCreatorIdentity("3520", "Singer", (789 + i - 1).toString(), null),
        providerPrivateFlag = 0,
        providerPublishFlag = 1,
        trackCount = 10,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = AccountPlaylistSystemKind.Regular,
        providerDefaultFlag = 0,
        tags = emptyList(),
        providerSource = source,
        savedResourceKind = AccountSavedResourceKind.Album,
    )
    private fun snapshot(rows: List<AccountPlaylistMembership>) =
        AccountLibrarySnapshot(identity, generation, 37, rows, null)

    private fun repository(rows: List<AccountPlaylistMembership>): AccountReadRepository =
        object : AccountReadRepository {
            override suspend fun readPlaylists(context: AuthenticatedRequestContext) =
                AccountReadResult.Success(snapshot(rows))
            override suspend fun readPlaylistMembership(
                context: AuthenticatedRequestContext, providerListId: String, providerType: Int,
            ): AccountReadResult<AccountPlaylistTrackSnapshot> = error("No membership read")
        }

    @Test fun completeEmptyRootAllowsFirstLiteAlbumAttempt() = runBlocking {
        assertEquals(
            AlbumRelationshipTruthValidation.Complete(emptyList()),
            validateAlbumRelationshipTruth(emptyList()),
        )
        assertEquals(
            LiteAlbumCollectionRelation.NotCollected,
            LiteAlbumCollectionReadResolver(repository(emptyList())).resolve(context, candidate),
        )
    }

    @Test fun moreThan100Source2RowsAreNotArbitrarilyRejected() = runBlocking {
        val rows = (1..125).map(::row)
        val truth = validateAlbumRelationshipTruth(rows) as AlbumRelationshipTruthValidation.Complete
        assertEquals(125, truth.albums.size)
        assertEquals(
            LiteAlbumCollectionRelation.Collected("9001"),
            LiteAlbumCollectionReadResolver(repository(rows)).resolve(context, candidate),
        )
    }

    @Test fun preciseIdentityAndClassificationPreventFalseAbsenceOrMisdelete() = runBlocking {
        val exact = row(1)
        assertEquals(
            LiteAlbumCollectionRelation.Collected("9001"),
            LiteAlbumCollectionReadResolver(repository(listOf(exact))).resolve(context, candidate),
        )
        assertEquals(
            LiteAlbumCollectionRelation.Unknown,
            LiteAlbumCollectionReadResolver(repository(listOf(exact, exact.copy(providerListId = "9011"))))
                .resolve(context, candidate),
        )
        assertEquals(
            LiteAlbumCollectionRelation.Unknown,
            LiteAlbumCollectionReadResolver(repository(listOf(exact.copy(providerSource = null))))
                .resolve(context, candidate),
        )
        assertEquals(
            LiteAlbumCollectionRelation.Unknown,
            LiteAlbumCollectionReadResolver(repository(listOf(exact.copy(
                creator = exact.creator?.copy(providerUserId = "123"),
            )))).resolve(context, candidate),
        )
        assertEquals(
            LiteAlbumCollectionRelation.NotCollected,
            LiteAlbumCollectionReadResolver(repository(listOf(row(2)))).resolve(context, candidate),
        )
    }
}
