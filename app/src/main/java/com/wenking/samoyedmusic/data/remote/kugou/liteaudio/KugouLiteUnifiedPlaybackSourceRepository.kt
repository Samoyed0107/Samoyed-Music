package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.LiteRegistrationAuthRecoveryReceipt
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.coroutineContext

internal data class LitePlaybackAuthAuthority(
    val context: AuthenticatedRequestContext,
    val revision: Long?,
    val recoveryReceipt: LiteRegistrationAuthRecoveryReceipt? = null,
)

internal data class LitePlaybackDevicePreparation(
    val deviceReady: Boolean,
    val authenticatedAuthority: LitePlaybackAuthAuthority? = null,
    val causedRegistration: Boolean = false,
)

private sealed interface LiteShortAttempt {
    data object Unavailable : LiteShortAttempt
    data object LocalAuthorityStale : LiteShortAttempt
    data class ProviderResult(val value: RemotePlaybackSourceResult) : LiteShortAttempt
}

/**
 * One Lite source entry for every qualified queue producer.
 *
 * The legacy, independently admitted device-registration source remains the authority for
 * Standard Free playback. The Stage-A resolver alone decides VIP rendition/access using current
 * Lite session evidence; a queue badge never grants VIP. There is no Standard backend fallback.
 */
internal class KugouLiteUnifiedPlaybackSourceRepository(
    private val freeStandard: RemotePlaybackSourceRepository,
    private val vip: suspend (LiteVipSourceRequest) -> LiteVipSourceResult,
    private val shortVip: (suspend (LiteVipSourceRequest) -> LiteVipSourceResult)? = null,
    private val sessionGeneration: (() -> Any?)? = null,
    private val authenticatedAttempt: () -> Boolean = { true },
    private val authenticatedContext: (() -> AuthenticatedRequestContext?)? = null,
    private val authAuthorityRevision: (() -> Long)? = null,
    private val prepareLiteDeviceWithAuthority:
        (suspend (LitePlaybackAuthAuthority?, Boolean) -> LitePlaybackDevicePreparation)? = null,
    private val prepareLiteDevice: (suspend (AuthenticatedRequestContext?) -> Unit)? = null,
) : RemotePlaybackSourceRepository {
    override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult {
        if (request.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)) {
            return RemotePlaybackSourceResult.Failure(
                RemotePlaybackSourceFailure.InvalidSource("Lite playback backend is unqualified."),
            )
        }

        // Capture the occurrence authority before the first suspension. A device registration may
        // legitimately refresh the same account generation, but an A->B / A->logout transition
        // must never let the old occurrence borrow the new account's VIP/Short authority.
        val initialGeneration = sessionGeneration?.invoke()
        val initialContext = authenticatedContext?.invoke()
        val capturedAuthenticatedAttempt = initialContext != null || authenticatedAttempt()
        var authorizedAuthority = initialContext?.let {
            LitePlaybackAuthAuthority(it, authAuthorityRevision?.invoke())
        }
        var occurrenceCausedDeviceRegistration = false

        fun sameAuthority(
            expected: LitePlaybackAuthAuthority,
            current: LitePlaybackAuthAuthority,
        ): Boolean =
            expected.context.accountIdentity == current.context.accountIdentity &&
                expected.context.sessionNamespace == KugouSessionNamespace.LITE &&
                current.context.sessionNamespace == KugouSessionNamespace.LITE &&
                expected.context.sessionGeneration == current.context.sessionGeneration &&
                (expected.revision == null || current.revision == null || expected.revision == current.revision)

        fun currentAuthority(): LitePlaybackAuthAuthority? {
            val context = authenticatedContext?.invoke() ?: return null
            return LitePlaybackAuthAuthority(context, authAuthorityRevision?.invoke())
        }

        fun authenticatedPathCurrent(): Boolean {
            if (!capturedAuthenticatedAttempt) return false
            if (authenticatedContext != null) {
                val expected = authorizedAuthority ?: return false
                val current = currentAuthority() ?: return false
                return sameAuthority(expected, current)
            }
            return sessionGeneration == null || sessionGeneration.invoke() == initialGeneration
        }

        fun acceptRegistrationMigration(candidate: LitePlaybackAuthAuthority?): Boolean {
            val expected = authorizedAuthority ?: return false
            val next = candidate ?: return false
            val live = currentAuthority() ?: return false
            val expectedRevision = expected.revision ?: return false
            val nextRevision = next.revision ?: return false
            val expectedDfid = expected.context.deviceContext.dfid
            val nextDfid = next.context.deviceContext.dfid
            val validDeviceMigration =
                (expectedDfid.isNullOrBlank() || expectedDfid == "-") &&
                    !nextDfid.isNullOrBlank() && nextDfid != "-"
            val sameOwner =
                expected.context.accountIdentity == next.context.accountIdentity &&
                    expected.context.sessionNamespace == KugouSessionNamespace.LITE &&
                    next.context.sessionNamespace == KugouSessionNamespace.LITE
            // The functional registration path can rebind the registered device without
            // rotating the captured session. It must be the exact live result of that rebind.
            if (sameOwner && validDeviceMigration &&
                expected.context.sessionGeneration == next.context.sessionGeneration &&
                next.context == live.context && nextRevision == live.revision
            ) {
                authorizedAuthority = next
                return true
            }
            val receipt = next.recoveryReceipt ?: return false
            val exactRecoveryCause =
                receipt.cause.accountIdentity == expected.context.accountIdentity &&
                    receipt.cause.sourceGeneration == expected.context.sessionGeneration &&
                    receipt.cause.sourceRevision.value == expectedRevision &&
                    receipt.cause.registeredDfid == nextDfid
            val exactRecoveryResult =
                receipt.recoveredContext == next.context &&
                    receipt.finalRevision.value == nextRevision &&
                    next.context == live.context &&
                    live.revision == nextRevision
            if (!sameOwner || !validDeviceMigration || !exactRecoveryCause || !exactRecoveryResult
            ) return false
            authorizedAuthority = next
            return true
        }

        fun shortEligible(failure: RemotePlaybackSourceFailure): Boolean = when (failure) {
            RemotePlaybackSourceFailure.SourceMissing,
            RemotePlaybackSourceFailure.VipRequired,
            RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
            RemotePlaybackSourceFailure.ResourceRedirect,
            RemotePlaybackSourceFailure.DeviceValidationRequired,
            RemotePlaybackSourceFailure.InvalidResponse,
            -> true
            is RemotePlaybackSourceFailure.Transport -> when (val error = failure.error) {
                RemoteDataError.Network, RemoteDataError.Timeout -> true
                is RemoteDataError.ProviderFailure -> error.code == 400
                else -> false
            }
            else -> false
        }

        fun shortFailureAllowsIndependentFree(result: RemotePlaybackSourceResult): Boolean {
            val failure = (result as? RemotePlaybackSourceResult.Failure)?.failure ?: return false
            return when (failure) {
                RemotePlaybackSourceFailure.SourceMissing,
                RemotePlaybackSourceFailure.InvalidResponse,
                RemotePlaybackSourceFailure.DeviceValidationRequired,
                -> true
                is RemotePlaybackSourceFailure.Transport -> when (failure.error) {
                    RemoteDataError.Network, RemoteDataError.Timeout -> true
                    is RemoteDataError.ProviderFailure -> true
                    else -> false
                }
                else -> false
            }
        }

        suspend fun prepareDeviceIfRequired(
            failure: RemotePlaybackSourceFailure,
            awaitAuthRefresh: Boolean = false,
        ): Boolean {
            if (!awaitAuthRefresh && failure != RemotePlaybackSourceFailure.DeviceValidationRequired) {
                return false
            }
            if (awaitAuthRefresh && !occurrenceCausedDeviceRegistration) return false
            val authorityPrepare = prepareLiteDeviceWithAuthority
            if (authorityPrepare != null) {
                val prepared = try {
                    authorityPrepare(authorizedAuthority, awaitAuthRefresh)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return false
                }
                if (prepared.authenticatedAuthority != null) {
                    acceptRegistrationMigration(prepared.authenticatedAuthority)
                }
                if (!awaitAuthRefresh && prepared.causedRegistration) {
                    occurrenceCausedDeviceRegistration = true
                }
                return prepared.deviceReady
            }
            if (awaitAuthRefresh) return false
            val prepare = prepareLiteDevice ?: return false
            return try {
                prepare(authorizedAuthority?.context)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }

        suspend fun resolveShort(
            standardRequest: RemotePlaybackSourceRequest,
            freeFailure: RemotePlaybackSourceFailure,
        ): LiteShortAttempt {
            val resolver = shortVip ?: return LiteShortAttempt.Unavailable
            if (!authenticatedPathCurrent()) {
                return if (capturedAuthenticatedAttempt) LiteShortAttempt.LocalAuthorityStale
                else LiteShortAttempt.Unavailable
            }
            val result = resolver(
                LiteVipSourceRequest(
                    standardRequest,
                    LiteVipQualityIntent.EXACT_MANUAL,
                    allowProviderFreeListenAuthorization =
                        freeFailure == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
                    expectedAuthContext = authorizedAuthority?.context,
                ),
            )
            // Local authority invalidation after dispatch is not a Provider denial. Keep the
            // independent Free/device-recovery branch eligible for this playback occurrence.
            if (!authenticatedPathCurrent()) return LiteShortAttempt.LocalAuthorityStale
            val remote = when (result) {
                is LiteVipSourceResult.Success -> {
                    val source = result.source
                    if (source.effectiveQuality == AudioQuality.Standard &&
                        source.resolvedQuality == AudioQuality.Standard &&
                        source.playable.resolvedQuality == AudioQuality.Standard
                    ) {
                        RemotePlaybackSourceResult.Success(source.playable)
                    } else {
                        RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.InvalidResponse)
                    }
                }
                is LiteVipSourceResult.Failure ->
                    RemotePlaybackSourceResult.Failure(result.failure.toRemoteFailure(result.automaticRecoveryAllowed))
            }
            return LiteShortAttempt.ProviderResult(remote)
        }

        suspend fun resolveStandard(): RemotePlaybackSourceResult {
            val standardRequest = request.copy(requestedQuality = AudioQuality.Standard)
            var freeResult = freeStandard.resolve(standardRequest)
            if (freeResult is RemotePlaybackSourceResult.Success) return freeResult
            var freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure

            val eligible = shortEligible(freeFailure)
            LiteCdCampaignDiagnostics.freePathDecision(
                freeFailure,
                request.playbackAccess == PlaybackAccess.VipRequired,
                eligible,
                shortVip != null,
                authenticatedPathCurrent(),
            )
            if (eligible) {
                when (val short = resolveShort(standardRequest, freeFailure)) {
                    LiteShortAttempt.Unavailable,
                    -> Unit
                    LiteShortAttempt.LocalAuthorityStale -> {
                        // The independent Free request has already failed. Only a verified
                        // device-validation failure permits the same occurrence's Free retry.
                        if (freeFailure != RemotePlaybackSourceFailure.DeviceValidationRequired) {
                            return RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired)
                        }
                    }
                    is LiteShortAttempt.ProviderResult -> {
                        val value = short.value
                        if (value is RemotePlaybackSourceResult.Success ||
                            !shortFailureAllowsIndependentFree(value) ||
                            freeFailure != RemotePlaybackSourceFailure.DeviceValidationRequired
                        ) return value
                    }
                }
            } else {
                LiteAudioPlaybackDiagnostics.emit(
                    coroutineContext[PlaybackDiagnosticAttempt],
                    LiteAudioPlaybackDiagnostics.Stage.SHORT_PATH_NOT_ENTERED,
                    "FREE_TERMINAL",
                )
            }

            // Device preparation is branch-local. A healthy authenticated Short path is never
            // forced to wait for 529/auth refresh, and an already-valid Free request never waits.
            val devicePrepared = prepareDeviceIfRequired(freeFailure)
            if (devicePrepared) {
                freeResult = freeStandard.resolve(standardRequest)
                if (freeResult is RemotePlaybackSourceResult.Success) return freeResult
                freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure
                if (shortEligible(freeFailure)) {
                    if (!authenticatedPathCurrent()) {
                        prepareDeviceIfRequired(freeFailure, awaitAuthRefresh = true)
                    }
                    when (val short = resolveShort(standardRequest, freeFailure)) {
                        is LiteShortAttempt.ProviderResult -> return short.value
                        LiteShortAttempt.Unavailable -> Unit
                        LiteShortAttempt.LocalAuthorityStale ->
                            return RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired)
                    }
                }
            }
            return freeResult
        }

        val quality = request.requestedQuality ?: AudioQuality.Standard
        if (quality == AudioQuality.Standard) return resolveStandard()

        val vipAuthorityAtDispatch = authenticatedPathCurrent()
        val vipResult = if (vipAuthorityAtDispatch) {
            vip(
                LiteVipSourceRequest(
                    playback = request,
                    qualityIntent = when (request.qualityIntent) {
                        RemotePlaybackQualityIntent.EXACT_MANUAL -> LiteVipQualityIntent.EXACT_MANUAL
                        RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK ->
                            LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK
                    },
                    expectedAuthContext = authorizedAuthority?.context,
                ),
            )
        } else {
            LiteVipSourceResult.Failure(LiteVipSourceFailure.LoggedOut)
        }
        val vipAuthorityCurrent = authenticatedPathCurrent()
        // A stale high result cannot authorize audio, while public Free remains independent.
        if (vipResult is LiteVipSourceResult.Success && vipAuthorityCurrent) {
            return RemotePlaybackSourceResult.Success(vipResult.source.playable)
        }
        val failure = if ((vipAuthorityAtDispatch && !vipAuthorityCurrent) ||
            vipResult is LiteVipSourceResult.Success
        ) {
            LiteVipSourceFailure.StaleSession
        } else {
            (vipResult as LiteVipSourceResult.Failure).failure
        }

        // Exact manual quality never auto-downgrades. Identity/backend/session failures also
        // remain real blockers for authenticated sources.
        if (request.qualityIntent == RemotePlaybackQualityIntent.EXACT_MANUAL ||
            failure in setOf(
                LiteVipSourceFailure.WrongBackend,
                LiteVipSourceFailure.InvalidIdentity,
            )
        ) {
            return RemotePlaybackSourceResult.Failure(failure.toRemoteFailure((vipResult as? LiteVipSourceResult.Failure)?.automaticRecoveryAllowed == true && vipAuthorityCurrent))
        }

        LiteAudioPlaybackDiagnostics.emitRenditionDecision(
            coroutineContext[PlaybackDiagnosticAttempt],
            requested = quality,
            candidate = null,
            effective = AudioQuality.Standard,
            result = "STANDARD_FALLBACK_ENTERED",
        )

        val standardRequest = request.copy(requestedQuality = AudioQuality.Standard)
        var freeResult = freeStandard.resolve(standardRequest)
        if (freeResult is RemotePlaybackSourceResult.Success) {
            return freeResult
        }
        var freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure

        if (shortEligible(freeFailure)) {
            when (val short = resolveShort(standardRequest, freeFailure)) {
                LiteShortAttempt.Unavailable,
                -> Unit
                LiteShortAttempt.LocalAuthorityStale -> {
                    if (freeFailure != RemotePlaybackSourceFailure.DeviceValidationRequired) {
                        return RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired)
                    }
                }
                is LiteShortAttempt.ProviderResult -> {
                    val value = short.value
                    // Exhausted Short must preserve the high-tier failure for Cloud fallback.
                    if ((value as? RemotePlaybackSourceResult.Failure)?.failure !=
                        RemotePlaybackSourceFailure.SourceMissing &&
                        (value is RemotePlaybackSourceResult.Success ||
                            !shortFailureAllowsIndependentFree(value) ||
                            freeFailure != RemotePlaybackSourceFailure.DeviceValidationRequired)
                    ) return value
                }
            }
        }

        val devicePrepared = prepareDeviceIfRequired(freeFailure)
        if (devicePrepared) {
            freeResult = freeStandard.resolve(standardRequest)
            if (freeResult is RemotePlaybackSourceResult.Success) {
                return freeResult
            }
            freeFailure = (freeResult as RemotePlaybackSourceResult.Failure).failure
            if (shortEligible(freeFailure)) {
                if (!authenticatedPathCurrent()) {
                    prepareDeviceIfRequired(freeFailure, awaitAuthRefresh = true)
                }
                when (val short = resolveShort(standardRequest, freeFailure)) {
                    is LiteShortAttempt.ProviderResult -> {
                        if ((short.value as? RemotePlaybackSourceResult.Failure)?.failure !=
                            RemotePlaybackSourceFailure.SourceMissing
                        ) return short.value
                    }
                    LiteShortAttempt.Unavailable -> Unit
                    LiteShortAttempt.LocalAuthorityStale ->
                        return RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired)
                }
            }
        }

        return RemotePlaybackSourceResult.Failure(
            freeFailure.takeUnless {
                it == RemotePlaybackSourceFailure.SourceMissing ||
                    it == RemotePlaybackSourceFailure.VipRequired ||
                    it == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired
            } ?: failure.toRemoteFailure((vipResult as? LiteVipSourceResult.Failure)?.automaticRecoveryAllowed == true && vipAuthorityCurrent),
        )
    }
}

