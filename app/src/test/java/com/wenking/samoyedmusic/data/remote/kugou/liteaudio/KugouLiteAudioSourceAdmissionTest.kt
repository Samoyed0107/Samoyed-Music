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

    @Test fun conceptOgg128IsBoundByStandardHashAndRestrictedCdn() {
        val oggHash = "1234567890abcdef1234567890abcdef"
        val oggUri = "https://fs.youthandroid2.kugou.com/audio/$oggHash.ogg"
        fun ogg(stdHash: String) = bytes(
            """{"status":1,"errcode":0,"priv_status":1,"bitRate":128000,"timeLength":402,"fileSize":3446384,"hash":"$oggHash","std_hash":"$stdHash","extName":"ogg","auth_through":[],"url":["$oggUri"]}""",
        )
        val outcome = KugouLiteAudioSourceAdmission.admit(200, ogg(hash), hash)
        assertTrue(outcome is KugouLiteAudioSourceOutcome.Playable)
        assertEquals(oggUri, (outcome as KugouLiteAudioSourceOutcome.Playable).uri)
        assertEquals(
            KugouLiteAudioSourceOutcome.InvalidResponse,
            KugouLiteAudioSourceAdmission.admit(200, ogg(oggHash), hash),
        )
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

    @Test fun missingSourceIsDistinctFromMalformedSource() {
        assertEquals(
            KugouLiteAudioSourceOutcome.SourceMissing,
            KugouLiteAudioSourceAdmission.admit(200, playable(urls = ""), hash),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.InvalidResponse,
            KugouLiteAudioSourceAdmission.admit(200, playable(bitRate = 320000), hash),
        )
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
            KugouLiteAudioSourceOutcome.Unavailable,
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
