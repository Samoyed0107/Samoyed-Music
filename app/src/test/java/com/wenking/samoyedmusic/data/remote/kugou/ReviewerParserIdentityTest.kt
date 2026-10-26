package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import org.junit.Assert.*
import org.junit.Test

class ReviewerParserIdentityTest {
    private val parser=KugouAudioIdentityResponseParser()
    private val lookup=KugouAudioIdentityLookup("111",STD,"444")
    private val tiers=listOf(AudioQuality.HighQuality to "hash_320",AudioQuality.SuperQuality to "hash_flac",AudioQuality.HiRes to "hash_high")
    private fun body(extra:String="")="""{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD"$extra}}]}"""
    @Test fun reviewerA01StandardSqMalformedCanonicalSuccess() {
        val r=parser.parseDetailed(body(",\"hash_320\":\"$HIGH\",\"hash_flac\":\"broken\""),lookup) as KugouAudioIdentityParseResult.Success
        assertEquals(setOf(AudioQuality.SuperQuality),r.value.malformedQualityHashes)
    }
    @Test fun reviewerA02StandardHiResMalformedCanonicalSuccess() {
        val r=parser.parseDetailed(body(",\"hash_320\":\"$HIGH\",\"hash_flac\":\"$HIGH\",\"hash_high\":\"broken\""),lookup)
        assertTrue(r is KugouAudioIdentityParseResult.Success)
    }
    @Test fun reviewerA03UnusedMismatchRemainsEvidence() {
        val r=parser.parseDetailed(body(",\"hash_320\":\"$HIGH\""),lookup.copy(expectedQualityHashes=mapOf(AudioQuality.HighQuality to STD))) as KugouAudioIdentityParseResult.Success
        assertEquals(setOf(AudioQuality.HighQuality),r.value.mismatchedQualityHashes)
        assertEquals(HIGH,r.value.observedQualityHashes[AudioQuality.HighQuality])
    }
    @Test fun reviewerMalformedTypesCannotBecomeAbsentAcrossAllHighTiers() {
        val absent=(parser.parseDetailed(body(),lookup) as KugouAudioIdentityParseResult.Success).value
        assertTrue(absent.observedQualityHashes.keys.none{it!=AudioQuality.Standard})
        assertTrue(absent.malformedQualityHashes.isEmpty())
        for ((q,field) in tiers) for (value in listOf("null","[]","{}","true","17","\"\"","\"bad\"")) {
            val r=(parser.parseDetailed(body(",\"$field\":$value"),lookup) as KugouAudioIdentityParseResult.Success).value
            assertTrue("$q / $value",q in r.malformedQualityHashes)
            assertFalse(q in r.observedQualityHashes)
        }
    }
    @Test fun reviewerSelectedOnlyStrictMapPreservesOtherMalformedTiers() {
        for ((q,field) in tiers) {
            val extra=tiers.joinToString(""){(other,f)->",\"$f\":\"${if(other==q) HIGH else "bad"}\""}
            val r=parser.parseDetailed(body(extra),lookup.copy(expectedQualityHashes=mapOf(q to HIGH),strictQualityHashes=true))
            assertTrue("selected $q ($field)",r is KugouAudioIdentityParseResult.Success)
        }
    }
    @Test fun reviewerCanonicalD01ThroughD08RemainTerminal() {
        val controls=listOf(
            body().replace(STD,"bad") to KugouAudioIdentityInvalidReason.STANDARD_HASH_INVALID,
            body().replace(STD,HIGH) to KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT,
            body().replace("\"base\":{","\"entity_id\":999,\"base\":{") to KugouAudioIdentityInvalidReason.LOCATOR_CONFLICT,
            body().replace("\"base\":{","\"MixSongID\":111,\"mixsongid\":999,\"base\":{") to KugouAudioIdentityInvalidReason.LOCATOR_FIELDS_CONFLICT,
            body().replace("\"album_id\":444","\"album_id\":999") to KugouAudioIdentityInvalidReason.BASE_ALBUM_ID_CONFLICT,
            body().replace("\"audio_info\":{","\"album_info\":{\"album_id\":999},\"audio_info\":{") to KugouAudioIdentityInvalidReason.ALBUM_INFO_CONFLICT,
            body().replace("\"album_audio_id\":222,","") to KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_MISSING,
            body().replace("\"album_audio_id\":222","\"album_audio_id\":0") to KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_INVALID_VALUE,
            body().replace("\"album_audio_id\":222","\"album_audio_id\":222,\"album_audio_id\":999") to KugouAudioIdentityInvalidReason.DUPLICATE_KEY,
            "[]" to KugouAudioIdentityInvalidReason.ROOT_INVALID,
            "{" to KugouAudioIdentityInvalidReason.JSON_PARSE_INVALID,
            """{"status":1,"data":{}}""" to KugouAudioIdentityInvalidReason.DATA_NOT_ARRAY
        )
        for ((payload,reason) in controls) assertEquals(reason,(parser.parseDetailed(payload,lookup) as KugouAudioIdentityParseResult.Failure).reason)
    }
    @Test fun reviewerUnusedMalformedObservationAndCanonicalRejectDiagnosticsStayPrivate() {
        val lines=mutableListOf<String>()
        PlaybackVipRankDiagnostics.setObserverForTesting{lines+=it.render()}
        try {
            val unused=parser.parseDetailed(body(",\"hash_flac\":\"bad\""),lookup)
            emitAudioIdentityDiagnostics(PlaybackDiagnosticAttempt(93003L),unused)
            assertTrue(lines.any{it.contains("SQ_HASH_INVALID")})
            assertFalse(lines.any{it.contains("IDENTITY_REJECT")})
            for (bad in listOf(body().replace(STD,HIGH),body().replace("\"base\":{","\"entity_id\":999,\"base\":{"),body().replace("\"album_id\":444","\"album_id\":999"))) {
                lines.clear()
                emitAudioIdentityDiagnostics(PlaybackDiagnosticAttempt(93004L),parser.parseDetailed(bad,lookup))
                assertTrue(lines.any{it.contains("event=IDENTITY_REJECT")})
                assertFalse(lines.joinToString(" ").contains(STD))
                assertFalse(lines.joinToString(" ").contains(HIGH))
                assertFalse(lines.joinToString(" ").contains("album_audio_id="))
            }
        } finally {PlaybackVipRankDiagnostics.setObserverForTesting(null)}
    }
    private companion object {const val STD="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";const val HIGH="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"}
}
