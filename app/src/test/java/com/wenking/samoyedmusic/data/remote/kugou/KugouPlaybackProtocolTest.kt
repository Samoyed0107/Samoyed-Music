package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.AudioQuality
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouPlaybackProtocolTest {
    private val context = KugouAnonymousContext(mid = FIXED_MID)

    @Test
    fun sourceKey_matchesFixedLiteralVectorAndNormalizesHashCase() {
        assertEquals(
            "0563cedbcde8d0644686d2c46f952efd",
            KugouSourceKeySigner.sign(FIXED_HASH, FIXED_MID),
        )
        assertEquals(
            KugouSourceKeySigner.sign(FIXED_HASH, FIXED_MID),
            KugouSourceKeySigner.sign(FIXED_HASH.uppercase(), FIXED_MID),
        )
    }

    @Test
    fun sourceKey_changesWithMidOrHash() {
        val baseline = KugouSourceKeySigner.sign(FIXED_HASH, FIXED_MID)

        assertNotEquals(baseline, KugouSourceKeySigner.sign(FIXED_HASH, "different-mid"))
        assertNotEquals(baseline, KugouSourceKeySigner.sign("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", FIXED_MID))
    }

    @Test
    fun sourceRequest_insertsSourceKeyBeforeAndroidSignatureAndMatchesFixedFixture() {
        val request = sourceFactory(clockSeconds = { 1_760_000_000L })
            .create(FIXED_HASH.uppercase(), AudioQuality.HighQuality)

        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v5/url", request.url.encodedPath)
        assertEquals("trackercdn.kugou.com", request.header("x-router"))
        assertEquals("-", request.header("dfid"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals("-", request.url.queryParameter("uuid"))
        assertEquals("0", request.url.queryParameter("userid"))
        assertEquals("0", request.url.queryParameter("album_id"))
        assertEquals("0", request.url.queryParameter("album_audio_id"))
        assertEquals("320", request.url.queryParameter("quality"))
        assertEquals("0563cedbcde8d0644686d2c46f952efd", request.url.queryParameter("key"))
        assertEquals("55352db9dc682ac72a914630649287fe", request.url.queryParameter("signature"))

        val signedParameters = request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { name -> requireNotNull(request.url.queryParameter(name)) }
        assertEquals(request.url.queryParameter("signature"), KugouRequestSigner.sign(signedParameters))
    }

    @Test
    fun sourceKey_isIndependentOfRequestedQualityAndClientTime() {
        val standard = sourceFactory(clockSeconds = { 1L }).create(FIXED_HASH, AudioQuality.Standard)
        val hiRes = sourceFactory(clockSeconds = { 999L }).create(FIXED_HASH, AudioQuality.HiRes)

        assertEquals(standard.url.queryParameter("key"), hiRes.url.queryParameter("key"))
        assertNotEquals(standard.url.queryParameter("signature"), hiRes.url.queryParameter("signature"))
    }

    @Test
    fun qualityRequestMapping_isFrozen() {
        assertEquals("128", AudioQuality.Standard.toKugouQuality())
        assertEquals("320", AudioQuality.HighQuality.toKugouQuality())
        assertEquals("flac", AudioQuality.SuperQuality.toKugouQuality())
        assertEquals("high", AudioQuality.HiRes.toKugouQuality())
        assertNull(AudioQuality.Unknown.toKugouQuality())
    }

    @Test
    fun sourceRequest_rejectsUnknownInsteadOfSilentlyFallingBackToStandard() {
        assertThrows(IllegalArgumentException::class.java) {
            sourceFactory(clockSeconds = { 1L }).create(FIXED_HASH, AudioQuality.Unknown)
        }
    }

    @Test
    fun privilegeRequest_usesAnonymousContextAndNarrowQualityBody() {
        val request = KugouPrivilegeRequestFactory(
            context = context,
            clockSeconds = { 1_760_000_000L },
        ).create(FIXED_HASH)
        val buffer = Buffer()
        requireNotNull(request.body).writeTo(buffer)
        val body = buffer.readUtf8()

        assertEquals("POST", request.method)
        assertEquals("/v2/get_res_privilege/lite", request.url.encodedPath)
        assertEquals("media.store.kugou.com", request.header("x-router"))
        assertTrue(request.header("Content-Type").orEmpty().startsWith("application/json"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals("-", request.url.queryParameter("uuid"))
        assertEquals("0", request.url.queryParameter("userid"))
        assertTrue(body.contains("\"album_id\":0"))
        assertTrue(body.contains("\"hash\":\"$FIXED_HASH\""))
        assertTrue(body.contains("\"qualities\":[\"128\",\"320\",\"flac\",\"high\"]"))
    }

    @Test
    fun privilegeBatchRequestAndParser_keepRowsCorrelatedByBaseHash() {
        val secondHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val request = KugouPrivilegeRequestFactory(
            context = context,
            clockSeconds = { 1_760_000_000L },
        ).createBatch(listOf(FIXED_HASH, secondHash))
        val buffer = Buffer()
        requireNotNull(request.body).writeTo(buffer)
        val body = buffer.readUtf8()
        assertEquals(2, Regex("\\\"type\\\":\\\"audio\\\"").findAll(body).count())
        assertTrue(body.contains("\"hash\":\"$FIXED_HASH\""))
        assertTrue(body.contains("\"hash\":\"$secondHash\""))

        val hiResHash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        val hqHash = "cccccccccccccccccccccccccccccccc"
        val parsed = KugouPrivilegeResponseParser().parseBatch(
            """
            {
              "status":1,"error_code":0,"data":[
                {
                  "hash":"$FIXED_HASH","quality":"128",
                  "status":0,"privilege":10,"fail_process":12,"pay_type":3,
                  "relate_goods":[
                    {"quality":"high","hash":"$hiResHash","status":0,"privilege":10,"fail_process":12,"pay_type":3}
                  ]
                },
                {
                  "hash":"$secondHash","quality":"128",
                  "status":1,"privilege":0,"fail_process":0,"pay_type":0,
                  "relate_goods":[
                    {"quality":"320","hash":"$hqHash","status":1,"privilege":0,"fail_process":0,"pay_type":0}
                  ]
                }
              ]
            }
            """.trimIndent(),
            listOf(FIXED_HASH, secondHash),
        ) as com.wenking.samoyedmusic.core.remote.RemoteDataResult.Success

        assertEquals(com.wenking.samoyedmusic.core.model.PlaybackAccess.VipRequired, parsed.value.getValue(FIXED_HASH).playbackAccess)
        assertEquals(hiResHash, parsed.value.getValue(FIXED_HASH).qualityHashes[AudioQuality.HiRes])
        assertEquals(com.wenking.samoyedmusic.core.model.PlaybackAccess.Free, parsed.value.getValue(secondHash).playbackAccess)
        assertEquals(hqHash, parsed.value.getValue(secondHash).qualityHashes[AudioQuality.HighQuality])
    }

    private fun sourceFactory(clockSeconds: () -> Long) = KugouSourceRequestFactory(
        context = context,
        clockSeconds = clockSeconds,
    )

    private companion object {
        const val FIXED_HASH = "e255c7511aed08294d531664b0be6805"
        const val FIXED_MID = "0123456789abcdef0123456789abcdef"
    }
}
