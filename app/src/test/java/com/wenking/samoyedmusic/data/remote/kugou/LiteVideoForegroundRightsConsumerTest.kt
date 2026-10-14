package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVideoForegroundRightsConsumerTest {
    private val detail = fixture("detail_real_sanitized.json")
    private val realPrivilege = fixture("privilege_real_sanitized.json")
    private val mvId = LiteSearchMvId.fromNumber(
        117613, LiteVideoBackend.LITE, LiteVideoLeafPolicy.SEARCH_ID_PROOF,
    )
    private val searchHash =
        LiteSearchMvHash(LiteVideoBackend.LITE, "3B1F32C55F9774501794213C09168A18")

    @Test
    fun retainedRealPrivilegeRowIsAllowedByOriginalForegroundConsumer() {
        val evidence = parse(realPrivilege)
        val result = LiteVideoOriginalForegroundRightsConsumer.evaluate(evidence)
        assertEquals(1, evidence.resourceStatus)
        assertEquals(0, evidence.privilege)
        assertEquals(1, evidence.prohibitPlayStopscreen)
        assertEquals(LiteVideoOriginalForegroundOutcome.ALLOWED, result.outcome)
        assertEquals(true, result.isFree)
        assertEquals(
            LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER,
            LiteVideoOriginalForegroundRightsPolicy.evaluate(evidence),
        )
    }

    @Test
    fun originalNoCopyrightAndFeeVipBranchesStayDenied() {
        val statusZero = realPrivilege.replaceFirst("\"status\": 1,", "\"status\": 0,")
        val noCopyright = parse(
            statusZero.replaceFirst("\"privilege\": 0", "\"privilege\": 4"),
        )
        val feeOrVip = parse(statusZero)

        assertEquals(
            LiteVideoOriginalForegroundOutcome.NO_COPYRIGHT,
            LiteVideoOriginalForegroundRightsConsumer.evaluate(noCopyright).outcome,
        )
        assertEquals(
            LiteVideoOriginalForegroundOutcome.FEE_OR_VIP_REQUIRED,
            LiteVideoOriginalForegroundRightsConsumer.evaluate(feeOrVip).outcome,
        )
        assertEquals(
            LiteVideoMvRightsDecision.DENIED,
            LiteVideoOriginalForegroundRightsPolicy.evaluate(noCopyright),
        )
        assertEquals(
            LiteVideoMvRightsDecision.DENIED,
            LiteVideoOriginalForegroundRightsPolicy.evaluate(feeOrVip),
        )
    }

    @Test
    fun malformedOrMissingPerResourceStatusFailsBeforeRightsAuthority() {
        val missingRowStatus = realPrivilege.replaceFirst("\"status\": 1,", "")
        val parsed = LiteVideoRealPrivilegeResponseParser().parse(
            missingRowStatus, detail, mvId, searchHash, LiteVideoRenditionRole.Mp4Sd,
        )
        assertTrue(parsed is RemoteDataResult.Failure)
    }

    private fun parse(body: String): LiteVideoProviderPrivilegeEvidence =
        (LiteVideoRealPrivilegeResponseParser().parse(
            body, detail, mvId, searchHash, LiteVideoRenditionRole.Mp4Sd,
        ) as RemoteDataResult.Success).value

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("kugou/lite-mv/$name")).readText()
}
