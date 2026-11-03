package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteSearchRequestFactory
import com.wenking.samoyedmusic.feature.search.SearchSongResults
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteSearchRemoteDataSourceTest {
    @Test
    fun malformedRowsInProviderFailures_areRejectedBeforeTypedReconstruction() = runBlocking {
        listOf(152, 20028).forEach { code ->
            val invalid = """{"status":1,"error_code":$code,"data":{"total":1,"lists":[{"MixSongID":123,"SongName":true,"SingerName":false}]}}"""
            assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                repository(KugouHttpResponse(200, invalid)).searchSongs("Q"))
            val valid = invalid.replace("true", "\"Title\"").replace("false", "\"Artist\"")
            val expected = if (code == 20028) RemoteDataError.AuthRequired else RemoteDataError.ProviderFailure(152, null)
            assertEquals(RemoteDataResult.Failure(expected), repository(KugouHttpResponse(200, valid)).searchSongs("Q"))
        }
    }

    @Test
    fun rawSchemaViolations_neverProjectSongsOrEmptySuccess() = runBlocking {
        val empty = """{"status":1,"error_code":0,"data":{"total":0,"lists":[]}}"""
        val row = """{"status":1,"error_code":0,"data":{"total":1,"lists":[{"MixSongID":123,"SongName":"Title","SingerName":"Artist"}]}}"""
        val malformed = listOf(
            row.replace("\"Title\"", "true"),
            row.replace("\"Artist\"", "false"),
            row.replace("\"SongName\":\"Title\"", "\"SongName\":true,\"OriSongName\":\"Title\""),
            empty.replace('"', '\''),
            empty.replace("\"status\":1", "\"status\":0,\"status\":1"),
            empty.replace("\"error_code\":0", "\"error_code\":152,\"error_code\":0"),
            empty.replace("\"status\":1", "\"status\":\"1\""),
            empty.replace("\"error_code\":0", "\"error_code\":\"0\""),
            empty.replace("\"status\":1", "\"status\":true"),
            empty.replace("\"status\":1", "\"status\":1.5"),
            empty.replace("\"status\":1", "\"status\":1.0"),
            empty.replace("\"status\":1", "\"status\":1e0"),
            empty.replace("\"error_code\":0", "\"error_code\":0.0"),
            empty.replace("\"status\":1", "\"status\":4294967297"),
            empty.replace("\"total\":0", "\"total\":2147483648"),
            empty.replace("\"total\":0", "\"total\":0.5"),
            empty.replace("\"lists\":[]", "\"lists\":{}"),
            "[]", "null", """{"status":1,"error_code":0,"data":[]}""",
            row.replace("123", "true"), row.replace("123", "0"),
            row.replace("123", "1.5"), row.replace("123", "null"),
            row.replace("\"SingerName\":\"Artist\"", "\"SingerName\":{}"),
            row.replace("\"MixSongID\":123", "\"MixSongID\":123,\"Duration\":9223372036854775808"),
            """{"status":1,"error_code":152,"data":{"lists":{}}}""",
            "$empty trailing", "/* comment */$empty",
        )
        malformed.forEach { body ->
            assertEquals(body, RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                repository(KugouHttpResponse(200, body)).searchSongs("Q"))
        }
    }

    @Test
    fun numericAndStringNativeMixIdentities_preserveValidProviderScalars() = runBlocking {
        listOf("32100650", "\"32100650\"").forEach { id ->
            val body = SUCCESS_BODY.replace("\"32100650\"", id)
            val result = repository(KugouHttpResponse(200, body)).searchSongs("Q") as RemoteDataResult.Success
            assertEquals("32100650", result.value.songs.single().providerMetadata?.mixSongId)
        }
    }

    @Test
    fun acceptedSongRow_mapsMixIdentityAndObservedMetadata_withoutInventingAudioIdentities() = runBlocking {
        com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics.clearForTesting()
        var calls = 0
        var observedRequest: Request? = null
        val repository = repository(
            response = KugouHttpResponse(200, SUCCESS_BODY),
            onRequest = {
                calls += 1
                observedRequest = it
            },
        )

        val result = repository.searchSongs("周杰伦") as RemoteDataResult.Success
        val results = result.value as SearchSongResults
        val row = results.songs.single()
        val song = row.song
        val ref = requireNotNull(RemoteCatalogRef.parseCanonicalId(song.id))

        assertEquals(1, calls)
        assertEquals("1", observedRequest?.url?.queryParameter("page"))
        assertEquals("30", observedRequest?.url?.queryParameter("pagesize"))
        assertEquals(1, results.totalCount)
        assertEquals("32100650", ref.nativeId)
        assertEquals("晴天", song.title)
        assertEquals("周杰伦", song.artist)
        assertEquals(269_000L, song.durationMs)
        assertEquals("0123456789abcdef0123456789abcdef", song.hash)
        assertEquals(AudioQuality.Unknown, song.quality)
        assertEquals("https://imge.kugou.com/stdmusic/400/lite-cover.jpg", song.artworkUrl)
        assertEquals(PlaybackAccess.Unresolved, song.playbackAccess)
        assertEquals("966846", song.providerAlbumId)
        assertNull(song.providerAlbumAudioId)
        assertNull(song.providerAudioId)
        assertNull(row.albumTitle)
        assertNull(row.qualityLabel)

        val metadata = requireNotNull(row.providerMetadata)
        assertEquals("32100650", metadata.mixSongId)
        assertEquals("76543210", metadata.providerSongId)
        assertEquals("966846", metadata.albumId)
        assertEquals("0123456789abcdef0123456789abcdef", metadata.fileHash)
        assertEquals("11111111111111111111111111111111", metadata.highQualityFileHash)
        assertEquals("22222222222222222222222222222222", metadata.superQualityFileHash)
        assertEquals(10, metadata.privilege)
        assertEquals(
            "0123456789abcdef0123456789abcdef",
            com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics
                .snapshotForTesting("32100650")
                ?.searchFileHash,
        )
    }

    @Test
    fun rawSearchQualityHashes_areCandidatesOnly_andNeverBecomeHighestKnownRowQuality() = runBlocking {
        val sq = repository(KugouHttpResponse(200, SUCCESS_BODY)).searchSongs("Q") as RemoteDataResult.Success
        val hqBody = SUCCESS_BODY.replace(
            "\"SQFileHash\": \"22222222222222222222222222222222\",\n",
            "",
        )
        val baseBody = hqBody.replace(
            "\"HQFileHash\": \"11111111111111111111111111111111\",\n",
            "",
        )
        val hq = repository(KugouHttpResponse(200, hqBody)).searchSongs("Q") as RemoteDataResult.Success
        val baseOnly = repository(KugouHttpResponse(200, baseBody)).searchSongs("Q") as RemoteDataResult.Success

        listOf(sq, hq, baseOnly).forEach { result ->
            assertEquals(AudioQuality.Unknown, result.value.songs.single().song.quality)
            assertNull(result.value.songs.single().qualityLabel)
        }
        assertEquals(
            "22222222222222222222222222222222",
            sq.value.songs.single().providerMetadata?.superQualityFileHash,
        )
        assertEquals(
            "11111111111111111111111111111111",
            hq.value.songs.single().providerMetadata?.highQualityFileHash,
        )
    }

    @Test
    fun unverifiedAlbumAudioIdAndAudioIdFields_areNotProjectedOrConflatedWithMixSongId() = runBlocking {
        val bodyWithUnverifiedFields = SUCCESS_BODY.replace(
            "\"ID\": \"76543210\",",
            "\"ID\": \"76543210\", \"AlbumAudioID\": \"99999999\", \"AudioID\": \"88888888\",",
        )

        val result = repository(KugouHttpResponse(200, bodyWithUnverifiedFields))
            .searchSongs("Q") as RemoteDataResult.Success
        val song = (result.value as SearchSongResults).songs.single().song

        assertEquals("32100650", requireNotNull(RemoteCatalogRef.parseCanonicalId(song.id)).nativeId)
        assertNull(song.providerAlbumAudioId)
        assertNull(song.providerAudioId)
    }

    @Test
    fun http200ProviderError152_isBusinessFailureNotEmptySuccess() = runBlocking {
        val result = repository(
            KugouHttpResponse(
                200,
                """{"status":1,"error_code":152,"error_msg":"invalid request","data":{"total":0,"lists":[]}}""",
            ),
        ).searchSongs("Q")

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "invalid request")),
            result,
        )
    }

    @Test
    fun explicitRiskChallenge_isAuthRequired() = runBlocking {
        val result = repository(
            KugouHttpResponse(
                200,
                """{"status":0,"error_code":20028,"error_msg":"risk challenge"}""",
            ),
        ).searchSongs("Q")

        assertEquals(RemoteDataResult.Failure(RemoteDataError.AuthRequired), result)
    }

    @Test
    fun successfulEmptyList_isDistinctSuccess() = runBlocking {
        val result = repository(
            KugouHttpResponse(
                200,
                """{"status":1,"error_code":0,"error_msg":"","data":{"total":0,"lists":[]}}""",
            ),
        ).searchSongs("nothing")

        assertEquals(RemoteDataResult.Success(SearchSongResults.Empty), result)
    }

    @Test
    fun missingLists_isMalformedResponseNotFabricatedEmpty() = runBlocking {
        val result = repository(
            KugouHttpResponse(
                200,
                """{"status":1,"error_code":0,"error_msg":"","data":{"total":0}}""",
            ),
        ).searchSongs("Q")

        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), result)
    }

    @Test
    fun invalidMixSongId_failsClosed() = runBlocking {
        val body = SUCCESS_BODY.replace("32100650", "not-a-mix-id")

        val result = repository(KugouHttpResponse(200, body)).searchSongs("Q")

        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), result)
    }

    @Test
    fun malformedJson_failsClosed() = runBlocking {
        val result = repository(KugouHttpResponse(200, "{broken")).searchSongs("Q")

        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), result)
    }

    @Test
    fun redirectResponse_isFailureAndIsNeverParsedAsProviderSuccess() = runBlocking {
        val result = repository(
            KugouHttpResponse(302, SUCCESS_BODY),
        ).searchSongs("Q")

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(302, "Unexpected redirect")),
            result,
        )
    }

    @Test
    fun transportFailure_propagatesWithoutSecondAttempt() = runBlocking {
        var calls = 0
        val repository = KugouLiteSearchRemoteDataSource(
            requestFactory = requestFactory(),
            executeRequest = {
                calls += 1
                RemoteDataResult.Failure(RemoteDataError.Network)
            },
        )

        val result = repository.searchSongs("Q")

        assertEquals(1, calls)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.Network), result)
    }

    private fun repository(
        response: KugouHttpResponse,
        onRequest: (Request) -> Unit = {},
    ) = KugouLiteSearchRemoteDataSource(
        requestFactory = requestFactory(),
        executeRequest = { request ->
            onRequest(request)
            RemoteDataResult.Success(response)
        },
    )

    private fun requestFactory() = KugouLiteSearchRequestFactory(
        context = KugouAnonymousContext(mid = "123456789012345"),
        clockSeconds = { 1_760_000_000L },
    )

    private companion object {
        val SUCCESS_BODY = """
            {
              "status": 1,
              "error_code": 0,
              "error_msg": "",
              "data": {
                "page": 1,
                "pagesize": 30,
                "from": 0,
                "size": 30,
                "total": 1,
                "lists": [
                  {
                    "MixSongID": "32100650",
                    "ID": "76543210",
                    "AlbumID": "966846",
                    "FileHash": "0123456789abcdef0123456789abcdef",
                    "HQFileHash": "11111111111111111111111111111111",
                    "SQFileHash": "22222222222222222222222222222222",
                    "AlbumImage": "http://imge.kugou.com/stdmusic/{size}/lite-cover.jpg",
                    "SongName": "<em>晴天</em>",
                    "OriSongName": "晴天",
                    "SingerName": "周杰伦",
                    "Duration": 269,
                    "Privilege": 10
                  }
                ]
              }
            }
        """.trimIndent()
    }
}
