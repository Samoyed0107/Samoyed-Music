package com.wenking.samoyedmusic.diagnostics

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthFailureDiagnosticCategory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeClosureDiagnosticsTest {
    @Test
    fun rank599AndCommentsDiagnosticsExposeOnlyClosedSanitizedCategories() {
        val lines = mutableListOf<String>()
        RuntimeClosureDiagnostics.setObserverForTesting(lines::add)
        try {
            val attempt = PlaybackDiagnosticAttempt(9L, PlaybackDiagnosticSourceKind.RANK)
            RuntimeClosureDiagnostics.rankSynthetic599(attempt, AuthFailureDiagnosticCategory.TLS)
            RuntimeClosureDiagnostics.comments(
                stage = "ranked",
                backend = KugouBackend.LITE,
                targetValid = true,
                identityType = RuntimeIdentityType.ALBUM_AUDIO_ID,
                discovery = false,
                ranked = true,
                httpStatus = 200,
                businessStatus = 1,
                parserOutcome = RuntimeParserOutcome.SUCCESS,
                finalState = RuntimeFinalState.READY,
            )
        } finally {
            RuntimeClosureDiagnostics.setObserverForTesting(null)
        }

        assertTrue(lines.any { it.contains("event=RANK_SYNTHETIC_599 category=TLS") })
        assertTrue(lines.any { it.contains("backend=LITE") && it.contains("identity_type=ALBUM_AUDIO_ID") })
        assertFalse(lines.joinToString().contains("token", ignoreCase = true))
        assertFalse(lines.joinToString().contains("http://", ignoreCase = true))
    }
}
