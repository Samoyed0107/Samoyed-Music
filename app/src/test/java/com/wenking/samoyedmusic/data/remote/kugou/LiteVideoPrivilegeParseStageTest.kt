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

    @Test fun eachMandatoryFieldRejectsAtItsOriginalBoundary() {
        val cases = mapOf(
            "hash" to LiteVideoPrivilegeParseStage.HASH_FIELD,
            "id" to LiteVideoPrivilegeParseStage.ID_FIELD,
            "prices" to LiteVideoPrivilegeParseStage.PRICES_FIELD,
            "relate_goods" to LiteVideoPrivilegeParseStage.RELATE_GOODS_FIELD,
            "info" to LiteVideoPrivilegeParseStage.INFO_FIELD,
            "status" to LiteVideoPrivilegeParseStage.RESOURCE_STATUS_FIELD,
            "privilege" to LiteVideoPrivilegeParseStage.PRIVILEGE_FIELD,
            "level" to LiteVideoPrivilegeParseStage.LEVEL_FIELD,
            "pay_type" to LiteVideoPrivilegeParseStage.PAY_TYPE_FIELD,
            "sale_mode" to LiteVideoPrivilegeParseStage.SALE_MODE_FIELD,
            "fail_process" to LiteVideoPrivilegeParseStage.FAIL_PROCESS_FIELD,
            "cid" to LiteVideoPrivilegeParseStage.CID_FIELD,
        )
        cases.forEach { (key, expected) ->
            var diagnostic: LiteVideoPrivilegeParseDiagnostic? = null
            assertEquals(key, RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                parse(rowMutation(key, "null")) { diagnostic = it })
            assertEquals(key, expected, diagnostic?.stage)
            assertEquals(key, 1, diagnostic?.providerStatus)
            assertEquals(key, 0, diagnostic?.providerErrorCode)
        }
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

    @Test fun nestedFieldsAndThrowingSinkCannotBypassFailure() {
        val cases = listOf(
            rowMutation("prices", "{\"rgl\":{}}") to LiteVideoPrivilegeParseStage.PRICES_FIELD,
            rowMutation("info", "{\"filesize\":{}}") to LiteVideoPrivilegeParseStage.INFO_FIELD,
        )
        cases.forEach { (body, expected) ->
            var stage: LiteVideoPrivilegeParseStage? = null
            assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parse(body) { stage = it.stage })
            assertEquals(expected, stage)
            assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
                parse(body) { throw IllegalStateException("sink failure") })
        }
        assertTrue(parse(good) { fail("valid response must not emit rejection") } is RemoteDataResult.Success)
    }
}
