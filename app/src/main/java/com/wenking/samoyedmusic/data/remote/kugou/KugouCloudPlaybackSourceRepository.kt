package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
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
        val response = try {
            context.executor.execute(requestFactory(source.sourceRef))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            return failed(if (isCurrent(context)) CloudPlaybackSourceFailure.Timeout else CloudPlaybackSourceFailure.StaleSession)
        } catch (_: IOException) {
            return failed(if (isCurrent(context)) CloudPlaybackSourceFailure.Network else CloudPlaybackSourceFailure.StaleSession)
        }
        if (!isCurrent(context)) return failed(CloudPlaybackSourceFailure.StaleSession)
        return when (response.statusCode) {
            in 200..299 -> parseCloudPlaybackResponse(response.body)
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> failed(CloudPlaybackSourceFailure.StaleSession)
            429 -> failed(CloudPlaybackSourceFailure.RateLimited)
            599 -> failed(if (response.body == "Timeout") CloudPlaybackSourceFailure.Timeout else CloudPlaybackSourceFailure.Network)
            400, 501 -> failed(CloudPlaybackSourceFailure.InvalidResponse)
            else -> failed(CloudPlaybackSourceFailure.ProviderFailure(response.statusCode))
        }
    }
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
