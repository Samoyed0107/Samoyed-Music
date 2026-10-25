package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.AudioQuality
import org.junit.Assert.*
import org.junit.Test

/**
 * R01-R15: sanitized structural reproductions of the Pad A/C defects.
 * No provider IDs, hashes, signed URLs, or credentials from the live capture.
 * Candidate-level routing is additionally exercised by KugouLiteVipSourceResolverTest.
 */
class KugouRenditionLocalIdentityMatrixTest {
    private val parser = KugouAudioIdentityResponseParser()
    private val lookup = KugouAudioIdentityLookup("111", STANDARD, "444")

    @Test fun r01_standardWithMalformedSqSurvives() {
        val result = success(payload(extra = "\"hash_flac\":\"broken\""))
        assertTrue(AudioQuality.SuperQuality in result.malformedQualityHashes)
    }

    @Test fun r02_standardWithMalformedHiResSurvives() {
        val result = success(payload(extra = "\"hash_high\":\"broken\""))
        assertTrue(AudioQuality.HiRes in result.malformedQualityHashes)
    }

    @Test fun r03_unusedHqMismatchIsLocal() {
        val result = success(payload(extra = "\"hash_320\":\"$OTHER\""),
            lookup.copy(expectedQualityHashes = mapOf(AudioQuality.HighQuality to HIGH)))
        assertTrue(AudioQuality.HighQuality in result.mismatchedQualityHashes)
    }

    @Test fun r04_malformedCanonicalStandardRemainsTerminal() {
        assertFailure(payload(standard = "broken"), KugouAudioIdentityInvalidReason.STANDARD_HASH_INVALID)
    }

    @Test fun r05_mismatchedCanonicalStandardRemainsTerminal() {
        assertFailure(payload(standard = OTHER), KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT)
    }

    @Test fun r06_explicitLocatorConflictRemainsTerminal() {
        assertFailure(payload(extraBase = ",\"entity_id\":999"), KugouAudioIdentityInvalidReason.LOCATOR_CONFLICT)
    }

    @Test fun r07_albumConflictRemainsTerminal() {
        assertFailure(payload(album = 999), KugouAudioIdentityInvalidReason.BASE_ALBUM_ID_CONFLICT)
    }

    @Test fun r08_invalidAlbumAudioIdRemainsTerminal() {
        assertFailure(payload(albumAudioId = 0), KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_INVALID_VALUE)
    }

    @Test fun r09_liteHqSurvivesMalformedHiRes() {
        val result = success(payload(extra = "\"hash_320\":\"$HIGH\",\"hash_flac\":\"$OTHER\",\"hash_high\":\"broken\""))
        assertEquals(HIGH, result.observedQualityHashes[AudioQuality.HighQuality])
        assertTrue(AudioQuality.HiRes in result.malformedQualityHashes)
        assertFalse(AudioQuality.HighQuality in result.malformedQualityHashes)
    }

    @Test fun r10_selectedMalformedHqRetainsEvidenceForCandidateReject() {
        val result = success(payload(extra = "\"hash_320\":\"broken\",\"hash_flac\":\"$OTHER\""))
        assertTrue(AudioQuality.HighQuality in result.malformedQualityHashes)
        assertFalse(AudioQuality.HighQuality in result.observedQualityHashes)
    }

    @Test fun r11_hiResMalformedLeavesLegalSqCandidateValid() {
        val result = success(payload(extra = "\"hash_high\":\"broken\",\"hash_flac\":\"$OTHER\""))
        assertTrue(AudioQuality.HiRes in result.malformedQualityHashes)
        assertEquals(OTHER, result.observedQualityHashes[AudioQuality.SuperQuality])
    }

    @Test fun r12_exactManualSelectedMalformedMustNotBeAccepted() {
        val exact = lookup.copy(
            requiredQuality = AudioQuality.HiRes,
            expectedQualityHashes = mapOf(AudioQuality.HiRes to HIGH),
        )
        assertFailure(payload(extra = "\"hash_high\":\"broken\",\"hash_flac\":\"$OTHER\""),
            KugouAudioIdentityInvalidReason.HIRES_HASH_INVALID, exact)
    }

    @Test fun r13_liteHqMismatchRemainsCandidateLocal() {
        val result = success(payload(extra = "\"hash_320\":\"$OTHER\""),
            lookup.copy(expectedQualityHashes = mapOf(AudioQuality.HighQuality to HIGH)))
        assertTrue(AudioQuality.HighQuality in result.mismatchedQualityHashes)
    }

    @Test fun r14_absentAndMalformedRemainDistinct() {
        val absent = success(payload())
        val malformed = success(payload(extra = "\"hash_320\":\"broken\""))
        assertFalse(AudioQuality.HighQuality in absent.malformedQualityHashes)
        assertFalse(AudioQuality.HighQuality in absent.observedQualityHashes)
        assertTrue(AudioQuality.HighQuality in malformed.malformedQualityHashes)
    }

    @Test fun r15_duplicateKeyRemainsTerminal() {
        val bad = payload(extraBase = ",\"album_audio_id\":999")
        assertFailure(bad, KugouAudioIdentityInvalidReason.DUPLICATE_KEY)
    }

    private fun success(body: String, target: KugouAudioIdentityLookup = lookup): KugouAudioIdentity =
        (parser.parseDetailed(body, target) as KugouAudioIdentityParseResult.Success).value

    private fun assertFailure(
        body: String,
        reason: KugouAudioIdentityInvalidReason,
        target: KugouAudioIdentityLookup = lookup,
    ) {
        assertEquals(reason, (parser.parseDetailed(body, target) as KugouAudioIdentityParseResult.Failure).reason)
    }

    private fun payload(
        standard: String = STANDARD,
        albumAudioId: Int = 222,
        album: Int = 444,
        extraBase: String = "",
        extra: String = "",
    ): String {
        val renderedExtra = if (extra.isEmpty()) "" else ",$extra"
        return """{"status":1,"data":[{"base":{"album_audio_id":$albumAudioId,"album_id":$album$extraBase},"audio_info":{"hash":"$standard"$renderedExtra}}]}"""
    }

    private companion object {
        const val STANDARD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val HIGH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val OTHER = "cccccccccccccccccccccccccccccccc"
    }
}
