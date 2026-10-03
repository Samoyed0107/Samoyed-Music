package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceFailure
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRepository
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceResult
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.net.SocketTimeoutException
import java.io.IOException
import kotlinx.coroutines.CancellationException

internal class KugouCloudPlaybackSourceRepository(
    private val isCurrent: (AuthenticatedRequestContext) -> Boolean,
) : CloudPlaybackSourceRepository {
    override suspend fun resolve(context: AuthenticatedRequestContext, source: PlaybackSourceContext.PrivateMusicCloudResolution): CloudPlaybackSourceResult {
        fun failed(failure: CloudPlaybackSourceFailure) = CloudPlaybackSourceResult.Failure(failure)
        if (!isCurrent(context)) return failed(CloudPlaybackSourceFailure.StaleSession)
        if (context.accountIdentity != source.membershipId.accountIdentity) return failed(CloudPlaybackSourceFailure.AuthRequired)
        val response = try {
            context.executor.execute(cloudPlaybackRequest(source.sourceRef))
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
