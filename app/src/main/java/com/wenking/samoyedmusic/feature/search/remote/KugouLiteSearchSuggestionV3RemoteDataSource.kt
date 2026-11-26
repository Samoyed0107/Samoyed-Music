package com.wenking.samoyedmusic.feature.search.remote

import android.content.Context
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteSearchSuggestionOwnedRuntime
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteSearchSuggestionV3RequestFactory
import com.wenking.samoyedmusic.feature.search.SearchSuggestion
import com.wenking.samoyedmusic.feature.search.SearchSuggestionRepository

internal class KugouLiteSearchSuggestionV3RemoteDataSource(
    applicationContext: Context,
    private val httpClient: KugouHttpClient = KugouHttpClient(),
    private val ownedRuntime: KugouLiteSearchSuggestionOwnedRuntime =
        KugouLiteSearchSuggestionOwnedRuntime(applicationContext),
    private val requestFactory: KugouLiteSearchSuggestionV3RequestFactory =
        KugouLiteSearchSuggestionV3RequestFactory(),
    private val parser: KugouLiteSearchSuggestionV3ResponseParser =
        KugouLiteSearchSuggestionV3ResponseParser(),
) : SearchSuggestionRepository {
    override suspend fun searchSuggestions(query: String): RemoteDataResult<List<SearchSuggestion>> {
        val identity = ownedRuntime.currentIdentity()
            ?: return RemoteDataResult.Failure(RemoteDataError.Unknown(LITE_SUGGESTIONS_IDENTITY_MISSING))
        val request = requestFactory.create(query, identity)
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

/** Internal typed boundary; do not widen the shared RemoteDataError sealed API. */
internal const val LITE_SUGGESTIONS_IDENTITY_MISSING = "LITE_SUGGESTIONS_IDENTITY_MISSING"
