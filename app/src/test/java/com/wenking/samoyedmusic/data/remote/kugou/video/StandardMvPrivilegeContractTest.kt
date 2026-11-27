package com.wenking.samoyedmusic.data.remote.kugou.video

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

/** Synthetic fixtures, independently derived from exact official code; no live payloads. */
class StandardMvPrivilegeContractTest {
    private val hash = "0123456789abcdef0123456789abcdef"
    private val play = StandardMvClaim("123", 2, hash, StandardMvBehavior.PLAY, 10)

    @Test fun officialResourceDoesNotInventTypeOrLevelAndUsesNumericId() {
        val resource = JsonParser.parseString(StandardMvPrivilegeContract.resourceJson(play)).asJsonArray.single().asJsonObject
        assertEquals(setOf("id", "hash"), resource.keySet())
        assertTrue(resource["id"].asJsonPrimitive.isNumber)
        assertEquals(123, resource["id"].asInt)
        assertEquals(hash, resource["hash"].asString)
    }

    @Test fun formCarriesOfficialAreaAndIndependentBehavior() {
        val fields = StandardMvPrivilegeContract.logicalForm(play)
        assertEquals("1", fields["area_code"])
        assertEquals("1", fields["relate"])
        assertEquals("play", fields["behavior"])
        assertEquals("download", StandardMvPrivilegeContract.logicalForm(play.copy(behavior = StandardMvBehavior.DOWNLOAD))["behavior"])
    }

    @Test fun exactResourceStatusMustBeParsedBeforeGrant() {
        for (status in 1..7) assertEquals(StandardMvDecision.GRANTED, accept(envelope(row(status = status))).decision)
    }

    @Test fun unknownEnvelopeStatusMustNotBeClassifiedAsPermissionDenial() {
        assertEquals(StandardMvDecision.UNKNOWN, accept("""{"status":0,"error_code":0}""").decision)
        assertEquals(StandardMvDecision.PROVIDER_REJECTED, accept("""{"status":0,"error_code":20017}""").decision)
    }

    @Test fun exactDeniedRowRemainsDistinctFromUnknown() {
        assertEquals(StandardMvDecision.DENIED, accept(envelope(row(status = 0))).decision)
        assertEquals(StandardMvDecision.DENIED, accept(envelope(row(status = 0).replace("\"fail_process\":0", "\"fail_process\":1"))).decision)
        assertEquals(StandardMvDecision.UNKNOWN, accept(envelope(row(status = 8))).decision)
        assertEquals(StandardMvDecision.UNKNOWN, accept(envelope(row().replace("\"fail_process\":0", "\"fail_process\":1"))).decision)
    }

    @Test fun exactRelatedGrantIsBoundToParentAndRequestedRendition() {
        val parent = row(level = 3, relate = ",\"relate_goods\":[${row()}]")
        val result = accept(envelope(parent))
        assertEquals(StandardMvDecision.GRANTED, result.decision)
        assertTrue(result.fromRelateGoods)
        assertEquals(StandardMvDecision.INVALID_RESPONSE, accept(envelope(parent.replace("\"id\":123", "\"id\":124"))).decision)
    }

