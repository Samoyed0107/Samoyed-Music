package com.wenking.samoyedmusic.feature.cloud.provider.remote

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_DELETE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_DELETE_URL
import com.wenking.samoyedmusic.diagnostics.RuntimeClosureDiagnostics
import com.wenking.samoyedmusic.diagnostics.RuntimeCloudDeletePreflightState
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.cloud.provider.CloudDeleteAmbiguity
import com.wenking.samoyedmusic.feature.cloud.provider.CloudDeleteOutcome
import com.wenking.samoyedmusic.feature.cloud.provider.CloudDeletePhase
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadFailure
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadRepository
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadResult
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteFailure
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class KugouCloudWriteRepository(
    private val readRepository: CloudReadRepository = BackendCloudReadRepository(),
) : CloudWriteRepository {
    override suspend fun delete(
        context: AuthenticatedRequestContext,
        target: CloudMembershipId,
        onPhase: (CloudDeletePhase) -> Unit,
    ): CloudDeleteOutcome {
        onPhase(CloudDeletePhase.Preparing)
        if (
            target.accountIdentity != context.accountIdentity ||
            target.sessionNamespace != context.sessionNamespace ||
            context.sessionGeneration.namespace != context.sessionNamespace
        ) {
            RuntimeClosureDiagnostics.cloudDeletePreflight(
                backend = context.sessionNamespace.backend,
                state = RuntimeCloudDeletePreflightState.AUTHORITY_MISMATCH,
            )
            return CloudDeleteOutcome.Failed(target, CloudWriteFailure.AuthorityMismatch)
        }
        val preRead = readAuthoritative(context)
        val preSnapshot = when (preRead) {
            is AuthoritativeRead.Failure -> {
                RuntimeClosureDiagnostics.cloudDeletePreflight(
                    backend = context.sessionNamespace.backend,
                    state = if (preRead.failure == CloudWriteFailure.InvalidAuthoritativeState) {
                        RuntimeCloudDeletePreflightState.SNAPSHOT_INVALID
                    } else {
                        RuntimeCloudDeletePreflightState.PRE_READ_FAILURE
                    },
                )
                return CloudDeleteOutcome.Failed(target, preRead.failure)
            }
            is AuthoritativeRead.Success -> preRead.snapshot
        }

        val matches = preSnapshot.orderedItems.filter { it.membershipId == target }
        if (matches.isEmpty()) {
            RuntimeClosureDiagnostics.cloudDeletePreflight(
                backend = context.sessionNamespace.backend,
                state = RuntimeCloudDeletePreflightState.TARGET_ABSENT,
                itemCount = preSnapshot.orderedItems.size,
                targetMatches = 0,
            )
            return CloudDeleteOutcome.NoOpAlreadySatisfied(target)
        }
        if (matches.size != 1) {
            RuntimeClosureDiagnostics.cloudDeletePreflight(
                backend = context.sessionNamespace.backend,
                state = RuntimeCloudDeletePreflightState.TARGET_DUPLICATE,
                itemCount = preSnapshot.orderedItems.size,
                targetMatches = matches.size,
            )
            return CloudDeleteOutcome.Failed(target, CloudWriteFailure.InvalidAuthoritativeState)
        }
        RuntimeClosureDiagnostics.cloudDeletePreflight(
            backend = context.sessionNamespace.backend,
            state = RuntimeCloudDeletePreflightState.READY_TO_MUTATE,
            itemCount = preSnapshot.orderedItems.size,
            targetMatches = 1,
        )

        currentCoroutineContext().ensureActive()
        val request = deleteRequest(context, matches.single())
        onPhase(CloudDeletePhase.Committing)
        currentCoroutineContext().ensureActive()

        RuntimeClosureDiagnostics.cloudWriteRequest(
            stage = "CLOUD_WRITE_DELETE",
            backend = context.sessionNamespace.backend,
            method = request.method,
            binaryBytes = request.binaryBody?.size,
            fileSizeBytes = null,
            extension = null,
            sessionNamespaceMatchesGeneration = context.sessionGeneration.namespace == context.sessionNamespace,
        )
        var cancelledAfterMutation = false
        val attempt = try {
            val response = context.executor.execute(request)
            val classified = classifyDeleteResponse(response)
            RuntimeClosureDiagnostics.cloudWriteResult(
                stage = "CLOUD_WRITE_DELETE",
                backend = context.sessionNamespace.backend,
                httpStatus = response.statusCode,
                transportCategory = response.failureCategory,
                transformedBodyPresent = classified is DeleteAttempt.Accepted,
            )
            classified
        } catch (_: CancellationException) {
            cancelledAfterMutation = true
            RuntimeClosureDiagnostics.cloudWriteResult(
                stage = "CLOUD_WRITE_DELETE",
                backend = context.sessionNamespace.backend,
                httpStatus = null,
                transportCategory = null,
                transformedBodyPresent = false,
                exceptionType = "CancellationException",
            )
            DeleteAttempt.TransportAmbiguous
        } catch (error: Exception) {
            RuntimeClosureDiagnostics.cloudWriteResult(
                stage = "CLOUD_WRITE_DELETE",
                backend = context.sessionNamespace.backend,
                httpStatus = null,
                transportCategory = null,
                transformedBodyPresent = false,
                exceptionType = error::class.simpleName ?: "Exception",
            )
            DeleteAttempt.TransportAmbiguous
        }

        onPhase(CloudDeletePhase.Reconciling)
        val postRead = if (cancelledAfterMutation) {
            withContext(NonCancellable) { readAuthoritative(context) }
        } else {
            readAuthoritative(context)
        }
        return when (postRead) {
            is AuthoritativeRead.Failure -> CloudDeleteOutcome.Ambiguous(
                target,
                if (cancelledAfterMutation) {
                    CloudDeleteAmbiguity.CancelledAfterMutation
                } else {
                    CloudDeleteAmbiguity.ReadbackFailed(postRead.readFailure ?: CloudReadFailure.InvalidResponse)
                },
            )
            is AuthoritativeRead.Success -> {
                val stillPresent = postRead.snapshot.orderedItems.any { it.membershipId == target }
                if (stillPresent) {
                    CloudDeleteOutcome.Ambiguous(target, CloudDeleteAmbiguity.MembershipStillPresent)
                } else {
                    CloudDeleteOutcome.Succeeded(target)
                }
            }
        }
    }

    private suspend fun readAuthoritative(context: AuthenticatedRequestContext): AuthoritativeRead =
        when (val result = readRepository.load(context)) {
            is CloudReadResult.Failure -> AuthoritativeRead.Failure(
                CloudWriteFailure.ReadFailure(result.failure),
                result.failure,
            )
            is CloudReadResult.Success -> {
                val snapshot = result.snapshot
                if (!snapshot.isAuthoritativeFor(context)) {
                    AuthoritativeRead.Failure(CloudWriteFailure.InvalidAuthoritativeState)
                } else {
                    AuthoritativeRead.Success(snapshot)
                }
            }
        }

    private fun CloudReadSnapshot.isAuthoritativeFor(context: AuthenticatedRequestContext): Boolean =
        accountIdentity == context.accountIdentity &&
            sessionGeneration == context.sessionGeneration &&
            providerTotal == orderedItems.size.toLong() &&
            orderedItems.all {
                it.membershipId.accountIdentity == context.accountIdentity &&
                    it.membershipId.sessionNamespace == context.sessionNamespace
            }

    private fun deleteRequest(
        context: AuthenticatedRequestContext,
        item: CloudProviderItem,
    ): AuthenticatedRequest {
        val row = JsonObject().apply {
            val providerKvId = item.membershipId.providerKvId
            val numericKvId = providerKvId
                .takeIf { context.sessionNamespace.backend == com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD }
                ?.takeIf { value -> value.all(Char::isDigit) }
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
            if (numericKvId != null) {
                addProperty("kv_id", numericKvId)
            } else {
                addProperty("kv_id", providerKvId)
            }
            addProperty("album_audio_id", item.albumAudioId.toNonnegativeLongOrZero())
        }
        val body = JsonObject().apply {
            add("data", JsonArray().apply { add(row) })
        }
        return AuthenticatedRequest(
            backend = context.sessionNamespace.backend,
            purpose = CLOUD_WRITE_DELETE_PURPOSE,
            endpoint = CLOUD_WRITE_DELETE_URL,
            method = "POST",
            body = body.toString(),
        )
    }

    private fun String?.toNonnegativeLongOrZero(): Long {
        if (this == null || isEmpty() || any { !it.isDigit() }) return 0L
        return toLongOrNull()?.takeIf { it >= 0L } ?: 0L
    }

    private fun classifyDeleteResponse(response: AuthenticatedResponse): DeleteAttempt {
        return if (response.statusCode in 200..299 && isProviderCommitAccepted(response.body)) {
            DeleteAttempt.Accepted
        } else {
            DeleteAttempt.TransportAmbiguous
        }
    }

    private fun isProviderCommitAccepted(body: String): Boolean {
        val root = runCatching {
            JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        }.getOrNull() ?: return false
        if (root.keySet() != setOf("provider_commit_accepted")) return false
        val accepted = root.get("provider_commit_accepted")
            ?.takeIf(JsonElement::isJsonPrimitive)
            ?.asJsonPrimitive
            ?: return false
        return accepted.isBoolean && accepted.asBoolean
    }

    private sealed interface DeleteAttempt {
        data object Accepted : DeleteAttempt
        data object TransportAmbiguous : DeleteAttempt
    }

    private sealed interface AuthoritativeRead {
        data class Success(val snapshot: CloudReadSnapshot) : AuthoritativeRead
        data class Failure(
            val failure: CloudWriteFailure,
            val readFailure: CloudReadFailure? = null,
        ) : AuthoritativeRead
    }
}
