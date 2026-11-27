package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.*
import org.junit.Test

internal class LiteVideoPrivilegeParseStageTest {
    private val mvId = LiteSearchMvId.fromNumber(117613, LiteVideoBackend.LITE, LiteVideoLeafPolicy.SEARCH_ID_PROOF)
    private val searchHash = LiteSearchMvHash(LiteVideoBackend.LITE, "3B1F32C55F9774501794213C09168A18")
    private fun fixture(name: String) = requireNotNull(javaClass.getResource("/kugou/lite-mv/$name")).readText()
    private val detail get() = fixture("detail_real_sanitized.json")
    private val good get() = fixture("privilege_real_sanitized.json")

    private fun parse(body: String, detailBody: String = detail, callback: (LiteVideoPrivilegeParseDiagnostic) -> Unit): RemoteDataResult<LiteVideoProviderPrivilegeEvidence> =
        LiteVideoRealPrivilegeResponseParser().parse(body, detailBody, mvId, searchHash, LiteVideoRenditionRole.Mp4Sd, onParseFailure = callback)

    private fun rowMutation(key: String, replacement: String): String {
        val root = JsonParser.parseString(good).asJsonObject
        val row = root.getAsJsonArray("data")[0].asJsonObject
        row.add(key, JsonParser.parseString(replacement))
        return root.toString()
    }

    @Test fun mandatoryAndMalformedFieldsRejectAtTheirOriginalBoundary() {
        val hashCases = listOf("null", "123", "\"not-a-hash\"")
        hashCases.forEach { bad ->
            var diagnostic: LiteVideoPrivilegeParseDiagnostic? = null
            assertEquals(
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                parse(rowMutation("hash", bad)) { diagnostic = it },
            )
            assertEquals(LiteVideoPrivilegeParseStage.HASH_FIELD, diagnostic?.stage)
        }

        val malformedTypeCases = mapOf(
            "id" to LiteVideoPrivilegeParseStage.ID_FIELD,
            "status" to LiteVideoPrivilegeParseStage.RESOURCE_STATUS_FIELD,
            "privilege" to LiteVideoPrivilegeParseStage.PRIVILEGE_FIELD,
            "level" to LiteVideoPrivilegeParseStage.LEVEL_FIELD,
            "pay_type" to LiteVideoPrivilegeParseStage.PAY_TYPE_FIELD,
            "sale_mode" to LiteVideoPrivilegeParseStage.SALE_MODE_FIELD,
            "fail_process" to LiteVideoPrivilegeParseStage.FAIL_PROCESS_FIELD,
        )
        malformedTypeCases.forEach { (key, expected) ->
            var diagnostic: LiteVideoPrivilegeParseDiagnostic? = null
            assertEquals(
                key,
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                parse(rowMutation(key, "\"bad\"")) { diagnostic = it },
            )
            assertEquals(key, expected, diagnostic?.stage)
            assertEquals(key, 1, diagnostic?.providerStatus)
            assertEquals(key, 0, diagnostic?.providerErrorCode)
        }
    }

    @Test fun absentAncillaryFieldsAndId0ProfileArePreservedWithoutCoercion() {
        val root = JsonParser.parseString(good).asJsonObject
        val row = root.getAsJsonArray("data")[0].asJsonObject
        row.addProperty("id", 0)
        row.remove("level")
        row.remove("pay_type")
        row.remove("sale_mode")
        row.remove("fail_process")
        root.remove("error_code")

        val result = parse(root.toString()) { fail("optional Q02 fields must not fail parse: $it") }
        assertTrue(result is RemoteDataResult.Success)
        val value = (result as RemoteDataResult.Success).value
        assertEquals(mvId.value, value.mvId)
        assertNull(value.level)
        assertNull(value.payType)
        assertNull(value.saleMode)
        assertNull(value.failProcess)
    }

