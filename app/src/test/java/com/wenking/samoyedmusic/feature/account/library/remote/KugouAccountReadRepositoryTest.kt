package com.wenking.samoyedmusic.feature.account.library.remote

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
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAccountReadRepositoryTest {
    @Test
    fun playlists_liveV8TotalIncludesSavedRowsAcrossTwoPages() = runBlocking {
        val rows = (1..31).map { id ->
            playlistRow(
                listId = id.toString(),
                gid = "global-$id",
                type = if (id == 2 || id == 20) 1 else 0,
                isDef = if (id == 2) 2 else 0,
                title = "Playlist $id",
            ).let { row ->
                if (id == 2) row.replace("\"list_ver\":33", "\"is_mine\":0,\"list_ver\":0")
                    .replace("\"type\":1", "\"type\":\"1\"") else row
            }
        }
        fun page(bodyRows: List<String>, listCount: String, collectCount: String): AuthenticatedResponse =
            AuthenticatedResponse(200,
                """{"status":1,"error_code":0,"data":{"userid":"provider-user-42","list_count":$listCount,"collect_count":$collectCount,"album_count":0,"total_ver":2957,"phone_flag":0,"provider_playlist_array":[${bodyRows.joinToString()}]}}""")
        val responses = ArrayDeque(listOf(
            page(rows.take(30), "\"31\"", "2"),
            page(rows.drop(30), "31", "\"2\""),
        ))
        val requests = mutableListOf<AuthenticatedRequest>()

        val result = KugouAccountReadRepository(pageSize = 30, maxPages = 3)
            .readPlaylists(context(responses, requests)) as AccountReadResult.Success

        assertEquals(listOf(1, 2), requests.map(::requestPage))
        assertEquals(2957L, result.value.totalVersion)
        assertEquals(31, result.value.playlists.size)
        assertEquals(29, result.value.playlists.count { it.relationship == AccountPlaylistRelationship.Owned })
        assertEquals(2, result.value.playlists.count { it.relationship == AccountPlaylistRelationship.Saved })
        assertEquals(1, result.value.playlists.count { it.systemKind == AccountPlaylistSystemKind.Favorites })
        assertEquals("2", result.value.favorites?.providerListId)
        assertEquals(0, result.value.favorites?.providerListVersion)
        assertEquals("owner-42", result.value.favorites?.creator?.providerUserId)
        assertEquals("creator-list", result.value.favorites?.creator?.providerListId)
        val presentation = AccountLibraryPresentationState.from(AccountLibraryState.Content(result.value))
        assertTrue(presentation is AccountLibraryPresentationState.Content)
        assertEquals("2", (presentation as AccountLibraryPresentationState.Content).favorites?.routeRef?.providerListId)
    }

    @Test
    fun logicalRequests_areExactCredentialFreeAccountReadContracts() {
        val factory = KugouAccountReadRequestFactory()

        val playlists = factory.playlists(page = 2, pageSize = 30)
        assertEquals(ACCOUNT_READ_PURPOSE, playlists.purpose)
        assertEquals("/cloudlist.service/v8/get_all_list", playlists.endpoint)
        assertEquals("POST", playlists.method)
        assertEquals(mapOf("plat" to "1"), playlists.query)
        val playlistBody = JsonParser.parseString(requireNotNull(playlists.body)).asJsonObject
        assertEquals(setOf("total_ver", "type", "page", "pagesize"), playlistBody.keySet())
        assertEquals(0L, playlistBody["total_ver"].asLong)
        assertEquals(2, playlistBody["type"].asInt)
        assertEquals(2, playlistBody["page"].asInt)
        assertEquals(30, playlistBody["pagesize"].asInt)

        val membership = factory.membership(providerListId = "account-list-9", page = 3, pageSize = 20, snap = "snap-a")
        assertEquals(ACCOUNT_READ_PURPOSE, membership.purpose)
        assertEquals("/cloudlist.service/v5/get_list_all_file", membership.endpoint)
        assertEquals("POST", membership.method)
        assertEquals(mapOf("plat" to "1"), membership.query)
        val membershipBody = JsonParser.parseString(requireNotNull(membership.body)).asJsonObject
        assertEquals(setOf("listid", "pagesize", "type", "page", "snap"), membershipBody.keySet())
        assertEquals("account-list-9", membershipBody["listid"].asString)
        assertEquals(0, membershipBody["type"].asInt)
        assertEquals("snap-a", membershipBody["snap"].asString)
        val freshMembership = factory.membership("account-list-9", page = 1, pageSize = 20, snap = null)
        assertFalse(JsonParser.parseString(requireNotNull(freshMembership.body)).asJsonObject.has("snap"))
        assertFalse(requireNotNull(playlists.body).contains("token", ignoreCase = true))
        assertFalse(requireNotNull(playlists.body).contains("userid", ignoreCase = true))
        assertFalse(requireNotNull(membership.body).contains("token", ignoreCase = true))
        assertFalse(requireNotNull(membership.body).contains("userid", ignoreCase = true))
    }

    @Test
    fun playlists_fullSyncPreservesRelationshipCanonicalIdentityFavoritesRevisionAndPagination() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(
                    200,
                    playlistEnvelope(
                        totalVersion = 77,
                        listCount = 3,
                        collectCount = 2,
                        rows = listOf(
                            playlistRow(
                                listId = "local-owned",
                                gid = "global-owned",
                                type = 0,
                                isDef = 1,
                                title = "Owned",
                            ),
                            playlistRow(
                                listId = "local-favorites",
                                gid = "global-favorites",
                                type = 1,
                                isDef = 2,
                                title = "Favorites",
                            ),
                        ),
                    ),
                ),
                AuthenticatedResponse(
                    200,
                    playlistEnvelope(
                        totalVersion = 77,
                        listCount = 3,
                        collectCount = 2,
                        rows = listOf(
                            playlistRow(
                                listId = "2",
                                gid = null,
                                type = 9,
                                isDef = 0,
                                title = "Unknown",
                            ),
                        ),
                    ),
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val repository = KugouAccountReadRepository(pageSize = 2, maxPages = 4)
        val result = repository.readPlaylists(context(responses, requests)) as AccountReadResult.Success

        assertEquals(2, requests.size)
        assertEquals(listOf(1, 2), requests.map { requestPage(it) })
        assertEquals(77L, result.value.totalVersion)
        assertEquals(3, result.value.playlists.size)
        assertEquals(11, result.value.playlists[0].providerListVersion)
        assertEquals(22, result.value.playlists[1].providerListVersion)
        assertEquals(33, result.value.playlists[2].providerListVersion)
        assertEquals(AccountPlaylistRelationship.Owned, result.value.playlists[0].relationship)
        assertEquals(0, result.value.playlists[0].providerType)
        assertEquals(AccountPlaylistSystemKind.DefaultCollection, result.value.playlists[0].systemKind)
        assertEquals(1, result.value.playlists[0].providerDefaultFlag)
        assertEquals(AccountPlaylistRelationship.Saved, result.value.playlists[1].relationship)
        assertEquals(AccountPlaylistSystemKind.Favorites, result.value.playlists[1].systemKind)
        assertEquals(2, result.value.playlists[1].providerDefaultFlag)
        assertEquals("local-favorites", requireNotNull(result.value.favorites).providerListId)
        assertEquals(AccountPlaylistRelationship.Unknown, result.value.playlists[2].relationship)
        assertEquals(9, result.value.playlists[2].providerType)
        assertEquals(0, result.value.playlists[2].providerDefaultFlag)
        assertEquals("2", result.value.playlists[2].providerListId)
        assertTrue(result.value.playlists[2].systemKind != AccountPlaylistSystemKind.Favorites)
        assertNull(result.value.playlists[2].canonicalPlaylist)
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "global-owned"),
            result.value.playlists[0].canonicalPlaylist,
        )
        assertEquals("owner-42", result.value.playlists[0].creator?.providerUserId)
        assertEquals("Creator", result.value.playlists[0].creator?.displayName)
        assertEquals("creator-list", result.value.playlists[0].creator?.providerListId)
        assertEquals("creator-gid", result.value.playlists[0].creator?.providerGid)
        assertEquals(listOf("流行", "夜晚"), result.value.playlists[0].tags)
        assertEquals(123L, result.value.playlists[0].createdAt)
        assertEquals(456L, result.value.playlists[0].updatedAt)
        assertEquals(7L, result.value.playlists[0].providerSort)
        assertEquals(1, result.value.playlists[0].providerPrivateFlag)
        assertEquals(0, result.value.playlists[0].providerPublishFlag)
    }

    @Test
    fun playlists_duplicateFavoritesFailsClosed_andUnknownTypeNeverBecomesOwnedOrSaved() = runBlocking {
        val repository = KugouAccountReadRepository(pageSize = 30, maxPages = 2)
        val duplicateFavorites = AuthenticatedResponse(
            200,
            playlistEnvelope(
                totalVersion = 1,
                listCount = 2,
                collectCount = 2,
                rows = listOf(
                    playlistRow("a", "ga", 1, 2, "A"),
                    playlistRow("b", "gb", 1, 2, "B"),
                ),
            ),
        )
        val result = repository.readPlaylists(context(ArrayDeque(listOf(duplicateFavorites))))

        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), result)
    }

    @Test
    fun playlists_emptyProviderPageBeforeAuthoritativeTotalFailsClosed() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(
                    200,
                    playlistEnvelope(
                        totalVersion = 8,
                        listCount = 3,
                        collectCount = 0,
                        rows = listOf(
                            playlistRow("a", "ga", 0, 0, "A"),
                            playlistRow("b", "gb", 0, 0, "B"),
                        ),
                    ),
                ),
                AuthenticatedResponse(200, playlistEnvelope(8, 3, 0, emptyList())),
            ),
        )
        val result = KugouAccountReadRepository(pageSize = 2, maxPages = 4)
            .readPlaylists(context(responses))

        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), result)
    }

    @Test
    fun playlists_shortFirstPageBeforeAuthoritativeTotalFailsClosed() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountReadRepository(pageSize = 2, maxPages = 4).readPlaylists(
            context(ArrayDeque(listOf(AuthenticatedResponse(200, playlistEnvelope(
                totalVersion = 8,
                listCount = 3,
                collectCount = 1,
                rows = listOf(playlistRow("a", "ga", 0, 0, "A")),
            )))), requests),
        )

        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), result)
        assertEquals(1, requests.size)
    }

    @Test
    fun playlists_duplicateFullPageFailsClosed() = runBlocking {
        val repeatedPage = AuthenticatedResponse(200, playlistEnvelope(
            totalVersion = 8,
            listCount = 3,
            collectCount = 1,
            rows = listOf(
                playlistRow("a", "ga", 0, 0, "A"),
                playlistRow("b", "gb", 0, 0, "B"),
            ),
        ))
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountReadRepository(pageSize = 2, maxPages = 4).readPlaylists(
            context(ArrayDeque(listOf(repeatedPage, repeatedPage)), requests),
        )

        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), result)
        assertEquals(listOf(1, 2), requests.map(::requestPage))
    }

    @Test
    fun membership_emptyProviderPageBeforeAuthoritativeTotalFailsClosed() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(200, membershipEnvelope(3, 0, listOf(
                    """{"mixsongid":"a","fileid":"fa"}""",
                    """{"mixsongid":"b","fileid":"fb"}""",
                ))),
                AuthenticatedResponse(200, membershipEnvelope(3, 2, emptyList())),
            ),
        )

        val result = KugouAccountReadRepository(pageSize = 2, maxPages = 4)
            .readPlaylistMembership(context(responses), "list")

        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), result)
    }

    @Test
    fun membership_identitylessFinalRowCompletesAuthoritativeRawTotal() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(200, membershipEnvelope(3, 0, listOf(
                    """{"mixsongid":"a","fileid":"fa"}""",
                    """{"mixsongid":"b","fileid":"fb"}""",
                ))),
                AuthenticatedResponse(200, membershipEnvelope(3, 2, listOf(
                    """{"fileid":"identityless"}""",
                ))),
            ),
        )

        val result = KugouAccountReadRepository(pageSize = 2, maxPages = 4)
            .readPlaylistMembership(context(responses), "list") as AccountReadResult.Success

        assertEquals(3, result.value.providerTotalCount)
        assertEquals(3, result.value.rawRowCount)
        assertEquals(1, result.value.unresolvedRowCount)
        assertEquals(listOf("a", "b"), result.value.items.map { it.canonicalSong.nativeId })
    }

    @Test
    fun membership_usesMixSongIdOnly_countsIdentitylessRows_andPreservesProviderOrderingEvidence() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(
                    200,
                    membershipEnvelope(
                        count = 3,
                        beginIndex = 0,
                        items = listOf(
                            """{"mixsongid":"song-2","fileid":"file-2","list_sort":2,"collect_time":200}""",
                            """{"fileid":"identityless","list_sort":3,"collect_time":300}""",
                        ),
                    ),
                ),
                AuthenticatedResponse(
                    200,
                    membershipEnvelope(
                        count = 3,
                        beginIndex = 2,
                        items = listOf(
                            """{"mix_song_id":"song-1","fileid":"file-1","sort":1,"collecttime":100}""",
                        ),
                    ),
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val repository = KugouAccountReadRepository(pageSize = 2, maxPages = 4)
        val result = repository.readPlaylistMembership(
            context(responses, requests),
            providerListId = "account-list-9",
        ) as AccountReadResult.Success

        assertEquals(listOf(1, 2), requests.map { requestPage(it) })
        assertEquals(3, result.value.providerTotalCount)
        assertEquals(3, result.value.rawRowCount)
        assertEquals(1, result.value.unresolvedRowCount)
        assertEquals(listOf("song-1", "song-2"), result.value.items.map { it.canonicalSong.nativeId })
        assertEquals(listOf("file-1", "file-2"), result.value.items.map { it.providerFileId })
        assertEquals(listOf(1.0, 2.0), result.value.items.map { it.providerFsort })
        assertEquals(listOf(100L, 200L), result.value.items.map { it.collectTime })
        assertEquals(listOf(2, 0), result.value.items.map { it.providerPosition })
        assertTrue(result.value.items.none { it.canonicalSong.nativeId == "identityless" })
    }

    @Test
    fun membership_collectTimeIsPreservedWithoutGuessingGenericSortDirection() = runBlocking {
        val response = AuthenticatedResponse(
            200,
            membershipEnvelope(
                count = 2,
                beginIndex = 0,
                items = listOf(
                    """{"mixsongid":"song-a","fileid":"file-a","collect_time":100}""",
                    """{"mixsongid":"song-b","fileid":"file-b","collect_time":300}""",
                ),
            ),
        )
        val result = KugouAccountReadRepository(pageSize = 30, maxPages = 2)
            .readPlaylistMembership(context(ArrayDeque(listOf(response))), "list") as AccountReadResult.Success

        assertEquals(listOf("song-a", "song-b"), result.value.items.map { it.canonicalSong.nativeId })
        assertEquals(listOf(100L, 300L), result.value.items.map { it.collectTime })
    }

    @Test
    fun membership_v5ChainsSnapPreservesFractionalFsortAndRichSong_thenFreshReadResetsSnap() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(
                    200,
                    membershipEnvelopeV5(
                        count = 2,
                        listVersion = 41,
                        page = 1,
                        pageSize = 1,
                        snap = "snap-a",
                        info = listOf(
                            """{"fileid":"file-a","mixsongid":"song-a","hash":"row-hash-a","fsort":1.25,"collecttime":100,"song":{"base":{"songname":"Title A","author_name":"Artist A","album_name":"Album A"},"authors":[{"author_id":"artist-a","author_name":"Artist A"}],"album_info":{"cover":"https://imge.kugou.com/stdmusic/400/cover.jpg","album_name":"Album A"},"quality_infos":[{"hash":"quality-hash-a","timelen":210000,"size":123456,"bitrate":320000}]}}""",
                        ),
                    ),
                ),
                AuthenticatedResponse(
                    200,
                    membershipEnvelopeV5(
                        count = 2,
                        listVersion = 41,
                        page = 2,
                        pageSize = 1,
                        snap = "snap-b",
                        info = listOf(
                            """{"fileid":"file-b","mixsongid":"song-b","hash":"row-hash-b","fsort":2.75,"collecttime":200,"song":{"base":{"songname":"Title B","author_name":"Artist B"}}}""",
                        ),
                    ),
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val repository = KugouAccountReadRepository(pageSize = 1, maxPages = 4)
        val result = repository.readPlaylistMembership(context(responses, requests), "list-9") as AccountReadResult.Success

        assertEquals(2, requests.size)
        assertFalse(JsonParser.parseString(requireNotNull(requests[0].body)).asJsonObject.has("snap"))
        assertEquals("snap-a", JsonParser.parseString(requireNotNull(requests[1].body)).asJsonObject["snap"].asString)
        assertEquals(listOf(1.25, 2.75), result.value.items.map { it.providerFsort })
        assertEquals(listOf(0, 1), result.value.items.map { it.providerPosition })
        assertEquals("file-a", result.value.presentations[0].membership.providerFileId)
        assertEquals("Title A", result.value.presentations[0].song?.title)
        assertEquals("Artist A", result.value.presentations[0].song?.artist)
        assertEquals("quality-hash-a", result.value.presentations[0].song?.hash)
        assertEquals(210000L, result.value.presentations[0].song?.durationMs)
        assertEquals("quality-hash-a", result.value.presentations[0].providerWriteMetadata?.providerHash)
        assertEquals(210000L, result.value.presentations[0].providerWriteMetadata?.timelenMs)
        assertEquals(123456L, result.value.presentations[0].providerWriteMetadata?.sizeBytes)
        assertEquals(320000, result.value.presentations[0].providerWriteMetadata?.providerBitrate)
        assertNull(result.value.presentations[1].providerWriteMetadata)

        val freshRequests = mutableListOf<AuthenticatedRequest>()
        repository.readPlaylistMembership(
            context(
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(
                            200,
                            membershipEnvelopeV5(0, 42, 1, 1, "0", emptyList()),
                        ),
                    ),
                ),
                freshRequests,
            ),
            "list-9",
        )
        assertFalse(JsonParser.parseString(requireNotNull(freshRequests.single().body)).asJsonObject.has("snap"))
    }

    @Test
    fun membership_v5MalformedEmbeddedSongKeepsAuthoritativeMembershipWithNullPresentationSong() = runBlocking {
        val response = AuthenticatedResponse(
            200,
            membershipEnvelopeV5(
                count = 1,
                listVersion = 9,
                page = 1,
                pageSize = 30,
                snap = "0",
                info = listOf(
                    """{"fileid":"file-a","mixsongid":"song-a","fsort":3.5,"song":{"base":{"songname":""}}}""",
                ),
            ),
        )
        val result = KugouAccountReadRepository().readPlaylistMembership(
            context(ArrayDeque(listOf(response))),
            "list",
        ) as AccountReadResult.Success

        assertEquals(1, result.value.items.size)
        assertEquals("song-a", result.value.items.single().canonicalSong.nativeId)
        assertEquals(3.5, requireNotNull(result.value.items.single().providerFsort), 0.0)
        assertNull(result.value.presentations.single().song)
    }

    @Test
    fun emptyMalformedProviderAndHttpFailuresRemainConservative() = runBlocking {
        assertEquals(
            0,
            successMembership(AuthenticatedResponse(200, membershipEnvelope(0, 0, emptyList()))).items.size,
        )
        assertFailure(AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{}}"""), AccountReadFailure.InvalidResponse)
        assertFailure(
            AuthenticatedResponse(200, """{"status":1,"data":{"count":0,"items":[]}}"""),
            AccountReadFailure.InvalidResponse,
        )
        assertFailure(
            AuthenticatedResponse(200, """{"status":0,"error_code":29999,"error_msg":"unknown"}"""),
            AccountReadFailure.ProviderFailure(29999, "unknown"),
        )
        assertFailure(
            AuthenticatedResponse(200, """{"status":0,"error_code":20017,"error_msg":"expired"}"""),
            AccountReadFailure.SessionExpired,
        )
        assertFailure(
            AuthenticatedResponse(200, """{"status":0,"error_code":20028,"error_msg":"risk","ssaCode":"event-1"}"""),
            AccountReadFailure.RiskVerificationRequired("event-1"),
        )
        assertFailure(
            AuthenticatedResponse(200, """{"status":0,"error_code":20028,"error_msg":"risk"}"""),
            AccountReadFailure.ProviderFailure(20028, "risk"),
        )
        assertFailure(AuthenticatedResponse(429, ""), AccountReadFailure.RateLimited)
        assertFailure(AuthenticatedResponse(409, ""), AccountReadFailure.StaleSession)
        assertFailure(AuthenticatedResponse(599, ""), AccountReadFailure.Transport)
    }

    @Test
    fun contradictoryProviderTotalsFailClosedInsteadOfDroppingOrOvercountingRows() = runBlocking {
        val playlistResult = KugouAccountReadRepository(pageSize = 30, maxPages = 2).readPlaylists(
            context(
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(
                            200,
                            playlistEnvelope(
                                totalVersion = 1,
                                listCount = 0,
                                collectCount = 0,
                                rows = listOf(playlistRow("unexpected", "g", 0, 0, "Unexpected")),
                            ),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), playlistResult)

        val membershipResult = KugouAccountReadRepository(pageSize = 30, maxPages = 2).readPlaylistMembership(
            context(
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(
                            200,
                            membershipEnvelope(
                                count = 0,
                                beginIndex = 0,
                                items = listOf("""{"mixsongid":"unexpected","fileid":"file"}"""),
                            ),
                        ),
                    ),
                ),
            ),
            "list",
        )
        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), membershipResult)
    }

    @Test
    fun crossPageTotalsAndMembershipOffsetsMustRemainConsistent() = runBlocking {
        val changedPlaylistTotal = KugouAccountReadRepository(pageSize = 1, maxPages = 3).readPlaylists(
            context(
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(200, playlistEnvelope(1, 2, 0, listOf(playlistRow("a", "ga", 0, 0, "A")))),
                        AuthenticatedResponse(200, playlistEnvelope(1, 3, 0, listOf(playlistRow("b", "gb", 0, 0, "B")))),
                    ),
                ),
            ),
        )
        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), changedPlaylistTotal)

        val skippedMembershipOffset = KugouAccountReadRepository(pageSize = 1, maxPages = 3).readPlaylistMembership(
            context(
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(200, membershipEnvelope(2, 0, listOf("""{"mixsongid":"a","fileid":"fa"}"""))),
                        AuthenticatedResponse(200, membershipEnvelope(2, 5, listOf("""{"mixsongid":"b","fileid":"fb"}"""))),
                    ),
                ),
            ),
            "list",
        )
        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), skippedMembershipOffset)
    }

    private suspend fun successMembership(response: AuthenticatedResponse) =
        (KugouAccountReadRepository(pageSize = 30, maxPages = 2)
            .readPlaylistMembership(context(ArrayDeque(listOf(response))), "list") as AccountReadResult.Success).value

    private suspend fun assertFailure(response: AuthenticatedResponse, expected: AccountReadFailure) {
        val actual = KugouAccountReadRepository(pageSize = 30, maxPages = 2)
            .readPlaylistMembership(context(ArrayDeque(listOf(response))), "list")
        assertEquals(AccountReadResult.Failure(expected), actual)
    }

    private fun context(
        responses: ArrayDeque<AuthenticatedResponse>,
        requests: MutableList<AuthenticatedRequest> = mutableListOf(),
    ): AuthenticatedRequestContext = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "provider-user-42"),
        sessionGeneration = SessionGeneration(7),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { request ->
            requests += request
            responses.removeFirst()
        },
    )

    private fun requestPage(request: AuthenticatedRequest): Int =
        JsonParser.parseString(requireNotNull(request.body)).asJsonObject["page"].asInt

    private fun playlistEnvelope(
        totalVersion: Long,
        listCount: Int,
        collectCount: Int,
        rows: List<String>,
    ): String =
        """{"status":1,"error_code":0,"data":{"userid":"provider-user-42","list_count":$listCount,"collect_count":$collectCount,"album_count":0,"total_ver":$totalVersion,"phone_flag":0,"provider_playlist_array":[${rows.joinToString()}]}}"""

    private fun playlistRow(
        listId: String,
        gid: String?,
        type: Int,
        isDef: Int,
        title: String,
    ): String = buildString {
        append("{\"listid\":\"").append(listId).append("\"")
        gid?.let { append(",\"global_collection_id\":\"").append(it).append("\"") }
        append(",\"name\":\"").append(title).append("\"")
        append(",\"intro\":\"Intro\",\"pic\":\"https://example.invalid/cover.jpg\",\"count\":9")
        append(",\"type\":").append(type)
        append(",\"list_create_userid\":\"owner-42\",\"list_create_username\":\"Creator\"")
        append(",\"list_create_listid\":\"creator-list\",\"list_create_gid\":\"creator-gid\"")
        append(",\"list_ver\":").append(
            when (listId) {
                "local-owned" -> 11
                "local-favorites" -> 22
                else -> 33
            },
        )
        append(",\"is_pri\":1,\"is_publish\":0,\"is_def\":").append(isDef)
        append(",\"tags\":[\"流行\",{\"name\":\"夜晚\"}],\"create_time\":123,\"update_time\":456,\"sort\":7}")
    }

    private fun membershipEnvelope(count: Int, beginIndex: Int?, items: List<String>): String = buildString {
        append("{\"status\":1,\"error_code\":0,\"data\":{\"count\":").append(count)
        beginIndex?.let { append(",\"begin_idx\":").append(it) }
        append(",\"list_name\":\"List\",\"items\":[").append(items.joinToString()).append("]}}")
    }

    private fun membershipEnvelopeV5(
        count: Int,
        listVersion: Int,
        page: Int,
        pageSize: Int,
        snap: String,
        info: List<String>,
    ): String =
        """{"status":1,"error_code":0,"data":{"userid":"provider-user-42","listid":"list-9","list_ver":$listVersion,"cursor":0,"count":$count,"page":$page,"pagesize":$pageSize,"snap":"$snap","info":[${info.joinToString()}]}}"""
}
