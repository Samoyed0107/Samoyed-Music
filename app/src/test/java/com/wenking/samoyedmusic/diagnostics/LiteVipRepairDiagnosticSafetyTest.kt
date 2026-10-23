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
            assertEquals(13, stages.size)
            assertEquals(stages.size, recorded.size)
            assertTrue(recorded.all { it.contains("attempt_id=42") && it.contains("backend=LITE") })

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
