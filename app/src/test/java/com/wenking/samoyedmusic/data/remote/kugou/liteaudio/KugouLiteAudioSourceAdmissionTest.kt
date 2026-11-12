package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteAudioSourceAdmissionTest {
    private val hash = "abcdef0123456789abcdef0123456789"
    private val uri = "https://fs.youthandroid2.kugou.com/audio/$hash.mp3"
    private fun bytes(value: String) = value.toByteArray(Charsets.UTF_8)
    private fun playable(urls: String = "\"$uri\"", bitRate: Int = 128000) = bytes(
        """{"status":1,"errcode":0,"priv_status":1,"bitRate":$bitRate,"timeLength":402,"fileSize":6446384,"hash":"$hash","std_hash":"$hash","extName":"mp3","auth_through":[],"url":[$urls]}""",
    )

    @Test fun realObserved20028EnvelopeIsVerificationRequired() {
        assertEquals(
            KugouLiteAudioSourceOutcome.VerificationRequired,
            KugouLiteAudioSourceAdmission.admit(200, bytes("""{"errcode":20028,"status":0}"""), hash),
        )
    }

    @Test fun independentlyProvenFull128ShapeIsPlayable() {
        val outcome = KugouLiteAudioSourceAdmission.admit(200, playable(), hash)
        assertTrue(outcome is KugouLiteAudioSourceOutcome.Playable)
        assertEquals(uri, (outcome as KugouLiteAudioSourceOutcome.Playable).uri)
        assertEquals(128000, outcome.bitRate)
    }

    @Test fun statusTwoPackageBuyIsTypedPaywall() {
        assertEquals(
            KugouLiteAudioSourceOutcome.Paywall,
            KugouLiteAudioSourceAdmission.admit(
                200,
                bytes("""{"status":2,"errcode":0,"fail_process":["pkg","buy"],"url":[]}"""),
                hash,
            ),
        )
    }

    @Test fun statusTwoBuyOnlyIsTypedPaywallButUnknownMemberStillFailsClosed() {
        assertEquals(
            KugouLiteAudioSourceOutcome.Paywall,
            KugouLiteAudioSourceAdmission.admit(
                200,
                bytes("""{"status":2,"errcode":0,"fail_process":["buy"],"url":[]}"""),
                hash,
            ),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.InvalidResponse,
            KugouLiteAudioSourceAdmission.admit(
                200,
                bytes("""{"status":2,"errcode":0,"fail_process":["buy","unknown"],"url":[]}"""),
                hash,
            ),
        )
    }

    @Test fun statusThreeWithoutBusinessErrorRequiresAuthenticatedFreeListen() {
        assertEquals(
            KugouLiteAudioSourceOutcome.AuthenticatedFreeListenRequired,
            KugouLiteAudioSourceAdmission.admit(
                200,
                bytes("""{"status":3,"errcode":0,"error_code":0,"url":[]}"""),
                hash,
            ),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.InvalidResponse,
            KugouLiteAudioSourceAdmission.admit(
                200,
                bytes("""{"status":3,"errcode":0,"error_code":9,"url":[]}"""),
                hash,
            ),
        )
    }

    @Test fun closedDiagnosticSnapshotDistinguishesPaywallMalformedAndPlayableFamilies() {
        val paywall = KugouLiteAudioSourceAdmission.inspect(
            200,
            bytes("""{"status":2,"errcode":0,"fail_process":["pkg","buy"],"url":[]}"""),
            hash,
        )
        assertEquals(KugouLiteAudioSourceOutcome.Paywall, paywall.outcome)
        assertEquals(KugouLiteFreeAdmissionClass.HTTP_200, paywall.httpStatusClass)
        assertEquals(KugouLiteFreeAdmissionClass.JSON_ROOT_VALID, paywall.jsonRootValidity)
        assertEquals(KugouLiteFreeAdmissionClass.STATUS_2, paywall.statusClass)
        assertEquals(KugouLiteFreeAdmissionClass.ERROR_ZERO, paywall.errorCodeClass)
        assertEquals(KugouLiteFreeAdmissionClass.URL_ARRAY, paywall.urlFieldShape)
        assertEquals(KugouLiteFreeAdmissionClass.URL_ZERO, paywall.urlCardinality)
        assertEquals(KugouLiteFreeAdmissionClass.FAIL_PROCESS_ARRAY, paywall.failProcessShape)
        assertEquals(KugouLiteFreeAdmissionClass.FAIL_PROCESS_PKG_BUY, paywall.failProcessCategory)
        assertEquals(KugouLiteFreeAdmissionClass.RIGHTS_VIP, paywall.resourceRightsCategory)
        assertEquals(KugouLiteFreeAdmissionClass.FINAL_PAYWALL, paywall.finalAdmissionReason)

        val malformed = KugouLiteAudioSourceAdmission.inspect(200, bytes("not-json"), hash)
        assertEquals(KugouLiteAudioSourceOutcome.InvalidResponse, malformed.outcome)
        assertEquals(KugouLiteFreeAdmissionClass.JSON_ROOT_INVALID, malformed.jsonRootValidity)
        assertEquals(KugouLiteFreeAdmissionClass.FINAL_JSON_INVALID, malformed.finalAdmissionReason)

        val free = KugouLiteAudioSourceAdmission.inspect(200, playable(), hash)
        assertTrue(free.outcome is KugouLiteAudioSourceOutcome.Playable)
        assertEquals(KugouLiteFreeAdmissionClass.PRIV_STATUS_ONE, free.privStatusClass)
        assertEquals(KugouLiteFreeAdmissionClass.HASH_PRESENT, free.hashPresence)
        assertEquals(KugouLiteFreeAdmissionClass.HASH_MATCH, free.hashMatchClass)
        assertEquals(KugouLiteFreeAdmissionClass.RIGHTS_FREE, free.resourceRightsCategory)
        assertEquals(KugouLiteFreeAdmissionClass.FINAL_PLAYABLE, free.finalAdmissionReason)
    }

    @Test fun inspectionSeparatesReturnedHashAndStandardHashForIdentityCorrelation() {
        val redirected = KugouLiteAudioSourceAdmission.inspect(
            200,
            bytes(
                """{"status":1,"priv_status":1,"bitRate":128000,"timeLength":402,"fileSize":6446384,"hash":"11111111111111111111111111111111","std_hash":"$hash","extName":"mp3","auth_through":[],"url":["$uri"]}""",
            ),
            hash,
        )
        assertEquals(KugouLiteAudioSourceOutcome.InvalidResponse, redirected.outcome)
        assertEquals(KugouLiteFreeAdmissionClass.HASH_MISMATCH, redirected.hashMatchClass)
        assertEquals(KugouLiteFreeAdmissionClass.STD_HASH_MATCH, redirected.standardHashMatchClass)
        assertEquals(KugouLiteFreeAdmissionClass.EXT_MP3, redirected.extClass)
        assertEquals(KugouLiteFreeAdmissionClass.BITRATE_128, redirected.bitRateClass)
        assertEquals("11111111111111111111111111111111", redirected.returnedHashForCorrelation)
        assertEquals(hash, redirected.returnedStandardHashForCorrelation)
    }

    @Test fun statusTwoMalformedOrContradictoryProtectedFieldsNeverBecomePaywall() {
        val invalidBodies = listOf(
            """{"status":2,"errcode":"0","fail_process":["pkg","buy"],"url":[]}""",
            """{"status":2,"errcode":0,"error_code":9,"fail_process":["pkg","buy"],"url":[]}""",
            """{"status":2,"errcode":9,"fail_process":["pkg","buy"],"url":[]}""",
            """{"status":2,"errcode":0,"fail_process":["pkg","buy"],"url":""}""",
            """{"status":2,"errcode":0,"fail_process":["pkg","buy",1],"url":[]}""",
        )
        invalidBodies.forEach { body ->
            assertEquals(
                KugouLiteAudioSourceOutcome.InvalidResponse,
                KugouLiteAudioSourceAdmission.admit(200, bytes(body), hash),
            )
        }
    }

    @Test fun wellFormedStandardHashRedirectIsTypedSeparatelyFromMalformedResponse() {
        val foreignHash = "11111111111111111111111111111111"
        assertEquals(
            KugouLiteAudioSourceOutcome.ResourceRedirect,
            KugouLiteAudioSourceAdmission.admit(
                200,
                bytes(
                    """{"status":1,"errcode":0,"priv_status":1,"bitRate":128000,"timeLength":402,"fileSize":6446384,"hash":"$foreignHash","std_hash":"$foreignHash","extName":"mp3","auth_through":[],"url":["$uri"]}""",
                ),
                hash,
            ),
        )
    }

    @Test fun redirectWithPreviewHashOffsetRemainsInvalidResponse() {
        val foreignHash = "11111111111111111111111111111111"
        assertEquals(
            KugouLiteAudioSourceOutcome.InvalidResponse,
            KugouLiteAudioSourceAdmission.admit(
                200,
                bytes(
                    """{"status":1,"errcode":0,"priv_status":1,"bitRate":128000,"timeLength":402,"fileSize":6446384,"hash":"$foreignHash","std_hash":"$foreignHash","extName":"mp3","hash_offset":{"start":1},"auth_through":[],"url":["$uri"]}""",
                ),
                hash,
            ),
        )
    }

    @Test fun formatMetadataDoesNotRejectIndependentlyAuthorizedFreeAudio() {
        for (ext in listOf("aac", "m4a", "wav", "unknown")) {
            val body = bytes(
                """{"status":1,"errcode":0,"priv_status":1,"bitRate":192000,"timeLength":402,"fileSize":6446384,"hash":"$hash","std_hash":"$hash","extName":"$ext","auth_through":[],"url":["$uri"]}""",
            )
            assertTrue("$ext", KugouLiteAudioSourceAdmission.admit(200, body, hash) is KugouLiteAudioSourceOutcome.Playable)
        }
    }

    @Test fun freeSourceUriExtensionIsNotAnAuthorizationGate() {
        val alternateUri = "https://fs.youthandroid2.kugou.com/audio/$hash.m4a"
        val alternate = KugouLiteAudioSourceAdmission.admit(
            200,
            playable(urls = "\"$alternateUri\""),
            hash,
        )
        assertTrue("$alternate", alternate is KugouLiteAudioSourceOutcome.Playable)
        assertEquals(alternateUri, (alternate as KugouLiteAudioSourceOutcome.Playable).uri)
        assertTrue(!"https://evil.example/audio/$hash.m4a".isRestrictedLiteAudioUri())
        assertTrue(!"file://fs.youthandroid2.kugou.com/audio/$hash.m4a".isRestrictedLiteAudioUri())
    }

    @Test fun missingSourceIsDistinctFromMalformedSource() {
        assertEquals(
            KugouLiteAudioSourceOutcome.SourceMissing,
            KugouLiteAudioSourceAdmission.admit(200, playable(urls = ""), hash),
        )
        val alternateBitrate = KugouLiteAudioSourceAdmission.admit(200, playable(bitRate = 320000), hash)
        assertTrue(alternateBitrate is KugouLiteAudioSourceOutcome.Playable)
        assertEquals(320000, (alternateBitrate as KugouLiteAudioSourceOutcome.Playable).bitRate)
        assertEquals(
            KugouLiteAudioSourceOutcome.InvalidResponse,
            KugouLiteAudioSourceAdmission.admit(
                200,
                bytes("""{"status":1,"status":1,"url":[]}"""),
                hash,
            ),
        )
    }

    @Test fun authorizationMalformedAndForeignUrlsFailClosed() {
        assertEquals(
            KugouLiteAudioSourceOutcome.Unauthorized,
            KugouLiteAudioSourceAdmission.admit(401, bytes("{}"), hash),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.ProviderHttpFailure(500),
            KugouLiteAudioSourceAdmission.admit(500, bytes("{}"), hash),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.InvalidResponse,
            KugouLiteAudioSourceAdmission.admit(200, bytes("not-json"), hash),
        )
        val foreign = playable(urls = "\"https://example.invalid/$hash.mp3\"")
        assertEquals(
            KugouLiteAudioSourceOutcome.InvalidResponse,
            KugouLiteAudioSourceAdmission.admit(200, foreign, hash),
        )
    }
}
