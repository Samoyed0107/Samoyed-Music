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
            validateAlbumRelationshipTruth(emptyList(), "789"),
        )
        assertEquals(
            LiteAlbumCollectionRelation.NotCollected,
            LiteAlbumCollectionReadResolver(repository(emptyList())).resolve(context, candidate),
        )
    }

    @Test fun explicitSourceThreeDoesNotHideCollectedOrAbsentAlbum() = runBlocking {
        val unrelated = row(3).copy(
            providerSource = 3,
            savedResourceKind = AccountSavedResourceKind.Unknown,
        )
        assertEquals(
            LiteAlbumCollectionRelation.Collected("9001"),
            LiteAlbumCollectionReadResolver(repository(listOf(row(1), unrelated))).resolve(context, candidate),
        )
        assertEquals(
            LiteAlbumCollectionRelation.NotCollected,
            LiteAlbumCollectionReadResolver(repository(listOf(unrelated))).resolve(context, candidate),
        )
    }

    @Test fun onlyProvenNonAlbumRowsAreExcludedAndAlbumUniquenessRemainsRequired() = runBlocking {
        val exact = row(1)
        val unsafeRoots = listOf(
            listOf(exact.copy(providerSource = null, savedResourceKind = AccountSavedResourceKind.Unknown)),
            listOf(exact.copy(providerListId = "0")),
            listOf(exact, exact.copy(providerListId = "9011")),
            listOf(exact, row(2).copy(providerListId = exact.providerListId)),
        )
        unsafeRoots.forEach { rows ->
            assertEquals(
                LiteAlbumCollectionRelation.Unknown,
                LiteAlbumCollectionReadResolver(repository(rows)).resolve(context, candidate),
            )
        }
    }

    @Test fun unrelatedUnclassifiedAndMalformedSavedRowsNeverHideThisAlbum() = runBlocking {
        val unrelated = listOf(
            row(2).copy(providerSource = null, savedResourceKind = AccountSavedResourceKind.Unknown),
            row(3).copy(creator = null),
            row(4).copy(providerListId = "0"),
            row(5).copy(providerSource = 4, savedResourceKind = AccountSavedResourceKind.Unknown),
            row(6).copy(providerSource = 1, savedResourceKind = AccountSavedResourceKind.Playlist,
                creator = AccountPlaylistCreatorIdentity(null, null, "789", null)),
        )
        assertEquals(LiteAlbumCollectionRelation.Collected("9001"),
            LiteAlbumCollectionReadResolver(repository(unrelated + row(1))).resolve(context, candidate))
        assertEquals(LiteAlbumCollectionRelation.NotCollected,
            LiteAlbumCollectionReadResolver(repository(unrelated)).resolve(context, candidate))
        assertEquals(LiteAlbumCollectionRelation.Collected("9001"),
            LiteAlbumCollectionReadResolver(repository(listOf(row(1)))).resolve(context, candidate.copy(creatorAuthorId = null)))
    }

    @Test fun moreThan100Source2RowsAreNotArbitrarilyRejected() = runBlocking {
        val rows = (1..125).map(::row)
        val truth = validateAlbumRelationshipTruth(rows, "789") as AlbumRelationshipTruthValidation.Complete
        assertEquals(1, truth.albums.size)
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