internal fun LiteVipSourceFailure.toRemoteFailure(automaticRecoveryAllowed: Boolean = false): RemotePlaybackSourceFailure = when (this) {
    LiteVipSourceFailure.WrongBackend, LiteVipSourceFailure.InvalidIdentity ->
        RemotePlaybackSourceFailure.InvalidSource("Lite playback identity is unqualified.")
    LiteVipSourceFailure.Restoring, LiteVipSourceFailure.LoggedOut ->
        RemotePlaybackSourceFailure.AuthRequired
    is LiteVipSourceFailure.ReAuthRequired -> RemotePlaybackSourceFailure.AuthRequired
    LiteVipSourceFailure.DeviceValidationRequired -> RemotePlaybackSourceFailure.DeviceValidationRequired
    LiteVipSourceFailure.Network -> RemotePlaybackSourceFailure.Transport(RemoteDataError.Network, automaticRecoveryAllowed)
    LiteVipSourceFailure.Timeout -> RemotePlaybackSourceFailure.Transport(RemoteDataError.Timeout, automaticRecoveryAllowed)
    LiteVipSourceFailure.RateLimited -> RemotePlaybackSourceFailure.Transport(RemoteDataError.RateLimited)
    LiteVipSourceFailure.AccessDenied -> RemotePlaybackSourceFailure.AccessDenied
    LiteVipSourceFailure.StaleSession -> RemotePlaybackSourceFailure.AuthRequired
    is LiteVipSourceFailure.TransientAuthFailure -> RemotePlaybackSourceFailure.AuthRequired
    LiteVipSourceFailure.InsufficientEntitlement -> RemotePlaybackSourceFailure.VipRequired
    LiteVipSourceFailure.MissingContentAuthorization -> RemotePlaybackSourceFailure.CatalogRestricted
    LiteVipSourceFailure.UnsupportedPageAuthorization ->
        RemotePlaybackSourceFailure.InvalidSource("Lite page authorization is unsupported.")
    LiteVipSourceFailure.IdentityHydrationFailed ->
        RemotePlaybackSourceFailure.InvalidSource("Lite audio identity could not be qualified.")
    is LiteVipSourceFailure.RenditionIdentityMismatch -> RemotePlaybackSourceFailure.SourceMissing
    LiteVipSourceFailure.SourceUnavailable -> RemotePlaybackSourceFailure.SourceMissing
    LiteVipSourceFailure.MediaUriRejected, LiteVipSourceFailure.InvalidProviderResponse ->
        RemotePlaybackSourceFailure.InvalidResponse
    is LiteVipSourceFailure.ProviderFailure ->
        RemotePlaybackSourceFailure.Transport(RemoteDataError.ProviderFailure(statusCode, null))
}
