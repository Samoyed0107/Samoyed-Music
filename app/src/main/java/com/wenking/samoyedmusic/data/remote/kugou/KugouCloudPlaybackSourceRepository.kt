package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthFailureDiagnosticCategory
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.playback.CloudABTrace
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceFailure
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRef
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRepository
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceResult
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException

internal class KugouCloudPlaybackSourceRepository(
    private val expectedNamespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
    private val requestFactory: (CloudPlaybackSourceRef) -> AuthenticatedRequest = ::cloudPlaybackRequest,
    private val isCurrent: (AuthenticatedRequestContext) -> Boolean,
) : CloudPlaybackSourceRepository {
    override suspend fun resolve(
        context: AuthenticatedRequestContext,
        source: PlaybackSourceContext.PrivateMusicCloudResolution,
    ): CloudPlaybackSourceResult {
        fun failed(failure: CloudPlaybackSourceFailure) = CloudPlaybackSourceResult.Failure(failure)
        if (!isCurrent(context)) return failed(CloudPlaybackSourceFailure.StaleSession)
        if (
            context.sessionNamespace != expectedNamespace ||
            context.sessionGeneration.namespace != expectedNamespace
        ) return failed(CloudPlaybackSourceFailure.StaleSession)
        if (source.membershipId.sessionNamespace != expectedNamespace) {
            return failed(CloudPlaybackSourceFailure.AuthRequired)
        }
        if (context.accountIdentity != source.membershipId.accountIdentity) {
            return failed(CloudPlaybackSourceFailure.AuthRequired)
        }
        val startedMs = System.nanoTime() / 1_000_000L
        val response = try {
            context.executor.execute(requestFactory(source.sourceRef))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            CloudABTrace.emit("CLOUD_HTTP_EXCEPTION", state = "Timeout",
                backend = expectedNamespace.backend.name,
                elapsedMs = System.nanoTime() / 1_000_000L - startedMs)
            return failed(if (isCurrent(context)) CloudPlaybackSourceFailure.Timeout else CloudPlaybackSourceFailure.StaleSession)
        } catch (_: IOException) {
            CloudABTrace.emit("CLOUD_HTTP_EXCEPTION", state = "IOException",
                backend = expectedNamespace.backend.name,
                elapsedMs = System.nanoTime() / 1_000_000L - startedMs)
            return failed(if (isCurrent(context)) CloudPlaybackSourceFailure.Network else CloudPlaybackSourceFailure.StaleSession)
        }
        CloudABTrace.emit("CLOUD_HTTP_RESPONSE", backend = expectedNamespace.backend.name,
            state = response.failureCategory?.name,
            httpStatus = response.statusCode, elapsedMs = System.nanoTime() / 1_000_000L - startedMs)
        if (!isCurrent(context)) return failed(CloudPlaybackSourceFailure.StaleSession)
        return when (response.statusCode) {
            in 200..299 -> parseCloudPlaybackResponse(response.body)
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> failed(CloudPlaybackSourceFailure.StaleSession)
            429 -> failed(CloudPlaybackSourceFailure.RateLimited)
            599 -> failed(response.toCloudPlaybackSyntheticFailure())
            400, 501 -> failed(CloudPlaybackSourceFailure.InvalidResponse)
            else -> failed(CloudPlaybackSourceFailure.ProviderFailure(response.statusCode))
        }
    }
}

private fun AuthenticatedResponse.toCloudPlaybackSyntheticFailure(): CloudPlaybackSourceFailure =
    transportFailure?.toCloudPlaybackFailure()
        ?: when (failureCategory) {
            AuthFailureDiagnosticCategory.CONNECTION,
            AuthFailureDiagnosticCategory.TLS,
            -> CloudPlaybackSourceFailure.Network
            AuthFailureDiagnosticCategory.TIMEOUT -> CloudPlaybackSourceFailure.Timeout
            AuthFailureDiagnosticCategory.AUTH -> CloudPlaybackSourceFailure.AuthRequired
            AuthFailureDiagnosticCategory.SESSION -> CloudPlaybackSourceFailure.StaleSession
            AuthFailureDiagnosticCategory.PROVIDER,
            AuthFailureDiagnosticCategory.PROVIDER_HTTP_ERROR -> CloudPlaybackSourceFailure.ProviderFailure(statusCode)
            AuthFailureDiagnosticCategory.OTHER,
            AuthFailureDiagnosticCategory.LOCAL_POLICY_REJECT -> CloudPlaybackSourceFailure.InvalidResponse
            null -> CloudPlaybackSourceFailure.ProviderFailure(statusCode)
        }

private fun AuthFailure.toCloudPlaybackFailure(): CloudPlaybackSourceFailure = when (this) {
    AuthFailure.Network -> CloudPlaybackSourceFailure.Network
    AuthFailure.Timeout -> CloudPlaybackSourceFailure.Timeout
    AuthFailure.RateLimited -> CloudPlaybackSourceFailure.RateLimited
    AuthFailure.InvalidResponse -> CloudPlaybackSourceFailure.InvalidResponse
    is AuthFailure.ProviderFailure -> CloudPlaybackSourceFailure.ProviderFailure(code)
    AuthFailure.SessionExpired,
    AuthFailure.ProviderSessionRevoked,
    AuthFailure.RemoteDeviceKick,
    -> CloudPlaybackSourceFailure.StaleSession
    AuthFailure.InvalidCredentials,
    AuthFailure.ChallengeExpired,
    is AuthFailure.RiskVerificationRequired,
    is AuthFailure.DeviceValidationRequired,
    AuthFailure.ReAuthRequired,
    AuthFailure.SecureValidationUnavailable,
    AuthFailure.AccessDenied,
    AuthFailure.AccountIdentityMismatch,
    -> CloudPlaybackSourceFailure.AuthRequired
}

internal class BackendCloudPlaybackSourceRepository(
    private val standard: CloudPlaybackSourceRepository,
    private val lite: CloudPlaybackSourceRepository,
) : CloudPlaybackSourceRepository {
    override suspend fun resolve(
        context: AuthenticatedRequestContext,
        source: PlaybackSourceContext.PrivateMusicCloudResolution,
    ): CloudPlaybackSourceResult {
        if (
            context.sessionNamespace != context.sessionGeneration.namespace ||
            context.sessionNamespace != source.membershipId.sessionNamespace
        ) {
            return CloudPlaybackSourceResult.Failure(CloudPlaybackSourceFailure.AuthRequired)
        }
        return when (source.membershipId.sessionNamespace) {
            KugouSessionNamespace.STANDARD -> standard.resolve(context, source)
            KugouSessionNamespace.LITE -> lite.resolve(context, source)
            else -> CloudPlaybackSourceResult.Failure(CloudPlaybackSourceFailure.AuthRequired)
        }
    }
}
