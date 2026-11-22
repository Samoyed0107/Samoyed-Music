package com.wenking.samoyedmusic.feature.account.library.remote

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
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
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAccountReadRepositoryTest {
    @Test fun bothBackendRootPicsReachOwnedAndSavedSummariesAsOptionalArtwork() = runBlocking {
        for (lite in listOf(false, true)) {
            for (type in listOf(0, 1)) {
                for ((pic, expected) in listOf(
                    "http://imge.kugou.com/root/{size}.jpg" to "https://imge.kugou.com/root/400.jpg",
                    "https://img.example/root.jpg" to "https://img.example/root.jpg",
                    "relative.jpg" to null,
                )) {
                    val row = playlistRow("101", "root-gid", type, 0, "Real playlist")
                        .replace("https://example.invalid/cover.jpg", pic)
                    val body = if (lite) litePlaylistEnvelope(1, 1, listOf(row)) else playlistEnvelope(1, 1, 0, listOf(row))
                    val responses = ArrayDeque(listOf(AuthenticatedResponse(200, body)))
                    val ctx = if (lite) liteContext(responses) else context(responses)
                    val snapshot = (KugouAccountReadRepository().readPlaylists(ctx) as AccountReadResult.Success).value
                    val membership = snapshot.playlists.single()
                    assertEquals(expected, membership.artworkUrl)
                    val summary = com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistPresentation.from(ctx.accountIdentity, membership).summary
                    assertEquals(expected, summary.artworkUrl)
                    assertEquals("Real playlist", summary.title)
                    assertEquals(9, summary.songCount)
                }
            }
        }
    }

    @Test fun savedPlaylistWithCollectionGidAllowsMissingOrDefaultSourceButKeepsAlbumDistinct() = runBlocking {
        for (source in listOf<Int?>(null, 0, 1, 2, 99)) {
            val response = playlistEnvelope(92, 1, 1, listOf(playlistRow(
                listId = "9001", gid = "collection_3_99_1234_0", type = 1, isDef = 0,
                title = "Saved", source = source)))
            val row = (KugouAccountReadRepository().readPlaylists(context(ArrayDeque(listOf(
                AuthenticatedResponse(200, response))))) as AccountReadResult.Success).value.playlists.single()
            assertEquals(when (source) {
                2 -> AccountSavedResourceKind.Album
                99 -> AccountSavedResourceKind.Unknown
                else -> AccountSavedResourceKind.Playlist
            }, row.savedResourceKind)
        }
    }

    @Test
    fun savedRootSourceKindPreservesPlaylistAndAlbumDistinctionWithoutInventingAlbumIdentity() = runBlocking {
        val sameTitle = "同名收藏"
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(
                    200,
                    playlistEnvelope(
                        totalVersion = 90,
                        listCount = 2,
                        collectCount = 2,
                        rows = listOf(
                            playlistRow(
                                listId = "saved-playlist",
                                gid = "playlist-global-id",
                                type = 1,
                                isDef = 0,
                                title = sameTitle,
                                source = 1,
                            ),
                            playlistRow(
                                listId = "saved-album-membership",
                                gid = "must-not-be-treated-as-playlist",
                                type = 1,
                                isDef = 0,
                                title = sameTitle,
                                source = 2,
                            ),
                        ),
                    ),
                ),
            ),
        )

        val result = KugouAccountReadRepository(pageSize = 30, maxPages = 2)
            .readPlaylists(context(responses)) as AccountReadResult.Success
        val savedPlaylist = result.value.playlists.single { it.providerListId == "saved-playlist" }
        val savedAlbum = result.value.playlists.single { it.providerListId == "saved-album-membership" }

        assertEquals(1, savedPlaylist.providerSource)
        assertEquals(AccountSavedResourceKind.Playlist, savedPlaylist.savedResourceKind)
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "playlist-global-id"),
            savedPlaylist.canonicalPlaylist,
        )

        assertEquals(2, savedAlbum.providerSource)
        assertEquals(AccountSavedResourceKind.Album, savedAlbum.savedResourceKind)
        assertNull(savedAlbum.canonicalPlaylist)
        assertEquals("saved-album-membership", savedAlbum.providerListId)
        assertEquals("creator-list", savedAlbum.creator?.providerListId)
        assertEquals(sameTitle, savedAlbum.title)
        assertEquals(sameTitle, savedPlaylist.title)
    }

    @Test
    fun explicitUnknownSavedSourceFailsClosedWithoutDestroyingMembershipOrRawSourceEvidence() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(
                    200,
                    playlistEnvelope(
                        totalVersion = 92,
                        listCount = 1,
                        collectCount = 1,
                        rows = listOf(
                            playlistRow(
                                listId = "unknown-source-membership",
                                gid = "must-not-be-projected",
                                type = 1,
                                isDef = 0,
                                title = "Unknown Saved Source",
                                source = 99,
                            ),
                        ),
                    ),
                ),
            ),
        )

        val result = KugouAccountReadRepository(pageSize = 30, maxPages = 2)
            .readPlaylists(context(responses)) as AccountReadResult.Success
        val unknown = result.value.playlists.single()

        assertEquals("unknown-source-membership", unknown.providerListId)
        assertEquals(99, unknown.providerSource)
        assertEquals(AccountSavedResourceKind.Unknown, unknown.savedResourceKind)
        assertNull(unknown.canonicalPlaylist)
        assertEquals("creator-list", unknown.creator?.providerListId)
    }

    @Test
    fun missingSavedSourceRemainsUnknownWhilePreservingLegacyPlaylistProjection() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(
                    200,
                    playlistEnvelope(
                        totalVersion = 91,
                        listCount = 1,
                        collectCount = 1,
                        rows = listOf(
                            playlistRow(
                                listId = "legacy-saved",
                                gid = "legacy-global",
                                type = 1,
                                isDef = 0,
                                title = "Legacy Saved",
                            ),
                        ),
                    ),
                ),
            ),
        )

        val result = KugouAccountReadRepository(pageSize = 30, maxPages = 2)
            .readPlaylists(context(responses)) as AccountReadResult.Success
        val legacy = result.value.playlists.single()

        assertNull(legacy.providerSource)
        assertEquals(AccountSavedResourceKind.Unknown, legacy.savedResourceKind)
        assertEquals(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "legacy-global"),
            legacy.canonicalPlaylist,
        )
    }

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

        val membership = factory.membership(
            providerListId = "3003",
            page = 3,
            pageSize = 20,
            snap = "snap-a",
            providerType = 0,
        )
        assertEquals(ACCOUNT_READ_PURPOSE, membership.purpose)
        assertEquals("/cloudlist.service/v5/get_list_all_file", membership.endpoint)
        assertEquals("POST", membership.method)
        assertTrue(membership.query.isEmpty())
        val membershipBody = JsonParser.parseString(requireNotNull(membership.body)).asJsonObject
        assertEquals(setOf("listid", "pagesize", "type", "page", "area_code", "snap"), membershipBody.keySet())
        assertTrue(membershipBody["listid"].asJsonPrimitive.isNumber)
        assertEquals(3003, membershipBody["listid"].asInt)
        assertEquals(0, membershipBody["type"].asInt)
        assertTrue(membershipBody["type"].asJsonPrimitive.isNumber)
        assertTrue(membershipBody["area_code"].asJsonPrimitive.isString)
        assertEquals("1", membershipBody["area_code"].asString)
        assertEquals("snap-a", membershipBody["snap"].asString)
        val freshMembership = factory.membership("3003", page = 1, pageSize = 20, snap = null, providerType = 0)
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
    fun authoritativeRootProviderTypePropagatesIntoMembershipV5BodyForOwnedAndFavorites() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(
                    200,
                    playlistEnvelope(
                        totalVersion = 1,
                        listCount = 2,
                        collectCount = 1,
                        rows = listOf(
                            playlistRow("3003", "global-owned", 0, 0, "Owned"),
                            playlistRow("3004", "global-favorites", 1, 2, "Favorites"),
                        ),
                    ),
                ),
                membershipWireResponse(
                    count = 0,
                    beginIndex = 0,
                    page = 1,
                    pageSize = 300,
                    snap = "0",
                    info = emptyList(),
                    providerListId = "3003",
                ),
                membershipWireResponse(
                    count = 0,
                    beginIndex = 0,
                    page = 1,
                    pageSize = 300,
                    snap = "0",
                    info = emptyList(),
                    providerListId = "3004",
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val context = context(responses, requests)
        val repository = KugouAccountReadRepository(pageSize = 30, maxPages = 4)
        val root = repository.readPlaylists(context) as AccountReadResult.Success
        val owned = root.value.playlists.single { it.providerListId == "3003" }
        val favorites = requireNotNull(root.value.favorites)

        assertTrue(
            repository.readPlaylistMembership(context, owned.providerListId, requireNotNull(owned.providerType))
                is AccountReadResult.Success,
        )
        assertTrue(
            repository.readPlaylistMembership(context, favorites.providerListId, requireNotNull(favorites.providerType))
                is AccountReadResult.Success,
        )

        val membershipBodies = requests.drop(1).map { request ->
            JsonParser.parseString(requireNotNull(request.body)).asJsonObject
        }
        assertEquals(listOf("3003", "3004"), membershipBodies.map { it["listid"].asString })
        assertEquals(listOf(0, 1), membershipBodies.map { it["type"].asInt })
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
                membershipEnvelope(3, 0, listOf(
                    """{"mixsongid":101,"fileid":1}""",
                    """{"mixsongid":102,"fileid":2}""",
                )),
                membershipEnvelope(3, 2, emptyList()),
            ),
        )

        val result = KugouAccountReadRepository(pageSize = 2, maxPages = 4)
            .readPlaylistMembership(context(responses), "3003", 0)

        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), result)
    }

    @Test
    fun membership_identitylessFinalRowCompletesAuthoritativeRawTotal() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                membershipEnvelope(3, 0, listOf(
                    """{"mixsongid":101,"fileid":1}""",
                    """{"mixsongid":102,"fileid":2}""",
                    """{"fileid":3}""",
                )),
            ),
        )

        val result = KugouAccountReadRepository(pageSize = 2, maxPages = 4)
            .readPlaylistMembership(context(responses), "3003", 0) as AccountReadResult.Success

        assertEquals(3, result.value.providerTotalCount)
        assertEquals(3, result.value.rawRowCount)
        assertEquals(1, result.value.unresolvedRowCount)
        assertEquals(listOf("101", "102"), result.value.items.map { it.canonicalSong.nativeId })
    }

    @Test
    fun membership_usesMixSongIdOnly_countsIdentitylessRows_andPreservesProviderOrderingEvidence() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                membershipEnvelope(
                    count = 3,
                    beginIndex = 0,
                    items = listOf(
                        """{"mixsongid":202,"fileid":22,"list_sort":2,"collect_time":200}""",
                        """{"fileid":3,"list_sort":3,"collect_time":300}""",
                        """{"mix_song_id":201,"fileid":21,"sort":1,"collecttime":100}""",
                    ),
                    providerListId = "3009",
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val repository = KugouAccountReadRepository(pageSize = 2, maxPages = 4)
        val result = repository.readPlaylistMembership(
            context(responses, requests),
            providerListId = "3009",
            providerType = 0,
        ) as AccountReadResult.Success

        assertEquals(listOf(1), requests.map { requestPage(it) })
        assertEquals(3, result.value.providerTotalCount)
        assertEquals(3, result.value.rawRowCount)
        assertEquals(1, result.value.unresolvedRowCount)
        assertEquals(listOf("201", "202"), result.value.items.map { it.canonicalSong.nativeId })
        assertEquals(listOf("21", "22"), result.value.items.map { it.providerFileId })
        assertEquals(listOf(1.0, 2.0), result.value.items.map { it.providerFsort })
        assertEquals(listOf(100L, 200L), result.value.items.map { it.collectTime })
        assertEquals(listOf(2, 0), result.value.items.map { it.providerPosition })
        assertTrue(result.value.items.none { it.canonicalSong.nativeId == "identityless" })
    }

    @Test
    fun membership_collectTimeIsPreservedWithoutGuessingGenericSortDirection() = runBlocking {
        val response = membershipEnvelope(
                count = 2,
                beginIndex = 0,
                items = listOf(
                    """{"mixsongid":301,"fileid":31,"collect_time":100}""",
                    """{"mixsongid":302,"fileid":32,"collect_time":300}""",
                ),
        )
        val result = KugouAccountReadRepository(pageSize = 30, maxPages = 2)
            .readPlaylistMembership(context(ArrayDeque(listOf(response))), "3003", 0) as AccountReadResult.Success

        assertEquals(listOf("301", "302"), result.value.items.map { it.canonicalSong.nativeId })
        assertEquals(listOf(100L, 300L), result.value.items.map { it.collectTime })
    }

    @Test
    fun membership_v5ChainsSnapPreservesFractionalFsortAndOfficialBasePresentation_thenFreshReadResetsSnap() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                membershipEnvelopeV5(
                        count = 2,
                        listVersion = 41,
                        page = 1,
                        pageSize = 300,
                        snap = "snap-a",
                        info = listOf(
                            """{"fileid":31,"mixsongid":301,"hash":"row-hash-a","fsort":1.25,"collecttime":100,"song":{"base":{"album_audio_id":1301,"audio_id":2301,"album_id":3301,"songname":"Title A","author_name":"Artist A","album_name":"Album A"}}}""",
                            """{"fileid":32,"mixsongid":302,"hash":"row-hash-b","fsort":2.75,"collecttime":200,"song":{"base":{"album_audio_id":1302,"audio_id":2302,"album_id":3302,"songname":"Title B","author_name":"Artist B"}}}""",
                        ),
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val repository = KugouAccountReadRepository(pageSize = 1, maxPages = 4)
        val result = repository.readPlaylistMembership(context(responses, requests), "3009", 0) as AccountReadResult.Success

        assertEquals(1, requests.size)
        assertFalse(JsonParser.parseString(requireNotNull(requests[0].body)).asJsonObject.has("snap"))
        assertEquals(listOf(1.25, 2.75), result.value.items.map { it.providerFsort })
        assertEquals(listOf(0, 1), result.value.items.map { it.providerPosition })
        assertEquals("31", result.value.presentations[0].membership.providerFileId)
        assertEquals("301", result.value.presentations[0].membership.canonicalSong.nativeId)
        assertEquals("301", RemoteCatalogRef.parseCanonicalId(requireNotNull(result.value.presentations[0].song).id)?.nativeId)
        assertEquals("Title A", result.value.presentations[0].song?.title)
        assertEquals("Artist A", result.value.presentations[0].song?.artist)
        assertEquals("Album A", result.value.presentations[0].song?.album)
        assertEquals(AudioQuality.Unknown, result.value.presentations[0].song?.quality)
        assertEquals("row-hash-a", result.value.presentations[0].song?.hash)
        assertEquals("1301", result.value.presentations[0].song?.providerAlbumAudioId)
        assertEquals("3301", result.value.presentations[0].song?.providerAlbumId)
        assertTrue(result.value.presentations[0].song?.providerAlbumAudioId != "301")
        assertTrue(result.value.presentations[0].song?.providerAlbumAudioId != "2301")
        assertNull(result.value.presentations[0].song?.durationMs)
        assertNull(result.value.presentations[0].providerWriteMetadata)
        assertNull(result.value.presentations[1].providerWriteMetadata)

        val freshRequests = mutableListOf<AuthenticatedRequest>()
        repository.readPlaylistMembership(
            context(
                ArrayDeque(
                    listOf(
                        membershipEnvelopeV5(0, 42, 1, 300, "0", emptyList()),
                    ),
                ),
                freshRequests,
            ),
            "3009",
            0,
        )
        assertFalse(JsonParser.parseString(requireNotNull(freshRequests.single().body)).asJsonObject.has("snap"))
    }

    @Test
    fun membership_v5NonpositiveOrMissingAlbumAudioIdRemainsNullAndNeverFallsBackToAudioId() = runBlocking {
        val response = membershipEnvelopeV5(
            count = 2,
            listVersion = 43,
            page = 1,
            pageSize = 300,
            snap = "snap-provider-id-boundary",
            info = listOf(
                """{"fileid":41,"mixsongid":401,"song":{"base":{"album_audio_id":0,"audio_id":2401,"album_id":0,"songname":"Zero provider ids"}}}""",
                """{"fileid":42,"mixsongid":402,"song":{"base":{"audio_id":2402,"songname":"Missing provider ids"}}}""",
            ),
        )

        val result = KugouAccountReadRepository()
            .readPlaylistMembership(context(ArrayDeque(listOf(response))), "3009", 0) as AccountReadResult.Success

        assertEquals(listOf("401", "402"), result.value.items.map { it.canonicalSong.nativeId })
        result.value.presentations.map { requireNotNull(it.song) }.forEach { song ->
            assertNull(song.providerAlbumAudioId)
            assertNull(song.providerAlbumId)
            assertNull(song.hash)
            assertNull(song.durationMs)
            assertNull(song.artworkUrl)
            assertEquals(AudioQuality.Unknown, song.quality)
        }
    }

    @Test
    fun membership_v5MalformedEmbeddedSongKeepsAuthoritativeMembershipWithNullPresentationSong() = runBlocking {
        val response = membershipEnvelopeV5(
                count = 1,
                listVersion = 9,
                page = 1,
                pageSize = 300,
                snap = "0",
                info = listOf(
                    """{"fileid":31,"mixsongid":301,"fsort":3.5,"song":{"base":{"songname":""}}}""",
                ),
        )
        val result = KugouAccountReadRepository().readPlaylistMembership(
            context(ArrayDeque(listOf(response))),
            "3009",
            0,
        ) as AccountReadResult.Success

        assertEquals(1, result.value.items.size)
        assertEquals("301", result.value.items.single().canonicalSong.nativeId)
        assertEquals(3.5, requireNotNull(result.value.items.single().providerFsort), 0.0)
        assertNull(result.value.presentations.single().song)
    }

    @Test
    fun emptyMalformedProviderAndHttpFailuresRemainConservative() = runBlocking {
        assertEquals(
            0,
            successMembership(membershipEnvelope(0, 0, emptyList())).items.size,
        )
        assertFailure(AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{}}"""), AccountReadFailure.InvalidResponse)
        assertFailure(
            AuthenticatedResponse(200, """{"status":1,"data":{"count":0,"items":[]}}"""),
            AccountReadFailure.InvalidResponse,
        )
        assertFailure(
            failureWireResponse(29999),
            AccountReadFailure.ProviderFailure(29999, null),
        )
        assertFailure(
            AuthenticatedResponse(200, """{"status":0,"error_code":20017,"error_msg":"expired"}"""),
            AccountReadFailure.InvalidResponse,
        )
        assertFailure(
            AuthenticatedResponse(200, """{"status":0,"error_code":20028,"error_msg":"risk","ssaCode":"event-1"}"""),
            AccountReadFailure.InvalidResponse,
        )
        assertFailure(
            AuthenticatedResponse(200, """{"status":0,"error_code":20028,"error_msg":"risk"}"""),
            AccountReadFailure.InvalidResponse,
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
                        membershipEnvelope(
                                count = 0,
                                beginIndex = 0,
                                items = listOf("""{"mixsongid":999,"fileid":99}"""),
                        ),
                    ),
                ),
            ),
            "3003",
            0,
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
                        membershipEnvelope(2, 0, listOf("""{"mixsongid":101,"fileid":1}""")),
                        membershipEnvelope(2, 5, listOf("""{"mixsongid":102,"fileid":2}""")),
                    ),
                ),
            ),
            "3003",
            0,
        )
        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), skippedMembershipOffset)
    }

    @Test
    fun liteRoot_classifiesFavoritesDefaultOwnedSaved_andUsesCompleteV8Snapshot() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(
                    200,
                    litePlaylistEnvelope(
                        totalVersion = 9,
                        listCount = 3,
                        rows = listOf(
                            litePlaylistRow("101", 0, null, "我喜欢", 8),
                            litePlaylistRow("102", 0, 1, "默认收藏", 0),
                        ),
                    ),
                ),
                AuthenticatedResponse(
                    200,
                    litePlaylistEnvelope(
                        totalVersion = 9,
                        listCount = 3,
                        rows = listOf(litePlaylistRow("103", 1, null, "我喜欢", 6)),
                    ),
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountReadRepository(pageSize = 2, maxPages = 3)
            .readPlaylists(liteContext(responses, requests)) as AccountReadResult.Success

        assertEquals(listOf(1, 2), requests.map(::requestPage))
        assertTrue(requests.all { it.backend == com.wenking.samoyedmusic.core.remote.KugouBackend.LITE })
        assertTrue(requests.all { it.endpoint == "/cloudlist.service/v8/get_all_list" })
        assertTrue(requests.all { it.query.isEmpty() })
        assertEquals("101", requireNotNull(result.value.favorites).providerListId)
        assertEquals(AccountPlaylistSystemKind.Favorites, result.value.playlists[0].systemKind)
        assertEquals(AccountPlaylistSystemKind.DefaultCollection, result.value.playlists[1].systemKind)
        assertEquals(AccountPlaylistRelationship.Saved, result.value.playlists[2].relationship)
        assertEquals(AccountPlaylistSystemKind.Regular, result.value.playlists[2].systemKind)

        val presentation = AccountLibraryPresentationState.from(AccountLibraryState.Content(result.value))
            as AccountLibraryPresentationState.Content
        assertTrue(presentation.owned.isEmpty())
        assertEquals(listOf("103"), presentation.saved.map { it.routeRef.providerListId })
    }

    @Test
    fun liteV3Members_keepIdentityHashMetadataAndProviderOrderDistinct() = runBlocking {
        com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics.clearForTesting()
        val hashTop = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val hash128 = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"
        val responses = ArrayDeque(
            listOf(
                liteMembershipEnvelope(
                    count = 2,
                    listVersion = 77,
                    rows = listOf(
                        """{"fileid":11,"mixsongid":9001,"hash":"$hashTop","album_id":"55","songname":"Artist - Track","singername":"Artist","albuminfo":{"name":"Album"},"cover":"https://example.invalid/a.jpg","timelen":180000,"sort":9,"relate_goods":[{"level":2,"hash":"$hash128"}]}""",
                        """{"fileid":12,"mixsongid":9002,"hash":"cccccccccccccccccccccccccccccccc","songname":"Second","singername":"Singer","timelen":200000,"sort":1}""",
                    ),
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountReadRepository(maxPages = 3).readPlaylistMembership(
            liteContext(responses, requests),
            "3003",
            0,
        ) as AccountReadResult.Success

        val first = result.value.presentations[0]
        assertEquals("11", first.membership.providerFileId)
        assertEquals("9001", first.membership.canonicalSong.nativeId)
        assertEquals(0, first.membership.providerPosition)
        assertEquals("9001", RemoteCatalogRef.parseCanonicalId(requireNotNull(first.song).id)?.nativeId)
        assertEquals(hashTop, first.song.hash)
        assertEquals("Track", first.song.title)
        assertEquals("Artist", first.song.artist)
        assertEquals("Album", first.song.album)
        assertEquals("55", first.song.providerAlbumId)
        assertNull(first.song.providerAlbumAudioId)
        assertNull(first.song.providerAudioId)
        val hashEvidence = requireNotNull(
            com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics.snapshotForTesting("9001"),
        )
        assertEquals(hashTop, hashEvidence.favoriteTopLevelHash)
        assertEquals(hash128.lowercase(), hashEvidence.favoriteLevel2Hash)
        assertEquals(hashTop, hashEvidence.favoriteSelectedHash)
        assertNull(first.providerWriteMetadata)
        assertEquals(listOf("9001", "9002"), result.value.items.map { it.canonicalSong.nativeId })
        val body = JsonParser.parseString(requireNotNull(requests.single().body)).asJsonObject
        assertEquals("/cloudlist.service/v3/get_list_all_file", requests.single().endpoint)
        assertTrue(body["area_code"].asJsonPrimitive.isString)
        assertEquals("1", body["area_code"].asString)
        assertFalse(body.has("snap"))
        assertFalse(body.has("list_ver"))
    }

    @Test
    fun liteV3Members_level2HashRemainsEvidenceButNeverPromotesWhenTopLevelMissing() = runBlocking {
        com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics.clearForTesting()
        val level2 = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        val response = liteMembershipEnvelope(
            count = 1,
            listVersion = 78,
            rows = listOf(
                """{"fileid":13,"mixsongid":9003,"songname":"Track","singername":"Artist","timelen":180000,"relate_goods":[{"level":2,"hash":"$level2"}]}""",
            ),
        )
        val result = KugouAccountReadRepository().readPlaylistMembership(
            liteContext(ArrayDeque(listOf(response))),
            "3003",
            0,
        ) as AccountReadResult.Success

        val song = requireNotNull(result.value.presentations.single().song)
        assertNull(song.hash)
        val evidence = requireNotNull(
            com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics.snapshotForTesting("9003"),
        )
        assertNull(evidence.favoriteTopLevelHash)
        assertEquals(level2, evidence.favoriteLevel2Hash)
        assertNull(evidence.favoriteSelectedHash)
    }

    @Test
    fun liteV3Members_loadAllPagesBeforeComplete_andRejectPartialOrDuplicateMembership() = runBlocking {
        fun row(index: Int): String =
            """{"fileid":$index,"mixsongid":${9000 + index},"hash":"${"%032x".format(index)}","songname":"Song $index","singername":"Artist","timelen":180000,"sort":${301 - index}}"""
        val requests = mutableListOf<AuthenticatedRequest>()
        val complete = KugouAccountReadRepository(maxPages = 3).readPlaylistMembership(
            liteContext(
                ArrayDeque(
                    listOf(
                        liteMembershipEnvelope(301, 88, (1..300).map(::row)),
                        liteMembershipEnvelope(301, 88, listOf(row(301))),
                    ),
                ),
                requests,
            ),
            "3003",
            0,
        ) as AccountReadResult.Success
        assertEquals(listOf(1, 2), requests.map(::requestPage))
        assertEquals(301, complete.value.rawRowCount)
        assertEquals("9001", complete.value.items.first().canonicalSong.nativeId)
        assertEquals("9301", complete.value.items.last().canonicalSong.nativeId)

        val partial = KugouAccountReadRepository(maxPages = 3).readPlaylistMembership(
            liteContext(ArrayDeque(listOf(liteMembershipEnvelope(301, 88, (1..299).map(::row))))),
            "3003",
            0,
        )
        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), partial)

        val duplicate = KugouAccountReadRepository(maxPages = 2).readPlaylistMembership(
            liteContext(
                ArrayDeque(
                    listOf(
                        liteMembershipEnvelope(
                            2,
                            88,
                            listOf(row(1), row(1).replace("\"mixsongid\":9001", "\"mixsongid\":9999")),
                        ),
                    ),
                ),
            ),
            "3003",
            0,
        )
        assertEquals(AccountReadResult.Failure(AccountReadFailure.InvalidResponse), duplicate)
    }

    @Test
    fun liteV3_validEmptyAndProviderFailureRemainDistinct() = runBlocking {
        val empty = KugouAccountReadRepository().readPlaylistMembership(
            liteContext(ArrayDeque(listOf(liteMembershipEnvelope(0, 3, emptyList(), omitInfo = true)))),
            "3003",
            0,
        ) as AccountReadResult.Success
        assertTrue(empty.value.items.isEmpty())

        val failed = KugouAccountReadRepository().readPlaylistMembership(
            liteContext(ArrayDeque(listOf(AuthenticatedResponse(200, """{"status":0,"error_code":20017}""")))),
            "3003",
            0,
        )
        assertEquals(AccountReadResult.Failure(AccountReadFailure.SessionExpired), failed)
    }

    private suspend fun successMembership(response: AuthenticatedResponse) =
        (KugouAccountReadRepository(pageSize = 30, maxPages = 2)
            .readPlaylistMembership(context(ArrayDeque(listOf(response))), "3003", 0) as AccountReadResult.Success).value

    private suspend fun assertFailure(response: AuthenticatedResponse, expected: AccountReadFailure) {
        val actual = KugouAccountReadRepository(pageSize = 30, maxPages = 2)
            .readPlaylistMembership(context(ArrayDeque(listOf(response))), "3003", 0)
        assertEquals(AccountReadResult.Failure(expected), actual)
    }

    private fun context(
        responses: ArrayDeque<AuthenticatedResponse>,
        requests: MutableList<AuthenticatedRequest> = mutableListOf(),
    ): AuthenticatedRequestContext = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        sessionGeneration = SessionGeneration(7),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { request ->
            requests += request
            responses.removeFirst()
        },
    )

    private fun liteContext(
        responses: ArrayDeque<AuthenticatedResponse>,
        requests: MutableList<AuthenticatedRequest> = mutableListOf(),
    ): AuthenticatedRequestContext = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("lite-mid", "lite-uuid", "lite-dfid", "lite-device"),
        executor = AuthenticatedRequestExecutor { request ->
            requests += request
            responses.removeFirst()
        },
        sessionNamespace = KugouSessionNamespace.LITE,
    )

    private fun litePlaylistEnvelope(
        totalVersion: Long,
        listCount: Int,
        rows: List<String>,
    ): String =
        """{"status":1,"data":{"userid":42,"list_count":$listCount,"collect_count":0,"total_ver":$totalVersion,"info":[${rows.joinToString()}]}}"""

    private fun litePlaylistRow(
        listId: String,
        type: Int,
        isDef: Int?,
        title: String,
        count: Int,
    ): String = buildString {
        append("{\"listid\":").append(listId)
        append(",\"type\":").append(type)
        isDef?.let { append(",\"is_def\":").append(it) }
        append(",\"name\":\"").append(title).append("\"")
        append(",\"list_ver\":7,\"count\":").append(count)
        append(",\"global_collection_id\":\"global-").append(listId).append("\"}")
    }

    private fun liteMembershipEnvelope(
        count: Int,
        listVersion: Int,
        rows: List<String>,
        omitInfo: Boolean = false,
    ): AuthenticatedResponse = AuthenticatedResponse(
        200,
        buildString {
            append("""{"status":1,"data":{"userid":42,"listid":3003,"count":$count,"list_ver":$listVersion""")
            if (!omitInfo) append(""","info":[${rows.joinToString()}]""")
            append("}}")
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
        source: Int? = null,
    ): String = buildString {
        append("{\"listid\":\"").append(listId).append("\"")
        gid?.let { append(",\"global_collection_id\":\"").append(it).append("\"") }
        append(",\"name\":\"").append(title).append("\"")
        append(",\"intro\":\"Intro\",\"pic\":\"https://example.invalid/cover.jpg\",\"count\":9")
        append(",\"type\":").append(type)
        source?.let { append(",\"source\":").append(it) }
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

    private fun membershipEnvelope(
        count: Int,
        beginIndex: Int?,
        items: List<String>,
        providerListId: String = "3003",
    ): AuthenticatedResponse {
        val info = items.map { item ->
            val row = JsonParser.parseString(item).asJsonObject
            message(
                row.longField("fileid")?.let { f(1, 0, varint(it)) },
                (row.longField("mixsongid") ?: row.longField("mix_song_id"))?.let { f(2, 0, varint(it)) },
                (row.doubleField("fsort") ?: row.doubleField("sort") ?: row.doubleField("list_sort"))?.let { f(5, 1, double(it)) },
                (row.longField("collect_time") ?: row.longField("collecttime"))?.let { f(7, 0, varint(it)) },
            )
        }
        return membershipWireResponse(count, beginIndex, null, null, null, info, providerListId)
    }

    private fun membershipWireResponse(
        count: Int,
        beginIndex: Int?,
        page: Int?,
        pageSize: Int?,
        snap: String?,
        info: List<ByteArray>,
        providerListId: String = "3003",
    ): AuthenticatedResponse {
        val fields = mutableListOf<Field?>(
            f(1, 0, varint(42)), f(2, 0, varint(providerListId.toLong())),
            f(3, 0, varint(41)), f(5, 0, varint(count.toLong())),
        )
        beginIndex?.let { fields += f(4, 2, string("cursor-$it")) }
        page?.let { fields += f(6, 0, varint(it.toLong())) }
        pageSize?.let { fields += f(7, 0, varint(it.toLong())) }
        snap?.let { fields += f(9, 2, string(it)) }
        info.forEach { fields += f(8, 2, it) }
        val bytes = message(f(1, 0, varint(1)), f(2, 0, varint(0)), f(3, 2, message(*fields.toTypedArray())))
        return AuthenticatedResponse(200, "legacy-json-must-not-be-used", bytes)
    }

    private fun membershipEnvelopeV5(
        count: Int,
        listVersion: Int,
        page: Int,
        pageSize: Int,
        snap: String,
        info: List<String>,
    ): AuthenticatedResponse {
        val wireInfo = info.map { item ->
            val row = JsonParser.parseString(item).asJsonObject
            message(
                row.longField("fileid")?.let { f(1, 0, varint(it)) },
                (row.longField("mixsongid") ?: row.longField("mix_song_id"))?.let { f(2, 0, varint(it)) },
                row.stringField("hash")?.let { f(4, 2, string(it)) },
                (row.doubleField("fsort") ?: row.doubleField("sort") ?: row.doubleField("list_sort"))?.let { f(5, 1, double(it)) },
                row.longField("collecttime")?.let { f(7, 0, varint(it)) },
                row.get("song")?.takeIf { it.isJsonObject }?.asJsonObject?.takeIf { it.getAsJsonObject("base")?.stringField("songname").orEmpty().isNotBlank() }?.let { f(8, 2, songWire(it)) },
            )
        }
        val dataFields = mutableListOf<Field?>(
            f(1, 0, varint(42)), f(2, 0, varint(3009)),
            f(3, 0, varint(listVersion.toLong())), f(4, 2, string("cursor-$page")),
            f(5, 0, varint(count.toLong())), f(6, 0, varint(page.toLong())),
            f(7, 0, varint(pageSize.toLong())), f(9, 2, string(snap)),
        )
        wireInfo.forEach { dataFields += f(8, 2, it) }
        return AuthenticatedResponse(200, "legacy-json-must-not-be-used", message(f(1, 0, varint(1)), f(2, 0, varint(0)), f(3, 2, message(*dataFields.toTypedArray()))))
    }

    private fun membershipEnvelopeV5Json(
        count: Int,
        listVersion: Int,
        page: Int,
        pageSize: Int,
        snap: String,
        info: List<String>,
    ): String =
        """{"status":1,"error_code":0,"data":{"userid":"provider-user-42","listid":"list-9","list_ver":$listVersion,"cursor":0,"count":$count,"page":$page,"pagesize":$pageSize,"snap":"$snap","info":[${info.joinToString()}]}}"""

    private fun songWire(song: JsonObject): ByteArray {
        val base = song.get("base")?.takeIf { it.isJsonObject }?.asJsonObject?.let { value ->
            message(
                value.longField("album_audio_id")?.let { f(1, 0, varint(it)) },
                value.longField("audio_id")?.let { f(3, 0, varint(it)) },
                value.longField("album_id")?.let { f(4, 0, varint(it)) },
                value.stringField("songname")?.let { f(5, 2, string(it)) },
                value.stringField("author_name")?.let { f(6, 2, string(it)) },
                value.stringField("album_name")?.let { f(7, 2, string(it)) },
            )
        }
        return message(base?.let { f(1, 2, it) })
    }

    private fun failureWireResponse(errorCode: Int): AuthenticatedResponse =
        AuthenticatedResponse(200, "legacy-json-must-not-be-used", message(f(1, 0, varint(0)), f(2, 0, varint(errorCode.toLong()))))

    private fun JsonObject.stringField(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.doubleField(name: String): Double? = get(name)?.takeIf { it.isJsonPrimitive }?.asDouble
    private fun JsonObject.longField(name: String): Long? = get(name)?.takeIf { it.isJsonPrimitive }?.asLong
    private fun string(value: String): ByteArray = value.toByteArray()
    private fun double(value: Double): ByteArray = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putDouble(value).array()
    private fun varint(value: Long): ByteArray = ByteArrayOutputStream().also { out ->
        var remaining = value
        while (remaining and -128L != 0L) { out.write((remaining.toInt() and 127) or 128); remaining = remaining ushr 7 }
        out.write(remaining.toInt())
    }.toByteArray()
    private data class Field(val number: Int, val wireType: Int, val payload: ByteArray)
    private fun f(number: Int, wireType: Int, payload: ByteArray) = Field(number, wireType, payload)
    private fun message(vararg fields: Field?): ByteArray = ByteArrayOutputStream().also { out ->
        fields.filterNotNull().forEach { field ->
            out.write(varint(((field.number shl 3) or field.wireType).toLong()))
            if (field.wireType == 2) out.write(varint(field.payload.size.toLong()))
            out.write(field.payload)
        }
    }.toByteArray()
}
