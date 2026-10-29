package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchRequestFactory
import com.wenking.samoyedmusic.feature.search.SearchRepository
import com.wenking.samoyedmusic.feature.search.SearchSongResults

internal class KugouSearchRemoteDataSource(
    private val httpClient: KugouHttpClient = KugouHttpClient(),
    private val requestFactory: KugouSearchRequestFactory = KugouSearchRequestFactory(),
    private val parser: KugouSearchResponseParser = KugouSearchResponseParser(),
) : SearchRepository {
    override suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults> = searchSongs(query, 1)

    override suspend fun searchSongs(query: String, page: Int): RemoteDataResult<SearchSongResults> {
        val request = requestFactory.create(query = query, page = page)
        return when (val transport = httpClient.execute(request)) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> handleResponse(transport.value, page)
        }
    }

    private fun handleResponse(response: KugouHttpResponse, page: Int): RemoteDataResult<SearchSongResults> = when (response.statusCode) {
        in 200..299 -> parser.parse(response.body, page)
        401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
        403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
        404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
        429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
        else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.statusCode}"))
    }
}
