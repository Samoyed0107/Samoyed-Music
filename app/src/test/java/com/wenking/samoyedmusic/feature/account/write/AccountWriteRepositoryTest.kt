package com.wenking.samoyedmusic.feature.account.write

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteRepository
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountWriteRepositoryTest {
    @Test
    fun favorite_resolvesDynamicFavorites_noOpsWhenPresent_andFailsClosedWhenFsortCannotBeAllocated() = runBlocking {
        val target = song("song-1")
        val favorite = playlistRow("favorites-77", AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)

        val already = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
            membershipReads = ArrayDeque(listOf(successMembership("favorites-77", membership(target, "file-1")))),
        )
        val noOpRequests = mutableListOf<AuthenticatedRequest>()
        val noOpResult = KugouAccountWriteRepository(already).favoriteSong(context(noOpRequests), writeSong("song-1"))
        assertEquals(AccountWriteOutcome.NoOpAlreadySatisfied, noOpResult)
        assertTrue(noOpRequests.isEmpty())

        val missing = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
            membershipReads = ArrayDeque(listOf(successMembership("favorites-77"))),
        )
        val addRequests = mutableListOf<AuthenticatedRequest>()
        val addResult = KugouAccountWriteRepository(missing).favoriteSong(
            context(addRequests),
            writeSong("song-1"),
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), addResult)
        assertTrue(addRequests.isEmpty())
    }

    @Test
    fun unfavorite_usesCurrentFileId_andFinalAbsenceIsSuccess() = runBlocking {
        val target = song("song-1")
        val favorite = playlistRow("favorites-current", AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)
        val absentReads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
            membershipReads = ArrayDeque(listOf(successMembership("favorites-current"))),
        )
        val absentRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.NoOpAlreadySatisfied,
            KugouAccountWriteRepository(absentReads).unfavoriteSong(context(absentRequests), target),
        )
        assertTrue(absentRequests.isEmpty())

        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
            membershipReads = ArrayDeque(listOf(
                successMembership("favorites-current", membership(target, "file-current")),
                successMembership("favorites-current"),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).unfavoriteSong(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            target,
        )

        assertTrue(result is AccountWriteOutcome.Succeeded)
        val removeBody = body(requests.single())
        assertEquals("file-current", removeBody["data"].asJsonArray[0].asJsonObject["fileid"].asString)
        assertEquals(favorite.providerListVersion, removeBody["list_ver"].asInt)
        assertEquals(favorite.providerType, removeBody["type"].asInt)
        assertEquals("/cloudlist.service/v5/delete_songs", requests.single().endpoint)
    }

    @Test
    fun unfavorite_duplicateCanonicalOccurrencesRemainConservativeAndEmitNoDelete() = runBlocking {
        val target = song("song-1")
        val favorite = playlistRow("favorites-current", AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
            membershipReads = ArrayDeque(listOf(successMembership(
                "favorites-current",
                membership(target, "file-a"),
                membership(target, "file-b"),
            ))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountWriteRepository(reads).unfavoriteSong(context(requests), target)

        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), result)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun favorite_missingRequiredProviderSongMetadataFailsClosedWithoutRequest() = runBlocking {
        val target = writeSong("song-1").copy(providerBitrate = null)
        val favorite = playlistRow("favorites-current", AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
            membershipReads = ArrayDeque(listOf(successMembership("favorites-current"))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountWriteRepository(reads).favoriteSong(context(requests), target)

        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), result)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun create_requiresNonZeroProviderListId_reconcilesExactId_andNeverUsesSameNameAsProof() = runBlocking {
        val created = playlistRow("created-55", AccountPlaylistRelationship.Owned, null)
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(listOf(created), null))))
        val requests = mutableListOf<AuthenticatedRequest>()
        val success = KugouAccountWriteRepository(reads).createPlaylist(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope(listId = "created-55"))))),
            CreatePlaylistCommand("Road", 0),
        )
        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "created-55"), success)

        val zero = KugouAccountWriteRepository(FakeReadRepository()).createPlaylist(
            context(mutableListOf(), ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope(listId = "0"))))),
            CreatePlaylistCommand("Road", 0),
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidResponse), zero)

        val missingId = KugouAccountWriteRepository(FakeReadRepository()).createPlaylist(
            context(mutableListOf(), ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            CreatePlaylistCommand("Road", 0),
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidResponse), missingId)

        val sameName = playlistRow("other-id", AccountPlaylistRelationship.Owned, null).copy(title = "Road")
        val ambiguousReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(listOf(sameName), null))))
        val ambiguousRequests = mutableListOf<AuthenticatedRequest>()
        val ambiguous = KugouAccountWriteRepository(ambiguousReads).createPlaylist(
            context(ambiguousRequests, throwsTransport = true),
            CreatePlaylistCommand("Road", 0),
        )
        assertEquals(AccountWriteOutcome.AmbiguousCreateOutcome, ambiguous)
        assertEquals(1, ambiguousRequests.size)
        assertEquals(1, ambiguousReads.playlistReadCount)
    }

    @Test
    fun delete_saveAndUnsave_useFreshRelationshipTruthAndKeepCanonicalIdDistinct() = runBlocking {
        val canonical = playlist("global-9")

        val deleteAbsent = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null))))
        val deleteRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.NoOpAlreadySatisfied,
            KugouAccountWriteRepository(deleteAbsent).deletePlaylist(context(deleteRequests), "missing"),
        )
        assertTrue(deleteRequests.isEmpty())

        val owned = playlistRow("owned-3", AccountPlaylistRelationship.Owned, null)
        val deleteReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(owned), null), successLibrary(emptyList(), null),
        )))
        val deleteWriteRequests = mutableListOf<AuthenticatedRequest>()
        assertTrue(KugouAccountWriteRepository(deleteReads).deletePlaylist(
            context(deleteWriteRequests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))), "owned-3",
        ) is AccountWriteOutcome.Succeeded)
        assertEquals(0, body(deleteWriteRequests.single())["type"].asInt)

        val saved = playlistRow("saved-local-8", AccountPlaylistRelationship.Saved, canonical)
        val saveAlready = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(listOf(saved), null))))
        val saveNoOpRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.NoOpAlreadySatisfied,
            KugouAccountWriteRepository(saveAlready).savePlaylist(
                context(saveNoOpRequests), SavePlaylistCommand(canonical, "Public", 0),
            ),
        )
        assertTrue(saveNoOpRequests.isEmpty())

        val saveReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(emptyList(), null), successLibrary(listOf(saved), null),
        )))
        val saveRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.Succeeded(providerListId = "saved-local-8"),
            KugouAccountWriteRepository(saveReads).savePlaylist(
                context(saveRequests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope(listId = "saved-local-8"))))),
                SavePlaylistCommand(canonical, "Public", 0),
            ),
        )
        assertEquals("global-9", body(saveRequests.single())["list_create_gid"].asString)
        assertEquals("saved-local-8", saved.providerListId)
        assertEquals("global-9", requireNotNull(saved.canonicalPlaylist).nativeId)

        val unsaveReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(saved), null), successLibrary(emptyList(), null),
        )))
        val unsaveRequests = mutableListOf<AuthenticatedRequest>()
        assertTrue(KugouAccountWriteRepository(unsaveReads).unsavePlaylist(
            context(unsaveRequests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))), canonical,
        ) is AccountWriteOutcome.Succeeded)
        assertEquals(1, body(unsaveRequests.single())["type"].asInt)
        assertEquals("saved-local-8", body(unsaveRequests.single())["listid"].asString)

        val unsaveAbsent = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null))))
        val unsaveAbsentRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.NoOpAlreadySatisfied,
            KugouAccountWriteRepository(unsaveAbsent).unsavePlaylist(context(unsaveAbsentRequests), canonical),
        )
        assertTrue(unsaveAbsentRequests.isEmpty())
    }

    @Test
    fun multiTrackAdd_withMissingSongsFailsClosedWithoutInventingFsortOrReusingRevision() = runBlocking {
        val owned = playlistRow("owned", AccountPlaylistRelationship.Owned, null)
        val songA = writeSong("a")
        val songB = writeSong("b")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(successMembership("owned"))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests),
            destinationProviderListIds = listOf("owned"),
            songs = listOf(songA, songB),
        )

        assertTrue(requests.isEmpty())
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
            result.targets.single().outcome,
        )
    }

    @Test
    fun multiTrackAdd_allPreSatisfiedIsNoOp_butAnyMissingSongRemainsFailClosed() = runBlocking {
        val owned = playlistRow("owned", AccountPlaylistRelationship.Owned, null)
        val songA = writeSong("a")
        val songB = writeSong("b")
        val both = arrayOf(
            membership(songA.canonicalSong, "fa"),
            membership(songB.canonicalSong, "fb"),
        )

        val alreadyReads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(successMembership("owned", *both))),
        )
        val alreadyRequests = mutableListOf<AuthenticatedRequest>()
        val already = KugouAccountWriteRepository(alreadyReads).addTracksToOwnedPlaylists(
            context(alreadyRequests), listOf("owned"), listOf(songA, songB),
        )
        assertEquals(AccountWriteOutcome.NoOpAlreadySatisfied, already.targets.single().outcome)
        assertTrue(alreadyRequests.isEmpty())

        val successReads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(successMembership("owned"))),
        )
        val successRequests = mutableListOf<AuthenticatedRequest>()
        val blocked = KugouAccountWriteRepository(successReads).addTracksToOwnedPlaylists(
            context(successRequests),
            listOf("owned"),
            listOf(songA, songB),
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), blocked.targets.single().outcome)
        assertTrue(successRequests.isEmpty())
    }

    @Test
    fun multiTrackAdd_preSatisfiedItemsDoNotCauseAWriteWhenAnotherSongNeedsUnknownFsort() = runBlocking {
        val owned = playlistRow("owned", AccountPlaylistRelationship.Owned, null)
        val songA = writeSong("a")
        val songB = writeSong("b")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(successMembership("owned", membership(songA.canonicalSong, "fa")))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests),
            listOf("owned"),
            listOf(songA, songB),
        )

        assertTrue(requests.isEmpty())
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), result.targets.single().outcome)
    }

    @Test
    fun multiTrackRemove_batchesCurrentFileIdsWithOneAuthoritativeRevision_andDerivesPartialFromReadback() = runBlocking {
        val owned = playlistRow("owned", AccountPlaylistRelationship.Owned, null)
        val songA = song("a")
        val songB = song("b")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(
                successMembership(
                    "owned",
                    membership(songA, "current-fa"),
                    membership(songB, "current-fb"),
                ),
                successMembership("owned", membership(songB, "replacement-fb")),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).removeTracksFromOwnedPlaylists(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            listOf("owned"),
            listOf(songA, songB),
        )

        assertEquals(1, requests.size)
        assertEquals(
            listOf("current-fa", "current-fb"),
            body(requests.single())["data"].asJsonArray.map { it.asJsonObject["fileid"].asString },
        )
        assertEquals(owned.providerListVersion, body(requests.single())["list_ver"].asInt)
        assertEquals(owned.providerType, body(requests.single())["type"].asInt)
        assertEquals("/cloudlist.service/v5/delete_songs", requests.single().endpoint)
        val outcome = result.targets.single().outcome as AccountWriteOutcome.Partial
        assertEquals(setOf(songA), outcome.satisfied)
        assertEquals(setOf(songB), outcome.unsatisfied)
    }

    @Test
    fun multiTargetAdd_isEvaluatedPerDestinationWithoutBlindWriteWhenFsortIsUnavailable() = runBlocking {
        val target = writeSong("a")
        val ownedA = playlistRow("a-list", AccountPlaylistRelationship.Owned, null)
        val ownedB = playlistRow("b-list", AccountPlaylistRelationship.Owned, null)
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(
                successLibrary(listOf(ownedA, ownedB), null),
                successLibrary(listOf(ownedA, ownedB), null),
            )),
            membershipReads = ArrayDeque(listOf(
                successMembership("a-list"),
                successMembership("b-list", membership(target.canonicalSong, "fb")),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests), listOf("a-list", "b-list"), listOf(target),
        )

        assertEquals(2, result.targets.size)
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), result.targets[0].outcome)
        assertEquals(AccountWriteOutcome.NoOpAlreadySatisfied, result.targets[1].outcome)
        assertTrue(requests.isEmpty())
    }

    private fun body(request: AuthenticatedRequest) = JsonParser.parseString(requireNotNull(request.body)).asJsonObject

    private fun context(
        requests: MutableList<AuthenticatedRequest>,
        responses: ArrayDeque<AuthenticatedResponse> = ArrayDeque(),
        throwsTransport: Boolean = false,
    ): AuthenticatedRequestContext = context(requests) { request ->
        if (throwsTransport) throw IOException("transport")
        responses.removeFirstOrNull() ?: AuthenticatedResponse(500, "unused")
    }

    private fun context(
        requests: MutableList<AuthenticatedRequest>,
        executor: suspend (AuthenticatedRequest) -> AuthenticatedResponse,
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "provider-user-42"),
        sessionGeneration = SessionGeneration(7),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { request -> requests += request; executor(request) },
    )

    private fun successEnvelope(listId: String? = null): String = buildString {
        append("{\"status\":1,\"code\":0")
        listId?.let { append(",\"listid\":\"").append(it).append("\"") }
        append("}")
    }

    private fun writeSong(id: String) = AccountWriteSong(
        canonicalSong = song(id),
        providerHash = "hash-$id",
        name = "Song $id",
        timelenMs = 210_000L,
        sizeBytes = 123_456L,
        providerBitrate = 320_000,
    )
    private fun song(id: String) = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id)
    private fun playlist(id: String) = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, id)

    private fun playlistRow(
        id: String,
        relationship: AccountPlaylistRelationship,
        canonical: RemoteCatalogRef?,
        systemKind: AccountPlaylistSystemKind = AccountPlaylistSystemKind.Regular,
    ) = AccountPlaylistMembership(
        providerListId = id,
        canonicalPlaylist = canonical,
        relationship = relationship,
        providerType = when (relationship) { AccountPlaylistRelationship.Owned -> 0; AccountPlaylistRelationship.Saved -> 1; else -> null },
        providerListVersion = 17,
        title = "List $id",
        description = null,
        artworkUrl = null,
        creator = null,
        providerPrivateFlag = null,
        providerPublishFlag = null,
        trackCount = 0,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = systemKind,
        providerDefaultFlag = if (systemKind == AccountPlaylistSystemKind.Favorites) 2 else 0,
        tags = emptyList(),
    )

    private fun successLibrary(playlists: List<AccountPlaylistMembership>, favorites: AccountPlaylistMembership?) =
        AccountReadResult.Success(AccountLibrarySnapshot(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "provider-user-42"),
            sessionGeneration = SessionGeneration(7),
            totalVersion = 1,
            playlists = playlists,
            favorites = favorites,
        ))

    private fun successMembership(providerListId: String, vararg items: AccountPlaylistTrackMembership) =
        AccountReadResult.Success(AccountPlaylistTrackSnapshot(providerListId, items.size, items.size, 0, items.toList()))

    private fun membership(song: RemoteCatalogRef, fileId: String?) =
        AccountPlaylistTrackMembership(song, fileId, null, null, 0)

    private class FakeReadRepository(
        val playlistReads: ArrayDeque<AccountReadResult<AccountLibrarySnapshot>> = ArrayDeque(),
        val membershipReads: ArrayDeque<AccountReadResult<AccountPlaylistTrackSnapshot>> = ArrayDeque(),
    ) : AccountReadRepository {
        var playlistReadCount: Int = 0
            private set

        override suspend fun readPlaylists(context: AuthenticatedRequestContext): AccountReadResult<AccountLibrarySnapshot> {
            playlistReadCount += 1
            return playlistReads.removeFirstOrNull() ?: AccountReadResult.Failure(AccountReadFailure.InvalidResponse)
        }

        override suspend fun readPlaylistMembership(
            context: AuthenticatedRequestContext,
            providerListId: String,
        ): AccountReadResult<AccountPlaylistTrackSnapshot> =
            membershipReads.removeFirstOrNull() ?: AccountReadResult.Failure(AccountReadFailure.InvalidResponse)
    }
}
