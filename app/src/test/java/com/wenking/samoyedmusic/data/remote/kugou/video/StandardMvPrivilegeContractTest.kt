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

    @Test fun relateGoodsZeroIdWithIdenticalParentGrantsPlayAndDownload() {
        val sameLevelBody = envelope(
            row(relate = ",\"relate_goods\":[${row(id = 0)}]"),
        )
        val nonZeroMetaBody = envelope(
            rowWithOptionalId(
                idFragment = "\"id\":123,",
                status = 3,
                privilege = 8,
                payType = 1,
                saleMode = 2,
                relate = ",\"relate_goods\":[${rowWithOptionalId(idFragment = "\"id\":0,", status = 3, privilege = 8, payType = 1, saleMode = 2)}]",
            ),
        )
        val differentParentLevelBody = envelope(
            row(level = 3, relate = ",\"relate_goods\":[${row(id = 0, level = 2)}]"),
        )
        for (behavior in StandardMvBehavior.entries) {
            val claim = play.copy(behavior = behavior)
            val sameLevelResult = accept(sameLevelBody, claim)
            assertEquals(StandardMvDecision.GRANTED, sameLevelResult.decision)
            assertTrue(sameLevelResult.fromRelateGoods)
            assertNull(sameLevelResult.validation)
            assertEquals(1, sameLevelResult.rowStatus)
            assertEquals(0, sameLevelResult.privilege)
            assertEquals(0, sameLevelResult.payType)
            assertEquals(0, sameLevelResult.failProcess)
            assertEquals(0, sameLevelResult.saleMode)

            val nonZeroResult = accept(nonZeroMetaBody, claim)
            assertEquals(StandardMvDecision.GRANTED, nonZeroResult.decision)
            assertTrue(nonZeroResult.fromRelateGoods)
            assertEquals(3, nonZeroResult.rowStatus)
            assertEquals(8, nonZeroResult.privilege)
            assertEquals(1, nonZeroResult.payType)
            assertEquals(0, nonZeroResult.failProcess)
            assertEquals(2, nonZeroResult.saleMode)

            val promotedResult = accept(differentParentLevelBody, claim)
            assertEquals(StandardMvDecision.GRANTED, promotedResult.decision)
            assertTrue(promotedResult.fromRelateGoods)
            assertEquals(1, promotedResult.rowStatus)
        }
    }

    @Test fun relateGoodsOmittedOrNullIdWithIdenticalFieldsGrants() {
        val omittedChild = rowWithOptionalId(idFragment = "")
        val nullChild = rowWithOptionalId(idFragment = "\"id\":null,")
        val bodies = listOf(
            envelope(row(relate = ",\"relate_goods\":[$omittedChild]")),
            envelope(row(relate = ",\"relate_goods\":[$nullChild]")),
            envelope(row(level = 3, relate = ",\"relate_goods\":[$omittedChild,$nullChild]")),
            envelope(row(relate = ",\"relate_goods\":[${row(id = 0)},$omittedChild,$nullChild]")),
        )
        for (body in bodies) {
            for (behavior in StandardMvBehavior.entries) {
                val result = accept(body, play.copy(behavior = behavior))
                assertEquals(StandardMvDecision.GRANTED, result.decision)
                assertTrue(result.fromRelateGoods)
                assertNull(result.validation)
            }
        }
    }

    @Test fun relateGoodsRealIdAndMixedZeroOrOmittedIdDeduplicateCleanlyToGrant() {
        val bodies = listOf(
            envelope(row(level = 3, relate = ",\"relate_goods\":[${row(id = 123, level = 2)}]")),
            envelope(row(relate = ",\"relate_goods\":[${row(id = 0)},${row(id = 123)}]")),
            envelope(row(relate = ",\"relate_goods\":[${row(id = 123)},${row(id = 0)}]")),
            envelope(row(level = 3, relate = ",\"relate_goods\":[${row(id = 0)},${row(id = 123)},${rowWithOptionalId(idFragment = "")}]")),
        )
        for (body in bodies) {
            val result = accept(body)
            assertEquals(StandardMvDecision.GRANTED, result.decision)
            assertTrue(result.fromRelateGoods)
            assertEquals(1, result.rowStatus)
        }
    }

    @Test fun positiveChildIdImpersonationAndInvalidParentIdAreRejected() {
        val childImpersonations = listOf(
            envelope(row(relate = ",\"relate_goods\":[${row(id = 124)}]")),
            envelope(row(level = 3, relate = ",\"relate_goods\":[${row(id = 124, level = 2)}]")),
            envelope(row(relate = ",\"relate_goods\":[${row(id = 124, level = 3)}]")),
            envelope(row(relate = ",\"relate_goods\":[${rowWithOptionalId(idFragment = "\"id\":-1,")}]")),
            envelope(row(relate = ",\"relate_goods\":[${rowWithOptionalId(idFragment = "\"id\":\"0\",")}]")),
            envelope(row(relate = ",\"relate_goods\":[${rowWithOptionalId(idFragment = "\"id\":\"123\",")}]")),
        )
        for (body in childImpersonations) {
            val result = accept(body)
            assertEquals(StandardMvDecision.INVALID_RESPONSE, result.decision)
            assertEquals(StandardMvValidation.MALFORMED, result.validation)
        }

        val invalidParents = listOf(
            envelope(row(id = 0)),
            envelope(row(id = 0, relate = ",\"relate_goods\":[${row(id = 0)}]")),
            envelope(row(id = 0, relate = ",\"relate_goods\":[${row(id = 123)}]")),
            envelope(row(id = 124)),
            envelope(row(id = 124, relate = ",\"relate_goods\":[${row(id = 0)}]")),
            envelope(row(id = 124, relate = ",\"relate_goods\":[${row(id = 123)}]")),
        )
        for (body in invalidParents) {
            val result = accept(body)
            assertEquals(StandardMvDecision.INVALID_RESPONSE, result.decision)
            assertEquals(StandardMvValidation.PARENT_ID, result.validation)
        }
    }

    @Test fun sameLevelWithMismatchedHashAndZeroIdCannotAuthorize() {
        val otherHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val exactHashOnly = accept(envelope(row(level = 3, relate = ",\"relate_goods\":[${row(id = 0, level = 2, hash = otherHash)}]")))
        assertEquals(StandardMvDecision.INVALID_RESPONSE, exactHashOnly.decision)
        assertEquals(StandardMvValidation.EXACT_HASH, exactHashOnly.validation)

        val collidingCases = listOf(
            envelope(row(relate = ",\"relate_goods\":[${row(id = 0, hash = otherHash)}]")),
            envelope(row(hash = otherHash, relate = ",\"relate_goods\":[${row(id = 0, hash = hash)}]")),
            envelope(row(level = 3, relate = ",\"relate_goods\":[${row(id = 0, hash = hash)},${row(id = 123, hash = otherHash)}]")),
        )
        for (body in collidingCases) {
            val result = accept(body)
            assertEquals(StandardMvDecision.INVALID_RESPONSE, result.decision)
            assertEquals(StandardMvValidation.EXACT_COUNT, result.validation)
        }
    }

    @Test fun siblingDifferentLevelWithZeroIdDoesNotAffectTargetLevel() {
        val lowerSiblingOnly = accept(envelope(row(level = 3, relate = ",\"relate_goods\":[${row(id = 0, level = 1)}]")))
        assertEquals(StandardMvDecision.DOWNGRADED, lowerSiblingOnly.decision)

        val higherSiblingOnly = accept(envelope(row(level = 3, relate = ",\"relate_goods\":[${row(id = 0, level = 4)}]")))
        assertEquals(StandardMvDecision.UNKNOWN, higherSiblingOnly.decision)

        val deniedTargetWithGrantedSibling = accept(envelope(row(status = 0, relate = ",\"relate_goods\":[${row(id = 0, level = 3, status = 1)}]")))
        assertEquals(StandardMvDecision.DENIED, deniedTargetWithGrantedSibling.decision)

        val grantedParentWithSiblingZeroIdRows = accept(
            envelope(row(relate = ",\"relate_goods\":[${row(id = 0, level = 4, status = 0, hash = "bad")},${row(id = 0, level = 1, status = 0)}]")),
        )
        assertEquals(StandardMvDecision.GRANTED, grantedParentWithSiblingZeroIdRows.decision)
        assertFalse(grantedParentWithSiblingZeroIdRows.fromRelateGoods)

        val grantedChildWithSiblingZeroIdRow = accept(
            envelope(row(level = 3, relate = ",\"relate_goods\":[${row(id = 0, level = 2)},${row(id = 0, level = 4, status = 0, hash = "bad")}]")),
        )
        assertEquals(StandardMvDecision.GRANTED, grantedChildWithSiblingZeroIdRow.decision)
        assertTrue(grantedChildWithSiblingZeroIdRow.fromRelateGoods)
    }

    @Test fun conflictingAuthFieldsBetweenParentAndZeroIdChildRemainRejectedAndMatchingDenialsWork() {
        val conflictSpecs = listOf(
            "status" to (1 to 0),
            "status" to (1 to 2),
            "privilege" to (0 to 1),
            "pay_type" to (0 to 1),
            "fail_process" to (0 to 1),
            "sale_mode" to (0 to 1),
        )
        for ((field, pair) in conflictSpecs) {
            val (firstVal, secondVal) = pair
            fun buildRow(id: Int, value: Int, relate: String = ""): String = when (field) {
                "status" -> row(id = id, status = value, relate = relate)
                "privilege" -> rowWithOptionalId(idFragment = "\"id\":$id,", privilege = value, relate = relate)
                "pay_type" -> rowWithOptionalId(idFragment = "\"id\":$id,", payType = value, relate = relate)
                "fail_process" -> rowWithOptionalId(idFragment = "\"id\":$id,", failProcess = value, relate = relate)
                "sale_mode" -> rowWithOptionalId(idFragment = "\"id\":$id,", saleMode = value, relate = relate)
                else -> error(field)
            }
            val parentFirst = envelope(buildRow(123, firstVal, ",\"relate_goods\":[${buildRow(0, secondVal)}]"))
            val childFirst = envelope(buildRow(123, secondVal, ",\"relate_goods\":[${buildRow(0, firstVal)}]"))
            val relatedConflict = envelope(row(level = 3, relate = ",\"relate_goods\":[${buildRow(0, firstVal)},${buildRow(123, secondVal)}]"))
            for (body in listOf(parentFirst, childFirst, relatedConflict)) {
                val result = accept(body)
                assertEquals("Conflicting $field admitted", StandardMvDecision.INVALID_RESPONSE, result.decision)
                assertEquals("Wrong validation for conflicting $field", StandardMvValidation.EXACT_COUNT, result.validation)
            }
        }

        val matchingDenied = accept(envelope(row(status = 0, relate = ",\"relate_goods\":[${row(id = 0, status = 0)}]")))
        assertEquals(StandardMvDecision.DENIED, matchingDenied.decision)
        assertEquals(0, matchingDenied.rowStatus)
        assertTrue(matchingDenied.fromRelateGoods)

        val matchingFailProcess = accept(
            envelope(rowWithOptionalId(failProcess = 1, relate = ",\"relate_goods\":[${rowWithOptionalId(idFragment = "\"id\":0,", failProcess = 1)}]")),
        )
        assertEquals(StandardMvDecision.UNKNOWN, matchingFailProcess.decision)
        assertEquals(1, matchingFailProcess.failProcess)
        assertTrue(matchingFailProcess.fromRelateGoods)

        val matchingUnknownStatus = accept(envelope(row(status = 8, relate = ",\"relate_goods\":[${row(id = 0, status = 8)}]")))
        assertEquals(StandardMvDecision.UNKNOWN, matchingUnknownStatus.decision)
        assertEquals(8, matchingUnknownStatus.rowStatus)
        assertTrue(matchingUnknownStatus.fromRelateGoods)
    }

    private fun accept(raw: String, claim: StandardMvClaim = play) = StandardMvPrivilegeContract.accept(claim, claim, 10, raw)
    private fun envelope(row: String) = """{"status":1,"error_code":0,"data":[$row]}"""
    private fun row(id: Int = 123, level: Int = 2, hash: String = this.hash, status: Int = 1, relate: String = "") =
        rowWithOptionalId(idFragment = "\"id\":$id,", level = level, hash = hash, status = status, relate = relate)

    private fun rowWithOptionalId(
        idFragment: String = "\"id\":123,",
        level: Int = 2,
        hash: String = this.hash,
        status: Int = 1,
        privilege: Int = 0,
        payType: Int = 0,
        failProcess: Int = 0,
        saleMode: Int = 0,
        relate: String = "",
    ) = """{${idFragment}"hash":"$hash","level":$level,"status":$status,"privilege":$privilege,"pay_type":$payType,"fail_process":$failProcess,"sale_mode":$saleMode,"info":{"filesize":1234,"bitrate":1024},"prices":{"rgl":0,"pkg":0,"fx":0,"suvip":0}$relate}"""
}
