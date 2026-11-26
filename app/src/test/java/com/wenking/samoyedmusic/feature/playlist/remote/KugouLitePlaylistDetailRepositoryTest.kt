package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.playlist.LitePlaylistSearchSnapshot
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class KugouLitePlaylistDetailRepositoryTest {
    private val target = LitePlaylistDetailTarget(6409645)
    private val parser = KugouLitePlaylistDetailResponseParser()
    private val success = """{"status":1,"error_code":0,"data":[{"specialid":6409645,"global_collection_id":"collection_3_2132029040_287_0","name":"离线歌单","count":2,"musiclib_tags":[{"tag_name":"华语"}]}]}"""

    @Test fun sourceBackedMetadataDoesNotInventSongRows() {
        val result = parser.parse(success, target) as RemoteDataResult.Success
        assertEquals("离线歌单", result.value.title)
        assertEquals(2, result.value.detailCount)
        assertEquals(listOf("华语"), result.value.tags)
    }

    @Test fun optionalMetadataErrorsDoNotEraseValidPlaylistIdentity() {
        val response = """{"status":1,"data":[{"specialid":6409645,"name":"离线歌单","count":2,
            "musiclib_tags":{"unexpected":true},"intro":{},"list_create_userid":"invalid"}]}"""
        val result = parser.parse(response, target) as RemoteDataResult.Success
        assertEquals("离线歌单", result.value.title)
        assertEquals(2, result.value.detailCount)
        assertTrue(result.value.tags.isEmpty())
        assertNull(result.value.description)
        assertNull(result.value.creatorId)
    }

    @Test fun originalSuccessMayOmitErrorCodeButPresentCodesRemainStrict() {
        assertTrue(parser.parse(success.replace("\"error_code\":0,", ""), target) is RemoteDataResult.Success)
        for (code in listOf("null", "\"0\"", "0.0", "true", "20006"))
            assertTrue(parser.parse(success.replace("\"error_code\":0", "\"error_code\":$code"), target) is RemoteDataResult.Failure)
    }

    @Test fun businessErrorIsNeverSuccessAndMessagesAreNotRetained() {
        assertEquals(RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20006, null)),
            parser.parse("""{"status":0,"error_code":20006,"error_msg":"credential-secret"}""", target))
        assertTrue(parser.parse("""{"status":0,"error_code":0}""", target) is RemoteDataResult.Failure)
    }

    @Test fun malformedAndAmbiguousEnvelopesFailClosed() {
        listOf(
            success.replace("\"status\":1", "\"status\":\"1\""),
            success.replace("\"error_code\":0", "\"error_code\":0.0"),
            success.replace("\"count\":2", "\"count\":-1"),
            success.replace("\"specialid\":6409645", "\"specialid\":6409646"),
            success.replace("\"count\":2", "\"count\":2,\"unknown\":{\"x\":1,\"x\":2}"),
            success.replace("\"count\":2", "\"count\":2,\"unknown\":[{\"x\":NaN}]"),
            success + "{}", success.dropLast(1), success.replace("\"count\":2", "\"count\":2.5"),
        ).forEach { assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse(it, target)) }
        assertTrue(parser.parse(success, LitePlaylistDetailTarget(6409645, "collection_3_1_1_0")) is RemoteDataResult.Failure)
    }

    @Test fun productionDefaultsRejectMissingRuntimeBeforeAnyDispatch() = runBlocking {
        val result = defaultKugouLitePlaylistDetailRepository().loadPlaylist(target.searchId)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.Unknown("LITE_PLAYLIST_OWNED_RUNTIME_UNAVAILABLE")), result)
    }

    @Test fun diagnosticSinkIsJvmSafeAndNeverEmitsRawInputs() {
        val records = mutableListOf<String>()
        val sink = LitePlaylistDetailDiagnosticSink(true, records::add)
        sink.emit(7, "context_available=true registered_dfid_present=false")
        assertEquals(1, records.size)
        assertTrue(records.single().contains("correlation_id=7"))
        assertTrue(records.single().contains("endpoint=PLAYLIST_DETAIL_METADATA"))
        assertFalse(records.single().contains("signature"))
        // Android's Log stub is intentionally unavailable in a plain host JVM.
        LitePlaylistDetailDiagnosticSink(true).emit(8, "final_error=NONE")
        LitePlaylistDetailDiagnosticSink(false, { error("disabled sink called") }).emit(9, "ignored")
    }

    @Test fun parserClassifiesProviderBusinessFailureAndKeepsSecretsOutOfDiagnostics() {
        val records = mutableListOf<String>()
        val result = parser.parse("""{"status":0,"error_code":20006,"error_msg":"private-credential"}""", target, records::add)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20006, null)), result)
        assertTrue(records.any { it.contains("rejection=PROVIDER_BUSINESS_FAILURE") })
        assertTrue(records.any { it.contains("provider_status=0 error_code=20006") })
        assertFalse(records.joinToString().contains("private-credential"))
    }

    @Test fun parserClassifiesMalformedAndValidMetadataWithoutResponseBody() {
        val rejected = mutableListOf<String>()
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse("""{"status":1,"data":{"secret":"do-not-log"}}""", target, rejected::add))
        assertTrue(rejected.any { it.contains("rejection=DATA_SHAPE") })
        assertTrue(rejected.any { it.contains("data:object") })
        assertFalse(rejected.joinToString().contains("do-not-log"))
        val accepted = mutableListOf<String>()
        assertTrue(parser.parse(success, target, accepted::add) is RemoteDataResult.Success)
        assertTrue(accepted.any { it.contains("row:object") })
        assertFalse(accepted.joinToString().contains("离线歌单"))
        assertTrue(parser.parse(success, target) { error("diagnostic observer failure") } is RemoteDataResult.Success)
    }

    private fun fixtureRepository(
        status: Int,
        body: String,
        records: MutableList<String>,
        membership: LitePlaylistMembershipSource? = null,
    ): KugouLitePlaylistDetailRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("fixture")
                .body(body.toResponseBody(null))
                .build()
        }.build()
        return KugouLitePlaylistDetailRepository(
            currentContext = {
                LitePlaylistDetailContext(
                    mid = "test-mid", uuid = "-", dfid = "-",
                    userAgent = "Samoyed-PlaylistInfoNewProtocol", internalTestingUser = false,
                )
            },
            membershipSource = membership,
            http = KugouHttpClient(client),
            diagnostics = LitePlaylistDetailDiagnosticSink(true, records::add),
        )
    }

    @Test fun httpFailureReportsStatusAndMappedError() = runBlocking {
        val records = mutableListOf<String>()
        val result = fixtureRepository(403, """{"private":"never-log"}""", records).loadMetadata(target)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.AccessDenied), result)
        assertTrue(records.any { it.contains("http_status=403") })
        assertTrue(records.any { it.contains("final_error=AccessDenied") })
        assertTrue(records.all { it.contains("correlation_id=") })
        assertFalse(records.joinToString().contains("never-log"))
    }

    @Test fun http200ProviderFailureHasDistinctClassification() = runBlocking {
        val records = mutableListOf<String>()
        val result = fixtureRepository(200, """{"status":0,"error_code":20006,"message":"never-log"}""", records)
            .loadMetadata(target)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20006, null)), result)
        assertTrue(records.any { it.contains("rejection=PROVIDER_BUSINESS_FAILURE") })
        assertTrue(records.any { it.contains("final_error=ProviderFailure") })
        assertFalse(records.joinToString().contains("never-log"))
    }

    @Test fun http200MalformedIsDistinctFromValidDetail() = runBlocking {
        val broken = mutableListOf<String>()
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            fixtureRepository(200, """{"status":1,"data":{}}""", broken).loadMetadata(target))
        assertTrue(broken.any { it.contains("rejection=DATA_SHAPE") })
        val valid = mutableListOf<String>()
        assertTrue(fixtureRepository(200, success, valid).loadMetadata(target) is RemoteDataResult.Success)
        assertTrue(valid.any { it.contains("final_error=NONE") })
    }

    @Test fun membershipFailureDoesNotRemoveValidMetadata() = runBlocking {
        val records = mutableListOf<String>()
        val source = LitePlaylistMembershipSource {
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(500, null))
        }
        val result = fixtureRepository(200, success, records, source).loadPlaylist(target.searchId)
        assertTrue(result is RemoteDataResult.Success)
        assertEquals(emptyList<com.wenking.samoyedmusic.core.model.Song>(),
            (result as RemoteDataResult.Success).value.tracks)
        assertTrue(records.any { it.contains("final_error=NONE") })
    }

    @Test fun resumeTotalShrinkPerformsOneBoundedAuthoritativeRestart() = runBlocking {
        val canonicalId = "lite-public-search-specialid:6409645"
        val snapshot = LitePlaylistSearchSnapshot(
            canonicalId = canonicalId,
            nativeSpecialId = 6409645,
            qualifiedRowKey = "qualified-row",
            operationQuery = "query",
            title = "Drift fixture",
            description = null,
            creator = null,
            creatorId = null,
            artworkUrl = null,
            reportedSongCount = 250,
            reportedPlayCount = null,
        )
        fun song(id: Int) = Song(
            id = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                id.toString(),
            ).canonicalId(),
            hash = null,
            title = "Song $id",
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = null,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Unresolved,
        )
        val firstHundred = (1..100).map(::song)
        val partial = snapshot.summary().copy(
            tracks = firstHundred,
            sourceTrackCount = 100,
            tracksComplete = false,
            providerReportedSongCount = 250,
            providerRawRowsLoaded = 100,
            providerPagesComplete = false,
            providerResumeCursor = 100,
            providerPageFingerprints = setOf("page-0"),
        )
        val restarted = LitePlaylistMembership(
            specialId = 6409645,
            total = 240,
            songs = (1..240).map(::song),
            pagesComplete = true,
            rawRowsLoaded = 240,
            pageFingerprints = setOf("restart-0", "restart-100", "restart-200"),
        )
        var resumeCalls = 0
        var restartCalls = 0
        val source = object : LitePlaylistMembershipSource {
            override suspend fun load(target: LitePlaylistDetailTarget) =
                RemoteDataResult.Success(restarted)

            override suspend fun resumeIncrementally(
                target: LitePlaylistDetailTarget,
                partial: LitePlaylistMembership,
                onPartial: (LitePlaylistMembership) -> Unit,
            ): RemoteDataResult<LitePlaylistMembership> {
                resumeCalls++
                assertEquals(250, partial.total)
                assertEquals(100, partial.rawRowsLoaded)
                return RemoteDataResult.Failure(
                    RemoteDataError.Unknown("LITE_PLAYLIST_TOTAL_DRIFT"),
                )
            }

            override suspend fun loadIncrementally(
                target: LitePlaylistDetailTarget,
                onPartial: (LitePlaylistMembership) -> Unit,
            ): RemoteDataResult<LitePlaylistMembership> {
                restartCalls++
                onPartial(restarted)
                return RemoteDataResult.Success(restarted)
            }
        }
        val repository = KugouLitePlaylistDetailRepository(
            currentContext = { null },
            membershipSource = source,
        )
        val published = mutableListOf<com.wenking.samoyedmusic.feature.playlist.PlaylistDetail>()
        val result = repository.resumePlaylistIncrementally(
            canonicalPlaylistId = canonicalId,
            partial = partial,
            snapshot = snapshot,
            onPartial = published::add,
        )

        assertTrue(result is RemoteDataResult.Success)
        val detail = (result as RemoteDataResult.Success).value
        assertEquals(1, resumeCalls)
        assertEquals(1, restartCalls)
        assertEquals(240, detail.providerReportedSongCount)
        assertEquals(240, detail.providerRawRowsLoaded)
        assertTrue(detail.providerPagesComplete)
        assertEquals(240, detail.tracks.size)
        assertTrue(published.any { it.providerReportedSongCount == 240 })
    }
}
