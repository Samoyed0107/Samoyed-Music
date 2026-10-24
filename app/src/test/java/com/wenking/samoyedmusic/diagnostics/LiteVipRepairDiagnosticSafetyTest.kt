package com.wenking.samoyedmusic.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVipRepairDiagnosticSafetyTest {
    @Test
    fun resolverStagesHaveFixedVocabularyAndNeverAcceptArbitrarySensitiveDetails() {
        val recorded = mutableListOf<String>()
        PlaybackVipRankDiagnostics.setObserverForTesting { recorded += it.render() }
        try {
            val attempt = PlaybackDiagnosticAttempt(42L)
            val stages = LiteAudioPlaybackDiagnostics.Stage.entries.filter { it.name.startsWith("VIP_") }
            stages.forEach { stage -> LiteAudioPlaybackDiagnostics.emit(attempt, stage) }
            assertEquals(14, stages.size)
            assertEquals(stages.size, recorded.size)
            assertTrue(recorded.all { it.contains("attempt_id=42") && it.contains("backend=LITE") })

            val safeCategories = listOf(
                "AVAILABLE", "RESTORING", "LOGGED_OUT", "REAUTH_REQUIRED", "TRANSIENT_FAILURE",
                "NAMESPACE_MISMATCH", "NOT_CURRENT", "CURRENT",
                "HTTP_ERROR", "NETWORK", "TIMEOUT", "RATE_LIMITED", "ACCESS_DENIED",
                "PARSE_ERROR", "PROVIDER_ERROR", "STALE_RESPONSE",
                "SUCCESS", "FAILURE",
            )
            safeCategories.forEach { category ->
                LiteAudioPlaybackDiagnostics.emit(
                    attempt,
                    LiteAudioPlaybackDiagnostics.Stage.VIP_SOURCE_RESULT,
                    detail = category,
                )
            }
            assertEquals(stages.size + safeCategories.size, recorded.size)
            assertTrue(safeCategories.all { category ->
                recorded.any { it.contains("category=$category") }
            })

            val parseReasons = listOf(
                "ROOT_STRUCTURE", "TOP_STATUS", "DATA_STRUCTURE", "DATA_CARDINALITY",
                "RELATE_GOODS_STRUCTURE", "QUALITY_LEVEL", "RESOURCE_FIELDS", "OTHER_STRUCTURE",
                "TOP_ROW_UNKNOWN_QUALITY", "TOP_ROW_UNSUPPORTED_LEVEL", "TOP_ROW_QUALITY_LEVEL_CONFLICT",
                "TOP_ROW_INVALID_QUALITY_TYPE", "TOP_ROW_INVALID_LEVEL_TYPE",
                "CHILD_ROW_UNKNOWN_QUALITY", "CHILD_ROW_UNSUPPORTED_LEVEL", "CHILD_ROW_QUALITY_LEVEL_CONFLICT",
                "CHILD_ROW_INVALID_QUALITY_TYPE", "CHILD_ROW_INVALID_LEVEL_TYPE",
            )
            parseReasons.forEach { category ->
                LiteAudioPlaybackDiagnostics.emit(
                    attempt,
                    LiteAudioPlaybackDiagnostics.Stage.VIP_PRIVILEGE_PARSE_REASON,
                    detail = category,
                )
            }
            assertEquals(stages.size + safeCategories.size + parseReasons.size, recorded.size)

            val before = recorded.size
            LiteAudioPlaybackDiagnostics.emit(
                attempt,
                LiteAudioPlaybackDiagnostics.Stage.VIP_CHARGED_RESPONSE,
                detail = "token=raw_account_secret_hash_uri",
            )
            assertEquals(before, recorded.size)
            assertFalse(recorded.any { it.contains("raw_account_secret_hash_uri") })
            assertFalse(recorded.any { it.contains("token=") || it.contains("cookie=") || it.contains("signed_uri=") })
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
        }
    }
}
