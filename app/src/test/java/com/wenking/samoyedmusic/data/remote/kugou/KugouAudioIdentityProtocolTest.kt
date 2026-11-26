package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class KugouAudioIdentityProtocolTest {
    private val lookup = KugouAudioIdentityLookup("111", expectedStandardHash = HASH, knownAlbumId = "444")
    private val parser = KugouAudioIdentityResponseParser()
    private val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), token = "fixture-token", credentialVersion = 1)
    private val device = InstallDeviceIdentity("install", "seed", "123", "uuid", "android-test", "fixture-dfid")

    @Test
    fun productionPolicySignsFrozenKmrPostWithCurrentStandardDeviceWithoutCookieOrTrackerAuth() {
        val logical = kugouAudioIdentityRequest(lookup)
        val request = productionAuthenticatedRequestPolicies().getValue(KUGOU_AUDIO_IDENTITY_PURPOSE)
            .prepare(logical, credential, device).request
        assertEquals("POST", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/kmr/v2/audio", request.url.encodedPath)
        assertEquals("openapi.kugou.com", request.header("x-router"))
        assertEquals("238", request.header("kg-tid"))
        assertNull(request.header("Cookie"))
        assertEquals("fixture-dfid", request.header("dfid"))
        assertEquals(device.mid, request.url.queryParameter("mid"))
        assertEquals(device.uuid, request.url.queryParameter("uuid"))
        assertEquals(device.dfid, request.url.queryParameter("dfid"))
        assertEquals("42", request.url.queryParameter("userid"))
        assertEquals(KUGOU_APP_ID, request.url.queryParameter("appid"))
        assertEquals(KUGOU_CLIENT_VERSION, request.url.queryParameter("clientver"))
        assertFalse(request.url.queryParameterNames.any { it in setOf("auth", "open_time", "authorization", "album_audio_id") })
        val body = Buffer().also { requireNotNull(request.body).writeTo(it) }.readUtf8()
        assertEquals(logical.body, body)
        val root = JsonParser.parseString(body).asJsonObject
        assertEquals(setOf("data", "fields"), root.keySet())
        val row = root.getAsJsonArray("data").single().asJsonObject
        assertEquals(setOf("entity_id"), row.keySet())
        assertEquals("111", row.get("entity_id").asString)
        assertTrue(row.get("entity_id").asJsonPrimitive.isNumber)
        assertEquals("base,audio_info,album_info", root.get("fields").asString)
        val unsigned = request.url.queryParameterNames.filterNot { it == "signature" }
            .associateWith { requireNotNull(request.url.queryParameter(it)) }
        assertEquals(request.url.queryParameter("signature"), KugouRequestSigner.sign(unsigned, body))
    }

    @Test
    fun policyRejectsUnsupportedWireAndNonStandardDeviceContext() {
        val policy = KugouAudioIdentityAuthenticatedPolicy()
        val logical = kugouAudioIdentityRequest(lookup)
        listOf(
            logical.copy(method = "GET"), logical.copy(endpoint = "/v5/url"),
            logical.copy(query = mapOf("signature" to "fixture")),
            logical.copy(body = "{}"), logical.copy(binaryBody = byteArrayOf(1)),
        ).forEach { req ->
            assertThrows(UnacceptedAuthProviderWireException::class.java) { policy.prepare(req, credential, device) }
        }
        assertThrows(UnacceptedAuthProviderWireException::class.java) { policy.prepare(logical, credential.copy(protocolProfile = "kugou-lite-android"), device) }
    }

    @Test
    fun missingDfidUsesPlaceholderInExactMetadataBodyHeadersAndSignature() {
        val logical = kugouAudioIdentityRequest(lookup)
        for (dfid in listOf(null, "-")) {
            val wire = KugouAudioIdentityAuthenticatedPolicy { 123L }
                .prepare(logical, credential, device.copy(dfid = dfid)).request
            assertEquals("-", wire.url.queryParameter("dfid"))
            assertEquals("-", wire.header("dfid"))
            assertEquals("42", wire.url.queryParameter("userid"))
            assertEquals("/kmr/v2/audio", wire.url.encodedPath)
            val body = Buffer().also { wire.body!!.writeTo(it) }.readUtf8()
            assertEquals(logical.body, body)
            val unsigned = wire.url.queryParameterNames.filterNot { it == "signature" }
                .associateWith { wire.url.queryParameter(it)!! }
            assertEquals(KugouRequestSigner.sign(unsigned, body), wire.url.queryParameter("signature"))
        }
    }

    @Test
    fun explicitReturnedNamespacesRemainIndependent() {
        val value = (parser.parse(body(), lookup) as RemoteDataResult.Success).value
        assertEquals("222", value.albumAudioId)
        assertEquals("333", value.audioId)
        assertEquals("444", value.albumId)
        assertNotEquals(lookup.mixSongId, value.albumAudioId)
    }

    @Test
    fun missingCorrelationIsAllowedButMalformedOrContradictoryKnownEvidenceFailsClosed() {
        assertTrue(parser.parse("""{"status":1,"data":[{"base":{"album_audio_id":222}}]}""", lookup) is RemoteDataResult.Success)
        listOf(
            body().replace(HASH, OTHER_HASH), body().replace("\"album_id\":444", "\"album_id\":999"),
            body().replace("\"base\":{", "\"base\":{\"entity_id\":999,"),
            body().replace("\"base\":{", "\"base\":{\"mix_song_id\":999,"),
            body().replace("\"hash\":\"$HASH\"", "\"hash\":{}"),
            body().replace("\"album_audio_id\":222", "\"album_audio_id\":null"),
            body().replace("\"album_audio_id\":222", "\"album_audio_id\":\"000\""),
            body().replace("\"audio_id\":333", "\"audio_id\":true"),
            body().replace("\"status\":1", "\"status\":0"),
            body().replace("\"error_code\":0", "\"error_code\":9"),
            "[]", "broken", """{"status":1,"data":[null]}""",
        ).forEach { payload -> assertTrue(parser.parse(payload, lookup) is RemoteDataResult.Failure) }
    }

    @Test
    fun qualitySpecificHashesAreNotAssumedEqualToBaseHash() {
        assertTrue(parser.parse(body().replace("\"hash\":\"$HASH\"", "\"hash\":\"$HASH\",\"high_hash\":\"$OTHER_HASH\""), lookup) is RemoteDataResult.Success)
        assertTrue(parser.parse(body(), lookup.copy(expectedStandardHash = null)) is RemoteDataResult.Success)
    }

    @Test
    fun establishedProviderQualityHashesCompareOnlyWithinTheirOwnTier() {
        mapOf("hash_320" to AudioQuality.HighQuality, "hash_flac" to AudioQuality.SuperQuality,
            "hash_high" to AudioQuality.HiRes).forEach { (field, quality) ->
            val sameTierLookup = lookup.copy(expectedQualityHashes = mapOf(quality to OTHER_HASH), strictQualityHashes = true)
            val matching = body().replace("\"hash\":\"$HASH\"", "\"hash\":\"$HASH\",\"$field\":\"$OTHER_HASH\"")
            val conflicting = matching.replace("\"$field\":\"$OTHER_HASH\"", "\"$field\":\"cccccccccccccccccccccccccccccccc\"")
            assertTrue(parser.parse(matching, sameTierLookup) is RemoteDataResult.Success)
            assertTrue(parser.parse(conflicting, sameTierLookup) is RemoteDataResult.Failure)
            val observed = parser.parse(conflicting, lookup) as RemoteDataResult.Success
            assertEquals(
                "cccccccccccccccccccccccccccccccc",
                observed.value.observedQualityHashes[quality],
            )
        }
    }

    @Test
    fun ambiguousDuplicateJsonAndContradictoryStandardAliasFailClosed() {
        listOf(
            body().replace("\"album_audio_id\":222", "\"album_audio_id\":999,\"album_audio_id\":222"),
            body().replace("\"status\":1", "status:1"),
            body() + "{}",
            body().replace("\"hash\":\"$HASH\"", "\"hash_128\":\"$OTHER_HASH\""),
        ).forEach { payload -> assertTrue(parser.parse(payload, lookup) is RemoteDataResult.Failure) }
    }

    @Test
    fun detailedFailuresExposeOnlyClosedPredicateCategories() {
        val highLookup = lookup.copy(expectedQualityHashes = mapOf(AudioQuality.HighQuality to OTHER_HASH), strictQualityHashes = true)
        val highConflict = body().replace(
            "\"hash\":\"$HASH\"",
            "\"hash\":\"$HASH\",\"hash_320\":\"cccccccccccccccccccccccccccccccc\"",
        )
        val cases = listOf(
            body().replace(HASH, OTHER_HASH) to KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT,
            highConflict to KugouAudioIdentityInvalidReason.HQ_HASH_CONFLICT,
            body().replace("\"base\":{", "\"base\":{\"mixsongid\":999,") to
                KugouAudioIdentityInvalidReason.LOCATOR_CONFLICT,
            body().replace("\"album_id\":444", "\"album_id\":999") to
                KugouAudioIdentityInvalidReason.BASE_ALBUM_ID_CONFLICT,
            body().replace("\"album_audio_id\":222", "\"album_audio_id\":0") to
                KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_INVALID_VALUE,
            body().replace("\"status\":1", "\"status\":0") to KugouAudioIdentityInvalidReason.STATUS_INVALID,
            body().replace("\"error_code\":0", "\"error_code\":9") to KugouAudioIdentityInvalidReason.PROVIDER_ERROR,
            body().replace("\"album_audio_id\":222", "\"album_audio_id\":999,\"album_audio_id\":222") to
                KugouAudioIdentityInvalidReason.DUPLICATE_KEY,
            "broken" to KugouAudioIdentityInvalidReason.JSON_PARSE_INVALID,
        )
        cases.forEach { (payload, expected) ->
            val effectiveLookup =
                if (expected == KugouAudioIdentityInvalidReason.HQ_HASH_CONFLICT) highLookup else lookup
            assertEquals(
                expected,
                (parser.parseDetailed(payload, effectiveLookup) as KugouAudioIdentityParseResult.Failure).reason,
            )
        }
    }

    @Test
    fun d01ToD10DiagnosticsPreserveCurrentAdmissionSemantics() {
        val d01 = parser.parseDetailed(body(), lookup)
        assertTrue(d01 is KugouAudioIdentityParseResult.Success)
        assertTrue(d01.observations.contains(KugouAudioIdentityObservationCategory.STANDARD_HASH_MATCH))

        val d02 = parser.parseDetailed(
            """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"album_id":444}},{"base":{"album_audio_id":222,"album_id":444}}]}""",
            lookup,
        ) as KugouAudioIdentityParseResult.Failure
        assertEquals(KugouAudioIdentityInvalidReason.DATA_MULTIPLE_ROWS, d02.reason)

        val d03 = parser.parseDetailed(
            body().replace("\"album_audio_id\":222", "\"album_audio_id\":0"),
            lookup,
        ) as KugouAudioIdentityParseResult.Failure
        assertEquals(KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_INVALID_VALUE, d03.reason)

        val d04 = parser.parseDetailed(
            body().replace("\"base\":{", "\"base\":{\"entity_id\":999,"),
            lookup,
        ) as KugouAudioIdentityParseResult.Failure
        assertEquals(KugouAudioIdentityInvalidReason.LOCATOR_CONFLICT, d04.reason)

        val d05 = parser.parseDetailed(
            body().replace("\"album_id\":444", "\"album_id\":999"),
            lookup,
        ) as KugouAudioIdentityParseResult.Failure
        assertEquals(KugouAudioIdentityInvalidReason.BASE_ALBUM_ID_CONFLICT, d05.reason)

        val d06 = parser.parseDetailed(body().replace(HASH, OTHER_HASH), lookup) as KugouAudioIdentityParseResult.Failure
        assertEquals(KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT, d06.reason)

        val hqBody = body().replace(
            "\"hash\":\"$HASH\"",
            "\"hash\":\"$HASH\",\"hash_320\":\"cccccccccccccccccccccccccccccccc\"",
        )
        val d07 = parser.parseDetailed(
            hqBody,
            lookup.copy(expectedQualityHashes = mapOf(AudioQuality.HighQuality to OTHER_HASH), strictQualityHashes = true),
        ) as KugouAudioIdentityParseResult.Failure
        assertEquals(KugouAudioIdentityInvalidReason.HQ_HASH_CONFLICT, d07.reason)
        assertTrue(d07.observations.contains(KugouAudioIdentityObservationCategory.HQ_HASH_CONFLICT))

        val sqBody = body().replace(
            "\"hash\":\"$HASH\"",
            "\"hash\":\"$HASH\",\"hash_flac\":\"cccccccccccccccccccccccccccccccc\"",
        )
        val d08 = parser.parseDetailed(
            sqBody,
            lookup.copy(expectedQualityHashes = mapOf(AudioQuality.SuperQuality to OTHER_HASH), strictQualityHashes = true),
        ) as KugouAudioIdentityParseResult.Failure
        assertEquals(KugouAudioIdentityInvalidReason.SQ_HASH_CONFLICT, d08.reason)

        val hiResBody = body().replace(
            "\"hash\":\"$HASH\"",
            "\"hash\":\"$HASH\",\"hash_high\":\"cccccccccccccccccccccccccccccccc\"",
        )
        val d09 = parser.parseDetailed(
            hiResBody,
            lookup.copy(expectedQualityHashes = mapOf(AudioQuality.HiRes to OTHER_HASH), strictQualityHashes = true),
        ) as KugouAudioIdentityParseResult.Failure
        assertEquals(KugouAudioIdentityInvalidReason.HIRES_HASH_CONFLICT, d09.reason)

        val d10 = parser.parseDetailed(hqBody, lookup) as KugouAudioIdentityParseResult.Success
        assertEquals(
            "cccccccccccccccccccccccccccccccc",
            d10.value.observedQualityHashes[AudioQuality.HighQuality],
        )
        assertTrue(d10.observations.contains(KugouAudioIdentityObservationCategory.HQ_HASH_MATCH))
    }

    @Test
    fun unrelatedMalformedRenditionDoesNotRejectCanonicalStandardOrLiteHq() {
        for ((field, quality) in listOf(
            "hash_320" to AudioQuality.HighQuality,
            "hash_flac" to AudioQuality.SuperQuality,
            "hash_high" to AudioQuality.HiRes,
        )) {
            val response = body().replace("\"hash\":\"$HASH\"", "\"hash\":\"$HASH\",\"$field\":\"invalid\"")
            val parsed = parser.parseDetailed(response, lookup) as KugouAudioIdentityParseResult.Success
            assertTrue(quality in parsed.value.malformedQualityHashes)
            assertFalse(quality in parsed.value.observedQualityHashes)
            val exact = lookup.copy(expectedQualityHashes = mapOf(quality to OTHER_HASH), strictQualityHashes = true)
            assertTrue(parser.parse(response, exact) is RemoteDataResult.Failure)
        }
        val liteHq = body().replace("\"hash\":\"$HASH\"",
            "\"hash\":\"$HASH\",\"hash_320\":\"$OTHER_HASH\",\"hash_high\":\"broken\"")
        val parsed = parser.parseDetailed(liteHq, lookup) as KugouAudioIdentityParseResult.Success
        assertEquals(OTHER_HASH, parsed.value.observedQualityHashes[AudioQuality.HighQuality])
        assertTrue(AudioQuality.HiRes in parsed.value.malformedQualityHashes)
        assertFalse(AudioQuality.HighQuality in parsed.value.malformedQualityHashes)
    }

    @Test
    fun unrelatedMismatchIsRecordedRatherThanTerminal() {
        val response = body().replace("\"hash\":\"$HASH\"",
            "\"hash\":\"$HASH\",\"hash_320\":\"cccccccccccccccccccccccccccccccc\"")
        val parsed = parser.parseDetailed(response, lookup.copy(
            expectedQualityHashes = mapOf(AudioQuality.HighQuality to OTHER_HASH),
        )) as KugouAudioIdentityParseResult.Success
        assertTrue(AudioQuality.HighQuality in parsed.value.mismatchedQualityHashes)
        assertTrue(parsed.observations.contains(KugouAudioIdentityObservationCategory.HQ_HASH_CONFLICT))
        assertTrue(parser.parse(body().replace(HASH, OTHER_HASH), lookup) is RemoteDataResult.Failure)
    }

    @Test
    fun readOnlyRelationInspectionClassifiesSameDifferentAndMissingWithoutAffectingParserAdmission() {
        val same = parser.inspectRelations(body(), HASH, "222", "444")
        assertEquals(KugouIdentityPresenceCategory.TRUE, same.hydratedAlbumAudioIdPresent)
        assertEquals(KugouIdentityRelationCategory.SAME, same.selectedPrivilegeAlbumAudioIdVsHydrated)
        assertEquals(KugouIdentityRelationCategory.SAME, same.standardHashVsBase)
        assertEquals(KugouIdentityRelationCategory.SAME, same.requestedAlbumVsHydrated)

        val conflictingBody = body().replace(HASH, OTHER_HASH)
        val different = parser.inspectRelations(conflictingBody, HASH, "999", "999")
        assertEquals(KugouIdentityPresenceCategory.TRUE, different.hydratedAlbumAudioIdPresent)
        assertEquals(KugouIdentityRelationCategory.DIFFERENT, different.selectedPrivilegeAlbumAudioIdVsHydrated)
        assertEquals(KugouIdentityRelationCategory.DIFFERENT, different.standardHashVsBase)
        assertEquals(KugouIdentityRelationCategory.DIFFERENT, different.requestedAlbumVsHydrated)
        assertEquals(
            KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT,
            (parser.parseDetailed(conflictingBody, lookup) as KugouAudioIdentityParseResult.Failure).reason,
        )

        val missingBody = """{"status":1,"error_code":0,"data":[{"base":{},"audio_info":{}}]}"""
        val missing = parser.inspectRelations(missingBody, HASH, null, "444")
        assertEquals(KugouIdentityPresenceCategory.FALSE, missing.hydratedAlbumAudioIdPresent)
        assertEquals(KugouIdentityRelationCategory.MISSING, missing.selectedPrivilegeAlbumAudioIdVsHydrated)
        assertEquals(KugouIdentityRelationCategory.MISSING, missing.standardHashVsBase)
        assertEquals(KugouIdentityRelationCategory.MISSING, missing.requestedAlbumVsHydrated)
    }

    @Test
    fun requestedTierRelationInspectionComparesOnlyClosedHqHashEvidence() {
        val hqBody = body().replace(
            "\"hash\":\"$HASH\"",
            "\"hash\":\"$HASH\",\"hash_320\":\"$OTHER_HASH\"",
        )
        val same = parser.inspectRelations(
            hqBody, HASH, "222", "444", AudioQuality.HighQuality, OTHER_HASH,
        )
        assertEquals(KugouIdentityPresenceCategory.TRUE, same.requestedQualityHashPresent)
        assertEquals(KugouIdentityRelationCategory.SAME, same.requestedQualityHashVsSelectedPrivilege)

        val different = parser.inspectRelations(
            hqBody, HASH, "222", "444", AudioQuality.HighQuality, HASH,
        )
        assertEquals(KugouIdentityPresenceCategory.TRUE, different.requestedQualityHashPresent)
        assertEquals(KugouIdentityRelationCategory.DIFFERENT, different.requestedQualityHashVsSelectedPrivilege)

        val missing = parser.inspectRelations(
            body(), HASH, "222", "444", AudioQuality.HighQuality, OTHER_HASH,
        )
        assertEquals(KugouIdentityPresenceCategory.FALSE, missing.requestedQualityHashPresent)
        assertEquals(KugouIdentityRelationCategory.MISSING, missing.requestedQualityHashVsSelectedPrivilege)
    }

    private fun body() = """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"audio_id":333,"album_id":444},"audio_info":{"hash":"$HASH"}}]}"""

    companion object {
        private const val HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        private const val OTHER_HASH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
}
