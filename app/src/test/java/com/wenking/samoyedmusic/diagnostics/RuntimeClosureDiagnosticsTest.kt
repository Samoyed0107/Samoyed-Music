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
            RuntimeClosureDiagnostics.rankSynthetic599ForPadRank(RankPadDiagnosticAttempt(17L), AuthFailureDiagnosticCategory.CONNECTION)
            RuntimeClosureDiagnostics.commentsWireShape("discovery", KugouBackend.STANDARD, 200,
                """{"data":{"list":[]},"childrenid":"999","token":"SECRET_PAYLOAD"}""")
            RuntimeClosureDiagnostics.commentsWireShape("discovery", KugouBackend.LITE, 200,
                "<html>SECRET_HTML_PAYLOAD</html>")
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
        assertTrue(lines.any { it.contains("RANK_SYNTHETIC_599 attempt_id=17 category=CONNECTION") })
        assertTrue(lines.any { it.contains("COMMENTS_WIRE_SHAPE") && it.contains("root_type=OBJECT") && it.contains("root_status=false") })
        assertTrue(lines.any { it.contains("COMMENTS_WIRE_SHAPE") && it.contains("root_type=UNPARSEABLE") })
        assertFalse(lines.joinToString().contains("SECRET_PAYLOAD"))
        assertFalse(lines.joinToString().contains("SECRET_HTML_PAYLOAD"))
        assertTrue(lines.any { it.contains("backend=LITE") && it.contains("identity_type=ALBUM_AUDIO_ID") })
        assertFalse(lines.joinToString().contains("token", ignoreCase = true))
        assertFalse(lines.joinToString().contains("http://", ignoreCase = true))
    }
}
