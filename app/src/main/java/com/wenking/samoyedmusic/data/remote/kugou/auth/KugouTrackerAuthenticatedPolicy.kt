package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouTrackerBehavior
import com.wenking.samoyedmusic.data.remote.kugou.buildKugouTrackerSourceRequest
import com.wenking.samoyedmusic.data.remote.kugou.kugouAudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.toKugouQuality
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.ProductionMediaAuthAvailability
import com.wenking.samoyedmusic.feature.account.auth.ProviderSessionInvalidation
import com.wenking.samoyedmusic.feature.account.auth.ProviderSessionInvalidationResult

internal val KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE = AuthenticatedRequestPurpose("tracker-source")
internal const val KUGOU_TRACKER_SOURCE_ENDPOINT = "/v5/url"

internal fun kugouAuthenticatedTrackerRequest(
    fileHash: String,
    requestedQuality: AudioQuality?,
    behavior: KugouTrackerBehavior,
): AuthenticatedRequest {
    val normalizedHash = fileHash.trim().lowercase().takeIf(String::isNotEmpty)
        ?: throw IllegalArgumentException("Authenticated tracker FileHash must be nonblank.")
    val quality = when (requestedQuality) {
        null -> requireNotNull(AudioQuality.Standard.toKugouQuality())
        else -> requestedQuality.toKugouQuality()
            ?: throw IllegalArgumentException("Unknown audio quality is not an authenticated tracker tier.")
    }
    return AuthenticatedRequest(
        purpose = KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE,
        endpoint = KUGOU_TRACKER_SOURCE_ENDPOINT,
        method = "GET",
        query = linkedMapOf(
            "hash" to normalizedHash,
            "quality" to quality,
            "behavior" to behavior.wireValue,
        ),
    )
}

internal class KugouTrackerAuthenticatedPolicy(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) : KugouAuthenticatedRequestPolicy {
    override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        if (request.purpose != KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE) rejectTracker("Tracker purpose mismatch.")
        if (request.method != "GET") rejectTracker("Tracker accepts only GET.")
        if (request.endpoint != KUGOU_TRACKER_SOURCE_ENDPOINT) rejectTracker("Tracker endpoint mismatch.")
        if (request.body != null || request.binaryBody != null) rejectTracker("Tracker request body is forbidden.")
        if (request.query.keys != TRACKER_LOGICAL_KEYS) rejectTracker("Tracker logical query keys mismatch.")
        if (credential.accountIdentity.provider != AccountProvider.KUGOU) rejectTracker("Tracker requires Kugou credentials.")

        val userId = credential.accountIdentity.nativeUserId.trim().takeIf(String::isNotEmpty)
            ?: rejectTracker("Tracker userid is unavailable.")
        val token = credential.token.trim().takeIf(String::isNotEmpty)
            ?: rejectTracker("Tracker token is unavailable.")
        val dfid = device.dfid?.trim()?.takeIf(String::isNotEmpty)
            ?: rejectTracker("Tracker authenticated device dfid is unavailable.")
        val hash = request.query.getValue("hash").trim().lowercase()
        if (!TRACKER_HASH.matches(hash)) rejectTracker("Tracker FileHash is malformed.")
        val quality = kugouAudioQuality(request.query.getValue("quality"))
            ?: rejectTracker("Tracker quality is unsupported.")
        val behavior = when (request.query.getValue("behavior")) {
            KugouTrackerBehavior.Play.wireValue -> KugouTrackerBehavior.Play
            KugouTrackerBehavior.Download.wireValue -> KugouTrackerBehavior.Download
            else -> rejectTracker("Tracker behavior is unsupported.")
        }

        val context = KugouAnonymousContext(
            mid = device.mid,
            uuid = device.uuid,
            dfid = dfid,
            userId = userId,
        )
        return KugouPreparedAuthenticatedRequest(
            request = buildKugouTrackerSourceRequest(
                context = context,
                token = token,
                fileHash = hash,
                requestedQuality = quality,
                behavior = behavior,
                clockSeconds = clockSeconds,
            ),
        )
    }
}

