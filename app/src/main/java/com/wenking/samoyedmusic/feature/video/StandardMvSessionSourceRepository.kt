package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouVideoSourceRequestFactory
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.video.remote.KugouVideoSourceRemoteDataSource
import okhttp3.Request

/** Uses only the validated app-owned session metadata, never a credential or borrowed identity. */
internal class StandardMvSessionSourceRepository(
    private val runtime: ProductionAuthRuntime,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse> = KugouHttpClient()::execute,
) : VideoSourceRepository {
    override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult {
        val context = runtime.authenticatedRequestContext ?: return authFailure()
        fun current() = context.sessionNamespace == KugouSessionNamespace.STANDARD &&
            runtime.isCurrent(context) && runtime.isCurrentSessionGeneration(context.sessionGeneration)
        if (!current()) return authFailure()
        val dfid = context.deviceContext.dfid?.takeIf(String::isNotBlank) ?: return authFailure()
        val sourceContext = KugouAnonymousContext(
            mid = context.deviceContext.mid,
            uuid = context.deviceContext.uuid,
            dfid = dfid,
            userId = context.accountIdentity.nativeUserId,
        )
        val delegate = KugouVideoSourceRemoteDataSource(
            requestFactory = KugouVideoSourceRequestFactory(sourceContext),
            executeRequest = { request ->
                if (!current()) RemoteDataResult.Failure(RemoteDataError.AuthRequired)
                else executeRequest(request)
            },
        )
        val result = delegate.resolve(rendition)
        if (!current()) return authFailure()
        return when (result) {
            is VideoSourceResolutionResult.Failure -> result
            is VideoSourceResolutionResult.Success -> {
                val delegateAuthority = result.source.isCurrentAuthority
                VideoSourceResolutionResult.Success(result.source.copy(
                    isCurrentAuthority = { current() && delegateAuthority() },
                ))
            }
        }
    }

    private fun authFailure() = VideoSourceResolutionResult.Failure(
        VideoSourceResolutionFailure.Transport(RemoteDataError.AuthRequired),
    )
}