    @Test fun siblingGrantCannotAuthorizeExactDeniedRow() {
        val sibling = row(level = 3, hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        assertEquals(StandardMvDecision.DENIED, accept(envelope(row(status = 0, relate = ",\"relate_goods\":[$sibling]"))).decision)
    }

    @Test fun crossPurposeAndResponseClaimMismatchCannotGrant() {
        for (changed in listOf(play.copy(behavior = StandardMvBehavior.DOWNLOAD), play.copy(videoId = "124"), play.copy(level = 3), play.copy(hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"))) {
            assertEquals(StandardMvDecision.INVALID_RESPONSE, StandardMvPrivilegeContract.accept(play, changed, 10, envelope(row())).decision)
        }
    }

    @Test fun wrongIdentityHashAndDowngradeCannotGrant() {
        for (changed in listOf(row(id = 124), row(hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"))) {
            assertEquals(StandardMvDecision.INVALID_RESPONSE, accept(envelope(changed)).decision)
        }
        assertEquals(StandardMvDecision.DOWNGRADED, accept(envelope(row(level = 1))).decision)
    }

    @Test fun duplicateOrMalformedRelatedRowsCannotGrant() {
        for (parent in listOf(row(relate = ",\"relate_goods\":[${row(status = 0)}]"),
            row(relate = ",\"relate_goods\":[${row(level = 3, id = 124)}]"),
            row(relate = ",\"relate_goods\":null"))) {
            assertEquals(StandardMvDecision.INVALID_RESPONSE, accept(envelope(parent)).decision)
        }
    }

    @Test fun identicalParentAndRelatedExactRenditionIsOneUnambiguousAuthority() {
        // Official jl3.a.u retains parent AND related rows; dl5.f.d selects the related level.
        // The live safe shape showed level-2 parent plus one identical-hash level-2 related row.
        val body = envelope(row(relate = ",\"relate_goods\":[${row()}]"))
        for (behavior in StandardMvBehavior.entries) {
            val claim = play.copy(behavior = behavior)
            val result = StandardMvPrivilegeContract.accept(claim, claim, 10, body)
            assertEquals(StandardMvDecision.GRANTED, result.decision)
            assertTrue(result.fromRelateGoods)
            assertEquals(1, result.rowStatus)
        }
    }

    @Test fun duplicateExactRowsWithConflictingRightsRemainInvalidRegardlessOfOrder() {
        for (field in listOf("status", "privilege", "pay_type", "fail_process", "sale_mode")) {
            val original = if (field == "status") 1 else 0
            val changed = row().replace("\"$field\":$original", "\"$field\":${if (field == "status") 0 else 1}")
            for ((parent, child) in listOf(row() to changed, changed to row())) {
                val body = envelope(parent.dropLast(1) + ",\"relate_goods\":[$child]}")
                assertEquals("Conflicting $field admitted", StandardMvDecision.INVALID_RESPONSE, accept(body).decision)
            }
        }
    }

    @Test fun missingMalformedAndDuplicateFieldsCannotGrant() {
        for (raw in listOf(
            envelope(row()).replace("\"status\":1", "\"status\":1.5"),
            envelope(row()).replace("\"id\":123", "\"id\":\"123\""),
            envelope(row()).replace("\"level\":2", "\"level\":2.5"),
            envelope(row()).replace("\"level\":2,", ""),
            envelope(row()).replace("\"status\":1", "\"status\":true"),
            envelope(row()).replace("\"status\":1", "\"status\":1,\"status\":0"),
            envelope(row()) + " trailing", "not-json",
        )) assertEquals(StandardMvDecision.INVALID_RESPONSE, accept(raw).decision)
    }

    @Test fun optionalNullMetadataAndUnrelatedSiblingRowsDoNotBlockMatchingRendition() {
        val absentOptional = envelope(
            row()
                .replace("\"privilege\":0,", "\"privilege\":null,")
                .replace("\"pay_type\":0,", "\"pay_type\":null,")
                .replace("\"fail_process\":0,", "\"fail_process\":null,")
                .replace("\"sale_mode\":0,", "\"sale_mode\":null,"),
        )
        assertEquals(StandardMvDecision.GRANTED, accept(absentOptional).decision)

        val mismatchParentDifferentLevel = envelope(
            row(
                level = 3,
                hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                relate = ",\"relate_goods\":[{\"id\":123,\"level\":4,\"hash\":\"bad\"},${row(level = 2, hash = hash)}]",
            ),
        )
        val granted = accept(mismatchParentDifferentLevel)
        assertEquals(StandardMvDecision.GRANTED, granted.decision)
        assertTrue(granted.fromRelateGoods)
    }

    @Test fun envelopeSuccessWithoutExactRightsCannotGrant() {
        for (raw in listOf("""{"status":1,"error_code":0,"data":[]}""", """{"status":1}""")) {
            assertEquals(StandardMvDecision.INVALID_RESPONSE, accept(raw).decision)
        }
    }

    @Test fun generationFenceWinsOverMalformedAndGrantedResponses() {
        for (body in listOf(envelope(row()), "not-json")) {
            assertEquals(StandardMvDecision.STALE_SESSION, StandardMvPrivilegeContract.accept(play, play, 11, body).decision)
        }
    }

    @Test fun malformedClaimIsRejectedBeforeRequestConstruction() {
        for (action in listOf<() -> Unit>(
            { play.copy(videoId = "video-1") }, { play.copy(videoId = "2147483648") },
            { play.copy(hash = "sd-hash") }, { play.copy(hash = hash.uppercase()) },
            { play.copy(level = 1) }, { play.copy(sessionGeneration = -1) },
        )) {
            try { action(); fail("Malformed native claim accepted") } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun diagnosticsAreBoundedAndNeverEchoPayloadOrIdentifiers() {
        val raw = envelope(row()).replace("\"sale_mode\":0", "\"sale_mode\":0,\"message\":\"secret-token-signed-url\"")
        val summary = accept(raw).sanitizedSummary()
        assertTrue(summary.length < 512)
        assertFalse(summary.contains(hash)); assertFalse(summary.contains("secret-token"))
        assertFalse(accept(raw).toString().contains(hash))
    }

    @Test fun failedBindingDiagnosticsDistinguishCardinalityParentAndExactRenditionWithoutRawData() {
        val cases = listOf(
            """{"status":1,"error_code":0,"data":[]}""" to "DATA_COUNT",
            envelope(row(id = 124)) to "PARENT_ID",
            envelope(row(hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")) to "EXACT_HASH",
            envelope(row(relate = ",\"relate_goods\":[${row(status = 0)}]")) to "EXACT_COUNT",
            envelope(row(level = 3, relate = ",\"relate_goods\":[${row(hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")}]")) to "EXACT_HASH",
            "not-json" to "MALFORMED",
        )
        for ((raw, reason) in cases) {
            val result = accept(raw)
            assertEquals(StandardMvDecision.INVALID_RESPONSE, result.decision)
            val summary = result.sanitizedSummary()
            assertTrue("Missing safe reason $reason", summary.contains("validation=$reason"))
            assertFalse(summary.contains(hash))
            assertFalse(summary.contains("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"))
            assertTrue(summary.length < 768)
        }
    }

    private fun accept(raw: String) = StandardMvPrivilegeContract.accept(play, play, 10, raw)
    private fun envelope(row: String) = """{"status":1,"error_code":0,"data":[$row]}"""
    private fun row(id: Int = 123, level: Int = 2, hash: String = this.hash, status: Int = 1, relate: String = "") =
        """{"id":$id,"hash":"$hash","level":$level,"status":$status,"privilege":0,"pay_type":0,"fail_process":0,"sale_mode":0,"info":{"filesize":1234,"bitrate":1024},"prices":{"rgl":0,"pkg":0,"fx":0,"suvip":0}$relate}"""
}