    @Test fun ancillaryTransParamShapesPreserveForegroundPrivilege() {
        val root = JsonParser.parseString(good).asJsonObject
        val absent = root.deepCopy().apply { getAsJsonArray("data")[0].asJsonObject.remove("trans_param") }.toString()
        val cases = listOf(
            absent to null,
            rowMutation("trans_param", "null") to null,
            rowMutation("trans_param", "42") to null,
            rowMutation("trans_param", "[]") to null,
            rowMutation("trans_param", "{\"prohibit_play_stopscreen\":{}}") to null,
            rowMutation("trans_param", "{\"prohibit_play_stopscreen\":\"1\"}") to null,
            rowMutation("trans_param", "{}") to null,
            rowMutation("trans_param", "{\"prohibit_play_stopscreen\":1}") to 1,
        )
        cases.forEach { (body, expected) ->
            val result = parse(body) { fail("ancillary data must not reject foreground privilege") }
            assertTrue(result is RemoteDataResult.Success)
            assertEquals(expected, (result as RemoteDataResult.Success).value.prohibitPlayStopscreen)
        }
    }
    @Test fun envelopeAndRootBoundariesAreDistinct() {
        val root = JsonParser.parseString(good).asJsonObject
        val cases = listOf(
            "not-json" to LiteVideoPrivilegeParseStage.ROOT_JSON,
            "{}" to LiteVideoPrivilegeParseStage.PROVIDER_BUSINESS_ENVELOPE,
            root.deepCopy().apply { addProperty("error_code", 20006) }.toString() to LiteVideoPrivilegeParseStage.PROVIDER_BUSINESS_ENVELOPE,
            root.deepCopy().apply { addProperty("status", 0) }.toString() to LiteVideoPrivilegeParseStage.ROOT_STATUS,
            root.deepCopy().apply { add("data", JsonParser.parseString("{}")) }.toString() to LiteVideoPrivilegeParseStage.DATA_ARRAY,
            root.deepCopy().apply { add("data", JsonParser.parseString("[null]")) }.toString() to LiteVideoPrivilegeParseStage.ROW_OBJECT,
        )
        cases.forEach { (body, stage) ->
            var reported: LiteVideoPrivilegeParseDiagnostic? = null
            assertTrue(parse(body) { reported = it } is RemoteDataResult.Failure)
            assertEquals(stage, reported?.stage)
        }
    }

    @Test fun identityMismatchAndDetailConsistencyRemainFailClosed() {
        val root = JsonParser.parseString(good).asJsonObject
        val row = root.getAsJsonArray("data")[0].asJsonObject
        val originalHash = row.get("hash").asString
        val cases = listOf(
            rowMutation("hash", "\"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA\"") to LiteVideoPrivilegeParseStage.HASH_RESOURCE_MISMATCH,
            rowMutation("id", "117614") to LiteVideoPrivilegeParseStage.MV_ID_MISMATCH,
        )
        cases.forEach { (body, expected) ->
            var stage: LiteVideoPrivilegeParseStage? = null
            assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parse(body) { stage = it.stage })
            assertEquals(expected, stage)
        }
        var stage: LiteVideoPrivilegeParseStage? = null
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parse(good, "{}") { stage = it.stage })
        assertEquals(LiteVideoPrivilegeParseStage.DETAIL_RENDITION_CONSISTENCY, stage)
        assertTrue(originalHash.isNotBlank())
    }

    @Test fun optionalDisplayFieldsCannotVetoExactPrivilege() {
        for (key in listOf("prices", "relate_goods", "info", "cid")) {
            for (replacement in listOf("null", "{}", "[]", "42")) {
                assertTrue(key, parse(rowMutation(key, replacement)) { fail("Optional metadata must not reject") } is RemoteDataResult.Success)
            }
            val root = JsonParser.parseString(good).asJsonObject
            root.getAsJsonArray("data")[0].asJsonObject.remove(key)
            assertTrue(key, parse(root.toString()) { fail("Missing display metadata must not reject") } is RemoteDataResult.Success)
        }
        assertTrue(parse(rowMutation("prices", "{\"rgl\":{}}")) {} is RemoteDataResult.Success)
        assertTrue(parse(rowMutation("info", "{\"filesize\":{}}")) {} is RemoteDataResult.Success)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parse(rowMutation("privilege", "null")) { throw IllegalStateException("sink failure") })
    }
}
