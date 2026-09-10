package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchSuggestionRequestFactory
import com.wenking.samoyedmusic.feature.search.SearchSuggestion
import com.wenking.samoyedmusic.feature.search.SearchSuggestionRepository

internal class KugouSearchSuggestionRemoteDataSource(
    private val httpClient: KugouHttpClient = KugouHttpClient(),
    context: KugouAnonymousContext = KugouAnonymousContext(),
    private val requestFactory: KugouSearchSuggestionRequestFactory =
        KugouSearchSuggestionRequestFactory(context),
    private val parser: KugouSearchSuggestionResponseParser = KugouSearchSuggestionResponseParser(),
) : SearchSuggestionRepository {
    override suspend fun searchSuggestions(query: String): RemoteDataResult<List<SearchSuggestion>> {
        val request = requestFactory.create(query)
        return when (val transport = httpClient.execute(request)) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> handleResponse(transport.value)
        }
    }

    private fun handleResponse(response: KugouHttpResponse): RemoteDataResult<List<SearchSuggestion>> =
        when (response.statusCode) {
            in 200..299 -> parser.parse(response.body)
            401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
            403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
            404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
            429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
            else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.statusCode}"))
        }
}
