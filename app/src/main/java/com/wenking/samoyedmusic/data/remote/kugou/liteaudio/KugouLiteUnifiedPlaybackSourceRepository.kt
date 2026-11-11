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
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.coroutineContext

internal data class LitePlaybackAuthAuthority(
    val context: AuthenticatedRequestContext,
    val revision: Long?,
)

internal data class LitePlaybackDevicePreparation(
    val deviceReady: Boolean,
    val authenticatedAuthority: LitePlaybackAuthAuthority? = null,
    val causedRegistration: Boolean = false,
)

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
    private val prepareLiteDevice: (suspend () -> Unit)? = null,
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
        val capturedAuthenticatedAttempt = authenticatedAttempt()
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
            val expectedDfid = expected.context.deviceContext.dfid
            val nextDfid = next.context.deviceContext.dfid
            val generationAdvancedOnce =
                next.context.sessionGeneration.runtimeIncarnation ==
                    expected.context.sessionGeneration.runtimeIncarnation &&
                    next.context.sessionGeneration.namespace ==
                        expected.context.sessionGeneration.namespace &&
                    next.context.sessionGeneration.value ==
                        expected.context.sessionGeneration.value + 1L
            val revisionAdvanced =
                expected.revision == null || next.revision == null || next.revision > expected.revision
            val validDeviceMigration =
                (expectedDfid.isNullOrBlank() || expectedDfid == "-") &&
                    !nextDfid.isNullOrBlank() && nextDfid != "-"
            val sameOwner =
                expected.context.accountIdentity == next.context.accountIdentity &&
                    expected.context.sessionNamespace == KugouSessionNamespace.LITE &&
                    next.context.sessionNamespace == KugouSessionNamespace.LITE
            if (!sameOwner || !generationAdvancedOnce || !revisionAdvanced ||
                !validDeviceMigration || !sameAuthority(next, live)
            ) return false
            authorizedAuthority = next
            return true
        }

        fun stale(): RemotePlaybackSourceResult =
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AccessDenied)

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
                if (awaitAuthRefresh && prepared.authenticatedAuthority != null) {
                    acceptRegistrationMigration(prepared.authenticatedAuthority)
                } else if (!awaitAuthRefresh && prepared.causedRegistration) {
                    occurrenceCausedDeviceRegistration = true
                }
                return prepared.deviceReady
            }
            if (awaitAuthRefresh) return false
            val prepare = prepareLiteDevice ?: return false
            return try {
                prepare()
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
        ): RemotePlaybackSourceResult? {
            val resolver = shortVip ?: return null
            if (!authenticatedPathCurrent()) return null
            val result = resolver(
                LiteVipSourceRequest(
                    standardRequest,
                    LiteVipQualityIntent.EXACT_MANUAL,
                    allowProviderFreeListenAuthorization =
                        freeFailure == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired,
                ),
            )
            if (!authenticatedPathCurrent()) return stale()
            return when (result) {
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
                    RemotePlaybackSourceResult.Failure(result.failure.toRemoteFailure())
            }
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
                val short = resolveShort(standardRequest, freeFailure)
                if (short != null && (short is RemotePlaybackSourceResult.Success ||
                        !shortFailureAllowsIndependentFree(short) ||
                        freeFailure != RemotePlaybackSourceFailure.DeviceValidationRequired)
                ) return short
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
                    resolveShort(standardRequest, freeFailure)?.let { return it }
                }
            }
            return freeResult
        }

        val quality = request.requestedQuality ?: AudioQuality.Standard
        if (quality == AudioQuality.Standard) return resolveStandard()

        val vipResult = if (authenticatedPathCurrent()) {
            vip(
                LiteVipSourceRequest(
                    playback = request,
                    qualityIntent = when (request.qualityIntent) {
                        RemotePlaybackQualityIntent.EXACT_MANUAL -> LiteVipQualityIntent.EXACT_MANUAL
                        RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK ->
                            LiteVipQualityIntent.PREFERENCE_WITH_FALLBACK
                    },
                ),
            )
        } else {
            LiteVipSourceResult.Failure(LiteVipSourceFailure.LoggedOut)
        }
        val vipAuthorityCurrent = authenticatedPathCurrent()
        if (vipResult is LiteVipSourceResult.Success && vipAuthorityCurrent) {
            return RemotePlaybackSourceResult.Success(vipResult.source.playable)
        }
        val failure = if (vipResult is LiteVipSourceResult.Success) {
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
            return RemotePlaybackSourceResult.Failure(failure.toRemoteFailure())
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
            val short = resolveShort(standardRequest, freeFailure)
            if (short != null && (short is RemotePlaybackSourceResult.Success ||
                    !shortFailureAllowsIndependentFree(short) ||
                    freeFailure != RemotePlaybackSourceFailure.DeviceValidationRequired)
            ) return short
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
                val short = resolveShort(standardRequest, freeFailure)
                if (short != null) return short
            }
        }

        return RemotePlaybackSourceResult.Failure(
            freeFailure.takeUnless {
                it == RemotePlaybackSourceFailure.SourceMissing ||
                    it == RemotePlaybackSourceFailure.VipRequired ||
                    it == RemotePlaybackSourceFailure.AuthenticatedFreeListenRequired
            } ?: failure.toRemoteFailure(),
        )
    }
}

internal fun LiteVipSourceFailure.toRemoteFailure(): RemotePlaybackSourceFailure = when (this) {
    LiteVipSourceFailure.WrongBackend, LiteVipSourceFailure.InvalidIdentity ->
        RemotePlaybackSourceFailure.InvalidSource("Lite playback identity is unqualified.")
    LiteVipSourceFailure.Restoring, LiteVipSourceFailure.LoggedOut ->
        RemotePlaybackSourceFailure.AuthRequired
    is LiteVipSourceFailure.ReAuthRequired -> RemotePlaybackSourceFailure.AuthRequired
    LiteVipSourceFailure.DeviceValidationRequired -> RemotePlaybackSourceFailure.DeviceValidationRequired
    LiteVipSourceFailure.Network -> RemotePlaybackSourceFailure.Transport(RemoteDataError.Network)
    LiteVipSourceFailure.Timeout -> RemotePlaybackSourceFailure.Transport(RemoteDataError.Timeout)
    LiteVipSourceFailure.RateLimited -> RemotePlaybackSourceFailure.Transport(RemoteDataError.RateLimited)
    LiteVipSourceFailure.AccessDenied, LiteVipSourceFailure.StaleSession ->
        RemotePlaybackSourceFailure.AccessDenied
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