internal sealed interface KugouAuthenticatedTrackerFailure {
    data object Restoring : KugouAuthenticatedTrackerFailure
    data object LoggedOut : KugouAuthenticatedTrackerFailure
    data class ReAuthRequired(val error: AuthFailure) : KugouAuthenticatedTrackerFailure
    data class TransientAuthFailure(val error: AuthFailure) : KugouAuthenticatedTrackerFailure
    data object StaleSession : KugouAuthenticatedTrackerFailure
    data object AccessDenied : KugouAuthenticatedTrackerFailure
    data object RateLimited : KugouAuthenticatedTrackerFailure
    data object SourceMissing : KugouAuthenticatedTrackerFailure
    data object InvalidResponse : KugouAuthenticatedTrackerFailure
    data object Transport : KugouAuthenticatedTrackerFailure
    data class ProviderFailure(val statusCode: Int?) : KugouAuthenticatedTrackerFailure
}

internal sealed interface KugouAuthenticatedTrackerDataResult<out T> {
    data class Success<T>(val value: T) : KugouAuthenticatedTrackerDataResult<T>
    data class Failure(val failure: KugouAuthenticatedTrackerFailure) : KugouAuthenticatedTrackerDataResult<Nothing>
}

internal class KugouAuthenticatedTrackerClient(
    private val runtime: ProductionAuthRuntime,
) {
    suspend fun fetch(
        fileHash: String,
        requestedQuality: AudioQuality?,
        behavior: KugouTrackerBehavior,
    ): KugouAuthenticatedTrackerDataResult<String> {
        val context = when (val availability = runtime.mediaAuthAvailability()) {
            is ProductionMediaAuthAvailability.Available -> availability.context
            ProductionMediaAuthAvailability.Restoring ->
                return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.Restoring)
            ProductionMediaAuthAvailability.LoggedOut ->
                return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.LoggedOut)
            is ProductionMediaAuthAvailability.ReAuthRequired ->
                return KugouAuthenticatedTrackerDataResult.Failure(
                    KugouAuthenticatedTrackerFailure.ReAuthRequired(availability.error),
                )
            is ProductionMediaAuthAvailability.TransientFailure ->
                return KugouAuthenticatedTrackerDataResult.Failure(
                    KugouAuthenticatedTrackerFailure.TransientAuthFailure(availability.error),
                )
        }
        val response = context.executor.execute(
            kugouAuthenticatedTrackerRequest(fileHash, requestedQuality, behavior),
        )
        if (!runtime.isCurrent(context)) {
            return KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession)
        }
        val failure = when (response.statusCode) {
            in 200..299 -> null
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> KugouAuthenticatedTrackerFailure.StaleSession
            401 -> when (runtime.invalidateProviderSessionIfCurrent(context, ProviderSessionInvalidation.Revoked)) {
                ProviderSessionInvalidationResult.Stale -> KugouAuthenticatedTrackerFailure.StaleSession
                ProviderSessionInvalidationResult.Invalidated ->
                    KugouAuthenticatedTrackerFailure.ReAuthRequired(AuthFailure.InvalidCredentials)
            }
            403 -> KugouAuthenticatedTrackerFailure.AccessDenied
            404 -> KugouAuthenticatedTrackerFailure.SourceMissing
            429 -> KugouAuthenticatedTrackerFailure.RateLimited
            599 -> KugouAuthenticatedTrackerFailure.Transport
            400, 501 -> KugouAuthenticatedTrackerFailure.InvalidResponse
            else -> KugouAuthenticatedTrackerFailure.ProviderFailure(response.statusCode)
        }
        return if (failure == null) {
            KugouAuthenticatedTrackerDataResult.Success(response.body)
        } else {
            KugouAuthenticatedTrackerDataResult.Failure(failure)
        }
    }
}

private fun rejectTracker(message: String): Nothing = throw UnacceptedAuthProviderWireException(message)

private val TRACKER_LOGICAL_KEYS = setOf("hash", "quality", "behavior")
private val TRACKER_HASH = Regex("[0-9a-f]{32}")
