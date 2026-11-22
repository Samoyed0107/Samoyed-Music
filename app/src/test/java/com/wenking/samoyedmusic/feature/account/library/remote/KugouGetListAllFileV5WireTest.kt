package com.wenking.samoyedmusic.feature.account.library.remote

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
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSong
import com.wenking.samoyedmusic.feature.account.write.remote.AccountWriteDestinationContext
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteRequestFactory
import com.wenking.samoyedmusic.feature.account.write.remote.allocate
import com.wenking.samoyedmusic.feature.account.write.remote.toDestinationOrderTruth
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouGetListAllFileV5WireTest {
    @Test
    fun malformedBoundedOptionalAlbumInfoPreservesMembershipAndFollowingBase() = runBlocking {
        val album = message(f(5, 0, varint(7)))
        val row = message(
            f(1, 0, varint(1)), f(2, 0, varint(42424242L)), f(5, 1, double(1.0)),
            f(8, 2, message(
                f(5, 2, album),
                f(1, 2, message(f(4, 0, varint(99)), f(5, 2, string("Song")), f(6, 2, string("Artist")))),
            )),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val responses = ArrayDeque(listOf(AuthenticatedResponse(200, "binary",
            bodyBytes = response(1, 0, data(count = 1, info = listOf(row))))))
        val result = KugouAccountReadRepository().readPlaylistMembership(context(responses, requests), "3003", 0)
            as AccountReadResult.Success
        assertEquals("1", result.value.items.single().providerFileId)
        assertEquals("Song", result.value.presentations.single().song?.title)
        assertNull(result.value.presentations.single().song?.artworkUrl)
        assertEquals(1, requests.size)
    }

    @Test
    fun officialAlbumInfoCover_isOptionalMetadataAndDoesNotAddRequests() = runBlocking {
        // Official PbResp.albumInfo tag 5; albumInfo.cover STRING tag 5 (qf6/m, qf6/q).
        fun row(index: Int, cover: String?) = message(
            f(1, 0, varint(index.toLong() + 1)),
            f(2, 0, varint(42424242L)),
            f(5, 1, double(index.toDouble())),
            f(8, 2, message(
                f(1, 2, message(f(4, 0, varint(99)), f(5, 2, string("Song")), f(6, 2, string("Artist")))),
                f(5, 2, message(f(1, 0, varint(99)), f(5, 2, string(cover.orEmpty())))),
            )),
        )
        val calls = mutableListOf<AuthenticatedRequest>()
        val first = (0 until 300).map { row(it, "http://imge.kugou.com/a/{size}.jpg") }
        val rest = (300 until 420).map { row(it, if (it == 419) null else "https://img.example/a.jpg") }
        val responses = ArrayDeque(listOf(
            AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 420, snap = "snap-1", info = first))),
            AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 420, page = 2, snap = "snap-2", info = rest))),
        ))
        val result = KugouAccountReadRepository().readPlaylistMembership(context(responses, calls), "3003", 0)
            as AccountReadResult.Success
        assertEquals(420, result.value.presentations.size)
        assertEquals(2, calls.size)
        assertEquals("https://imge.kugou.com/a/400.jpg", result.value.presentations.first().song?.artworkUrl)
        assertNull(result.value.presentations.last().song?.artworkUrl)
        assertEquals((1..420).map(Int::toString), result.value.items.map { it.providerFileId })
    }

    @Test
    fun acceptedStandardScalarWireTypesDecode() {
        val row = message(
            f(1, 0, varint(73)), f(2, 0, varint(9000000001L)),
            f(3, 2, string("ext")), f(4, 2, string("HASH")),
            f(5, 1, double(1.25)), f(6, 0, varint(5)), f(7, 0, varint(123)),
        )
        val payload = message(
            f(1, 0, varint(42)), f(2, 0, varint(3003)), f(3, 0, varint(9)),
            f(4, 2, string("next-cursor")), f(5, 0, varint(1)),
            f(6, 0, varint(1)), f(7, 0, varint(300)), f(8, 2, row),
        )
        val decoded = KugouGetListAllFileV5WireDecoder.decode(response(1, 0, payload))
        assertEquals(42L, decoded.data?.userid)
        assertEquals(3003, decoded.data?.listid)
        assertEquals("next-cursor", decoded.data?.cursor)
        assertEquals(73, decoded.data?.info?.single()?.fileid)
        assertEquals(9000000001L, decoded.data?.info?.single()?.mixsongid)
        assertEquals(9, decoded.data?.listVer)
        assertEquals(1, decoded.data?.count)
        assertEquals(1, decoded.data?.page)
        assertEquals(300, decoded.data?.pageSize)
        assertEquals("ext", decoded.data?.info?.single()?.extid)
        assertEquals("HASH", decoded.data?.info?.single()?.hash)
        assertEquals(1.25, decoded.data?.info?.single()?.fsort)
        assertEquals(5L, decoded.data?.info?.single()?.flags)
        assertEquals(123L, decoded.data?.info?.single()?.collecttime)
    }

    @Test
    fun fsortProto3Default_absentEqualsExplicitZero_andNonZeroIsPreserved() {
        fun decodeFsort(row: ByteArray) = requireNotNull(
            KugouGetListAllFileV5WireDecoder.decode(
                response(1, 0, data(count = 1, info = listOf(row))),
            ).data,
        ).info.single().fsort

        val absent = decodeFsort(message(
            f(1, 0, varint(73)),
            f(2, 0, varint(101)),
        ))
        val explicitZero = decodeFsort(message(
            f(1, 0, varint(74)),
            f(2, 0, varint(102)),
            f(5, 1, double(0.0)),
        ))
        val nonZero = decodeFsort(message(
            f(1, 0, varint(75)),
            f(2, 0, varint(103)),
            f(5, 1, double(-3.25)),
        ))

        assertEquals(0.0, absent ?: Double.NaN, 0.0)
        assertEquals(0.0, explicitZero ?: Double.NaN, 0.0)
        assertEquals(absent ?: Double.NaN, explicitZero ?: Double.NaN, 0.0)
        assertEquals(-3.25, nonZero ?: Double.NaN, 0.0)
    }

    @Test
    fun absentField5WireRow_projectsZero_allocatesMinusOne_andBuildsV7Add() = runBlocking {
        val rowWithoutFsort = message(
            f(1, 0, varint(73)),
            f(2, 0, varint(101)),
            f(7, 0, varint(123)),
        )
        val providerBytes = response(1, 0, data(count = 1, info = listOf(rowWithoutFsort)))
        val read = KugouAccountReadRepository().readPlaylistMembership(
            context(
                ArrayDeque(listOf(AuthenticatedResponse(200, "binary", bodyBytes = providerBytes))),
                mutableListOf(),
            ),
            "3003",
            1,
        )

        assertTrue(read is AccountReadResult.Success)
        val snapshot = (read as AccountReadResult.Success).value
        assertEquals(1, snapshot.providerTotalCount)
        assertEquals(1, snapshot.rawRowCount)
        assertEquals(0, snapshot.unresolvedRowCount)
        assertEquals(0.0, snapshot.items.single().providerFsort ?: Double.NaN, 0.0)

        val target = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "202")
        assertTrue(snapshot.items.none { it.canonicalSong == target })
        val allocated = allocate(
            destination = snapshot.toDestinationOrderTruth(),
            originalInputCount = 1,
            eligibleOriginalInputIndices = listOf(0),
        )
        assertTrue(allocated != null)
        assertEquals(-1.0, allocated?.get(0) ?: Double.NaN, 0.0)

        val request = KugouAccountWriteRequestFactory().addSong(
            destination = AccountWriteDestinationContext(
                providerListId = "3003",
                providerListVersion = 9,
                providerType = 1,
            ),
            song = AccountWriteSong(
                canonicalSong = target,
                providerHash = "target-hash",
                name = "Target",
                timelenMs = 210_000L,
                sizeBytes = 123_456L,
                providerBitrate = 320_000,
            ),
            providerFsort = requireNotNull(allocated).getValue(0),
        )

        assertEquals("/cloudlist.service/v7/add_song", request.endpoint)
        val item = JsonParser.parseString(requireNotNull(request.body))
            .asJsonObject["data"].asJsonArray.single().asJsonObject
        assertEquals(-1.0, item["fsort"].asDouble, 0.0)
    }

    @Test
    fun officialShapedNestedPbResp_decodesRequiredBaseAndSkipsUnneededMessages() = runBlocking {
        val base = message(
            f(1, 0, varint(7000000001L)),
            f(3, 0, varint(8000000002L)),
            f(4, 0, varint(9000000003L)),
            f(5, 2, string("Official Title")),
            f(6, 2, string("Official Artist")),
            f(7, 2, string("Official Album")),
        )
        val opaqueMessage = message(
            f(1, 0, varint(7)),
            f(2, 2, string("opaque")),
        )
        val pbResp = message(
            f(1, 2, base),
            f(2, 2, opaqueMessage),
            f(3, 2, opaqueMessage),
            f(4, 2, opaqueMessage),
            f(5, 2, opaqueMessage),
            f(6, 2, opaqueMessage),
            f(7, 2, opaqueMessage),
            f(8, 2, byteArrayOf(1, 2, 3)),
            f(9, 2, message(f(1, 2, string("quality-key")), f(2, 2, opaqueMessage))),
        )
        val aikMessage = message(f(1, 0, varint(1234)), f(2, 2, string("opaque-aik")))
        val row = message(
            f(1, 0, varint(73)),
            f(2, 0, varint(42424242L)),
            f(4, 2, string("MiXeD-Resource-Hash")),
            f(5, 1, double(1.25)),
            f(7, 0, varint(123)),
            f(8, 2, pbResp),
            f(9, 2, aikMessage),
        )
        val providerBytes = response(1, 0, data(count = 1, info = listOf(row)))

        val decodedRow = requireNotNull(KugouGetListAllFileV5WireDecoder.decode(providerBytes).data).info.single()
        val decodedBase = requireNotNull(requireNotNull(decodedRow.song).base)
        assertEquals(7000000001L, decodedBase.albumAudioId)
        assertEquals(8000000002L, decodedBase.audioId)
        assertEquals(9000000003L, decodedBase.albumId)
        assertEquals("Official Title", decodedBase.songName)
        assertEquals("Official Artist", decodedBase.authorName)
        assertEquals("Official Album", decodedBase.albumName)

        val result = KugouAccountReadRepository().readPlaylistMembership(
            context(ArrayDeque(listOf(AuthenticatedResponse(200, "binary", bodyBytes = providerBytes))), mutableListOf()),
            "3003",
            0,
        )
        assertTrue(result is AccountReadResult.Success)
        val snapshot = (result as AccountReadResult.Success).value
        assertEquals("42424242", snapshot.items.single().canonicalSong.nativeId)
        val projected = requireNotNull(snapshot.presentations.single().song)
        assertEquals("MiXeD-Resource-Hash", projected.hash)
        assertEquals("Official Title", projected.title)
        assertEquals("Official Artist", projected.artist)
        assertEquals("Official Album", projected.album)
        assertEquals("7000000001", projected.providerAlbumAudioId)
        assertEquals("8000000002", projected.providerAudioId)
        assertEquals("9000000003", projected.providerAlbumId)
        val canonicalNativeId = RemoteCatalogRef.parseCanonicalId(projected.id)?.nativeId
        assertEquals("42424242", canonicalNativeId)
        assertEquals(
            4,
            setOf(
                canonicalNativeId,
                projected.providerAlbumAudioId,
                projected.providerAudioId,
                projected.providerAlbumId,
            ).size,
        )
        assertNull(projected.durationMs)
        assertEquals(AudioQuality.Unknown, projected.quality)
        assertNull(projected.artworkUrl)
    }

    @Test
    fun blankV5ResourceHashRemainsNullWithoutFabricatingPlaybackMetadata() = runBlocking {
        val base = message(
            f(1, 0, varint(7001L)),
            f(3, 0, varint(8002L)),
            f(4, 0, varint(9003L)),
            f(5, 2, string("Blank hash")),
        )
        val row = message(
            f(1, 0, varint(73)),
            f(2, 0, varint(4242L)),
            f(4, 2, string("   ")),
            f(8, 2, message(f(1, 2, base))),
        )
        val result = KugouAccountReadRepository().readPlaylistMembership(
            context(
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(
                            200,
                            "binary",
                            bodyBytes = response(1, 0, data(count = 1, info = listOf(row))),
                        ),
                    ),
                ),
                mutableListOf(),
            ),
            "3003",
            0,
        ) as AccountReadResult.Success

        val projected = requireNotNull(result.value.presentations.single().song)
        assertNull(projected.hash)
        assertEquals("7001", projected.providerAlbumAudioId)
        assertEquals("9003", projected.providerAlbumId)
        assertNull(projected.durationMs)
        assertEquals(AudioQuality.Unknown, projected.quality)
    }

    @Test
    fun wrongScalarWireTypesFailClosed() {
        val validIds = arrayOf(f(1, 0, varint(42)), f(2, 0, varint(3003)))
        val badRows = listOf(
            message(f(1, 2, string("73")), f(2, 0, varint(101))),
            message(f(1, 0, varint(73)), f(2, 2, string("101"))),
            message(f(1, 0, varint(73)), f(2, 0, varint(101)), f(5, 0, varint(1))),
        )
        val badData = listOf(
            message(f(1, 2, string("42")), f(2, 0, varint(3003))),
            message(f(1, 0, varint(42)), f(2, 2, string("3003"))),
            message(*validIds, f(4, 0, varint(1))),
        ) + badRows.map { row -> message(*validIds, f(8, 2, row)) }
        badData.forEach { data ->
            assertTrue(runCatching { KugouGetListAllFileV5WireDecoder.decode(response(1, 0, data)) }.isFailure)
        }
    }

    @Test
    fun rootPageSizeRemainsAtMostOneHundredWhileMembershipAcceptsThreeHundred() {
        val factory = KugouAccountReadRequestFactory()
        assertEquals(100, JsonParser.parseString(requireNotNull(factory.playlists(1, 100).body)).asJsonObject["pagesize"].asInt)
        assertTrue(runCatching { factory.playlists(1, 101) }.isFailure)
        assertEquals(300, JsonParser.parseString(requireNotNull(factory.membership("3003", 1, 300, providerType = 0).body)).asJsonObject["pagesize"].asInt)
    }

    @Test
    fun numericWireIdsBecomeCanonicalDomainIdsAndFileIdRemainsOccurrenceIdentity() = runBlocking {
        val bytes = response(1, 0, data(count = 2, info = listOf(
            info(73, 9000000001L, 1.0, 10),
            info(74, 9000000001L, 2.0, 11),
        )))
        val result = KugouAccountReadRepository().readPlaylistMembership(
            context(ArrayDeque(listOf(AuthenticatedResponse(200, "binary", bodyBytes = bytes))), mutableListOf()),
            "3003",
            0,
        )
        assertTrue(result is AccountReadResult.Success)
        val snapshot = (result as AccountReadResult.Success).value
        assertEquals(listOf("73", "74"), snapshot.items.map { it.providerFileId })
        assertEquals(listOf("9000000001", "9000000001"), snapshot.items.map { it.canonicalSong.nativeId })
    }

    @Test
    fun repository_preservesMembershipWhenV5BodyContainsUnknownVarintField() = runBlocking {
        val providerBytes = response(1, 0, data(count = 1, info = listOf(info(73, 9000000001L, 1.25, 123L)))) +
            message(f(99, 0, varint(987654321L)))
        val authenticatedResponse = AuthenticatedResponse(
            200,
            "legacy-json-must-not-be-used",
            bodyBytes = providerBytes,
        )

        val result = KugouAccountReadRepository().readPlaylistMembership(
            context(ArrayDeque(listOf(authenticatedResponse)), mutableListOf()),
            "3003",
            0,
        )

        assertTrue("unknown protobuf field must not discard valid content: $result", result is AccountReadResult.Success)
        val snapshot = (result as AccountReadResult.Success).value
        assertEquals(1, snapshot.rawRowCount)
        assertEquals(listOf("73"), snapshot.items.map { it.providerFileId })
        assertEquals(listOf("9000000001"), snapshot.items.map { it.canonicalSong.nativeId })
    }

    @Test
    fun repository_mapsMalformedV5ProtobufBytesToInvalidResponse() = runBlocking {
        // Field 1 declares a five-byte length-delimited value but only one byte follows.
        val malformedProviderBytes = byteArrayOf(0x0a, 0x05, 0x01)
        val authenticatedResponse = AuthenticatedResponse(
            200,
            "legacy-json-must-not-be-used",
            bodyBytes = malformedProviderBytes,
        )

        val result = runCatching {
            KugouAccountReadRepository().readPlaylistMembership(
                context(ArrayDeque(listOf(authenticatedResponse)), mutableListOf()),
                "3003",
                0,
            )
        }

        assertTrue("malformed protobuf must be converted to a repository result", result.isSuccess)
        assertEquals(
            AccountReadResult.Failure(com.wenking.samoyedmusic.feature.account.library.AccountReadFailure.InvalidResponse),
            result.getOrThrow(),
        )
    }

    @Test
    fun wire_success_empty_unknownAndMalformedFixtures_decodeConservatively() {
        val row = info(1, 101L, 1.25, 123L)
        val decoded = KugouGetListAllFileV5WireDecoder.decode(response(1, 0, data(info = listOf(row), count = 1)))
        assertEquals(1L, decoded.status)
        assertEquals(101L, decoded.data?.info?.single()?.mixsongid)
        assertEquals(1.25, decoded.data?.info?.single()?.fsort)
        assertEquals(9, decoded.data?.listVer)

        val empty = KugouGetListAllFileV5WireDecoder.decode(response(1, 0, data(info = emptyList(), count = 0)))
        assertTrue(empty.data?.info?.isEmpty() == true)

        val unknown = response(1, 0, data(info = emptyList(), count = 0)) + fieldBytes(99, "future")
        assertTrue(KugouGetListAllFileV5WireDecoder.decode(unknown).data?.info?.isEmpty() == true)

        assertTrue(runCatching { KugouGetListAllFileV5WireDecoder.decode(byteArrayOf(0x0a, 0x05, 0x01)) }.isFailure)
        assertTrue(runCatching { KugouGetListAllFileV5WireDecoder.decode("{\"status\":1}".toByteArray()) }.isFailure)
    }

    @Test
    fun unknownGroupsAreSkippedOnlyWhenBalanced() {
        val payload = response(1, 0, data(info = emptyList(), count = 0)) +
            fieldBytes(99, "future") +
            groupedField(100, fieldBytes(101, "nested"))
        assertTrue(KugouGetListAllFileV5WireDecoder.decode(payload).data?.info?.isEmpty() == true)
        assertTrue(runCatching { KugouGetListAllFileV5WireDecoder.decode(groupedStart(100, fieldBytes(101, "nested"))) }.isFailure)
    }

    @Test
    fun deterministicCountAndProviderFailureFixtures_coverPaginationBoundaries() = runBlocking {
        listOf(0, 1, 299, 300, 301, 601).forEach { count ->
            val decoded = KugouGetListAllFileV5WireDecoder.decode(response(1, 0, data(count = count, info = emptyList())))
            assertEquals(count, decoded.data?.count)
            assertTrue(decoded.data?.info?.isEmpty() == true)
        }
        val failure = KugouAccountReadRepository().readPlaylistMembership(
            context(ArrayDeque(listOf(AuthenticatedResponse(200, "binary", bodyBytes = response(0, 20017, data(count = 0, info = emptyList()))))), mutableListOf()),
            "3003",
            0,
        )
        assertTrue(failure is com.wenking.samoyedmusic.feature.account.library.AccountReadResult.Failure)
    }

    @Test
    fun repository_consumesRawBytes_andUsesCountAndSnapPagination() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 301, page = 1, pageSize = 300, snap = "snap-a", info = List(300) { info(it + 1, it.toLong() + 101, it.toDouble(), it.toLong()) }))),
                AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 301, page = 2, pageSize = 300, snap = "snap-b", info = listOf(info(301, 401L, 300.0, 300L))))),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountReadRepository().readPlaylistMembership(context(responses, requests), "3003", 0)
        assertTrue(result is AccountReadResult.Success)
        assertEquals(301, (result as AccountReadResult.Success).value.rawRowCount)
        assertEquals(listOf(1, 2), requests.map { JsonParser.parseString(requireNotNull(it.body)).asJsonObject["page"].asInt })
        assertEquals("snap-a", JsonParser.parseString(requireNotNull(requests[1].body)).asJsonObject["snap"].asString)
        assertEquals(300, JsonParser.parseString(requireNotNull(requests[0].body)).asJsonObject["pagesize"].asInt)
    }

    @Test
    fun repository_rejectsListVersionMismatchAcrossV5Pages() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 301, page = 1, pageSize = 300, snap = "snap-a", info = List(300) { info(it + 1, it.toLong() + 101, it.toDouble(), it.toLong()) }))),
                AuthenticatedResponse(200, "binary", bodyBytes = responseWithListVersion(1, 0, 7, data(count = 301, page = 2, pageSize = 300, snap = "snap-b", info = listOf(info(301, 401L, 300.0, 300L))))),
            ),
        )
        val result = KugouAccountReadRepository().readPlaylistMembership(context(responses, mutableListOf()), "3003", 0)
        assertTrue(result is com.wenking.samoyedmusic.feature.account.library.AccountReadResult.Failure)
    }

    @Test
    fun requestFactory_locksStandardV5BodyTypePageSizeAndNoPlat() {
        val ordinary = KugouAccountReadRequestFactory().membership("3003", 1, 300, providerType = 0)
        val favorites = KugouAccountReadRequestFactory().membership("3004", 1, 300, providerType = 1)
        val ordinaryBody = JsonParser.parseString(requireNotNull(ordinary.body)).asJsonObject
        val favoritesBody = JsonParser.parseString(requireNotNull(favorites.body)).asJsonObject
        assertTrue(ordinary.query.isEmpty())
        assertTrue(favorites.query.isEmpty())
        assertTrue(ordinaryBody["listid"].asJsonPrimitive.isNumber)
        assertEquals(3003, ordinaryBody["listid"].asInt)
        assertEquals(0, ordinaryBody["type"].asInt)
        assertTrue(ordinaryBody["type"].asJsonPrimitive.isNumber)
        assertEquals(1, favoritesBody["type"].asInt)
        assertEquals(300, favoritesBody["pagesize"].asInt)
        assertTrue(favoritesBody["area_code"].asJsonPrimitive.isString)
        assertEquals("1", favoritesBody["area_code"].asString)
        assertTrue(!favoritesBody.has("allplatform") && !favoritesBody.has("show_cover") && !favoritesBody.has("split_name"))
    }

    @Test
    fun invalidV5ListIdsFailClosedBeforeDispatchAndNeverProduceFallbackWire() = runBlocking {
        val invalidListIds = listOf("not-a-number", "0", "-1", "2147483648")

        invalidListIds.forEach { invalidListId ->
            assertTrue(
                "request factory must reject invalid V5 list identity",
                runCatching {
                    KugouAccountReadRequestFactory().membership(invalidListId, 1, 300, providerType = 0)
                }.isFailure,
            )

            val requests = mutableListOf<AuthenticatedRequest>()
            val result = KugouAccountReadRepository().readPlaylistMembership(
                context(ArrayDeque(), requests),
                invalidListId,
                0,
            )

            assertEquals(
                com.wenking.samoyedmusic.feature.account.library.AccountReadResult.Failure(
                    com.wenking.samoyedmusic.feature.account.library.AccountReadFailure.InvalidResponse,
                ),
                result,
            )
            assertTrue("invalid V5 list identity must not dispatch", requests.isEmpty())
        }
    }

    @Test
    fun unsupportedProviderTypeFailsClosedBeforeDispatch() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val result = KugouAccountReadRepository().readPlaylistMembership(
            context(ArrayDeque(), requests),
            "3003",
            2,
        )

        assertEquals(
            com.wenking.samoyedmusic.feature.account.library.AccountReadResult.Failure(
                com.wenking.samoyedmusic.feature.account.library.AccountReadFailure.InvalidResponse,
            ),
            result,
        )
        assertTrue(requests.isEmpty())
    }

    @Test
    fun cursorMetadataIsNotTreatedAsAccumulatedRowOffset() = runBlocking {
        val result = KugouAccountReadRepository().readPlaylistMembership(
            context(
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(
                            200,
                            "binary",
                            bodyBytes = response(
                                1,
                                0,
                                data(
                                    count = 1,
                                    cursor = "opaque-777",
                                    info = listOf(info(1, 101L, 1.0, 1L)),
                                ),
                            ),
                        ),
                    ),
                ),
                mutableListOf(),
            ),
            "3003",
            0,
        )

        assertTrue(result is AccountReadResult.Success)
        assertEquals(1, (result as AccountReadResult.Success).value.rawRowCount)
    }

    @Test
    fun semanticDuplicateRowsFailEvenWhenEnvelopeMetadataChanges_andDistinctRowsConverge() = runBlocking {
        val firstRows = List(300) { index -> info(index + 1, index.toLong() + 101, index.toDouble(), index.toLong()) }
        val repeatedResponses = ArrayDeque(
            listOf(
                AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 600, page = 1, cursor = "opaque-17", snap = "snap-a", info = firstRows))),
                AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 600, page = 2, cursor = "opaque-913", snap = "snap-b", info = firstRows))),
            ),
        )
        val repeated = KugouAccountReadRepository().readPlaylistMembership(
            context(repeatedResponses, mutableListOf()),
            "3003",
            0,
        )
        assertEquals(
            com.wenking.samoyedmusic.feature.account.library.AccountReadResult.Failure(
                com.wenking.samoyedmusic.feature.account.library.AccountReadFailure.InvalidResponse,
            ),
            repeated,
        )

        val contradictoryResponses = ArrayDeque(
            listOf(
                AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 301, page = 1, cursor = "opaque-17", snap = "snap-a", info = firstRows))),
                AuthenticatedResponse(
                    200,
                    "binary",
                    bodyBytes = response(
                        1,
                        0,
                        data(
                            count = 301,
                            page = 2,
                            cursor = "opaque-55_555",
                            snap = "snap-b",
                            info = listOf(info(1, 999L, 999.0, 999L)),
                        ),
                    ),
                ),
            ),
        )
        val contradictory = KugouAccountReadRepository().readPlaylistMembership(
            context(contradictoryResponses, mutableListOf()),
            "3003",
            0,
        )
        assertEquals(
            com.wenking.samoyedmusic.feature.account.library.AccountReadResult.Failure(
                com.wenking.samoyedmusic.feature.account.library.AccountReadFailure.InvalidResponse,
            ),
            contradictory,
        )

        val missingStableRowIdentity = KugouAccountReadRepository().readPlaylistMembership(
            context(
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(
                            200,
                            "binary",
                            bodyBytes = response(
                                1,
                                0,
                                data(count = 1, info = listOf(message(f(2, 0, varint(101))))),
                            ),
                        ),
                    ),
                ),
                mutableListOf(),
            ),
            "3003",
            0,
        )
        assertEquals(
            com.wenking.samoyedmusic.feature.account.library.AccountReadResult.Failure(
                com.wenking.samoyedmusic.feature.account.library.AccountReadFailure.InvalidResponse,
            ),
            missingStableRowIdentity,
        )

        val distinctResponses = ArrayDeque(
            listOf(
                AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 600, page = 1, cursor = "opaque-17", snap = "snap-a", info = firstRows))),
                AuthenticatedResponse(
                    200,
                    "binary",
                    bodyBytes = response(
                        1,
                        0,
                        data(
                            count = 600,
                            page = 2,
                            cursor = "opaque-913",
                            snap = "snap-b",
                            info = List(300) { index ->
                                val absolute = index + 300
                                info(absolute + 1, absolute.toLong() + 101, absolute.toDouble(), absolute.toLong())
                            },
                        ),
                    ),
                ),
            ),
        )
        val distinct = KugouAccountReadRepository().readPlaylistMembership(
            context(distinctResponses, mutableListOf()),
            "3003",
            0,
        )
        assertTrue(distinct is AccountReadResult.Success)
        assertEquals(600, (distinct as AccountReadResult.Success).value.rawRowCount)
    }

    @Test
    fun deeplyNestedUnknownGroupsAndMalformedWirePrimitivesFailControlled() {
        val valid = response(1, 0, data(count = 0, info = emptyList()))
        assertTrue(runCatching { KugouGetListAllFileV5WireDecoder.decode(valid + nestedGroups(65)) }.isFailure)

        val malformedVarint = byteArrayOf(0x80.toByte())
        val truncatedFixed32 = message(f(99, 5, byteArrayOf(1, 2)))
        val truncatedFixed64 = message(f(99, 1, byteArrayOf(1, 2, 3)))
        val reservedWireType = varint(((99 shl 3) or 6).toLong())
        val truncatedLength = varint(((99 shl 3) or 2).toLong()) + varint(10) + byteArrayOf(1)
        val mismatchedGroup = message(
            f(100, 3, fieldBytes(101, "nested")),
            f(102, 4, byteArrayOf()),
        )

        listOf(
            malformedVarint,
            truncatedFixed32,
            truncatedFixed64,
            reservedWireType,
            truncatedLength,
            mismatchedGroup,
        ).forEach { malformed ->
            assertTrue(runCatching { KugouGetListAllFileV5WireDecoder.decode(malformed) }.isFailure)
        }
    }

    @Test
    fun responseUserAndListAuthorityMustMatchRequest() = runBlocking {
        val wrongUser = KugouAccountReadRepository().readPlaylistMembership(
            context(
                ArrayDeque(
                    listOf(AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 0, userId = 43, info = emptyList())))),
                ),
                mutableListOf(),
            ),
            "3003",
            0,
        )
        val wrongList = KugouAccountReadRepository().readPlaylistMembership(
            context(
                ArrayDeque(
                    listOf(AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 0, listId = 3004, info = emptyList())))),
                ),
                mutableListOf(),
            ),
            "3003",
            0,
        )

        val expected = com.wenking.samoyedmusic.feature.account.library.AccountReadResult.Failure(
            com.wenking.samoyedmusic.feature.account.library.AccountReadFailure.InvalidResponse,
        )
        assertEquals(expected, wrongUser)
        assertEquals(expected, wrongList)
    }

    @Test
    fun repositoryConvergesAcrossAuthoritativeV5CountBoundaries() = runBlocking {
        listOf(0, 17, 300, 301, 601).forEach { count ->
            val responses = ArrayDeque(v5ResponsesForCount(count))
            val requests = mutableListOf<AuthenticatedRequest>()
            val result = KugouAccountReadRepository(maxPages = 10).readPlaylistMembership(
                context(responses, requests),
                "3003",
                0,
            )

            assertTrue("count=$count", result is AccountReadResult.Success)
            assertEquals(count, (result as AccountReadResult.Success).value.rawRowCount)
            assertEquals(if (count == 0) 1 else (count + 299) / 300, requests.size)
        }
    }

    private fun context(responses: ArrayDeque<AuthenticatedResponse>, requests: MutableList<AuthenticatedRequest>) =
        AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            sessionGeneration = SessionGeneration(1),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            executor = AuthenticatedRequestExecutor { request -> requests += request; responses.removeFirst() },
        )

    private fun info(file: Int, song: Long, sort: Double, collect: Long): ByteArray =
        message(f(1, 0, varint(file.toLong())), f(2, 0, varint(song)), f(5, 1, double(sort)), f(7, 0, varint(collect)))

    private fun data(
        count: Int,
        page: Int = 1,
        pageSize: Int = 300,
        cursor: String = "cursor-$page",
        userId: Long = 42,
        listId: Int = 3003,
        snap: String? = null,
        info: List<ByteArray>,
    ): ByteArray = message(
        f(1, 0, varint(userId)), f(2, 0, varint(listId.toLong())), f(3, 0, varint(9)), f(4, 2, string(cursor)),
        f(5, 0, varint(count.toLong())), f(6, 0, varint(page.toLong())), f(7, 0, varint(pageSize.toLong())),
        *(snap?.let { arrayOf(f(9, 2, string(it))) } ?: emptyArray()), *info.map { f(8, 2, it) }.toTypedArray(),
    )

    private fun response(status: Int, error: Int, data: ByteArray): ByteArray =
        message(f(1, 0, varint(status.toLong())), f(2, 0, varint(error.toLong())), f(3, 2, data))

    private fun responseWithListVersion(status: Int, error: Int, listVersion: Int, data: ByteArray): ByteArray =
        response(status, error, data.copyOf().let { original ->
            val replacement = message(f(3, 0, varint(listVersion.toLong())))
            original + replacement
        })

    private fun fieldBytes(number: Int, value: String): ByteArray = message(f(number, 2, string(value)))
    private fun groupedField(number: Int, payload: ByteArray): ByteArray =
        message(f(number, 3, payload), f(number, 4, byteArrayOf()))
    private fun groupedStart(number: Int, payload: ByteArray): ByteArray =
        message(f(number, 3, payload))

    private fun nestedGroups(depth: Int): ByteArray {
        var payload = fieldBytes(101, "leaf")
        repeat(depth) { payload = groupedField(100, payload) }
        return payload
    }

    private fun v5ResponsesForCount(count: Int): List<AuthenticatedResponse> {
        if (count == 0) {
            return listOf(AuthenticatedResponse(200, "binary", bodyBytes = response(1, 0, data(count = 0, cursor = "opaque-91", info = emptyList()))))
        }
        val responses = mutableListOf<AuthenticatedResponse>()
        var emitted = 0
        var page = 1
        while (emitted < count) {
            val pageCount = minOf(300, count - emitted)
            val rows = List(pageCount) { offset ->
                val absolute = emitted + offset
                info(absolute + 1, absolute.toLong() + 101, absolute.toDouble(), absolute.toLong())
            }
            responses += AuthenticatedResponse(
                200,
                "binary",
                bodyBytes = response(
                    1,
                    0,
                    data(
                        count = count,
                        page = page,
                        cursor = "opaque-$page",
                        snap = "snap-$page",
                        info = rows,
                    ),
                ),
            )
            emitted += pageCount
            page += 1
        }
        return responses
    }

    private fun string(value: String): ByteArray = value.toByteArray()
    private fun double(value: Double): ByteArray = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putDouble(value).array()
    private fun varint(value: Long): ByteArray = ByteArrayOutputStream().also { out ->
        var remaining = value
        while (remaining and -128L != 0L) { out.write(((remaining.toInt() and 127) or 128)); remaining = remaining ushr 7 }
        out.write(remaining.toInt())
    }.toByteArray()

    private data class Field(val number: Int, val wireType: Int, val payload: ByteArray)
    private fun f(number: Int, wireType: Int, payload: ByteArray) = Field(number, wireType, payload)

    private fun message(vararg fields: Field): ByteArray = ByteArrayOutputStream().also { out ->
        fields.forEach { field ->
            out.write(varint(((field.number shl 3) or field.wireType).toLong()))
            if (field.wireType == 2) out.write(varint(field.payload.size.toLong()))
            out.write(field.payload)
        }
    }.toByteArray()
}
