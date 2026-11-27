package com.wenking.samoyedmusic.feature.video

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferHttpException
import com.wenking.samoyedmusic.core.transfer.ByteTransferCommand
import com.wenking.samoyedmusic.core.transfer.OkHttpByteRangeTransferTransport
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.feature.video.remote.KugouVideoDetailRequestFactory
import com.wenking.samoyedmusic.feature.video.remote.KugouVideoDetailResponseParser
import com.wenking.samoyedmusic.feature.video.remote.KugouVideoSourceResponseParser
import com.wenking.samoyedmusic.data.remote.kugou.LiteSearchMvHash
import com.wenking.samoyedmusic.data.remote.kugou.LiteSearchMvId
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoBackend
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoContextKind
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoDeviceContext
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoEndpointProfile
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoLeafPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvOwnerState
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSelection
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSessionOwner
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProviderHttpExecutor
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoProviderHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealDispatcher
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthority
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRealPlaybackAuthorityProvider
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRenditionRole
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvClaim
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeContract
import com.wenking.samoyedmusic.data.remote.kugou.auth.productionAuthenticatedRequestPolicies
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import java.net.SocketTimeoutException
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardMvAndStageGRepairTest {
    @Test
    fun std02NullDfidNormalizesToPlaceholderInMvPrivilegeAndNativeDetail() {
        val policy = productionAuthenticatedRequestPolicies().getValue(StandardMvBehavior.PLAY.purpose)
        val credential = com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "42"),
            "synthetic-token",
            credentialVersion = 1L,
        )
        val device = InstallDeviceIdentity("install", "seed", "mid-1", "uuid-1", "android", dfid = null)
        val wire = policy.prepare(
            StandardMvPrivilegeContract.request(
                StandardMvClaim("123", 2, HASH_SD.lowercase(), StandardMvBehavior.DOWNLOAD, 10),
            ),
            credential,
            device,
        ).request
        assertEquals("-", wire.url.queryParameter("dfid"))

        val detailReq = KugouVideoDetailRequestFactory(
            KugouAnonymousContext(mid = "1234567890", uuid = "uuid", dfid = "", userId = "0"),
            clockSeconds = { 1_760_000_000L },
        ).create(VIDEO_REF)
        assertEquals("-", detailReq.header("dfid"))
        val body = Buffer().also { detailReq.body!!.writeTo(it) }.readUtf8()
        assertEquals("-", JsonParser.parseString(body).asJsonObject["dfid"].asString)
    }

    @Test
    fun std06BackupDownUrlFallbackAndStd10DetailArtistRefsAndNestedH264H265() {
        val rendition = VideoRendition(VIDEO_REF, RemoteCatalogProvider.Kugou, "AVC_H264", "hd", providerHash = HASH_HD)
        val backupOnly = KugouVideoSourceResponseParser().parse(
            """{"status":1,"data":{"${HASH_HD.lowercase()}":{"downurl":"","backupdownurl":["https://fsmvpc.kugou.com/fallback.mp4","https://fsmvpc.tx.kugou.com/second.mp4"],"filesize":1024}}}""",
            rendition,
        ) as VideoSourceResolutionResult.Success
        assertEquals("https://fsmvpc.kugou.com/fallback.mp4", backupOnly.source.primaryUrl)
        assertEquals(listOf("https://fsmvpc.tx.kugou.com/second.mp4"), backupOnly.source.backupUrls)

        val emptyBoth = KugouVideoSourceResponseParser().parse(
            """{"status":1,"data":{"${HASH_HD.lowercase()}":{"downurl":"","backupdownurl":[]}}}""",
            rendition,
        )
        assertTrue(emptyBoth is VideoSourceResolutionResult.Failure)

        val detail = KugouVideoDetailResponseParser().parse(
            """{"status":1,"error_code":0,"data":[{"video_id":"117613","video_name":"Title","timelength":120000,"authors":[{"author_id":7,"author_name":"FirstArtist"}],"hd_hash":"$HASH_HD","hd_hash_265":"$HASH_HD_265","h264":{"fhd_hash":"$HASH_FHD","fhd_width":1920,"fhd_height":1080,"fhd_bitrate":3000000,"fhd_filesize":50000},"h265":{"sd_hash":"$HASH_SD"}}]}""",
            VIDEO_REF,
        )
        check(detail is RemoteDataResult.Success)
        val parsedDetail = detail.value
        assertEquals(listOf("FirstArtist"), parsedDetail.video.artistDisplayNames)
        assertEquals(
            listOf(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "7").canonicalId()),
            parsedDetail.video.artistRefs.map { it.id },
        )
        assertTrue(parsedDetail.renditionCandidates.any { it.providerTier == "hd" && it.codecFamily == "AVC_H264" })
        assertTrue(parsedDetail.renditionCandidates.any { it.providerTier == "hd" && it.codecFamily == "HEVC_H265" })
        assertTrue(parsedDetail.renditionCandidates.any { it.providerTier == "fhd" && it.codecFamily == "AVC_H264" })
        assertTrue(parsedDetail.renditionCandidates.any { it.providerTier == "sd" && it.codecFamily == "HEVC_H265" })
    }

    @Test
    fun m08AndM10DispatcherMapsHttpStatusTimeoutsAndPostHttpAuthorityChangeTruthfully() {
        val statusExpectations = listOf(
            401 to RemoteDataError.AuthRequired,
            403 to RemoteDataError.AccessDenied,
            404 to RemoteDataError.NotFound,
            429 to RemoteDataError.RateLimited,
            503 to RemoteDataError.ProviderFailure(503, null),
        )
        val authority = authority(epoch = 1L)
        for ((code, expected) in statusExpectations) {
            val owner = LiteVideoMvSessionOwner(
                LiteVideoRealDispatcher(
                    authorityProvider = LiteVideoRealPlaybackAuthorityProvider { authority },
                    http = LiteVideoProviderHttpExecutor { LiteVideoProviderHttpResponse(code, "{}") },
                    clockSeconds = { 1_790_000_000L },
                    executor = Executor { it.run() },
                ),
            )
            owner.select(selection(authority))
            val failed = owner.snapshot() as LiteVideoMvOwnerState.Failed
            assertEquals("HTTP $code must map truthfully", expected, failed.reason)
        }

        val timeoutOwner = LiteVideoMvSessionOwner(
            LiteVideoRealDispatcher(
                authorityProvider = LiteVideoRealPlaybackAuthorityProvider { authority },
                http = LiteVideoProviderHttpExecutor { throw SocketTimeoutException("read timeout") },
                clockSeconds = { 1_790_000_000L },
                executor = Executor { it.run() },
            ),
        )
        timeoutOwner.select(selection(authority))
        assertEquals(RemoteDataError.Timeout, (timeoutOwner.snapshot() as LiteVideoMvOwnerState.Failed).reason)

        var current: LiteVideoRealPlaybackAuthority? = authority
        val changedAuthorityOwner = LiteVideoMvSessionOwner(
            LiteVideoRealDispatcher(
                authorityProvider = LiteVideoRealPlaybackAuthorityProvider { current },
                http = LiteVideoProviderHttpExecutor {
                    current = authority(epoch = 2L)
                    LiteVideoProviderHttpResponse(200, "{}")
                },
                clockSeconds = { 1_790_000_000L },
                executor = Executor { it.run() },
            ),
        )
        changedAuthorityOwner.select(selection(authority))
        assertEquals(RemoteDataError.AuthRequired, (changedAuthorityOwner.snapshot() as LiteVideoMvOwnerState.Failed).reason)
    }

    @Test
    fun m08ForegroundSourceRepositoryMapsDeniedTimeoutAndFailureDiagnosticsCleanly() = runBlocking {
        val authority = authority(epoch = 1L)
        val cases = listOf(
            403 to RemoteDataError.AccessDenied,
            599 to RemoteDataError.Timeout,
            500 to RemoteDataError.ProviderFailure(500, null),
        )
        for ((code, expectedError) in cases) {
            val owner = LiteVideoMvSessionOwner(
                LiteVideoRealDispatcher(
                    authorityProvider = LiteVideoRealPlaybackAuthorityProvider { authority },
                    http = LiteVideoProviderHttpExecutor {
                        if (code == 599) throw SocketTimeoutException("timeout")
                        LiteVideoProviderHttpResponse(code, "{}")
                    },
                    clockSeconds = { 1_790_000_000L },
                    executor = Executor { it.run() },
                ),
            )
            val repo = LiteVideoForegroundSessionSourceRepository(
                liteOwner = owner,
                selection = selection(authority),
                authority = {
                    LiteVideoCurrentSessionAuthority(
                        LiteVideoBackend.LITE,
                        LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                        authority.namespace,
                        authority.namespaceEpoch,
                        authority.credentialSubject,
                        authority.credentialEpoch,
                    )
                },
                cancelPreparedPlayback = {},
                sourceWaitMs = 2_000L,
            )
            val result = repo.resolve(VideoRendition(VIDEO_REF, RemoteCatalogProvider.Kugou, "AVC_H264", "sd")) as VideoSourceResolutionResult.Failure
            assertEquals(VideoSourceResolutionFailure.Transport(expectedError), result.reason)
            assertEquals("LITE_OWNER_ERROR", repo.terminal)
        }
    }

    @Test
    fun m09OkHttpByteRangeTransferAllowsThreeSafeRedirectsStripsAuthAndBlocksUnsafeTargets() {
        val seenCookies = mutableListOf<String?>()
        val seenAuths = mutableListOf<String?>()
        val bodyBytes = "0123456789ABCDEF".toByteArray()
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor { chain ->
                val req = chain.request()
                seenCookies += req.header("Cookie")
                seenAuths += req.header("Authorization")
                val resp = Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                when (req.url.encodedPath) {
                    "/hop1" -> resp.code(302).message("Found").header("Location", "https://fsmvpc.kugou.com/hop2").body("".toResponseBody(null)).build()
                    "/hop2" -> resp.code(307).message("Temp").header("Location", "http://fsandroid.kugou.com/hop3").body("".toResponseBody(null)).build()
                    "/hop3" -> resp.code(302).message("Found").header("Location", "https://fsmvpc.tx.kugou.com/final").body("".toResponseBody(null)).build()
                    "/final" -> resp.code(200).message("OK").header("Content-Length", bodyBytes.size.toString()).body(bodyBytes.toResponseBody("application/octet-stream".toMediaType())).build()
                    "/loop-hop1" -> resp.code(302).message("Found").header("Location", "https://fsmvpc.kugou.com/loop-hop2").body("".toResponseBody(null)).build()
                    "/loop-hop2" -> resp.code(302).message("Found").header("Location", "https://fsmvpc.kugou.com/loop-hop3").body("".toResponseBody(null)).build()
                    "/loop-hop3" -> resp.code(302).message("Found").header("Location", "https://fsmvpc.kugou.com/loop-hop4").body("".toResponseBody(null)).build()
                    "/loop-hop4" -> resp.code(302).message("Found").header("Location", "https://fsmvpc.kugou.com/final").body("".toResponseBody(null)).build()
                    "/to-local" -> resp.code(302).message("Found").header("Location", "http://127.0.0.1/secret").body("".toResponseBody(null)).build()
                    "/to-invalid" -> resp.code(302).message("Found").header("Location", "http://evil.invalid/secret").body("".toResponseBody(null)).build()
                    "/to-userinfo" -> resp.code(302).message("Found").header("Location", "https://user:pass@fsmvpc.kugou.com/final").body("".toResponseBody(null)).build()
                    else -> resp.code(404).message("Not Found").body("".toResponseBody(null)).build()
                }
            }
            .build()
        val transport = OkHttpByteRangeTransferTransport(client)

        transport.open("https://fsmvpc.kugou.com/hop1", 0L).use { response ->
            assertEquals(200, response.statusCode)
            assertEquals(16L, response.contentLength)
            assertEquals("0123456789ABCDEF", response.input.readBytes().toString(Charsets.UTF_8))
        }
        assertTrue(seenCookies.all { it == null })
        assertTrue(seenAuths.all { it == null })

        for (bad in listOf("/loop-hop1", "/to-local", "/to-invalid", "/to-userinfo")) {
            val ex = assertThrows(ByteRangeTransferHttpException::class.java) {
                transport.open("https://fsmvpc.kugou.com$bad", 0L)
            }
            assertEquals(302, ex.statusCode)
        }
        assertThrows(IllegalArgumentException::class.java) {
            transport.open("https://fsmvpc.kugou.com/final", -1L)
        }
    }

    private fun authority(epoch: Long) = LiteVideoRealPlaybackAuthority(
        deviceContext = LiteVideoDeviceContext(
            LiteVideoBackend.LITE,
            LiteVideoContextKind.ANONYMOUS_LITE_529,
            LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            "12345678901234567890",
            "-",
        ),
        namespace = "lite",
        namespaceEpoch = 1L,
        credentialSubject = "anon",
        credentialEpoch = epoch,
    )

    private fun selection(authority: LiteVideoRealPlaybackAuthority) = LiteVideoMvSelection(
        mvId = LiteSearchMvId(LiteVideoBackend.LITE, LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF, "117613"),
        searchMkvHash = LiteSearchMvHash(LiteVideoBackend.LITE, "3B1F32C55F9774501794213C09168A18"),
        role = LiteVideoRenditionRole.Mp4Sd,
        endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
        namespace = authority.namespace,
        namespaceEpoch = authority.namespaceEpoch,
        credentialSubject = authority.credentialSubject,
        credentialEpoch = authority.credentialEpoch,
    )

    private companion object {
        val VIDEO_REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "117613")
        const val HASH_SD = "9DC24F0A2633F6E451389549B9C5EE87"
        const val HASH_HD = "3B1F32C55F9774501794213C09168A18"
        const val HASH_HD_265 = "4B1F32C55F9774501794213C09168A19"
        const val HASH_FHD = "5B1F32C55F9774501794213C09168A20"
    }
}
