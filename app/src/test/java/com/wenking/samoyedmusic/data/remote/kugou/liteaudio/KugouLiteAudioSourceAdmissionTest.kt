package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import org.junit.Assert.assertEquals
import org.junit.Test

class KugouLiteAudioSourceAdmissionTest {
    @Test
    fun realObserved20028EnvelopeIsVerificationRequired() {
        assertEquals(
            KugouLiteAudioSourceOutcome.VerificationRequired,
            KugouLiteAudioSourceAdmission.admit(
                200,
                """{"errcode":20028,"status":0,"error":"sanitized"}""",
            ),
        )
    }

    @Test
    fun transportAuthorizationStatusesAreTypedUnauthorized() {
        assertEquals(
            KugouLiteAudioSourceOutcome.Unauthorized,
            KugouLiteAudioSourceAdmission.admit(401, "{}"),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.Unauthorized,
            KugouLiteAudioSourceAdmission.admit(403, "{}"),
        )
    }

    @Test
    fun malformedOrOtherProviderFailuresAreUnavailable() {
        assertEquals(
            KugouLiteAudioSourceOutcome.Unavailable,
            KugouLiteAudioSourceAdmission.admit(500, "{}"),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.Unavailable,
            KugouLiteAudioSourceAdmission.admit(200, "not-json"),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.Unavailable,
            KugouLiteAudioSourceAdmission.admit(200, """{"status":"1","errcode":0}"""),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.Unavailable,
            KugouLiteAudioSourceAdmission.admit(200, """{"status":1.5,"errcode":0}"""),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.Unavailable,
            KugouLiteAudioSourceAdmission.admit(200, """{"status":1e0,"errcode":0}"""),
        )
        assertEquals(
            KugouLiteAudioSourceOutcome.Unavailable,
            KugouLiteAudioSourceAdmission.admit(200, """{"status":0,"errcode":12345}"""),
        )
    }

    @Test
    fun syntheticStatusOneWithFakePlayableUrlStillCannotBecomeSuccess() {
        val outcome = KugouLiteAudioSourceAdmission.admit(
            200,
            """{"status":1,"errcode":0,"data":{"url":"https://example.invalid/fake.mp3"}}""",
        )
        assertEquals(KugouLiteAudioSourceOutcome.SourceMissing, outcome)
    }
}
