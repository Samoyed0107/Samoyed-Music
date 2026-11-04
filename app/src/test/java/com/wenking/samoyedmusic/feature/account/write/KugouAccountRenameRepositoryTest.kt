package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountPlaylistRenameSnapshot
import com.wenking.samoyedmusic.feature.account.library.remote.KugouPlaylistModifyMetadata
import com.wenking.samoyedmusic.feature.account.library.remote.KugouPlaylistRenameReadRepository
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteRepository
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAccountRenameRepositoryTest {
    @Test
    fun renameOwnedRegular_usesOneMutation_andAuthoritativePostReadDeterminesSuccess() = runBlocking {
        val reads = FakeRenameReads(
            ArrayDeque(
                listOf(
                    snapshot(name = "Name A", totalVersion = 43),
                    snapshot(name = "Name B", totalVersion = 44),
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(
                requests,
                ArrayDeque(listOf(AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1}}}"""))),
            ),
            RenameOwnedPlaylistCommand("3003", "Name B"),
        )

        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "3003"), result)
        assertEquals(1, requests.size)
        assertEquals(ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT, requests.single().endpoint)
        assertEquals(2, reads.renameReadCount)
    }

    @Test
    fun renameSameName_isNoOpAndDoesNotAdvanceProviderMutation() = runBlocking {
        val reads = FakeRenameReads(ArrayDeque(listOf(snapshot(name = "Name A", totalVersion = 43))))
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(requests),
            RenameOwnedPlaylistCommand("3003", "Name A"),
        )

        assertEquals(AccountWriteOutcome.NoOpAlreadySatisfied, result)
        assertTrue(requests.isEmpty())
        assertEquals(1, reads.renameReadCount)
    }

    @Test
    fun renameTransportLoss_neverRetries_andCanOnlySucceedFromReadback() = runBlocking {
        val committedReads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Name A", 43),
            snapshot("Name B", 44),
        )))
        val committedRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.Succeeded(providerListId = "3003"),
            KugouAccountWriteRepository(committedReads).renameOwnedPlaylist(
                context(committedRequests, throwsTransport = true),
                RenameOwnedPlaylistCommand("3003", "Name B"),
            ),
        )
        assertEquals(1, committedRequests.size)

        val unknownReads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Name A", 43),
            snapshot("Name A", 43),
        )))
        val unknownRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.Ambiguous,
            KugouAccountWriteRepository(unknownReads).renameOwnedPlaylist(
                context(unknownRequests, throwsTransport = true),
                RenameOwnedPlaylistCommand("3003", "Name B"),
            ),
        )
        assertEquals(1, unknownRequests.size)
    }

    @Test
    fun renameExplicitRejectWithConfirmedUnchangedState_isFailed_notRetried() = runBlocking {
        val reads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Name A", 43),
            snapshot("Name A", 43),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(
                requests,
                ArrayDeque(listOf(AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":0}}}"""))),
            ),
            RenameOwnedPlaylistCommand("3003", "Name B"),
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure), result)
        assertEquals(1, requests.size)
    }

    @Test
    fun renameAcceptedButPostReadStillShowsOldName_isAmbiguousAndNotRetried() = runBlocking {
        val reads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Name A", 43),
            snapshot("Name A", 43),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(
                requests,
                ArrayDeque(listOf(AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1}}}"""))),
            ),
            RenameOwnedPlaylistCommand("3003", "Name B"),
        )

        assertEquals(AccountWriteOutcome.Ambiguous, result)
        assertEquals(1, requests.size)
    }

    @Test
    fun renameUnknownAcknowledgementWithStableOldReadback_isAmbiguousAndNeverRetried() = runBlocking {
        val responses = listOf(
            AuthenticatedResponse(200, "{}"),
            AuthenticatedResponse(200, """{"status":1}"""),
            AuthenticatedResponse(200, "not-json"),
            AuthenticatedResponse(503, ""),
            AuthenticatedResponse(200, """{"status":[0]}"""),
            AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":[0]}}}"""),
            AuthenticatedResponse(200, """{"status":0.9}"""),
            AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":0.9}}}"""),
            AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":4294967296}}}"""),
            AuthenticatedResponse(503, """{"status":[0]}"""),
        )
        responses.forEach { response ->
            val reads = FakeRenameReads(ArrayDeque(listOf(
                snapshot("Name A", 43),
                snapshot("Name A", 43),
            )))
            val requests = mutableListOf<AuthenticatedRequest>()
            val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
                context(requests, ArrayDeque(listOf(response))),
                RenameOwnedPlaylistCommand("3003", "Name B"),
            )
            assertEquals(AccountWriteOutcome.Ambiguous, result)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun renameMalformedAcknowledgementStillSucceedsWhenAuthoritativeReadbackConfirmsTarget() = runBlocking {
        val reads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Name A", 43),
            snapshot("Name B", 44),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(
                requests,
                ArrayDeque(listOf(AuthenticatedResponse(200, """{"status":[0]}"""))),
            ),
            RenameOwnedPlaylistCommand("3003", "Name B"),
        )

        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "3003"), result)
        assertEquals(1, requests.size)
    }

    @Test
    fun renameUnknownAcknowledgementStillSucceedsWhenAuthoritativeReadbackConfirmsTarget() = runBlocking {
        val reads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Name A", 43),
            snapshot("Name B", 44),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, "{}")))),
            RenameOwnedPlaylistCommand("3003", "Name B"),
        )

        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "3003"), result)
        assertEquals(1, requests.size)
    }

    @Test
    fun renameUnknownAcknowledgementWithFailedReadback_isAmbiguous() = runBlocking {
        val reads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Name A", 43),
            AccountReadResult.Failure(AccountReadFailure.InvalidResponse),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, "{}")))),
            RenameOwnedPlaylistCommand("3003", "Name B"),
        )

        assertEquals(AccountWriteOutcome.Ambiguous, result)
        assertEquals(1, requests.size)
    }

    @Test
    fun renameIncompletePostRead_isAmbiguousAndNotRetried() = runBlocking {
        val reads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Name A", 43),
            AccountReadResult.Failure(AccountReadFailure.InvalidResponse),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(
                requests,
                ArrayDeque(listOf(AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1}}}"""))),
            ),
            RenameOwnedPlaylistCommand("3003", "Name B"),
        )

        assertEquals(AccountWriteOutcome.Ambiguous, result)
        assertEquals(1, requests.size)
    }

    @Test
    fun renameChangedNonTargetMetadata_isAmbiguousEvenWhenNameMatches() = runBlocking {
        val reads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Name A", 43, fingerprint = "preserve-A"),
            snapshot("Name B", 44, fingerprint = "preserve-B"),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(
                requests,
                ArrayDeque(listOf(AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1}}}"""))),
            ),
            RenameOwnedPlaylistCommand("3003", "Name B"),
        )
        assertEquals(AccountWriteOutcome.Ambiguous, result)
        assertEquals(1, requests.size)
    }

    @Test
    fun renameRejectsSavedSystemUnknownAndWrongBackendBeforeDispatch() = runBlocking {
        val cases = listOf(
            snapshot("Name A", 43, relationship = AccountPlaylistRelationship.Saved),
            snapshot("Name A", 43, systemKind = AccountPlaylistSystemKind.Favorites),
            snapshot("Name A", 43, relationship = AccountPlaylistRelationship.Unknown),
        )
        cases.forEach { value ->
            val reads = FakeRenameReads(ArrayDeque(listOf(value)))
            val requests = mutableListOf<AuthenticatedRequest>()
            val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
                context(requests),
                RenameOwnedPlaylistCommand("3003", "Name B"),
            )
            assertTrue(result is AccountWriteOutcome.Failed)
            assertTrue(requests.isEmpty())
        }

        val liteReads = FakeRenameReads(ArrayDeque(listOf(snapshot("Name A", 43))))
        val liteRequests = mutableListOf<AuthenticatedRequest>()
        val liteResult = KugouAccountWriteRepository(liteReads).renameOwnedPlaylist(
            context(liteRequests, namespace = KugouSessionNamespace.LITE),
            RenameOwnedPlaylistCommand("3003", "Name B"),
        )
        assertTrue(liteResult is AccountWriteOutcome.Failed)
        assertEquals(0, liteReads.renameReadCount)
        assertTrue(liteRequests.isEmpty())
    }

    @Test
    fun duplicateTitles_areResolvedOnlyByExactProviderListId() = runBlocking {
        val reads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Same Title", 43, duplicateTitlePeerId = "4004"),
            snapshot("Renamed", 44, duplicateTitlePeerId = "4004"),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(
                requests,
                ArrayDeque(listOf(AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1}}}"""))),
            ),
            RenameOwnedPlaylistCommand("3003", "Renamed"),
        )
        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "3003"), result)
        assertEquals(1, requests.size)
    }

    @Test
    fun restoreUsesSameIdNativeRename_onlyNeverDeleteOrRecreate() = runBlocking {
        val reads = FakeRenameReads(ArrayDeque(listOf(
            snapshot("Temporary", 44),
            snapshot("Original", 45),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).renameOwnedPlaylist(
            context(
                requests,
                ArrayDeque(listOf(AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1}}}"""))),
            ),
            RenameOwnedPlaylistCommand("3003", "Original"),
        )

        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "3003"), result)
        assertEquals(1, requests.size)
        assertEquals(ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT, requests.single().endpoint)
        assertTrue(requireNotNull(requests.single().body).contains("\"listid\":3003"))
    }

    private fun context(
        requests: MutableList<AuthenticatedRequest>,
        responses: ArrayDeque<AuthenticatedResponse> = ArrayDeque(),
        throwsTransport: Boolean = false,
        namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
    ) = AuthenticatedRequestContext(
        accountIdentity = IDENTITY,
        sessionGeneration = SessionGeneration(7, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { request ->
            requests += request
            if (throwsTransport) throw IOException("response lost")
            responses.removeFirstOrNull() ?: AuthenticatedResponse(500, "unused")
        },
        sessionNamespace = namespace,
    )

    private fun snapshot(
        name: String,
        totalVersion: Long,
        relationship: AccountPlaylistRelationship = AccountPlaylistRelationship.Owned,
        systemKind: AccountPlaylistSystemKind = AccountPlaylistSystemKind.Regular,
        fingerprint: String = "preserve-A",
        duplicateTitlePeerId: String? = null,
    ): AccountReadResult<KugouAccountPlaylistRenameSnapshot> {
        val row = AccountPlaylistMembership(
            providerListId = "3003",
            canonicalPlaylist = null,
            relationship = relationship,
            providerType = 0,
            providerListVersion = 4,
            title = name,
            description = "intro",
            artworkUrl = "pic",
            creator = null,
            providerPrivateFlag = 1,
            providerPublishFlag = 0,
            trackCount = 5,
            providerSort = 7,
            createdAt = null,
            updatedAt = null,
            systemKind = systemKind,
            providerDefaultFlag = 0,
            tags = listOf("经典"),
        )
        val peer = duplicateTitlePeerId?.let { id -> row.copy(providerListId = id) }
        val library = AccountLibrarySnapshot(
            accountIdentity = IDENTITY,
            sessionGeneration = SESSION,
            totalVersion = totalVersion,
            playlists = listOfNotNull(row, peer),
            favorites = null,
        )
        val metadata = linkedMapOf(
            "3003" to KugouPlaylistModifyMetadata(
                providerListId = "3003",
                providerType = 0,
                currentName = name,
                sort = 7,
                tags = "经典",
                intro = "intro",
                isPrivate = true,
                isMutual = false,
                preservationFingerprint = fingerprint,
            ),
        )
        duplicateTitlePeerId?.let { peerId ->
            metadata[peerId] = metadata.getValue("3003").copy(providerListId = peerId)
        }
        return AccountReadResult.Success(
            KugouAccountPlaylistRenameSnapshot(
                accountIdentity = IDENTITY,
                sessionGeneration = SESSION,
                sessionNamespace = KugouSessionNamespace.STANDARD,
                backend = KugouBackend.STANDARD,
                library = library,
                metadataByProviderListId = metadata,
            ),
        )
    }

    private class FakeRenameReads(
        private val renameReads: ArrayDeque<AccountReadResult<KugouAccountPlaylistRenameSnapshot>>,
    ) : AccountReadRepository, KugouPlaylistRenameReadRepository {
        var renameReadCount = 0
        override suspend fun readPlaylistsForRename(
            context: AuthenticatedRequestContext,
        ): AccountReadResult<KugouAccountPlaylistRenameSnapshot> {
            renameReadCount += 1
            return renameReads.removeFirst()
        }

        override suspend fun readPlaylists(
            context: AuthenticatedRequestContext,
        ): AccountReadResult<AccountLibrarySnapshot> = AccountReadResult.Failure(AccountReadFailure.InvalidResponse)

        override suspend fun readPlaylistMembership(
            context: AuthenticatedRequestContext,
            providerListId: String,
            providerType: Int,
        ): AccountReadResult<AccountPlaylistTrackSnapshot> =
            AccountReadResult.Failure(AccountReadFailure.InvalidResponse)
    }

    private companion object {
        val IDENTITY = AccountIdentity(AccountProvider.KUGOU, "provider-user-42")
        val SESSION = SessionGeneration(7)
    }
}
