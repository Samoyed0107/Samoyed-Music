package com.wenking.samoyedmusic.data.remote.kugou.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouDownloadProtocolTest {
    private val context = KugouAnonymousContext(mid = FIXED_MID)

    @Test
    fun privilegeRequest_usesDownloadBehaviorWithoutPlaybackProtocolReuse() {
        val request = KugouDownloadPrivilegeRequestFactory(
            context = context,
            clockSeconds = { 1_760_000_000L },
        ).create(FIXED_HASH)
        val buffer = Buffer()
        requireNotNull(request.body).writeTo(buffer)
        val body = buffer.readUtf8()

        assertEquals("POST", request.method)
        assertEquals("/v2/get_res_privilege/lite", request.url.encodedPath)
        assertEquals("media.store.kugou.com", request.header("x-router"))
        assertTrue(body.contains("\"behavior\":\"download\""))
        assertTrue(body.contains("\"qualities\":[\"128\",\"320\",\"flac\",\"high\"]"))
    }

    @Test
    fun sourceRequest_usesDownloadBehaviorAndRequestedTier() {
        val request = KugouDownloadSourceRequestFactory(
            context = context,
            clockSeconds = { 1_760_000_000L },
        ).create(FIXED_HASH.uppercase(), AudioQuality.HiRes)

        assertEquals("GET", request.method)
        assertEquals("/v5/url", request.url.encodedPath)
        assertEquals("trackercdn.kugou.com", request.header("x-router"))
        assertEquals("download", request.url.queryParameter("behavior"))
        assertEquals("high", request.url.queryParameter("quality"))
        assertEquals(FIXED_HASH, request.url.queryParameter("hash"))
    }

    @Test
    fun sourceParser_keepsActualResolvedMetadataAndFallbackMarker() {
        val result = KugouDownloadSourceResponseParser().parse(
            """{
              "status":1,
              "url":["https://fsandroid.kugou.com/a.mp3"],
              "backup_url":["https://fsmobile.kugou.com/a.mp3"],
              "extName":"mp3",
              "timeLength":241000,
              "bitRate":128000,
              "fileSize":8,
              "hash":"$FIXED_HASH",
              "q":"128",
              "is_hash_backup":1
            }""".trimIndent(),
        )

        val evidence = (result as RemoteDataResult.Success).value
        assertEquals("mp3", evidence.extName)
        assertEquals(128_000, evidence.bitRate)
        assertEquals(8L, evidence.fileSize)
        assertEquals(FIXED_HASH, evidence.hash)
        assertEquals("128", evidence.qualityMarker)
        assertEquals(1, evidence.isHashBackup)
        assertEquals(2, evidence.urls.size + evidence.backupUrls.size)
    }

    @Test
    fun r12LiveDownloadTuplesKeepFreeVipPurchaseDeniedAndUnknownDistinct() {
        val parser = KugouDownloadPrivilegeResponseParser()
        // Pad: Secret Base / 昼夜; 晴天 / 周杰伦; 出现又离开 / 宇西.
        val cases = listOf(
            Pair(privilegeEnvelope(1, 0, 0, 0), DownloadAccess.Free),
            Pair(privilegeEnvelope(0, 10, 4, 3), DownloadAccess.VipRequired),
            Pair(privilegeEnvelope(0, 8, 4, 3), DownloadAccess.Unavailable()),
            Pair(privilegeEnvelope(0, 42, 4, 3), DownloadAccess.Unavailable()),
        )
        cases.forEach { (body, expected) ->
            val parsed = parser.parse(body) as RemoteDataResult.Success
            assertEquals(expected, parsed.value.capabilities.getValue(AudioQuality.Standard).access)
        }
    }

    @Test
    fun privilegeParser_mapsOnlyEvidenceBackedDownloadTuples() {
        val parser = KugouDownloadPrivilegeResponseParser()

        val free = parser.parse(privilegeEnvelope(status = 1, privilege = 0, failProcess = 0, payType = 0))
        val vip = parser.parse(privilegeEnvelope(status = 0, privilege = 10, failProcess = 4, payType = 3))
        val playbackStyle = parser.parse(privilegeEnvelope(status = 0, privilege = 10, failProcess = 12, payType = 3))

        assertEquals(
            DownloadAccess.Free,
            (free as RemoteDataResult.Success).value.capabilities.getValue(AudioQuality.Standard).access,
        )
        assertEquals(
            DownloadAccess.VipRequired,
            (vip as RemoteDataResult.Success).value.capabilities.getValue(AudioQuality.Standard).access,
        )
        assertFalse(
            (playbackStyle as RemoteDataResult.Success)
                .value.capabilities.getValue(AudioQuality.Standard).access is DownloadAccess.VipRequired,
        )
    }

    @Test
    fun privilegeParser_preservesPerRenditionAccessHashAndProviderTuple() {
        val result = KugouDownloadPrivilegeResponseParser().parse(
            privilegeEnvelope(
                status = 1,
                privilege = 0,
                failProcess = 0,
                payType = 0,
                related = """[
                  {"quality":"320","hash":"$HIGH_HASH","status":0,"privilege":10,"fail_process":4,"pay_type":3},
                  {"quality":"flac","hash":"$FLAC_HASH","status":0,"privilege":0,"fail_process":0,"pay_type":0}
                ]""".trimIndent(),
            ),
        )

        val evidence = (result as RemoteDataResult.Success).value
        val standard = evidence.renditions.getValue(AudioQuality.Standard)
        val high = evidence.renditions.getValue(AudioQuality.HighQuality)
        val superQuality = evidence.renditions.getValue(AudioQuality.SuperQuality)

        assertEquals(FIXED_HASH, standard.capability.providerRenditionHash)
        assertEquals(DownloadAccess.Free, standard.capability.access)
        assertEquals(KugouDownloadProviderPrivilege(1, 0, 0, 0), standard.providerPrivilege)

        assertEquals(HIGH_HASH, high.capability.providerRenditionHash)
        assertEquals(DownloadAccess.VipRequired, high.capability.access)
        assertEquals(KugouDownloadProviderPrivilege(0, 10, 4, 3), high.providerPrivilege)

        assertEquals(FLAC_HASH, superQuality.capability.providerRenditionHash)
        assertTrue(superQuality.capability.access is DownloadAccess.Unavailable)
        assertEquals(KugouDownloadProviderPrivilege(0, 0, 0, 0), superQuality.providerPrivilege)

        assertFalse(evidence.capabilities.containsKey(AudioQuality.HiRes))
    }

    @Test fun r32GoodsMetadataPreservesDistinctProviderIdsAndDuplicates() {
        val result = KugouDownloadPrivilegeResponseParser().parse(privilegeEnvelope(
            status = 1, privilege = 0, failProcess = 0, payType = 0,
            related = """[
              {"id":991,"album_id":443,"album_audio_id":552,"quality":"320","hash":"$HIGH_HASH","status":0,"privilege":10,"fail_process":4,"pay_type":3},
              {"id":992,"album_id":443,"album_audio_id":552,"quality":"flac","hash":"$FLAC_HASH","status":0,"privilege":10,"fail_process":4,"pay_type":3},
              {"id":993,"album_id":443,"album_audio_id":552,"quality":"flac","hash":"$FLAC_HASH","status":0,"privilege":10,"fail_process":4,"pay_type":3}
            ]""",
        )) as RemoteDataResult.Success
        val goods = result.value.goodsCandidates
        assertEquals(3, goods.size)
        assertEquals(KugouDownloadGoodsIdentity(991, 443, 552),
            goods.single { it.quality == AudioQuality.HighQuality }.identity)
        assertEquals(2, goods.count { it.quality == AudioQuality.SuperQuality })
        assertEquals(DownloadAccess.VipRequired, goods.first().access)
    }

    @Test
    fun privilegeParser_keepsMalformedUnresolvedAndProviderFailureTruthful() {
        val parser = KugouDownloadPrivilegeResponseParser()

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse("{not-json"),
        )

        val unresolved = parser.parse(privilegeEnvelope(status = null, privilege = null, failProcess = null, payType = null))
        assertEquals(
            DownloadAccess.Unresolved,
            (unresolved as RemoteDataResult.Success).value.capabilities.getValue(AudioQuality.Standard).access,
        )

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(45123, "provider denied")),
            parser.parse("""{"status":1,"error_code":45123,"error_msg":"provider denied","data":[]}"""),
        )
    }

    @Test
    fun privilegeHttp401_remainsAuthRequiredInsteadOfFree() = runBlocking {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("Unauthorized")
                    .body("{}".toResponseBody(null))
                    .build()
            }
            .build()
        val dataSource = KugouDownloadPrivilegeRemoteDataSource(
            httpClient = KugouHttpClient(okHttp),
            requestFactory = KugouDownloadPrivilegeRequestFactory(
                context = context,
                clockSeconds = { 1_760_000_000L },
            ),
        )

        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.AuthRequired),
            dataSource.fetch(FIXED_HASH),
        )
    }

    private fun privilegeEnvelope(
        status: Int?,
        privilege: Int?,
        failProcess: Int?,
        payType: Int?,
        related: String = "[]",
    ): String = """{
      "status":1,
      "error_code":0,
      "data":[{
        "hash":"$FIXED_HASH",
        "quality":"128",
        "status":${status ?: "null"},
        "privilege":${privilege ?: "null"},
        "fail_process":${failProcess ?: "null"},
        "pay_type":${payType ?: "null"},
        "relate_goods":$related
      }]
    }""".trimIndent()

    private companion object {
        const val FIXED_HASH = "e255c7511aed08294d531664b0be6805"
        const val HIGH_HASH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val FLAC_HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val FIXED_MID = "0123456789abcdef0123456789abcdef"
    }
}
