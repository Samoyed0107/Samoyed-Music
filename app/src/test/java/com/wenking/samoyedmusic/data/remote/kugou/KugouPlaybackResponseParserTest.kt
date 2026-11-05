package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouPlaybackResponseParserTest {
    private val privilegeParser = KugouPrivilegeResponseParser()
    private val sourceParser = KugouSourceResponseParser()

    @Test
    fun privilege_freeTupleMapsFreeAndCarriesQualityHashes() {
        val result = privilegeParser.parse(
            privilegeFixture(
                status = 1,
                privilege = 0,
                failProcess = 0,
                payType = 0,
                related = """[{"quality":"320","hash":"BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB","status":1,"privilege":0,"fail_process":0,"pay_type":0}]""",
            ),
        ) as RemoteDataResult.Success<KugouPrivilegeEvidence>

        assertTrue(result.value.playbackAccess is PlaybackAccess.Free)
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", result.value.qualityHashes[AudioQuality.Standard])
        assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", result.value.qualityHashes[AudioQuality.HighQuality])
    }

    @Test
    fun privilege_payType3VipTupleMapsVipRequired() {
        val result = privilegeParser.parse(
            privilegeFixture(status = 0, privilege = 10, failProcess = 12, payType = 3),
        ) as RemoteDataResult.Success<KugouPrivilegeEvidence>

        assertTrue(result.value.playbackAccess is PlaybackAccess.VipRequired)
    }

    @Test
    fun privilege_payType1VipTupleMapsVipRequired() {
        val result = privilegeParser.parse(
            privilegeFixture(status = 0, privilege = 10, failProcess = 12, payType = 1),
        ) as RemoteDataResult.Success<KugouPrivilegeEvidence>

        assertTrue(result.value.playbackAccess is PlaybackAccess.VipRequired)
    }

    @Test
    fun privilege_unapprovedAndContradictoryTuplesRemainUnresolved() {
        val tuples = listOf(
            privilegeFixture(status = 1, privilege = 8, failProcess = 0, payType = 0),
            privilegeFixture(status = 7, privilege = 7, failProcess = 7, payType = 7),
            privilegeFixture(status = 1, privilege = 10, failProcess = 0, payType = 3),
            privilegeFixture(status = 1, privilege = 10, failProcess = 12, payType = 1),
            privilegeFixture(status = 0, privilege = 0, failProcess = 12, payType = 1),
            privilegeFixture(status = 0, privilege = 10, failProcess = 0, payType = 1),
            privilegeFixture(status = 0, privilege = 10, failProcess = 12, payType = 4),
        )

        tuples.forEach { fixture ->
            val result = privilegeParser.parse(fixture) as RemoteDataResult.Success<KugouPrivilegeEvidence>
            assertTrue(result.value.playbackAccess is PlaybackAccess.Unresolved)
        }
    }

    @Test
    fun privilege_providerFailureAndMalformedEnvelopeStayRemoteDataFailures() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(123, "bad")),
            privilegeParser.parse("""{"status":1,"error_code":123,"error_msg":"bad"}"""),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            privilegeParser.parse("{not-json"),
        )
    }

    @Test
    fun paidStandardRenditionCanExposeExactWriteMetadataWithoutPlaybackPermission() {
        val response = """{"status":1,"error_code":0,"data":[{"hash":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","quality":"128","status":0,"privilege":10,"fail_process":12,"pay_type":3,"info":{"filesize":4123456,"duration":258000,"bitrate":128},"relate_goods":[]}]}"""
        val result = privilegeParser.parse(response) as RemoteDataResult.Success<KugouPrivilegeEvidence>
        assertTrue(result.value.playbackAccess is PlaybackAccess.VipRequired)
        val metadata = requireNotNull(result.value.writeMetadataByQuality[AudioQuality.Standard])
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", metadata.providerHash)
        assertEquals(4_123_456L, metadata.sizeBytes)
        assertEquals(258_000L, metadata.timelenMs)
        assertEquals(128, metadata.providerBitrate)
    }

    @Test
    fun privilegeWriteMetadataRejectsMissingMalformedOrConflictingQualityFields() {
        val base = """{"status":1,"error_code":0,"data":[{"hash":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","quality":"128","status":0,"privilege":10,"fail_process":12,"pay_type":1,"info":{"filesize":4123456,"duration":258000,"bitrate":128},"relate_goods":REPLACE}]}"""
        val missing = base.replace("258000", "null").replace("REPLACE", "[]")
        val malformed = base.replace("4123456", "0").replace("REPLACE", "[]")
        val conflict = base.replace("REPLACE", """[{"hash":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","quality":"128","info":{"filesize":5223456,"duration":258000,"bitrate":128}}]""")
        listOf(missing, malformed, conflict).forEach { body ->
            val parsed = privilegeParser.parse(body) as RemoteDataResult.Success<KugouPrivilegeEvidence>
            assertEquals(null, parsed.value.writeMetadataByQuality[AudioQuality.Standard])
        }
    }

    @Test
    fun privilegeDiagnosticParserPreservesOnlyTupleFieldsForClosedCategoryProjection() {
        val observation = requireNotNull(
            KugouPrivilegeDiagnosticParser().parse(
                privilegeFixture(
                    status = 0,
                    privilege = 10,
                    failProcess = 4,
                    payType = 3,
                    related = """[{"quality":"320","hash":"BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB","status":1,"privilege":8,"fail_process":12,"pay_type":2}]""",
                ),
            ),
        )

        assertEquals(1, observation.providerStatus)
        assertEquals(0, observation.providerErrorCode)
        assertEquals(4, observation.failProcess)
        assertEquals(2, observation.tuples.size)
        assertEquals("128", observation.tuples[0].quality)
        assertEquals(10, observation.tuples[0].privilege)
        assertEquals(3, observation.tuples[0].payType)
        assertEquals("320", observation.tuples[1].quality)
        assertEquals(8, observation.tuples[1].privilege)
        assertEquals(12, observation.tuples[1].failProcess)
        assertEquals(2, observation.tuples[1].payType)
    }

    @Test
    fun sourceParser_preservesProviderFailureEvidenceWithoutInventingEntitlement() {
        val result = sourceParser.parse(
            """{"status":2,"errcode":20028,"error":"本次请求需要验证","url":[],"backupUrl":[]}""",
        ) as RemoteDataResult.Success<KugouSourceEvidence>

        assertEquals(2, result.value.status)
        assertEquals(20028, result.value.errcode)
        assertEquals("本次请求需要验证", result.value.error)
        assertTrue(result.value.urls.isEmpty())
    }

    @Test
    fun sourceParser_acceptsCamelAndSnakeBackupArraysDeterministically() {
        val result = sourceParser.parse(
            """{"status":1,"url":["https://a.example/a"],"backupUrl":["https://b.example/b"],"backup_url":["https://c.example/c"]}""",
        ) as RemoteDataResult.Success<KugouSourceEvidence>

        assertEquals(listOf("https://b.example/b", "https://c.example/c"), result.value.backupUrls)
    }



    @Test
    fun sourceParser_surfacesHashOffsetAsRestrictedSourceEvidence() {
        val withOffset = sourceParser.parse(
            """{"status":1,"url":["https://fsandroid.kugou.com/a.mp3"],"hash_offset":{"start_byte":1,"end_byte":99}}""",
        ) as RemoteDataResult.Success<KugouSourceEvidence>
        val withoutOffset = sourceParser.parse(
            """{"status":1,"url":["https://fsandroid.kugou.com/a.mp3"],"hash_offset":{}}""",
        ) as RemoteDataResult.Success<KugouSourceEvidence>

        assertTrue(withOffset.value.hasHashOffset)
        assertTrue(!withoutOffset.value.hasHashOffset)
    }

    private fun privilegeFixture(
        status: Int,
        privilege: Int,
        failProcess: Int,
        payType: Int,
        related: String = "[]",
    ): String = """{"status":1,"error_code":0,"data":[{"hash":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","quality":"128","status":$status,"privilege":$privilege,"fail_process":$failProcess,"pay_type":$payType,"relate_goods":$related}]}"""
}
