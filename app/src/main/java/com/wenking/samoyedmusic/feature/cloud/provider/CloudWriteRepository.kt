package com.wenking.samoyedmusic.feature.cloud.provider

import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext

interface CloudWriteRepository {
    // Upload is intentionally absent while CLOUD_W_V4_MULTIPART_NUMBERING_PRE_R1_BLOCKED_BY_PROVIDER_EVIDENCE remains open.
    suspend fun delete(
        context: AuthenticatedRequestContext,
        target: CloudMembershipId,
        onPhase: (CloudDeletePhase) -> Unit = {},
    ): CloudDeleteOutcome
}
