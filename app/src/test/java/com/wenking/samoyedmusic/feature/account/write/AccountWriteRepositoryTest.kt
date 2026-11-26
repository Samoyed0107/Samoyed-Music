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
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_CREATE_OWNED_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_SAVE_PLAYLIST_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNSAVE_PLAYLIST_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_DELETE_SONGS_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_ADD_SONGS_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteProviderGate
import com.wenking.samoyedmusic.feature.account.auth.MutationAdmission
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteRepository
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountWriteRepositoryTest {
    @Test
    fun albumAckMembershipNeverAuthorizesOtherAccountSessionBackendOrTarget() = runBlocking {
        val album = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "789")
        for (change in 0..3) {
            val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null))))
            val requests = mutableListOf<AuthenticatedRequest>()
            val ctx = context(requests, executor = {
                AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1,"listid":9001}}}""")
            })
            val repo = KugouAccountWriteRepository(reads)
            assertEquals(AccountWriteOutcome.Succeeded("9001"), repo.collectAlbum(ctx, CollectAlbumCommand(album, "Album", 3520)))
            val changed = when (change) {
                0 -> ctx.copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "other"))
                1 -> ctx.copy(sessionGeneration = SessionGeneration(99, KugouSessionNamespace.STANDARD))
                2 -> ctx.copy(sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE), sessionNamespace = KugouSessionNamespace.LITE)
                else -> ctx
            }
            val target = if (change == 3) album.copy(nativeId = "790") else album
            assertTrue(repo.uncollectAlbum(changed, target, "9001") is AccountWriteOutcome.Failed)
            assertEquals(1, requests.size)
            assertEquals(2, reads.playlistReadCount)
        }
    }

    @Test
    fun albumAckMembershipCanBeCancelledBeforeRootCatchesUpOnBothBackends() = runBlocking {
        for (lite in listOf(false, true)) {
            val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
                if (lite) liteSuccessLibrary(emptyList(), null) else successLibrary(emptyList(), null))))
            val requests = mutableListOf<AuthenticatedRequest>()
            val responses = ArrayDeque(listOf(
                AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1,"listid":9001}}}"""),
                AuthenticatedResponse(200, """{"status":1,"code":0}""")))
            val ctx = if (lite) liteContext(requests, responses) else context(requests, executor = { responses.removeFirst() })
            val repo = KugouAccountWriteRepository(reads)
            val album = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "789")
            val collected = if (lite) repo.collectLiteAlbum(ctx,
                com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate(789, 3520, "Album"),
                MutationAdmission.Always) else repo.collectAlbum(ctx, CollectAlbumCommand(album, "Album", 3520))
            assertEquals(AccountWriteOutcome.Succeeded("9001"), collected)
            assertEquals(AccountWriteOutcome.Succeeded(), repo.uncollectAlbum(ctx, album, "9001"))
            assertEquals(2, requests.size)
            assertEquals(9001, body(requests.last())["listid"].asInt)
            assertEquals(if (lite) 0 else 1, reads.playlistReadCount)
        }
    }

    @Test
    fun albumOuterSuccessWithoutResourceCodeOrIdentityIsUnknown() = runBlocking {
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null))))
        val requests = mutableListOf<AuthenticatedRequest>()
        assertEquals(AccountWriteOutcome.Ambiguous, KugouAccountWriteRepository(reads).collectAlbum(
            context(requests, executor = { AuthenticatedResponse(200, """{"status":1,"error_code":0}""") }),
            CollectAlbumCommand(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "789"), "Album", 3520)))
        assertEquals(1, requests.size)
    }

    @Test
    fun albumNativeAckSucceedsWithoutPostRootOrOptionalCounters() = runBlocking {
        val standardReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null))))
        val standardRequests = mutableListOf<AuthenticatedRequest>()
        val nativeAck = """{"status":1,"data":{"info":{"code":1,"listid":9001}}}"""
        val album = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "789")
        assertEquals(AccountWriteOutcome.Succeeded("9001"), KugouAccountWriteRepository(standardReads).collectAlbum(
            context(standardRequests, executor = { AuthenticatedResponse(200, nativeAck) }),
            CollectAlbumCommand(album, "Album", 3520)))
        assertEquals(1, standardReads.playlistReadCount)
        assertEquals(1, standardRequests.size)
        val liteReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(liteSuccessLibrary(emptyList(), null))))
        val liteRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(AccountWriteOutcome.Succeeded("9001"), KugouAccountWriteRepository(liteReads).collectLiteAlbum(
            liteContext(liteRequests, ArrayDeque(listOf(AuthenticatedResponse(200, nativeAck)))),
            com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate(789, 3520, "Album"),
            MutationAdmission.Always))
        assertEquals(0, liteReads.playlistReadCount)
        assertEquals(1, liteRequests.size)
    }

    @Test fun successfulSaveAckConflictingWithKnownAlbumMembershipRemainsAmbiguous() = runBlocking {
        for (lite in listOf(false, true)) {
            val album = playlistRow("9001", AccountPlaylistRelationship.Saved, null).copy(
                providerSource = 2, savedResourceKind = AccountSavedResourceKind.Album)
            val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
                if (lite) liteSuccessLibrary(listOf(album), null) else successLibrary(listOf(album), null))))
            val requests = mutableListOf<AuthenticatedRequest>()
            val replies = ArrayDeque(listOf(AuthenticatedResponse(200,
                """{"status":1,"code":0,"data":{"info":{"code":1,"listid":9001}}}""")))
            val auth = if (lite) liteContext(requests, replies) else context(requests, replies)
            val result = KugouAccountWriteRepository(reads).savePlaylist(auth,
                SavePlaylistCommand(playlist("1234"), "Public", 0,
                    if (lite) LitePlaylistSourceIdentity("99", "1234") else null))
            assertEquals(AccountWriteOutcome.Ambiguous, result)
            assertEquals(1, requests.size)
            assertEquals(1, reads.playlistReadCount)
        }
    }

    @Test fun acknowledgedUnsaveRejectsWrongTargetSessionBackendAndMembership() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val auth = context(requests)
        val canonical = playlist("collection_3_99_1234_0")
        val scope = AccountWriteOperationScope(auth.accountIdentity, auth.sessionGeneration,
            auth.sessionNamespace, 1, "playlist_save", "playlist:" + canonical.nativeId)
        val saved = AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded("9001")), scope)
        val invalid = listOf(saved.copy(operationScope = scope.copy(targetKey = "playlist:other")),
            saved.copy(operationScope = scope.copy(sessionGeneration = SessionGeneration(99))),
            saved.copy(operationScope = scope.copy(namespace = KugouSessionNamespace.LITE)),
            saved.copy(result = AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded())),
            saved.copy(operationScope = scope.copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "other"))))
        for (proof in invalid) {
            assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
                KugouAccountWriteRepository(FakeReadRepository()).unsaveAcknowledgedPlaylist(
                    auth, canonical, null, proof, MutationAdmission.Always))
        }
        val wrongPlaylist = playlistRow("9001", AccountPlaylistRelationship.Saved, null).copy(
            creator = AccountPlaylistCreatorIdentity("98", null, "9999", "collection_3_98_9999_0"))
        for (row in listOf(wrongPlaylist, wrongPlaylist.copy(creator =
            AccountPlaylistCreatorIdentity("98", null, "9999", null)), wrongPlaylist.copy(providerSource = 2,
            savedResourceKind = AccountSavedResourceKind.Album))) {
            assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
                KugouAccountWriteRepository(FakeReadRepository(playlistReads = ArrayDeque(listOf(
                    successLibrary(listOf(row), null))))).unsaveAcknowledgedPlaylist(
                    auth, canonical, null, saved, MutationAdmission.Always))
        }
        assertTrue(requests.isEmpty())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun saveThenExplicitUnsaveUsesAckMembershipBeforeRootSyncOnBothBackends() {
        for (lite in listOf(false, true)) {
            val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
                if (lite) liteSuccessLibrary(emptyList(), null, 8) else successLibrary(emptyList(), null, 8),
                if (lite) liteSuccessLibrary(emptyList(), null, 8) else successLibrary(emptyList(), null, 8),
                if (lite) liteSuccessLibrary(emptyList(), null, 9) else successLibrary(emptyList(), null, 9))))
            val requests = mutableListOf<AuthenticatedRequest>()
            val replies = ArrayDeque(listOf(
                AuthenticatedResponse(200, """{"status":1,"code":0,"data":{"info":{"code":1,"listid":9001}}}"""),
                AuthenticatedResponse(200, """{"status":1,"code":0,"data":{"userid":42,"total_ver":9,"pre_total_ver":8,"list_count":0}}""")))
            val auth = if (lite) liteContext(requests, replies) else context(requests, replies)
            val scope = kotlinx.coroutines.test.TestScope(kotlinx.coroutines.test.StandardTestDispatcher())
            val owner = AccountWriteStateOwner(KugouAccountWriteRepository(reads), { auth }, scope)
            val source = LitePlaylistSourceIdentity("99", "1234")
            val canonical = playlist("1234")
            owner.savePlaylist(auth, SavePlaylistCommand(canonical, "Public", 0, if (lite) source else null))
            scope.testScheduler.advanceUntilIdle()
            assertTrue(owner.state is AccountWriteState.Succeeded)
            if (lite) owner.unsaveLitePlaylist(auth, source) else owner.unsavePlaylist(auth, canonical)
            scope.testScheduler.advanceUntilIdle()
            assertEquals(2, requests.size)
            assertEquals(9001, body(requests.last())["listid"].asInt)
            assertTrue(owner.state is AccountWriteState.Succeeded)
        }
    }

    @Test fun liteSaveNativeAckDoesNotRequireOptionalRevisionMetadata() = runBlocking {
        val source = LitePlaylistSourceIdentity("99", "1234")
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(liteSuccessLibrary(emptyList(), null))))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).savePlaylist(
            liteContext(requests, ArrayDeque(listOf(AuthenticatedResponse(200,
                """{"status":1,"data":{"info":{"code":1,"listid":9001}}}""")))),
            SavePlaylistCommand(playlist("1234"), "Public", 0, source))
        assertEquals(AccountWriteOutcome.Succeeded("9001"), result)
        assertEquals(1, requests.size)
        assertEquals(1, reads.playlistReadCount)
    }

    @Test fun liteUnsaveMatchesSourcePairWhenOptionalGidIsAbsent() = runBlocking {
        val source = LitePlaylistSourceIdentity("99", "1234", "collection_3_99_1234_0")
        val saved = playlistRow("9001", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 1, savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = AccountPlaylistCreatorIdentity("99", null, "1234", null))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(FakeReadRepository(playlistReads = ArrayDeque(listOf(
            liteSuccessLibrary(listOf(saved), null, 8), liteSuccessLibrary(emptyList(), null, 9)))))
            .unsaveLitePlaylist(liteContext(requests, ArrayDeque(listOf(AuthenticatedResponse(200,
                """{"status":1,"data":{"userid":42,"total_ver":9,"pre_total_ver":8,"list_count":0}}""")))),
                source, MutationAdmission.Always)
        assertEquals(AccountWriteOutcome.Succeeded(), result)
        assertEquals(9001, body(requests.single())["listid"].asInt)
    }

    private fun nonAlbumSourceThree() = playlistRow("9888", AccountPlaylistRelationship.Saved, null).copy(
        providerSource = 3,
        providerType = 1,
        savedResourceKind = AccountSavedResourceKind.Unknown,
        creator = AccountPlaylistCreatorIdentity("3520", "Creator", "888", null),
    )

    @Test fun standardSaveWithoutAckIdUsesOnlyExactRootRelationshipAndNeverReplaysPost() = runBlocking {
        val source = playlist("collection_3_99_1234_0")
        val saved = playlistRow("9001", AccountPlaylistRelationship.Saved, playlist("saved-copy")).copy(
            providerSource = 1, savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = AccountPlaylistCreatorIdentity("99", null, "1234", source.nativeId))
        for (rows in listOf(emptyList(), listOf(saved), listOf(saved.copy(
            creator = AccountPlaylistCreatorIdentity("99", null, "1235", "collection_3_99_1235_0"))))) {
            val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
                successLibrary(emptyList(), null, totalVersion = 8),
                successLibrary(rows, null, totalVersion = 8))))
            val requests = mutableListOf<AuthenticatedRequest>()
            val outcome = KugouAccountWriteRepository(reads).savePlaylist(context(requests,
                ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
                SavePlaylistCommand(source, "Public", 0))
            assertEquals(if (rows == listOf(saved)) AccountWriteOutcome.Succeeded("9001")
                else AccountWriteOutcome.Ambiguous, outcome)
            assertEquals(1, requests.size)
            assertEquals(2, reads.playlistReadCount)
        }
    }

    @Test fun litePlaylistExactAssignedRelationDoesNotRequireGlobalVersionGrowth() = runBlocking {
        val source = LitePlaylistSourceIdentity("99", "1234", "collection_3_99_1234_0")
        val saved = playlistRow("9001", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 1, savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = AccountPlaylistCreatorIdentity("99", null, "0", source.sourceGlobalId))
        for (delayed in listOf(false, true)) {
            val reads = FakeReadRepository(playlistReads = ArrayDeque(buildList {
                add(liteSuccessLibrary(emptyList(), null, totalVersion = 8))
                if (delayed) add(liteSuccessLibrary(emptyList(), null, totalVersion = 8))
                add(liteSuccessLibrary(listOf(saved), null, totalVersion = 8))
            }))
            val requests = mutableListOf<AuthenticatedRequest>()
            val outcome = KugouAccountWriteRepository(reads,
                liteProviderGate = LiteAccountCollectionWriteProviderGate(
                    releaseAcceptedContracts = setOf(LITE_V4_SAVE_PLAYLIST_CONTRACT)))
                .savePlaylist(liteContext(requests, ArrayDeque(listOf(AuthenticatedResponse(200,
                    """{"status":1,"data":{"userid":42,"total_ver":8,"pre_total_ver":8,"list_count":1,"info":{"code":1,"listid":9001,"list_ver":1}}}""")))),
                    SavePlaylistCommand(playlist(source.sourceGlobalId!!), "Public", 0, source))
            assertEquals(AccountWriteOutcome.Succeeded("9001"), outcome)
            assertEquals(1, requests.size)
            assertEquals(1, reads.playlistReadCount)
            assertEquals(0, body(requests.single())["list_create_listid"].asInt)
        }
    }

    @Test fun litePlaylistSuccessAckDoesNotWaitForRootProjectionWithOnePost() = runBlocking {
        val source = LitePlaylistSourceIdentity("99", "1234", "collection_3_99_1234_0")
        val exact = playlistRow("9001", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 1, savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = AccountPlaylistCreatorIdentity("99", null, "1234", source.sourceGlobalId))
        val cases = listOf(emptyList(), listOf(exact.copy(providerListId = "9002")),
            listOf(exact.copy(creator = AccountPlaylistCreatorIdentity("98", null, "1234", source.sourceGlobalId))),
            listOf(exact.copy(providerSource = 2, savedResourceKind = AccountSavedResourceKind.Album)),
            listOf(exact, exact.copy(providerListId = "9002")))
        for (rows in cases) {
            val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
                liteSuccessLibrary(emptyList(), null, totalVersion = 8),
                liteSuccessLibrary(rows, null, totalVersion = 8),
                liteSuccessLibrary(rows, null, totalVersion = 8),
                liteSuccessLibrary(rows, null, totalVersion = 8))))
            val requests = mutableListOf<AuthenticatedRequest>()
            val outcome = KugouAccountWriteRepository(reads,
                liteProviderGate = LiteAccountCollectionWriteProviderGate(
                    releaseAcceptedContracts = setOf(LITE_V4_SAVE_PLAYLIST_CONTRACT)))
                .savePlaylist(liteContext(requests, ArrayDeque(listOf(AuthenticatedResponse(200,
                    """{"status":1,"data":{"userid":42,"total_ver":9,"pre_total_ver":8,"list_count":1,"info":{"code":1,"listid":9001,"list_ver":1}}}""")))),
                    SavePlaylistCommand(playlist(source.sourceGlobalId!!), "Public", 0, source))
            assertEquals(AccountWriteOutcome.Succeeded("9001"), outcome)
            assertEquals(1, requests.size)
            assertEquals(1, reads.playlistReadCount)
        }
    }

    @Test
    fun liteCreate_requiresStrictAckAndExactAssignedOwnedReadback() = runBlocking {
        val created = playlistRow("43", AccountPlaylistRelationship.Owned, null).copy(
            providerSource = 1,
            providerType = 0,
        )
        val acceptedReads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(
                liteSuccessLibrary(emptyList(), null, totalVersion = 3154L),
                liteSuccessLibrary(listOf(created), null, totalVersion = 3155L),
            )),
        )
        val acceptedRequests = mutableListOf<AuthenticatedRequest>()
        val accepted = KugouAccountWriteRepository(
            readRepository = acceptedReads,
            liteProviderGate = LiteAccountCollectionWriteProviderGate(
                releaseAcceptedContracts = setOf(LITE_V4_CREATE_OWNED_CONTRACT),
            ),
        ).createPlaylist(
            liteContext(
                acceptedRequests,
                ArrayDeque(listOf(AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"total_ver":3155,"pre_total_ver":3154,"list_count":1,"info":{"code":1,"listid":43,"list_ver":1}}}""",
                ))),
            ),
            CreatePlaylistCommand("Owned", providerPrivateFlag = 0),
        )

        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "43"), accepted)
        assertEquals(1, acceptedRequests.size)
        assertEquals("/cloudlist.service/v4/add_list", acceptedRequests.single().endpoint)
        assertEquals(3154L, body(acceptedRequests.single())["total_ver"].asLong)

        val changedDespiteUnknownAck = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(
                liteSuccessLibrary(emptyList(), null, totalVersion = 3154L),
                liteSuccessLibrary(listOf(created), null, totalVersion = 3155L),
            )),
        )
        val unknownRequests = mutableListOf<AuthenticatedRequest>()
        val unknown = KugouAccountWriteRepository(
            readRepository = changedDespiteUnknownAck,
            liteProviderGate = LiteAccountCollectionWriteProviderGate(
                releaseAcceptedContracts = setOf(LITE_V4_CREATE_OWNED_CONTRACT),
            ),
        ).createPlaylist(
            liteContext(
                unknownRequests,
                ArrayDeque(listOf(AuthenticatedResponse(200, "{}"))),
            ),
            CreatePlaylistCommand("Owned", providerPrivateFlag = 0),
        )
        assertEquals(AccountWriteOutcome.AmbiguousCreateOutcome, unknown)
        assertEquals(1, unknownRequests.size)
    }

    @Test
    fun liteAlbumFirstCollect_usesV4AndExactProviderReadback_noExistingAlbumAnchor() = runBlocking {
        val source = com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate(789, 3520, "Album")
        val saved = playlistRow("9001", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 2, providerType = 1,
            savedResourceKind = AccountSavedResourceKind.Album,
            creator = AccountPlaylistCreatorIdentity("3520", "Singer", "789", null),
        )
        val gate = LiteAccountCollectionWriteProviderGate(
            releaseAcceptedContracts = setOf(
                com.wenking.samoyedmusic.feature.account.auth.LITE_V4_COLLECT_ALBUM_CONTRACT,
                com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNCOLLECT_ALBUM_CONTRACT,
            ),
        )
        val read = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            liteSuccessLibrary(listOf(nonAlbumSourceThree()), null, totalVersion = 8),
            liteSuccessLibrary(listOf(saved, nonAlbumSourceThree()), null, totalVersion = 9),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(readRepository = read, liteProviderGate = gate)
            .collectLiteAlbum(liteContext(requests, ArrayDeque(listOf(AuthenticatedResponse(
                200,
                """{"status":1,"data":{"userid":42,"total_ver":9,"pre_total_ver":8,"list_count":1,"info":{"code":1,"listid":9001,"list_ver":1}}}""",
            )))), source, MutationAdmission.Always)
        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "9001"), result)
        assertEquals(0, read.playlistReadCount)
        assertEquals(1, requests.size)
        assertEquals("/cloudlist.service/v4/add_list", requests.single().endpoint)
        assertEquals(0, body(requests.single())["total_ver"].asInt)
        assertEquals(2, body(requests.single())["source"].asInt)
        assertEquals(789, body(requests.single())["list_create_listid"].asInt)
        assertEquals(3520, body(requests.single())["list_create_userid"].asInt)

        val uncertainRequests = mutableListOf<AuthenticatedRequest>()
        val uncertain = KugouAccountWriteRepository(
            readRepository = FakeReadRepository(playlistReads = ArrayDeque(listOf(
                liteSuccessLibrary(listOf(nonAlbumSourceThree()), null, totalVersion = 8),
                liteSuccessLibrary(listOf(saved, nonAlbumSourceThree()), null, totalVersion = 9),
            ))), liteProviderGate = gate,
        ).collectLiteAlbum(
            liteContext(uncertainRequests, ArrayDeque(listOf(AuthenticatedResponse(200, "{}")))),
            source, MutationAdmission.Always,
        )
        assertEquals(AccountWriteOutcome.Ambiguous, uncertain)
        assertEquals(1, uncertainRequests.size)
    }

    @Test
    fun liteGidSaveSuccessDoesNotReadOrRetryUnavailablePostRoot() = runBlocking {
        val source = LitePlaylistSourceIdentity(
            creatorUserId = "99",
            sourceListId = "1234",
            sourceGlobalId = "collection_3_99_1234_0",
        )
        val saved = playlistRow("9001", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 1,
            providerType = 1,
            savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = AccountPlaylistCreatorIdentity(
                providerUserId = "99",
                displayName = "Creator",
                providerListId = "1234",
                providerGid = "collection_3_99_1234_0",
            ),
        )
        val read = FakeReadRepository(
            playlistReads = ArrayDeque(
                listOf(
                    liteSuccessLibrary(emptyList(), null, totalVersion = 8),
                    AccountReadResult.Failure(AccountReadFailure.Transport),
                    liteSuccessLibrary(listOf(saved), null, totalVersion = 9),
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"total_ver":9,"pre_total_ver":8,"list_count":1,"info":{"code":1,"listid":9001,"list_ver":1}}}""",
                ),
            ),
        )
        val result = KugouAccountWriteRepository(
            readRepository = read,
            liteProviderGate = LiteAccountCollectionWriteProviderGate(
                releaseAcceptedContracts = setOf(LITE_V4_SAVE_PLAYLIST_CONTRACT),
            ),
        ).savePlaylist(
            liteContext(requests, responses),
            SavePlaylistCommand(
                canonicalPlaylist = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Playlist,
                    "remote-playlist",
                ),
                name = "Remote",
                providerPrivateFlag = 0,
                liteSourceIdentity = source,
            ),
            MutationAdmission.Always,
        )

        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "9001"), result)
        assertEquals(1, read.playlistReadCount)
        assertEquals(1, requests.size)
        assertEquals("/cloudlist.service/v4/add_list", requests.single().endpoint)
        assertEquals("collection_3_99_1234_0", body(requests.single())["list_create_gid"].asString)
    }

    @Test
    fun liteAlbumV3Uncollect_requiresExactServerAllocatedMembership() = runBlocking {
        val album = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "789")
        val saved = playlistRow("9001", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 2, providerType = 1,
            savedResourceKind = AccountSavedResourceKind.Album,
            creator = AccountPlaylistCreatorIdentity("3520", "Singer", "789", null),
        )
        val gate = LiteAccountCollectionWriteProviderGate(
            releaseAcceptedContracts = setOf(
                com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNCOLLECT_ALBUM_CONTRACT,
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(
            readRepository = FakeReadRepository(playlistReads = ArrayDeque(listOf(
                liteSuccessLibrary(listOf(saved, nonAlbumSourceThree()), null, totalVersion = 9),
                liteSuccessLibrary(listOf(nonAlbumSourceThree()), null, totalVersion = 10),
            ))), liteProviderGate = gate,
        ).uncollectAlbum(
            liteContext(requests, ArrayDeque(listOf(AuthenticatedResponse(
                200, """{"status":1,"data":{"userid":42,"total_ver":10,"pre_total_ver":9,"list_count":0}}""",
            )))), album, "9001", MutationAdmission.Always,
        )
        assertEquals(AccountWriteOutcome.Succeeded(), result)
        assertEquals(1, requests.size)
        assertEquals("/cloudlist.service/v3/delete_list", requests.single().endpoint)
        assertEquals(9001, body(requests.single())["listid"].asInt)
        assertEquals(1, body(requests.single())["type"].asInt)
        assertEquals(0, body(requests.single())["total_ver"].asInt)

        val wrongRequests = mutableListOf<AuthenticatedRequest>()
        val wrong = KugouAccountWriteRepository(
            readRepository = FakeReadRepository(playlistReads = ArrayDeque(listOf(
                liteSuccessLibrary(listOf(saved, nonAlbumSourceThree()), null, totalVersion = 9),
            ))), liteProviderGate = gate,
        ).uncollectAlbum(liteContext(wrongRequests), album, "789", MutationAdmission.Always)
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), wrong)
        assertTrue(wrongRequests.isEmpty())
    }

    @Test
    fun liteAlbumRevokedAdmissionNeverDispatchesProviderMutation() = runBlocking {
        val source = com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate(789, 3520, "Album")
        val gate = LiteAccountCollectionWriteProviderGate(
            releaseAcceptedContracts = setOf(com.wenking.samoyedmusic.feature.account.auth.LITE_V4_COLLECT_ALBUM_CONTRACT),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val outcome = KugouAccountWriteRepository(
            readRepository = FakeReadRepository(playlistReads = ArrayDeque(listOf(
                liteSuccessLibrary(emptyList(), null, totalVersion = 9),
            ))), liteProviderGate = gate,
        ).collectLiteAlbum(
            liteContext(requests), source, MutationAdmission { _ -> false },
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession), outcome)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun liteSavedUnsave_usesExactMembershipIdWithoutCanonicalPlaylist_andMissingOrDuplicateFailClosed() = runBlocking {
        val saved = playlistRow("9009", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 1,
            providerType = 1,
            savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = AccountPlaylistCreatorIdentity("99", "Creator", null, "collection_0_99_1234_0"),
        )
        val uiPresentation = AccountLibraryPresentationState.from(
            AccountLibraryState.Content(
                snapshot = AccountLibrarySnapshot(
                    accountIdentity = AccountIdentity(AccountProvider.KUGOU, "provider-user-42"),
                    sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE),
                    totalVersion = 30L,
                    playlists = listOf(saved),
                    favorites = null,
                ),
                memberships = emptyMap(),
            ),
        ) as AccountLibraryPresentationState.Content
        val uiAction = accountRoutePlaylistWriteAction(
            uiPresentation.playlist("9009")!!,
            authenticated = true,
            writePending = false,
        )
        val source = (uiAction as AccountRoutePlaylistWriteAction.UnsaveSaved).liteSourceIdentity!!
        assertEquals(LitePlaylistSourceIdentity("99", "1234", "collection_0_99_1234_0"), source)
        val gate = LiteAccountCollectionWriteProviderGate(
            releaseAcceptedContracts = setOf(LITE_V3_UNSAVE_PLAYLIST_CONTRACT),
        )
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            liteSuccessLibrary(listOf(saved), null, totalVersion = 31L),
            liteSuccessLibrary(emptyList(), null, totalVersion = 32L),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val outcome = KugouAccountWriteRepository(readRepository = reads, liteProviderGate = gate)
            .unsaveLitePlaylist(
                liteContext(requests, ArrayDeque(listOf(AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"total_ver":32,"pre_total_ver":31,"list_count":0}}""",
                )))),
                source,
                MutationAdmission.Always,
            )
        assertEquals(AccountWriteOutcome.Succeeded(), outcome)
        assertEquals(1, requests.size)
        assertEquals("/cloudlist.service/v3/delete_list", requests.single().endpoint)
        val payload = body(requests.single())
        assertEquals(9009, payload["listid"].asInt)
        assertEquals(1, payload["type"].asInt)
        assertEquals(31, payload["total_ver"].asInt)

        for (rows in listOf(
            emptyList(),
            listOf(saved, saved.copy(providerListId = "9010")),
            listOf(saved.copy(relationship = AccountPlaylistRelationship.Owned, providerType = 0)),
            listOf(saved.copy(
                creator = AccountPlaylistCreatorIdentity("99", "Creator", "9999", "collection_0_99_1234_0"),
            )),
        )) {
            val rejectedRequests = mutableListOf<AuthenticatedRequest>()
            val rejected = KugouAccountWriteRepository(
                readRepository = FakeReadRepository(playlistReads = ArrayDeque(listOf(
                    liteSuccessLibrary(rows, null, totalVersion = 31L),
                ))),
                liteProviderGate = gate,
            ).unsaveLitePlaylist(liteContext(rejectedRequests), source, MutationAdmission.Always)
            assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), rejected)
            assertTrue(rejectedRequests.isEmpty())
        }
    }

    @Test
    fun liteFavoriteWithoutDynamicFavoritesDestination_failsClosedBeforeDispatch() = runBlocking {
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(liteSuccessLibrary(emptyList(), null))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).favoriteSong(
            liteContext(requests),
            AccountWriteSong(
                canonicalSong = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Song,
                    "5566",
                ),
                providerHash = "abcdef0123456789abcdef0123456789",
                name = "Song",
                timelenMs = 0L,
                sizeBytes = 0L,
                providerBitrate = 0,
            ),
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.FavoritesUnavailable), result)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun liteSongFavorite_reusesFreshFavoritesRootWithoutSecondRootRead() = runBlocking {
        val favorites = playlistRow("43", AccountPlaylistRelationship.Owned, null, AccountPlaylistSystemKind.Favorites)
            .copy(providerSource = 1, providerType = 0)
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "5566")
        val song = AccountWriteSong(
            canonicalSong = songRef,
            providerHash = "abcdef0123456789abcdef0123456789",
            name = "Song",
            timelenMs = 0L,
            sizeBytes = 0L,
            providerBitrate = 0,
        )
        for (remove in listOf(false, true)) {
            val reads = FakeReadRepository(
                playlistReads = ArrayDeque(listOf(liteSuccessLibrary(listOf(favorites), favorites))),
                membershipReads = if (remove) ArrayDeque(listOf(
                    liteSuccessMembership("43", 9, membership(songRef, "9123")),
                    liteSuccessMembership("43", 10),
                )) else ArrayDeque(listOf(
                    liteSuccessMembership("43", 9),
                    liteSuccessMembership("43", 10, membership(songRef, "9123")),
                )),
            )
            val contract = if (remove) LITE_V4_DELETE_SONGS_CONTRACT else LITE_V4_ADD_SONGS_CONTRACT
            val gate = LiteAccountCollectionWriteProviderGate(
                releaseAcceptedContracts = setOf(contract),
            )
            val requests = mutableListOf<AuthenticatedRequest>()
            val response = if (remove)
                """{"status":1,"data":{"userid":42,"listid":43,"count":1,"list_ver":10,"pre_list_ver":9}}"""
                else
                """{"status":1,"data":{"userid":42,"listid":43,"count":1,"list_ver":10,"pre_list_ver":9,"info":[{"fileid":9123,"sort":1,"hash":"abcdef0123456789abcdef0123456789","code":1}]}}"""
            val ctx = liteContext(requests, ArrayDeque(listOf(AuthenticatedResponse(200, response))))
            val repo = KugouAccountWriteRepository(readRepository = reads, liteProviderGate = gate)
            val result = if (remove) repo.unfavoriteSong(ctx, songRef) else repo.favoriteSong(ctx, song)
            assertEquals(AccountWriteOutcome.Succeeded(), result)
            assertEquals("exactly one Root for Lite Favorites", 1, reads.playlistReadCount)
            assertEquals("pre/post membership still required", 2, reads.membershipReadCount)
            assertEquals("one mutation only", 1, requests.size)
        }
    }

    @Test
    fun liteRemoveSong_dispatchesOnlyExactMembershipFileId_andRequiresReadback() = runBlocking {
        val owned = playlistRow("43", AccountPlaylistRelationship.Owned, null).copy(
            providerSource = 1,
            providerType = 0,
        )
        val target = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "5566")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(liteSuccessLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(
                liteSuccessMembership(
                    providerListId = "43",
                    providerListVersion = 9,
                    membership(target, "9123"),
                ),
                liteSuccessMembership(
                    providerListId = "43",
                    providerListVersion = 10,
                ),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val gate = LiteAccountCollectionWriteProviderGate(
            releaseAcceptedContracts = setOf(LITE_V4_CREATE_OWNED_CONTRACT, LITE_V4_DELETE_SONGS_CONTRACT),
        )
        val result = KugouAccountWriteRepository(
            readRepository = reads,
            liteProviderGate = gate,
        ).removeTracksFromOwnedPlaylists(
            liteContext(
                requests,
                ArrayDeque(listOf(AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"listid":43,"count":1,"list_ver":10,"pre_list_ver":9}}""",
                ))),
            ),
            listOf("43"),
            listOf(target),
        )

        assertEquals(AccountWriteOutcome.Succeeded(), result.targets.single().outcome)
        assertEquals(1, requests.size)
        val request = requests.single()
        assertEquals("/cloudlist.service/v4/delete_songs", request.endpoint)
        val payload = body(request)
        assertEquals(9, payload["list_ver"].asInt)
        val row = payload["data"].asJsonArray.single().asJsonObject
        assertEquals(9123, row["fileid"].asInt)
        assertEquals(setOf("fileid"), row.keySet())
    }

    @Test
    fun albumCollect_firstCollectFromEmptyCompleteRootThenUniquePostReadback() = runBlocking {
        val collected = playlistRow("992", AccountPlaylistRelationship.Saved, null).copy(
            title = "第二天堂",
            providerSource = 2,
            savedResourceKind = AccountSavedResourceKind.Album,
            creator = AccountPlaylistCreatorIdentity("1574", null, "456", null),
        )
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(nonAlbumSourceThree()), null, totalVersion = 18L),
            successLibrary(listOf(collected, nonAlbumSourceThree()), null, totalVersion = 19L),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val command = CollectAlbumCommand(
            canonicalAlbum = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456"),
            albumName = "第二天堂",
            artistProviderId = 1574L,
        )
        val ctx = context(requests, executor = { AuthenticatedResponse(200, successEnvelope("992")) })
        val outcome = KugouAccountWriteRepository(reads).collectAlbum(ctx, command)
        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "992"), outcome)
        assertEquals(1, requests.size)
        assertEquals("/cloudlist.service/v5/add_list", requests.single().endpoint)
        val payload = JsonParser.parseString(requests.single().body).asJsonObject
        assertEquals(2, payload["source"].asInt)
        assertEquals("456", payload["list_create_listid"].asString)
        assertEquals(1, reads.playlistReadCount)
    }

    @Test
    fun albumCollect_epochRevokedBetweenReadAndDispatchEmitsZeroWrites() = runBlocking {
        val source = playlistRow("991", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 2,
            savedResourceKind = AccountSavedResourceKind.Album,
            creator = AccountPlaylistCreatorIdentity("1574", null, "123", null),
        )
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(source), null, totalVersion = 18L),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val command = CollectAlbumCommand(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456"),
            "第二天堂", 1574L,
        )
        val result = KugouAccountWriteRepository(reads).collectAlbum(
            context(requests), command, MutationAdmission { false },
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession), result)
        assertTrue(requests.isEmpty())
        assertEquals(1, reads.playlistReadCount)
    }

    @Test
    fun albumUncollect_removesOnlyExactSourceTwoMembershipThenVerifiesAbsence() = runBlocking {
        val anchor = playlistRow("991", AccountPlaylistRelationship.Saved, null).copy(
            title = "CLANNAD Original Soundtrack",
            providerSource = 2,
            savedResourceKind = AccountSavedResourceKind.Album,
            creator = AccountPlaylistCreatorIdentity("1574", null, "123", null),
        )
        val saved = anchor.copy(
            providerListId = "992",
            title = "第二天堂",
            creator = AccountPlaylistCreatorIdentity("1574", null, "456", null),
        )
        val album = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456")
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(anchor, saved, nonAlbumSourceThree()), null, totalVersion = 18L),
            successLibrary(listOf(anchor, nonAlbumSourceThree()), null, totalVersion = 19L),
        )))
        val writes = mutableListOf<AuthenticatedRequest>()
        val outcome = KugouAccountWriteRepository(reads).uncollectAlbum(
            context(writes, executor = { AuthenticatedResponse(200, successEnvelope()) }),
            album, "992",
        )
        assertEquals(AccountWriteOutcome.Succeeded(), outcome)
        assertEquals(1, writes.size)
        assertEquals("https://gateway.kugou.com/v2/delete_list", writes.single().endpoint)
        val payload = body(writes.single())
        assertEquals(992, payload["listid"].asInt)
        assertEquals(18, payload["total_ver"].asInt)
        assertEquals(saved.providerType, payload["type"].asInt)
        assertEquals(1, reads.playlistReadCount)
    }

    @Test
    fun albumUncollect_epochRevokedBetweenReadAndDispatchEmitsZeroWrites() = runBlocking {
        val saved = playlistRow("992", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 2,
            savedResourceKind = AccountSavedResourceKind.Album,
            creator = AccountPlaylistCreatorIdentity("1574", null, "456", null),
        )
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(saved), null, totalVersion = 18L),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).uncollectAlbum(
            context(requests),
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456"),
            "992",
            MutationAdmission { false },
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession), result)
        assertTrue(requests.isEmpty())
        assertEquals(1, reads.playlistReadCount)
    }

    @Test
    fun albumUncollect_staleMembershipIdIsRejectedWithoutProviderDispatch() = runBlocking {
        val saved = playlistRow("992", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 2,
            savedResourceKind = AccountSavedResourceKind.Album,
            creator = AccountPlaylistCreatorIdentity("1574", null, "456", null),
        )
        val writes = mutableListOf<AuthenticatedRequest>()
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(saved), null, totalVersion = 18L),
        )))
        val outcome = KugouAccountWriteRepository(reads).uncollectAlbum(
            context(writes),
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456"),
            "991",
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), outcome)
        assertTrue(writes.isEmpty())
        assertEquals(1, reads.playlistReadCount)
    }

    @Test
    fun albumCollect_unknownAckAfterValidFirstCollectIsAmbiguousWithoutRetry() = runBlocking {
        val command = CollectAlbumCommand(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456"),
            "第二天堂",
            1574L,
        )
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(emptyList(), null, totalVersion = 18L),
            successLibrary(emptyList(), null, totalVersion = 18L),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val ambiguous = KugouAccountWriteRepository(reads).collectAlbum(
            context(requests, executor = { AuthenticatedResponse(200, "{bad json") }), command,
        )
        assertEquals(AccountWriteOutcome.Ambiguous, ambiguous)
        assertEquals(1, requests.size)
        assertEquals(1, reads.playlistReadCount)
    }

    @Test
    fun unrelatedIncompleteOrDuplicateAlbumRowsDoNotBlockTargetPost() = runBlocking {
        val anchor = playlistRow("991", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 2,
            savedResourceKind = AccountSavedResourceKind.Album,
            creator = AccountPlaylistCreatorIdentity("1574", null, "123", null),
        )
        val command = CollectAlbumCommand(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456"),
            "第二天堂",
            1574L,
        )
        val malformedRoots = listOf(
            listOf(anchor.copy(creator = AccountPlaylistCreatorIdentity("1574", null, null, null))),
            listOf(anchor, anchor.copy(providerListId = "992")),
            listOf(
                anchor,
                playlistRow("993", AccountPlaylistRelationship.Saved, null).copy(
                    providerSource = null,
                    savedResourceKind = AccountSavedResourceKind.Unknown,
                ),
            ),
        )
        malformedRoots.forEach { rows ->
            val requests = mutableListOf<AuthenticatedRequest>()
            val reads = FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(rows, null, totalVersion = 18L))),
            )
            assertEquals(
                AccountWriteOutcome.Succeeded("9001"),
                KugouAccountWriteRepository(reads).collectAlbum(context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"info":{"code":1,"listid":9001}}}""")))), command),
            )
            assertEquals("unrelated Root rows cannot veto this Album", 1, requests.size)
        }
    }

    @Test
    fun albumCollectTargetAlreadyPresent_isNoOpWithoutProviderDispatch() = runBlocking {
        val anchor = playlistRow("991", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 2,
            savedResourceKind = AccountSavedResourceKind.Album,
            creator = AccountPlaylistCreatorIdentity("1574", null, "123", null),
        )
        val existing = anchor.copy(
            providerListId = "992",
            creator = AccountPlaylistCreatorIdentity("1574", null, "456", null),
        )
        val command = CollectAlbumCommand(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456"),
            "第二天堂",
            1574L,
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(anchor, existing, nonAlbumSourceThree()), null, totalVersion = 18L))),
        )
        assertEquals(
            AccountWriteOutcome.NoOpAlreadySatisfied,
            KugouAccountWriteRepository(reads).collectAlbum(context(requests), command),
        )
        assertTrue(requests.isEmpty())
    }

    @Test
    fun albumCollectAckDoesNotWaitForIncompletePostRoot() = runBlocking {
        val anchor = playlistRow("991", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 2,
            savedResourceKind = AccountSavedResourceKind.Album,
            creator = AccountPlaylistCreatorIdentity("1574", null, "123", null),
        )
        val incomplete = playlistRow("993", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = null,
            savedResourceKind = AccountSavedResourceKind.Unknown,
        )
        val command = CollectAlbumCommand(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456"),
            "第二天堂",
            1574L,
        )
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(anchor), null, totalVersion = 18L),
            successLibrary(listOf(anchor, incomplete), null, totalVersion = 19L),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val outcome = KugouAccountWriteRepository(reads).collectAlbum(
            context(requests, executor = { AuthenticatedResponse(200, successEnvelope("992")) }),
            command,
        )
        assertEquals(AccountWriteOutcome.Succeeded("992"), outcome)
        assertEquals(1, reads.playlistReadCount)
        assertEquals(1, requests.size)
    }

    @Test
    fun unfavoriteInvalidV5DeleteWireIdentitiesFailClosedBeforeDispatchOrPostRead() = runBlocking {
        listOf(
            "opaque-list" to "123",
            "0" to "123",
            "2147483648" to "123",
            "3003" to "opaque-file",
            "3003" to "0",
            "3003" to "-1",
            "3003" to "2147483648",
        ).forEach { (listId, fileId) ->
            val target = song("song-v5-invalid")
            val favorite = playlistRow(listId, AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)
            val reads = FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
                membershipReads = ArrayDeque(listOf(successMembership(listId, membership(target, fileId)))),
            )
            val requests = mutableListOf<AuthenticatedRequest>()

            assertEquals(
                AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
                KugouAccountWriteRepository(reads).unfavoriteSong(context(requests), target),
            )
            assertTrue("invalid V5 delete preparation must not dispatch", requests.isEmpty())
            assertEquals("invalid V5 delete preparation must not perform POST read", 1, reads.membershipReadCount)
        }
    }

    @Test
    fun favoriteInvalidV7WireIdentitiesFailClosedBeforeDispatchOrPostRead() = runBlocking {
        listOf(
            "not-a-provider-number" to "123",
            "2147483648" to "123",
            "3003" to "not-a-provider-number",
            "3003" to "9223372036854775808",
            "3003" to "0",
            "3003" to "-1",
        ).forEach { (listId, nativeId) ->
            val favorite = playlistRow(listId, AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)
            val reads = FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
                membershipReads = ArrayDeque(listOf(successMembership(listId))),
            )
            val requests = mutableListOf<AuthenticatedRequest>()
            assertEquals(
                AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
                KugouAccountWriteRepository(reads).favoriteSong(context(requests), writeSong(nativeId)),
            )
            assertTrue("invalid V7 identities must not dispatch", requests.isEmpty())
            assertEquals(1, reads.membershipReadCount)
        }
    }

    @Test
    fun batchAddInvalidV7WireIdentitiesFailClosedBeforeDispatchOrPostRead() = runBlocking {
        listOf("not-a-provider-number" to "123", "3003" to "9223372036854775808").forEach { (listId, nativeId) ->
            val owned = playlistRow(listId, AccountPlaylistRelationship.Owned, null)
            val reads = FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
                membershipReads = ArrayDeque(listOf(successMembership(listId))),
            )
            val requests = mutableListOf<AuthenticatedRequest>()
            val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(context(requests), listOf(listId), listOf(writeSong(nativeId)))
            assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), result.targets.single().outcome)
            assertTrue(requests.isEmpty())
            assertEquals(1, reads.membershipReadCount)
        }
    }

    @Test
    fun favorite_resolvesDynamicFavorites_noOpsWhenPresent_andAddsWhenAuthoritativeDestinationIsEmpty() = runBlocking {
        val target = song("123")
        val favorite = playlistRow("3077", AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)

        val already = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
            membershipReads = ArrayDeque(listOf(successMembership("3077", membership(target, "file-1")))),
        )
        val noOpRequests = mutableListOf<AuthenticatedRequest>()
        val noOpResult = KugouAccountWriteRepository(already).favoriteSong(context(noOpRequests), writeSong("123"))
        assertEquals(AccountWriteOutcome.NoOpAlreadySatisfied, noOpResult)
        assertTrue(noOpRequests.isEmpty())

        val missing = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
            membershipReads = ArrayDeque(listOf(
                successMembership("3077"),
                successMembership("3077", membership(target, "file-new", providerFsort = -1.0)),
            )),
        )
        val addRequests = mutableListOf<AuthenticatedRequest>()
        val addResult = KugouAccountWriteRepository(missing).favoriteSong(
            context(addRequests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            writeSong("123"),
        )
        assertTrue(addResult is AccountWriteOutcome.Succeeded)
        assertEquals(1, addRequests.size)
        assertEquals("/cloudlist.service/v7/add_song", addRequests.single().endpoint)
        val addBody = body(addRequests.single())
        assertEquals(favorite.providerListVersion, addBody["list_ver"].asInt)
        assertEquals(favorite.providerType, addBody["type"].asInt)
        assertEquals(-1.0, addBody["data"].asJsonArray.single().asJsonObject["fsort"].asDouble, 0.0)
    }

    @Test
    fun unfavorite_usesCurrentFileId_andFinalAbsenceIsSuccess() = runBlocking {
        val target = song("song-1")
        val favorite = playlistRow("3003", AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)
        val absentReads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
            membershipReads = ArrayDeque(listOf(successMembership("3003"))),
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
                successMembership("3003", membership(target, "123")),
                successMembership("3003"),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).unfavoriteSong(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            target,
        )

        assertTrue(result is AccountWriteOutcome.Succeeded)
        val removeBody = body(requests.single())
        assertTrue(removeBody["data"].asJsonArray[0].asJsonObject["fileid"].asJsonPrimitive.isNumber)
        assertEquals(123, removeBody["data"].asJsonArray[0].asJsonObject["fileid"].asInt)
        assertEquals(favorite.providerListVersion, removeBody["list_ver"].asInt)
        assertEquals(favorite.providerType, removeBody["type"].asInt)
        assertEquals("false,2", removeBody["scene"].asString)
        assertEquals("/cloudlist.service/v5/delete_songs", requests.single().endpoint)
    }

    @Test
    fun unfavorite_v5ProviderClassification_remainsSubordinateToAuthoritativePostMembership() = runBlocking {
        val target = song("song-v5-delete")
        val favorite = playlistRow("3004", AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)

        suspend fun execute(
            response: AuthenticatedResponse,
            post: AccountReadResult<AccountPlaylistTrackSnapshot>,
        ): AccountWriteOutcome {
            val reads = FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
                membershipReads = ArrayDeque(listOf(
                    successMembership("3004", membership(target, "124")),
                    post,
                )),
            )
            val requests = mutableListOf<AuthenticatedRequest>()
            val outcome = KugouAccountWriteRepository(reads).unfavoriteSong(
                context(requests, ArrayDeque(listOf(response))),
                target,
            )
            assertEquals(1, requests.size)
            assertEquals(2, reads.membershipReadCount)
            return outcome
        }

        val accepted = v5DeleteResponse(byteArrayOf(0x08, 0x01, 0x10, 0x2A))
        assertEquals(
            AccountWriteOutcome.Succeeded(),
            execute(accepted, successMembership("3004")),
        )
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure),
            execute(accepted, successMembership("3004", membership(target, "124"))),
        )

        val rejected = v5DeleteResponse(byteArrayOf(0x08, 0x02, 0x10, 0x2A))
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure),
            execute(rejected, successMembership("3004", membership(target, "124"))),
        )
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.InvalidResponse),
            execute(
                AuthenticatedResponse(200, "binary-v5-delete-response", bodyBytes = null),
                successMembership("3004", membership(target, "124")),
            ),
        )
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
        val target = writeSong("123").copy(providerBitrate = null)
        val favorite = playlistRow("3078", AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
            membershipReads = ArrayDeque(listOf(successMembership("3078"))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountWriteRepository(reads).favoriteSong(context(requests), target)

        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), result)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun favorite_unsupportedProviderTypeFailsClosedAsInvalidAuthoritativeState() = runBlocking {
        val favorite = playlistRow(
            "3078",
            AccountPlaylistRelationship.Saved,
            null,
            AccountPlaylistSystemKind.Favorites,
        ).copy(providerType = 9)
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountWriteRepository(reads).favoriteSong(context(requests), writeSong("123"))

        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), result)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun favorite_v7ProviderClassification_remainsSubordinateToAuthoritativePostMembership() = runBlocking {
        val target = writeSong("124")
        val favorite = playlistRow("3079", AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)

        suspend fun execute(
            response: AuthenticatedResponse,
            post: AccountReadResult<AccountPlaylistTrackSnapshot>,
        ): AccountWriteOutcome {
            val reads = FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
                membershipReads = ArrayDeque(listOf(successMembership("3079"), post)),
            )
            return KugouAccountWriteRepository(reads).favoriteSong(
                context(mutableListOf(), ArrayDeque(listOf(response))),
                target,
            )
        }

        val accepted = v7Response(byteArrayOf(0x08, 0x01))
        assertEquals(
            AccountWriteOutcome.Succeeded(),
            execute(accepted, successMembership("3079", membership(target.canonicalSong, "file-v7", providerFsort = -1.0))),
        )
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure),
            execute(accepted, successMembership("3079")),
        )
        assertEquals(
            AccountWriteOutcome.Ambiguous,
            execute(accepted, AccountReadResult.Failure(AccountReadFailure.Transport)),
        )
        assertEquals(
            AccountWriteOutcome.Ambiguous,
            execute(
                accepted,
                successMembershipEvidence(
                    providerListId = "3079",
                    providerTotalCount = 1,
                    rawRowCount = 1,
                    unresolvedRowCount = 1,
                ),
            ),
        )

        val rejected = v7Response(byteArrayOf(0x08, 0x00, 0x10, 0x2A))
        assertEquals(
            AccountWriteOutcome.Succeeded(),
            execute(rejected, successMembership("3079", membership(target.canonicalSong, "file-v7", providerFsort = -1.0))),
        )
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure),
            execute(rejected, successMembership("3079")),
        )
        assertEquals(
            AccountWriteOutcome.Ambiguous,
            execute(rejected, AccountReadResult.Failure(AccountReadFailure.Transport)),
        )
        assertEquals(
            AccountWriteOutcome.Ambiguous,
            execute(
                rejected,
                successMembershipEvidence(
                    providerListId = "3079",
                    providerTotalCount = 1,
                    rawRowCount = 1,
                    unresolvedRowCount = 1,
                ),
            ),
        )
    }

    @Test
    fun favorite_v7InvalidWireAndMissingRawBytes_failClosedWhenPostTruthShowsNoMutation() = runBlocking {
        val target = writeSong("125")
        val favorite = playlistRow("3079", AccountPlaylistRelationship.Saved, null, AccountPlaylistSystemKind.Favorites)

        suspend fun execute(response: AuthenticatedResponse): AccountWriteOutcome {
            val reads = FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(listOf(favorite), favorite))),
                membershipReads = ArrayDeque(listOf(successMembership("3079"), successMembership("3079"))),
            )
            return KugouAccountWriteRepository(reads).favoriteSong(
                context(mutableListOf(), ArrayDeque(listOf(response))),
                target,
            )
        }

        val json = "{\"status\":1,\"code\":0}"
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.InvalidResponse),
            execute(AuthenticatedResponse(200, json, bodyBytes = json.toByteArray())),
        )
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.InvalidResponse),
            execute(AuthenticatedResponse(200, json, bodyBytes = null)),
        )
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.InvalidResponse),
            execute(v7Response(byteArrayOf(0x1A, 0x02, 0x08))),
        )
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure),
            execute(v7Response(byteArrayOf(0x08, 0x01), statusCode = 503)),
        )
    }

    @Test
    fun create_requiresNonZeroProviderListId_reconcilesExactId_andNeverUsesSameNameAsProof() = runBlocking {
        val created = playlistRow("created-55", AccountPlaylistRelationship.Owned, null)
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null, totalVersion = 4L), successLibrary(listOf(created), null, totalVersion = 5L))))
        val requests = mutableListOf<AuthenticatedRequest>()
        val success = KugouAccountWriteRepository(reads).createPlaylist(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope(listId = "created-55"))))),
            CreatePlaylistCommand("Road", 0),
        )
        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "created-55"), success)

        val zero = KugouAccountWriteRepository(FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null))))).createPlaylist(
            context(mutableListOf(), ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope(listId = "0"))))),
            CreatePlaylistCommand("Road", 0),
        )
        assertEquals(AccountWriteOutcome.AmbiguousCreateOutcome, zero)

        val missingId = KugouAccountWriteRepository(FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null))))).createPlaylist(
            context(mutableListOf(), ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            CreatePlaylistCommand("Road", 0),
        )
        assertEquals(AccountWriteOutcome.AmbiguousCreateOutcome, missingId)

        val sameName = playlistRow("other-id", AccountPlaylistRelationship.Owned, null).copy(title = "Road")
        val ambiguousReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null), successLibrary(listOf(sameName), null))))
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
    fun createMalformedOrPartialAck_isAmbiguousExactlyOnceWithoutRepositoryRetry() = runBlocking {
        val responses = listOf(
            """{"status":1}""",
            "not-json",
            """{"code":0,"listid":"123"}""",
            """{"status":1.5,"code":0,"listid":"123"}""",
            """{"status":1,"code":0.5,"listid":"123"}""",
            """{"status":1,"code":0}""",
        )
        responses.forEach { responseBody ->
            val reads = FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null, totalVersion = 4L))),
            )
            val requests = mutableListOf<AuthenticatedRequest>()
            val outcome = KugouAccountWriteRepository(reads).createPlaylist(
                context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, responseBody)))),
                CreatePlaylistCommand("Road", 0),
            )
            assertEquals(responseBody, AccountWriteOutcome.AmbiguousCreateOutcome, outcome)
            assertEquals(responseBody, 1, requests.size)
            assertEquals(responseBody, 1, reads.playlistReadCount)
        }
    }

    @Test
    fun savedPublicPlaylistMatchesOriginalSourceIdAcrossNoOpSaveReadbackAndUnsave() = runBlocking {
        val original = playlist("published-source-111")
        val savedCopy = playlist("saved-shell-zero")
        val saved = playlistRow("9101", AccountPlaylistRelationship.Saved, savedCopy).copy(
            providerSource = 1,
            savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = AccountPlaylistCreatorIdentity(null, "Creator", "public-list", original.nativeId),
        )
        val noopRequests = mutableListOf<AuthenticatedRequest>()
        val noOp = KugouAccountWriteRepository(FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(saved), null))),
        )).savePlaylist(context(noopRequests), SavePlaylistCommand(original, "Public", 0))
        assertEquals(AccountWriteOutcome.NoOpAlreadySatisfied, noOp)
        assertTrue(noopRequests.isEmpty())

        val saveRequests = mutableListOf<AuthenticatedRequest>()
        val savedResult = KugouAccountWriteRepository(FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null), successLibrary(listOf(saved), null))),
        )).savePlaylist(
            context(saveRequests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope(listId = "9101"))))),
            SavePlaylistCommand(original, "Public", 0),
        )
        assertEquals(AccountWriteOutcome.Succeeded(providerListId = "9101"), savedResult)
        assertEquals(1, saveRequests.size)
        assertEquals(original.nativeId, body(saveRequests.single())["list_create_gid"].asString)

        val unsaveRequests = mutableListOf<AuthenticatedRequest>()
        val unsaveResult = KugouAccountWriteRepository(FakeReadRepository(
            playlistReads = ArrayDeque(listOf(
                successLibrary(listOf(saved), null, totalVersion = 25L),
                successLibrary(emptyList(), null, totalVersion = 26L),
            )),
        )).unsavePlaylist(
            context(unsaveRequests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            original,
        )
        assertTrue(unsaveResult is AccountWriteOutcome.Succeeded)
        assertEquals(1, unsaveRequests.size)
        assertEquals(9101L, body(unsaveRequests.single())["listid"].asLong)
    }

    @Test
    fun saveAcceptedWithMembershipIdSucceedsWithoutPostRoot() = runBlocking {
        val source = playlist("provider-original")
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(emptyList(), null, totalVersion = 12L),
            successLibrary(emptyList(), null, totalVersion = 12L),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val outcome = KugouAccountWriteRepository(reads).savePlaylist(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200,
                """{"status":1,"data":{"info":{"code":1,"listid":9191}}}""")))),
            SavePlaylistCommand(source, "Source", 0),
        )
        assertEquals(AccountWriteOutcome.Succeeded("9191"), outcome)
        assertEquals(1, requests.size)
        assertEquals(1, reads.playlistReadCount)
    }

    @Test
    fun standardNestedAckMembershipCanReconcileExactSavedRowWhenSourceProjectionIsMissing() = runBlocking {
        val source = playlist("provider-original")
        val assigned = playlistRow("9191", AccountPlaylistRelationship.Saved, null).copy(
            providerSource = 1,
            providerType = 1,
            savedResourceKind = AccountSavedResourceKind.Playlist,
            creator = null,
        )
        val reads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(emptyList(), null, totalVersion = 12L),
            successLibrary(listOf(assigned), null, totalVersion = 13L),
        )))
        val requests = mutableListOf<AuthenticatedRequest>()
        val outcome = KugouAccountWriteRepository(reads).savePlaylist(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200,
                """{"status":1,"code":0,"data":{"info":{"code":1,"listid":9191}}}""")))),
            SavePlaylistCommand(source, "Source", 0),
        )
        assertEquals(AccountWriteOutcome.Succeeded("9191"), outcome)
        assertEquals(1, requests.size)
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

        val owned = playlistRow("3003", AccountPlaylistRelationship.Owned, null)
        val deleteReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(owned), null, totalVersion = 43L), successLibrary(emptyList(), null, totalVersion = 44L),
        )))
        val deleteWriteRequests = mutableListOf<AuthenticatedRequest>()
        assertTrue(KugouAccountWriteRepository(deleteReads).deletePlaylist(
            context(deleteWriteRequests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))), "3003",
        ) is AccountWriteOutcome.Succeeded)
        assertEquals(0, body(deleteWriteRequests.single())["type"].asInt)
        assertEquals(43L, body(deleteWriteRequests.single())["total_ver"].asLong)
        assertEquals(17, owned.providerListVersion)

        val saved = playlistRow("8008", AccountPlaylistRelationship.Saved, canonical)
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
            AccountWriteOutcome.Succeeded(providerListId = "8008"),
            KugouAccountWriteRepository(saveReads).savePlaylist(
                context(saveRequests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope(listId = "8008"))))),
                SavePlaylistCommand(canonical, "Public", 0),
            ),
        )
        assertEquals("global-9", body(saveRequests.single())["list_create_gid"].asString)
        assertEquals("8008", saved.providerListId)
        assertEquals("global-9", requireNotNull(saved.canonicalPlaylist).nativeId)

        val unsaveReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(saved), null, totalVersion = 77L), successLibrary(emptyList(), null, totalVersion = 78L),
        )))
        val unsaveRequests = mutableListOf<AuthenticatedRequest>()
        assertTrue(KugouAccountWriteRepository(unsaveReads).unsavePlaylist(
            context(unsaveRequests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))), canonical,
        ) is AccountWriteOutcome.Succeeded)
        assertEquals(1, body(unsaveRequests.single())["type"].asInt)
        assertEquals(8008L, body(unsaveRequests.single())["listid"].asLong)
        assertEquals(77L, body(unsaveRequests.single())["total_ver"].asLong)

        val unsaveAbsent = FakeReadRepository(playlistReads = ArrayDeque(listOf(successLibrary(emptyList(), null))))
        val unsaveAbsentRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.NoOpAlreadySatisfied,
            KugouAccountWriteRepository(unsaveAbsent).unsavePlaylist(context(unsaveAbsentRequests), canonical),
        )
        assertTrue(unsaveAbsentRequests.isEmpty())
    }

    @Test
    fun deleteAndUnsave_failClosedWhenFreshTargetLacksProviderTypeOrHasWrongRelationship() = runBlocking {
        val canonical = playlist("global-9")
        val ownedWithoutType = playlistRow("4101", AccountPlaylistRelationship.Owned, null).copy(providerType = null)
        val saved = playlistRow("4202", AccountPlaylistRelationship.Saved, canonical)

        val missingTypeRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
            KugouAccountWriteRepository(FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(listOf(ownedWithoutType), null, totalVersion = 11L))),
            )).deletePlaylist(context(missingTypeRequests), "4101"),
        )
        assertTrue(missingTypeRequests.isEmpty())

        val wrongRelationshipRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.TargetNotOwned),
            KugouAccountWriteRepository(FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(listOf(saved), null, totalVersion = 12L))),
            )).deletePlaylist(context(wrongRelationshipRequests), "4202"),
        )
        assertTrue(wrongRelationshipRequests.isEmpty())

        val savedWithoutType = saved.copy(providerType = null)
        val unsaveRequests = mutableListOf<AuthenticatedRequest>()
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
            KugouAccountWriteRepository(FakeReadRepository(
                playlistReads = ArrayDeque(listOf(successLibrary(listOf(savedWithoutType), null, totalVersion = 13L))),
            )).unsavePlaylist(context(unsaveRequests), canonical),
        )
        assertTrue(unsaveRequests.isEmpty())
    }

    @Test
    fun delete_reconcilesExactlyOnceFromFreshV8Truth_andNeverTreatsAckAsProductSuccess() = runBlocking {
        val owned = playlistRow("5101", AccountPlaylistRelationship.Owned, null)

        val ackStillPresentRequests = mutableListOf<AuthenticatedRequest>()
        val ackStillPresentReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(owned), null, totalVersion = 51L),
            successLibrary(listOf(owned), null, totalVersion = 51L),
        )))
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure),
            KugouAccountWriteRepository(ackStillPresentReads).deletePlaylist(
                context(ackStillPresentRequests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
                "5101",
            ),
        )
        assertEquals(1, ackStillPresentRequests.size)
        assertEquals(2, ackStillPresentReads.playlistReadCount)

        val rejectedStillPresentRequests = mutableListOf<AuthenticatedRequest>()
        val rejectedStillPresentReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(owned), null, totalVersion = 52L),
            successLibrary(listOf(owned), null, totalVersion = 52L),
        )))
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure),
            KugouAccountWriteRepository(rejectedStillPresentReads).deletePlaylist(
                context(rejectedStillPresentRequests, ArrayDeque(listOf(AuthenticatedResponse(200, "{\"status\":0,\"error_code\":42}"))),
                ),
                "5101",
            ),
        )
        assertEquals(1, rejectedStillPresentRequests.size)
        assertEquals(2, rejectedStillPresentReads.playlistReadCount)
    }

    @Test
    fun delete_ambiguousTransportUsesOneMutationThenAuthoritativeReadback() = runBlocking {
        val owned = playlistRow("6101", AccountPlaylistRelationship.Owned, null)

        val absentRequests = mutableListOf<AuthenticatedRequest>()
        val absentReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(owned), null, totalVersion = 61L),
            successLibrary(emptyList(), null, totalVersion = 62L),
        )))
        assertEquals(
            AccountWriteOutcome.Succeeded(),
            KugouAccountWriteRepository(absentReads).deletePlaylist(context(absentRequests, throwsTransport = true), "6101"),
        )
        assertEquals(1, absentRequests.size)
        assertEquals(2, absentReads.playlistReadCount)

        val presentRequests = mutableListOf<AuthenticatedRequest>()
        val presentReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(owned), null, totalVersion = 63L),
            successLibrary(listOf(owned), null, totalVersion = 63L),
        )))
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.TransportNotConfirmed),
            KugouAccountWriteRepository(presentReads).deletePlaylist(context(presentRequests, throwsTransport = true), "6101"),
        )
        assertEquals(1, presentRequests.size)
        assertEquals(2, presentReads.playlistReadCount)
    }

    @Test
    fun unsave_ambiguousTransportUsesSameDeleteOperationAndRequiresSavedTargetAbsence() = runBlocking {
        val canonical = playlist("global-77")
        val saved = playlistRow("7101", AccountPlaylistRelationship.Saved, canonical)

        val absentRequests = mutableListOf<AuthenticatedRequest>()
        val absentReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(saved), null, totalVersion = 71L),
            successLibrary(emptyList(), null, totalVersion = 72L),
        )))
        assertEquals(
            AccountWriteOutcome.Succeeded(),
            KugouAccountWriteRepository(absentReads).unsavePlaylist(context(absentRequests, throwsTransport = true), canonical),
        )
        assertEquals(1, absentRequests.size)
        assertEquals(71L, body(absentRequests.single())["total_ver"].asLong)
        assertEquals(7101L, body(absentRequests.single())["listid"].asLong)
        assertEquals(1, body(absentRequests.single())["type"].asInt)
        assertEquals(2, absentReads.playlistReadCount)

        val presentRequests = mutableListOf<AuthenticatedRequest>()
        val presentReads = FakeReadRepository(playlistReads = ArrayDeque(listOf(
            successLibrary(listOf(saved), null, totalVersion = 73L),
            successLibrary(listOf(saved), null, totalVersion = 73L),
        )))
        assertEquals(
            AccountWriteOutcome.Failed(AccountWriteFailure.TransportNotConfirmed),
            KugouAccountWriteRepository(presentReads).unsavePlaylist(context(presentRequests, throwsTransport = true), canonical),
        )
        assertEquals(1, presentRequests.size)
        assertEquals(2, presentReads.playlistReadCount)
    }

    @Test
    fun multiTrackAdd_batchesMissingSongsUsingOriginalInputIndicesAndCurrentRevision() = runBlocking {
        val owned = playlistRow("3003", AccountPlaylistRelationship.Owned, null)
        val songA = writeSong("126")
        val songB = writeSong("127")
        val songC = writeSong("128")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(
                successMembership("3003", membership(songA.canonicalSong, "fa", providerFsort = -2.75, providerPosition = 99)),
                successMembership(
                    "3003",
                    membership(songA.canonicalSong, "fa", providerFsort = -2.75),
                    membership(songB.canonicalSong, "fb", providerFsort = -4.75),
                    membership(songC.canonicalSong, "fc", providerFsort = -3.75),
                ),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            destinationProviderListIds = listOf("3003"),
            songs = listOf(songA, songB, songC),
        )

        assertTrue(result.targets.single().outcome is AccountWriteOutcome.Succeeded)
        assertEquals(1, requests.size)
        val request = requests.single()
        assertEquals("/cloudlist.service/v7/add_song", request.endpoint)
        val addBody = body(request)
        assertEquals(owned.providerListVersion, addBody["list_ver"].asInt)
        assertEquals(owned.providerType, addBody["type"].asInt)
        val data = addBody["data"].asJsonArray
        assertTrue(data.all { it.asJsonObject["mixsongid"].asJsonPrimitive.isNumber })
        assertEquals(listOf(127L, 128L), data.map { it.asJsonObject["mixsongid"].asLong })
        assertEquals(listOf(-4.75, -3.75), data.map { it.asJsonObject["fsort"].asDouble })
    }

    @Test
    fun multiTrackAdd_duplicateCanonicalInputWithDifferentProvenanceFailsBeforeAnyDestinationWrite() = runBlocking {
        val ownedA = playlistRow("3004", AccountPlaylistRelationship.Owned, null)
        val ownedB = playlistRow("3005", AccountPlaylistRelationship.Owned, null)
        val songA = writeSong("126")
        val songB = writeSong("127")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(
                successLibrary(listOf(ownedA, ownedB), null),
                successLibrary(listOf(ownedA, ownedB), null),
            )),
            membershipReads = ArrayDeque(listOf(
                successMembership("3004"),
                successMembership("3004",
                    membership(songA.canonicalSong, "fa", providerFsort = -3.0),
                    membership(songB.canonicalSong, "fb", providerFsort = -1.0),
                ),
                successMembership("3005"),
                successMembership("3005",
                    membership(songA.canonicalSong, "fa", providerFsort = -3.0),
                    membership(songB.canonicalSong, "fb", providerFsort = -1.0),
                ),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests, ArrayDeque(listOf(
                AuthenticatedResponse(200, successEnvelope()),
                AuthenticatedResponse(200, successEnvelope()),
            ))),
            listOf("3004", "3005"),
            listOf(
                songA.copy(provenance = AccountWriteSongProvenance(source = "scene-x")),
                songA.copy(provenance = AccountWriteSongProvenance(source = "scene-y")),
                songB.copy(provenance = AccountWriteSongProvenance(source = "scene-x")),
            ),
        )

        assertEquals(listOf("3004", "3005"), result.targets.map { it.providerListId })
        assertEquals(0, requests.count { it.endpoint == "/cloudlist.service/v7/add_song" })
        assertTrue(result.targets.all {
            it.outcome == AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        })
        assertEquals(0, reads.playlistReadCount)
    }

    @Test
    fun multiTrackAdd_uniqueMissingSongsWithMixedScenesFailWithoutV7Write() = runBlocking {
        val owned = playlistRow("3003", AccountPlaylistRelationship.Owned, null)
        val songA = writeSong("126").copy(provenance = AccountWriteSongProvenance(source = "scene-x"))
        val songB = writeSong("127").copy(provenance = AccountWriteSongProvenance(source = "scene-y"))
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(successMembership("3003"))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests),
            listOf("3003"),
            listOf(songA, songB),
        )

        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), result.targets.single().outcome)
        assertEquals(0, requests.count { it.endpoint == "/cloudlist.service/v7/add_song" })
    }

    @Test
    fun multiTrackAdd_allPreSatisfiedIsNoOp_butUnknownOrderNeverFallsBackToZero() = runBlocking {
        val owned = playlistRow("3003", AccountPlaylistRelationship.Owned, null)
        val songA = writeSong("126")
        val songB = writeSong("127")
        val both = arrayOf(
            membership(songA.canonicalSong, "fa"),
            membership(songB.canonicalSong, "fb"),
        )

        val alreadyReads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(successMembership("3003", *both))),
        )
        val alreadyRequests = mutableListOf<AuthenticatedRequest>()
        val already = KugouAccountWriteRepository(alreadyReads).addTracksToOwnedPlaylists(
            context(alreadyRequests), listOf("3003"), listOf(songA, songB),
        )
        assertEquals(AccountWriteOutcome.NoOpAlreadySatisfied, already.targets.single().outcome)
        assertTrue(alreadyRequests.isEmpty())

        val unknownReads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(successMembershipEvidence(
                providerListId = "3003",
                providerTotalCount = 1,
                rawRowCount = 0,
                unresolvedRowCount = 0,
            ))),
        )
        val unknownRequests = mutableListOf<AuthenticatedRequest>()
        val blocked = KugouAccountWriteRepository(unknownReads).addTracksToOwnedPlaylists(
            context(unknownRequests),
            listOf("3003"),
            listOf(songA, songB),
        )
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), blocked.targets.single().outcome)
        assertTrue(unknownRequests.isEmpty())
    }

    @Test
    fun multiTrackAdd_unresolvedOccurrenceThatCanHideMinimumFailsClosedWithoutWrite() = runBlocking {
        val owned = playlistRow("3003", AccountPlaylistRelationship.Owned, null)
        val songA = writeSong("126")
        val songB = writeSong("127")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(successMembershipEvidence(
                providerListId = "3003",
                providerTotalCount = 2,
                rawRowCount = 2,
                unresolvedRowCount = 1,
                membership(songA.canonicalSong, "fa", providerFsort = -2.75),
            ))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests),
            listOf("3003"),
            listOf(songA, songB),
        )

        assertTrue(requests.isEmpty())
        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), result.targets.single().outcome)
    }

    @Test
    fun multiTrackAdd_nullExistingFsortFailsClosedWithoutWrite() = runBlocking {
        val owned = playlistRow("3003", AccountPlaylistRelationship.Owned, null)
        val existing = writeSong("129")
        val missing = writeSong("130")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(successMembership(
                "3003",
                membership(existing.canonicalSong, "fe", providerFsort = null),
            ))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests),
            listOf("3003"),
            listOf(existing, missing),
        )

        assertEquals(AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState), result.targets.single().outcome)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun multiTrackAdd_postReadDeterminesPartial() = runBlocking {
        val owned = playlistRow("3003", AccountPlaylistRelationship.Owned, null)
        val songA = writeSong("126")
        val songB = writeSong("127")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(
                successMembership("3003"),
                successMembership("3003", membership(songA.canonicalSong, "fa", providerFsort = -2.0)),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            listOf("3003"),
            listOf(songA, songB),
        )

        val outcome = result.targets.single().outcome as AccountWriteOutcome.Partial
        assertEquals(setOf(songA.canonicalSong), outcome.satisfied)
        assertEquals(setOf(songB.canonicalSong), outcome.unsatisfied)
        assertEquals(1, requests.size)
    }

    @Test
    fun multiTrackAdd_ambiguousTransportReconcilesOnceAndNeverBlindRetries() = runBlocking {
        val owned = playlistRow("3003", AccountPlaylistRelationship.Owned, null)
        val target = writeSong("126")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(
                successMembership("3003"),
                AccountReadResult.Failure(AccountReadFailure.Transport),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests, throwsTransport = true),
            listOf("3003"),
            listOf(target),
        )

        assertEquals(AccountWriteOutcome.Ambiguous, result.targets.single().outcome)
        assertEquals(1, requests.size)
    }

    @Test
    fun multiTrackRemove_batchesCurrentFileIdsWithOneAuthoritativeRevision_andDerivesPartialFromReadback() = runBlocking {
        val owned = playlistRow("3005", AccountPlaylistRelationship.Owned, null)
        val songA = song("a")
        val songB = song("b")
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(successLibrary(listOf(owned), null))),
            membershipReads = ArrayDeque(listOf(
                successMembership(
                    "3005",
                    membership(songA, "125"),
                    membership(songB, "126"),
                ),
                successMembership("3005", membership(songB, "127")),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).removeTracksFromOwnedPlaylists(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            listOf("3005"),
            listOf(songA, songB),
        )

        assertEquals(1, requests.size)
        assertEquals(
            listOf(125, 126),
            body(requests.single())["data"].asJsonArray.map { it.asJsonObject["fileid"].asInt },
        )
        assertEquals(owned.providerListVersion, body(requests.single())["list_ver"].asInt)
        assertEquals(owned.providerType, body(requests.single())["type"].asInt)
        assertEquals("/cloudlist.service/v5/delete_songs", requests.single().endpoint)
        val outcome = result.targets.single().outcome as AccountWriteOutcome.Partial
        assertEquals(setOf(songA), outcome.satisfied)
        assertEquals(setOf(songB), outcome.unsatisfied)
    }

    @Test
    fun multiTargetAdd_isEvaluatedPerDestinationAndWritesOnlyMissingDestination() = runBlocking {
        val target = writeSong("126")
        val ownedA = playlistRow("3004", AccountPlaylistRelationship.Owned, null)
        val ownedB = playlistRow("3005", AccountPlaylistRelationship.Owned, null)
        val reads = FakeReadRepository(
            playlistReads = ArrayDeque(listOf(
                successLibrary(listOf(ownedA, ownedB), null),
                successLibrary(listOf(ownedA, ownedB), null),
            )),
            membershipReads = ArrayDeque(listOf(
                successMembership("3004"),
                successMembership("3004", membership(target.canonicalSong, "fa", providerFsort = -1.0)),
                successMembership("3005", membership(target.canonicalSong, "fb")),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountWriteRepository(reads).addTracksToOwnedPlaylists(
            context(requests, ArrayDeque(listOf(AuthenticatedResponse(200, successEnvelope())))),
            listOf("3004", "3005"),
            listOf(target),
        )

        assertEquals(2, result.targets.size)
        assertTrue(result.targets[0].outcome is AccountWriteOutcome.Succeeded)
        assertEquals(AccountWriteOutcome.NoOpAlreadySatisfied, result.targets[1].outcome)
        assertEquals(1, requests.size)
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

    private fun liteContext(
        requests: MutableList<AuthenticatedRequest>,
        responses: ArrayDeque<AuthenticatedResponse> = ArrayDeque(),
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "provider-user-42"),
        sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { request ->
            requests += request
            responses.removeFirstOrNull() ?: AuthenticatedResponse(500, "unused")
        },
        sessionNamespace = KugouSessionNamespace.LITE,
    )

    private fun successEnvelope(listId: String? = null): String = buildString {
        append("{\"status\":1,\"code\":0")
        listId?.let { append(",\"listid\":\"").append(it).append("\"") }
        append("}")
    }

    private fun v7Response(bytes: ByteArray, statusCode: Int = 200) =
        AuthenticatedResponse(statusCode, "binary-v7-response", bodyBytes = bytes)

    private fun v5DeleteResponse(bytes: ByteArray, statusCode: Int = 200) =
        AuthenticatedResponse(statusCode, "binary-v5-delete-response", bodyBytes = bytes)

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

    private fun successLibrary(
        playlists: List<AccountPlaylistMembership>,
        favorites: AccountPlaylistMembership?,
        totalVersion: Long = 1L,
    ) =
        AccountReadResult.Success(AccountLibrarySnapshot(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "provider-user-42"),
            sessionGeneration = SessionGeneration(7),
            totalVersion = totalVersion,
            playlists = playlists,
            favorites = favorites,
        ))

    private fun liteSuccessLibrary(
        playlists: List<AccountPlaylistMembership>,
        favorites: AccountPlaylistMembership?,
        totalVersion: Long = 1L,
    ) = AccountReadResult.Success(AccountLibrarySnapshot(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "provider-user-42"),
        sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE),
        totalVersion = totalVersion,
        playlists = playlists,
        favorites = favorites,
    ))

    private fun successMembership(providerListId: String, vararg items: AccountPlaylistTrackMembership) =
        AccountReadResult.Success(AccountPlaylistTrackSnapshot(providerListId, items.size, items.size, 0, items.toList()))

    private fun liteSuccessMembership(
        providerListId: String,
        providerListVersion: Int,
        vararg items: AccountPlaylistTrackMembership,
    ) = AccountReadResult.Success(AccountPlaylistTrackSnapshot(
        providerListId = providerListId,
        providerTotalCount = items.size,
        rawRowCount = items.size,
        unresolvedRowCount = 0,
        items = items.toList(),
        providerListVersion = providerListVersion,
    ))

    private fun successMembershipEvidence(
        providerListId: String,
        providerTotalCount: Int,
        rawRowCount: Int,
        unresolvedRowCount: Int,
        vararg items: AccountPlaylistTrackMembership,
    ) = AccountReadResult.Success(AccountPlaylistTrackSnapshot(
        providerListId = providerListId,
        providerTotalCount = providerTotalCount,
        rawRowCount = rawRowCount,
        unresolvedRowCount = unresolvedRowCount,
        items = items.toList(),
    ))

    private fun membership(
        song: RemoteCatalogRef,
        fileId: String?,
        providerFsort: Double? = null,
        providerPosition: Int = 0,
    ) = AccountPlaylistTrackMembership(song, fileId, providerFsort, null, providerPosition)

    private class FakeReadRepository(
        val playlistReads: ArrayDeque<AccountReadResult<AccountLibrarySnapshot>> = ArrayDeque(),
        val membershipReads: ArrayDeque<AccountReadResult<AccountPlaylistTrackSnapshot>> = ArrayDeque(),
    ) : AccountReadRepository {
        var membershipReadCount: Int = 0
            private set
        var playlistReadCount: Int = 0
            private set

        override suspend fun readPlaylists(context: AuthenticatedRequestContext): AccountReadResult<AccountLibrarySnapshot> {
            playlistReadCount += 1
            return playlistReads.removeFirstOrNull() ?: AccountReadResult.Failure(AccountReadFailure.InvalidResponse)
        }

        override suspend fun readPlaylistMembership(
            context: AuthenticatedRequestContext,
            providerListId: String,
            providerType: Int,
        ): AccountReadResult<AccountPlaylistTrackSnapshot> {
            membershipReadCount += 1
            return membershipReads.removeFirstOrNull() ?: AccountReadResult.Failure(AccountReadFailure.InvalidResponse)
        }
    }
}
