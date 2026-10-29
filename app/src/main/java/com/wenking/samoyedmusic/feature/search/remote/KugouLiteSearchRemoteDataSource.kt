package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteSearchRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.newKugouLiteSearchHttpClient
import com.wenking.samoyedmusic.feature.search.SearchRepository
import com.wenking.samoyedmusic.feature.search.SearchSongResults
import okhttp3.Request

internal class KugouLiteSearchRemoteDataSource(
    private val requestFactory: KugouLiteSearchRequestFactory = KugouLiteSearchRequestFactory(),
    private val parser: KugouLiteSearchResponseParser = KugouLiteSearchResponseParser(),
    private val adapter: KugouLiteSearchAdapter = KugouLiteSearchAdapter(),
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse> =
        defaultKugouLiteSearchExecutor(),
) : SearchRepository {
    override suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults> = searchSongs(query, 1)

    override suspend fun searchSongs(query: String, page: Int): RemoteDataResult<SearchSongResults> {
        val request = requestFactory.create(query, page)
        return when (val transport = executeRequest(request)) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> handleResponse(transport.value, page)
        }
    }

    private fun handleResponse(response: KugouHttpResponse, page: Int): RemoteDataResult<SearchSongResults> = when (response.statusCode) {
        in 200..299 -> when (val parsed = parser.parse(response.body, page)) {
            is RemoteDataResult.Failure -> parsed
            is RemoteDataResult.Success -> adapter.map(parsed.value)
        }
        in 300..399 -> RemoteDataResult.Failure(
            RemoteDataError.ProviderFailure(response.statusCode, "Unexpected redirect"),
        )
        401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
        403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
        404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
        429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
        else -> RemoteDataResult.Failure(RemoteDataError.ProviderFailure(response.statusCode, null))
    }
}

private fun defaultKugouLiteSearchExecutor(): suspend (Request) -> RemoteDataResult<KugouHttpResponse> {
    val client = KugouHttpClient(newKugouLiteSearchHttpClient())
    return { request -> client.execute(request) }
}
