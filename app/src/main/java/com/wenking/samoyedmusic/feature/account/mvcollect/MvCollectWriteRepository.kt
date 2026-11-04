package com.wenking.samoyedmusic.feature.account.mvcollect

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import kotlinx.coroutines.CancellationException

class KugouMvCollectWriteRepository(
    val profile: MvCollectBackendProfile,
    private val gate: MvCollectProviderGate,
    private val reader: MvCollectReadStateRepository,
    private val isContextCurrent: (AuthenticatedRequestContext) -> Boolean,
) {
    suspend fun collect(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
    ): MvCollectWriteOutcome = mutate(context, target, collect = true)

    suspend fun cancel(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
    ): MvCollectWriteOutcome = mutate(context, target, collect = false)

    private suspend fun mutate(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
        collect: Boolean,
    ): MvCollectWriteOutcome {
        val accepted = if (collect) gate.collectAccepted else gate.cancelAccepted
        if (profile !in accepted) {
            return MvCollectWriteOutcome.Failed(MvCollectWriteFailure.ProviderGateClosed)
        }
        val backend = profile.backend()
        if (!hasAuthority(context, backend) || !isContextCurrent(context)) {
            return MvCollectWriteOutcome.Failed(MvCollectWriteFailure.StaleAuthority)
        }
        val pre = reader.readState(context, target)
        if (!isContextCurrent(context)) {
            return MvCollectWriteOutcome.Failed(MvCollectWriteFailure.StaleAuthority)
        }
        if (pre == MvCollectState.Unknown) {
            return MvCollectWriteOutcome.Failed(MvCollectWriteFailure.UnknownPreRead)
        }
        val desired = if (collect) MvCollectState.Collected else MvCollectState.NotCollected
        if (pre == desired) return MvCollectWriteOutcome.NoOpAlreadySatisfied

        if (!isContextCurrent(context)) {
            return MvCollectWriteOutcome.Failed(MvCollectWriteFailure.StaleAuthority)
        }
        val purpose = if (collect) MV_COLLECT_MUTATE_PURPOSE else MV_CANCEL_MUTATE_PURPOSE
        val endpoint = if (collect) MV_COLLECT_ENDPOINT else MV_CANCEL_ENDPOINT
        val response = try {
            context.executor.execute(
                AuthenticatedRequest(
                    backend = backend,
                    purpose = purpose,
                    endpoint = endpoint,
                    method = "POST",
                    body = JsonObject().apply {
                        addProperty("ctype", 2)
                        add("data", JsonArray().apply {
                            add(JsonObject().apply { addProperty("obj_id", target.providerMvId) })
                        })
                    }.toString(),
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val ack = response.toAck()

        // Never issue a readback with stale authority after one mutation may have reached Provider.
        if (!isContextCurrent(context)) return MvCollectWriteOutcome.Ambiguous()
        val post = reader.readState(context, target)
        if (!isContextCurrent(context)) return MvCollectWriteOutcome.Ambiguous()
        if (post == desired) return MvCollectWriteOutcome.Succeeded(desired)
        if (post == MvCollectState.Unknown) return MvCollectWriteOutcome.Ambiguous()
        return when (ack) {
            MvCollectAck.Rejected ->
                MvCollectWriteOutcome.Failed(MvCollectWriteFailure.ExplicitProviderReject)
            MvCollectAck.Accepted,
            MvCollectAck.Unknown,
            -> MvCollectWriteOutcome.Ambiguous(post)
        }
    }
}

private fun AuthenticatedResponse?.toAck(): MvCollectAck {
    if (this == null || transportFailure != null || statusCode !in 200..299) return MvCollectAck.Unknown
    return parseMvCollectAck(body)
}
