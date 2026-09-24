package com.wenking.samoyedmusic.data.remote.kugou.download

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository

/** Uses the same privilege protocol and parsed rendition evidence as source resolution. */
internal class KugouDownloadQualityCapabilityRepository(
    context: KugouAnonymousContext = KugouAnonymousContext(),
    httpClient: KugouHttpClient = KugouHttpClient(),
    private val privilegeDataSource: KugouDownloadPrivilegeDataSource = KugouDownloadPrivilegeRemoteDataSource(
        httpClient = httpClient,
        requestFactory = KugouDownloadPrivilegeRequestFactory(context),
    ),
) : DownloadQualityCapabilityRepository {
    override suspend fun query(request: DownloadCapabilityQuery): DownloadCapabilityResult =
        when (val result = privilegeDataSource.fetch(request.providerContentHash)) {
            is RemoteDataResult.Failure -> DownloadCapabilityResult.Failure(result.error)
            is RemoteDataResult.Success -> DownloadCapabilityResult.Success(result.value.capabilities.values.toList())
        }
}
