package com.wenking.samoyedmusic.data.remote.kugou

/**
 * Foreground MV decision reconstructed from the original Lite 5.2.9 play consumer.
 *
 * This intentionally models only the play-page consumer. In particular,
 * trans_param.prohibit_play_stopscreen is not interpreted as a foreground predicate.
 */
internal enum class LiteVideoOriginalForegroundOutcome {
    ALLOWED,
    NO_COPYRIGHT,
    FEE_OR_VIP_REQUIRED,
    UNRESOLVED,
}

internal data class LiteVideoOriginalForegroundEvaluation(
    val outcome: LiteVideoOriginalForegroundOutcome,
    val isFree: Boolean? = null,
)

internal object LiteVideoOriginalForegroundRightsConsumer {
    fun evaluate(evidence: LiteVideoProviderPrivilegeEvidence): LiteVideoOriginalForegroundEvaluation {
        val status = evidence.resourceStatus
            ?: return LiteVideoOriginalForegroundEvaluation(LiteVideoOriginalForegroundOutcome.UNRESOLVED)
        if (status < 0) {
            return LiteVideoOriginalForegroundEvaluation(LiteVideoOriginalForegroundOutcome.UNRESOLVED)
        }

        // Original: mvfee.c.b(e) -> f0.b0(e) -> a0(e) || P(e).
        // a0(e) = (e.N() & 1) > 0; P(e) = (e.N() & 6) > 0.
        val privilege = evidence.privilege
            ?: return LiteVideoOriginalForegroundEvaluation(LiteVideoOriginalForegroundOutcome.UNRESOLVED)
        val continuePlayback = (status and 1) != 0 || (status and 6) != 0
        if (continuePlayback) {
            // Original c.c(e) -> f0.I0(e). This is passed to callback.a(isFree);
            // it is not the playback gate itself.
            val isFree = status <= 1 && privilege == 0
            return LiteVideoOriginalForegroundEvaluation(
                outcome = LiteVideoOriginalForegroundOutcome.ALLOWED,
                isFree = isFree,
            )
        }

        // On the flat Privilege row accepted by this parser, e.i() falls back to e.H()
        // (the row privilege). Original c.a(e) = !f0.m0(e.i()), and d(...) selects
        // the no-copyright callback only when c.a(e) is false.
        val noCopyright = privilege > 0 &&
            ((privilege and 4) == 4 || (privilege and 64) == 64 || (privilege and 1024) == 1024)
        return LiteVideoOriginalForegroundEvaluation(
            if (noCopyright) {
                LiteVideoOriginalForegroundOutcome.NO_COPYRIGHT
            } else {
                LiteVideoOriginalForegroundOutcome.FEE_OR_VIP_REQUIRED
            },
        )
    }
}

internal val LiteVideoOriginalForegroundRightsPolicy = LiteVideoMvRightsPolicy { evidence ->
    when (LiteVideoOriginalForegroundRightsConsumer.evaluate(evidence).outcome) {
        LiteVideoOriginalForegroundOutcome.ALLOWED ->
            LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER
        LiteVideoOriginalForegroundOutcome.NO_COPYRIGHT,
        LiteVideoOriginalForegroundOutcome.FEE_OR_VIP_REQUIRED ->
            LiteVideoMvRightsDecision.DENIED
        LiteVideoOriginalForegroundOutcome.UNRESOLVED ->
            LiteVideoMvRightsDecision.UNVERIFIED
    }
}
